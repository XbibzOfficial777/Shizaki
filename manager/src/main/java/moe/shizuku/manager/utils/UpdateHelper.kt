package moe.shizuku.manager.utils

import android.content.Context
import android.os.Build
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.decodeFromString
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuApplication
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.utils.ApkUtils.*
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.security.MessageDigest

object UpdateHelper {
    private val app = ShizukuApplication.application
    private val appContext = ShizukuApplication.appContext

    private val client = OkHttpClient()

    /**
     * A release version. [revision] is the Shizaki fork revision: tags and versionNames look
     * like `v14.0.47-shizaki.10`, where `.4` is the fourth Shizaki build on the same
     * upstream base. A build with no `-shizaki.N` suffix is revision 0, so
     * `…-shizaki.4` > `…-shizaki.3` > `…-shizaki` = `…-next`. Without this, every fork
     * revision compared equal to the base and nobody on `.3` was ever offered `.4`.
     * [commit] is the older upstream `.rN` suffix, kept so old tags still order.
     */
    data class Version(
        val major: Int,
        val minor: Int,
        val patch: Int,
        val commit: Int = 0,
        val revision: Int = 0,
    ) : Comparable<Version> {
        override fun compareTo(other: Version): Int =
            compareValuesBy(
                this,
                other,
                { it.major },
                { it.minor },
                { it.patch },
                { it.revision },
                { it.commit },
            )

        override fun toString(): String = buildString {
            append("$major.$minor.$patch")
            if (commit != 0) append(".r$commit")
            if (revision != 0) append("-shizaki.$revision")
        }

        companion object {
            // Strict, fully anchored: a semver core (no leading zeros) plus only the
            // suffixes this fork actually ships, in the order it ships them. Anything
            // else — `14.0`, `14.0.46.1`, `v14.0.46-next-shizaki.4-evil`, a stray
            // `-rc1` — does not parse, so a malformed or unexpected tag can never be
            // mistaken for an update (or for the running version). Accepted shapes:
            // `14.0.46`, `14.0.46.r5`, `14.0.46-next`, `14.0.46-beta-next`,
            // `v14.0.46-next-shizaki`, `v14.0.46-next-shizaki.4`,
            // `14.0.46-beta-next-shizaki.4`.
            private val versionRegex = Regex(
                """^v?(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)""" +
                    """(?:\.r(0|[1-9]\d*))?(?:-beta)?(?:-next)?(?:-shizaki(?:\.(0|[1-9]\d*))?)?$"""
            )

            fun parse(tag: String): Version? {
                val match = versionRegex.matchEntire(tag) ?: return null
                val groups = match.groupValues
                // toIntOrNull, not toInt: an absurdly long number in a tag must reject
                // the tag, not crash the check.
                return Version(
                    major = groups[1].toIntOrNull() ?: return null,
                    minor = groups[2].toIntOrNull() ?: return null,
                    patch = groups[3].toIntOrNull() ?: return null,
                    commit = groups[4].let { if (it.isEmpty()) 0 else it.toIntOrNull() ?: return null },
                    revision = groups[5].let { if (it.isEmpty()) 0 else it.toIntOrNull() ?: return null },
                )
            }
        }
    }

    data class Release(
        val version: Version,
        val filename: String,
        val url: String,
        val digest: String,
        val notes: String = "",
        val publishedAt: String = "",
        val sizeBytes: Long = 0
    )

    @Serializable
    data class GitHubRelease(
        val tag_name: String,
        val prerelease: Boolean,
        val assets: List<GitHubAsset>,
        val body: String = "",
        val published_at: String = "",
        val draft: Boolean = false
    )

    @Serializable
    data class GitHubAsset(
        val name: String,
        val browser_download_url: String,
        // Nullable: GitHub omits the digest on some older assets. A missing digest must
        // not fail decoding the whole release list; it makes that asset unverifiable,
        // and unverifiable APKs are never installed (see downloadVerified).
        val digest: String? = null,
        val size: Long = 0
    )

    private lateinit var latestRelease: Release
    private var fetchedAt = 0L
    private var fetchedForBeta: Boolean? = null

    /** The ETag of the last release list, for a conditional re-check. */
    private var releasesEtag: String? = null

    /**
     * The outcome of one check. Keeping the failure separate from "nothing newer" is what
     * lets the UI say why a check did not happen - a rate-limited or offline check used to
     * report "You already have the latest version".
     */
    sealed interface CheckResult {
        data object UpToDate : CheckResult
        data class Available(val release: Release) : CheckResult
        data class Failed(val message: String) : CheckResult
    }

    /** A check that failed for a reason worth showing the user, unlike a plain [Exception]. */
    private class UpdateCheckException(message: String, cause: Throwable? = null) :
        Exception(message, cause)

    /**
     * Where an in-flight [update] is, for the dialog's progress bar. The same state is
     * mirrored into a progress notification, so dismissing the dialog does not lose it.
     * [Downloading.percent] is null when the server gave no length to measure against.
     */
    sealed interface UpdateProgress {
        data object Idle : UpdateProgress
        data class Downloading(val percent: Int?) : UpdateProgress
        data object Installing : UpdateProgress
    }

    /**
     * The release on offer right now, or null. Updated by every check - manual, resume,
     * and the realtime foreground poll - so a screen collecting this shows the update
     * card the moment a release is detected, with no restart and no manual check.
     */
    private val _available = MutableStateFlow<Release?>(null)
    val available: StateFlow<Release?> = _available.asStateFlow()

    private val _progress = MutableStateFlow<UpdateProgress>(UpdateProgress.Idle)
    val progress: StateFlow<UpdateProgress> = _progress.asStateFlow()

    private fun setProgress(state: UpdateProgress) {
        _progress.value = state
        when (state) {
            is UpdateProgress.Downloading ->
                UpdateNotifier.showProgress(appContext, state.percent, installing = false)
            UpdateProgress.Installing ->
                UpdateNotifier.showProgress(appContext, null, installing = true)
            UpdateProgress.Idle -> UpdateNotifier.cancelProgress(appContext)
        }
    }

    /**
     * The check without the install, for a screen that shows the notes before downloading.
     * Every failure comes back as [CheckResult.Failed], so the caller can say why nothing
     * happened instead of reporting a silent "up to date".
     */
    /**
     * The manual "check now": always a fresh request, never the TTL cache and never a
     * conditional one. A user who taps this right after a release is published - having
     * opened the app, and so filled the cache, minutes before it existed - must be
     * offered that release, not told the cached list is the latest there is. That is
     * exactly what happened with .11: the manual check served the five-minute cache
     * from before the release and reported "already the latest".
     */
    suspend fun checkNow(): CheckResult = check(forceFresh = true)

    /**
     * Clears downloaded update APKs from the cache, keeping [keepFilename] — the APK for
     * the release currently on offer, which [update] reuses after re-verifying its digest
     * instead of downloading it again. Everything else (older versions, partial `.part`
     * files, leftovers from an install that already happened) goes. With no [keepFilename]
     * every update APK is deleted: that is the state after a successful install or once
     * the running version has caught up with the newest release.
     */
    /** Drops the in-memory release list and its ETag; the next check fetches fresh. */
    fun clearReleaseCache() {
        fetchedAt = 0L
        fetchedForBeta = null
        releasesEtag = null
        _available.value = null
    }

    fun cleanupDownloads(keepFilename: String? = null) {
        // Never pull files from under an in-flight download/install.
        if (_progress.value != UpdateProgress.Idle) return
        runCatching {
            appContext.cacheDir.listFiles()
                ?.filter {
                    it.isFile && it.name != keepFilename &&
                        (it.name.endsWith(".apk") || it.name.endsWith(".apk.part"))
                }
                ?.forEach { it.delete() }
        }
    }

    fun isCheckForUpdatesEnabled(): Boolean = ShizukuSettings.getUpdateMode() != ShizukuSettings.UpdateMode.OFF

    /** A background check as well, used as [update]'s guard; failures are swallowed. */
    suspend fun isUpdateAvailable(): Boolean = check() is CheckResult.Available

    /**
     * The newer release, for a caller that wants to describe it before offering the install.
     * The home card shows its version and notes; null means there is nothing newer to offer.
     */
    suspend fun availableRelease(): Release? = (check() as? CheckResult.Available)?.release

    /**
     * Realtime foreground polling: while the caller (the home screen) is composed, ask
     * GitHub every [REALTIME_POLL_MS] with a conditional ETag request, bypassing the
     * TTL cache. A 304 costs almost nothing and changes nothing; the moment a release
     * is published the ETag differs, the answer is a full 200, and [available] emits it
     * so the update card appears on its own - no app restart, no manual check. The
     * channel is re-read every poll, so switching stable/beta takes effect at once.
     * Cancelling the caller's scope stops the poll; nothing runs in the background.
     */
    suspend fun pollRealtime() {
        while (coroutineContext.isActive) {
            delay(REALTIME_POLL_MS)
            if (!isCheckForUpdatesEnabled()) {
                _available.value = null
                continue
            }
            val before = _available.value?.version
            val result = check(revalidate = true)
            if (result is CheckResult.Available && shouldNotifyRealtime(before, result.release.version)) {
                checkAndNotify()
            }
        }
    }

    /** Two minutes: realtime to a person waiting, 30 conditional requests an hour at most. */
    const val REALTIME_POLL_MS = 2 * 60 * 1000L

    /**
     * Checks for a release and posts one notification about it.
     *
     * The notification keeps its own record, apart from the card on the home screen: opening the
     * app and seeing the card must not count as having seen a notification. The version is
     * recorded only after the post succeeds, so a denied notification permission can be granted
     * later and the next check will offer it again.
     */
    suspend fun checkAndNotify(): Boolean {
        if (!isCheckForUpdatesEnabled()) {
            UpdateNotifier.cancel(appContext)
            return false
        }

        val result = check()
        if (result !is CheckResult.Available) {
            if (result is CheckResult.UpToDate) UpdateNotifier.cancel(appContext)
            return false
        }

        val release = result.release
        val lastNotified = Version.parse(ShizukuSettings.getLastNotifiedUpdate())
        if (lastNotified != null && release.version <= lastNotified) return false
        if (!UpdateNotifier.notify(appContext, release.version.toString())) return false

        ShizukuSettings.setLastNotifiedUpdate(release.version.toString())
        return true
    }

    /**
     * Asks GitHub for the newest release and compares it with the running version. Every
     * failure is turned into a message instead of an exception so callers can tell a real
     * "up to date" apart from a check that never happened.
     */
    private suspend fun check(forceFresh: Boolean = false, revalidate: Boolean = false): CheckResult =
        try {
            val current = Version.parse(getVersionName())
            val latest = fetchLatestRelease(forceFresh = forceFresh, revalidate = revalidate)
            if (current == null || !isUpdateCandidate(current, latest.version)) {
                // Nothing newer on this channel — including the downgrade case, where the
                // channel's newest is older than what is running. Any downloaded APK is
                // now stale (already installed, or for a version we have passed), so it
                // is deleted rather than kept for reuse.
                cleanupDownloads()
                _available.value = null
                CheckResult.UpToDate
            } else {
                // Keep a previously downloaded copy of exactly this release: update()
                // re-verifies its digest and installs it without downloading again.
                cleanupDownloads(keepFilename = latest.filename)
                _available.value = latest
                CheckResult.Available(latest)
            }
        } catch (e: UpdateCheckException) {
            CheckResult.Failed(e.message ?: appContext.getString(R.string.update_check_failed))
        } catch (e: Exception) {
            CheckResult.Failed(appContext.getString(R.string.update_check_failed))
        }

    /**
     * Downloads (or reuses) the offered release and installs it directly.
     *
     * Guards, in order: a second tap while one update is in flight does nothing; the
     * release is re-compared against the running version at install time, so a stale
     * cached offer can never install the same version again or downgrade; the APK must
     * verify against GitHub's SHA-256 digest and its own archive versionName must equal
     * the release version before anything is installed. On success the downloaded APK is
     * deleted; on failure the verified download is kept, so a retry installs it without
     * downloading again.
     */
    suspend fun update() {
        if (_progress.value != UpdateProgress.Idle) return
        if (!::latestRelease.isInitialized && !isUpdateAvailable()) return

        val release = latestRelease
        val current = Version.parse(getVersionName())
        if (current == null || !isUpdateCandidate(current, release.version)) {
            cleanupDownloads()
            return
        }

        var installingViaSession = false
        setProgress(UpdateProgress.Downloading(null))
        try {
            val downloaded = release.downloadVerified()
            if (downloaded == null) {
                Toast.makeText(
                    appContext,
                    appContext.getString(R.string.update_download_failed),
                    Toast.LENGTH_SHORT,
                ).show()
                return
            }

            // The digest proves the file is the one GitHub listed; the archive check
            // proves that file really is the version the tag claimed. Both must hold.
            val pm = appContext.packageManager
            val archive = pm.getPackageArchiveInfo(downloaded.path, 0)
            val archiveVersion = archive?.versionName?.let { Version.parse(it) }
            if (archive == null || archiveVersion != release.version) {
                Diag.warn(
                    "UpdateHelper",
                    "downloaded APK version ${archive?.versionName} does not match release ${release.version}; discarding it"
                )
                downloaded.delete()
                Toast.makeText(
                    appContext,
                    appContext.getString(R.string.update_failed),
                    Toast.LENGTH_SHORT,
                ).show()
                return
            }

            val apk = if (app.packageName != archive.packageName) {
                try {
                    android.util.Log.d("UpdateHelper", "Changing package name from ${archive.packageName} to ${app.packageName}")
                    // The name this copy is listed under goes with it: rebuilding the copy
                    // rebuilds the label too, and an update that quietly put this app's name
                    // back would undo what the user chose when they hid.
                    downloaded.changePackageName(
                        app.packageName,
                        displayName = displayNameToKeep(
                            currentLabel = app.applicationInfo.loadLabel(pm).toString(),
                            appName = appContext.getString(R.string.app_name)
                        )
                    )
                } catch (e: Exception) {
                    Toast.makeText(
                        appContext,
                        appContext.getString(R.string.update_failed),
                        Toast.LENGTH_SHORT,
                    ).show()
                    return
                }
            } else {
                downloaded
            }

            setProgress(UpdateProgress.Installing)

            // The server first: it installs the same file with no confirmation, because it
            // runs as shell. The session installer below is what a phone without a running
            // server gets, and for an app that cannot hold INSTALL_PACKAGES that one always
            // stops at the system's dialog - there is no version of it that does not.
            if (installWithShizuku(apk)) {
                Diag.info("UpdateHelper", "the update was installed through the server, with no prompt")
                UpdateNotifier.cancel(appContext)
                apk.delete()
                if (apk != downloaded) downloaded.delete()
                Toast.makeText(appContext, appContext.getString(R.string.update_success), Toast.LENGTH_SHORT).show()
                return
            }

            installingViaSession = true
            appContext.installPackage(apk) { isSuccess, _ ->
                val toastMsg =
                    if (isSuccess) appContext.getString(R.string.update_success)
                    else appContext.getString(R.string.update_failed)
                Toast.makeText(appContext, toastMsg, Toast.LENGTH_SHORT).show()
                if (isSuccess) {
                    UpdateNotifier.cancel(appContext)
                    apk.delete()
                    if (apk != downloaded) downloaded.delete()
                } else if (apk != downloaded) {
                    // Keep the verified download for a retry; the renamed copy is
                    // regenerated from it next time.
                    apk.delete()
                }
                setProgress(UpdateProgress.Idle)
            }
        } finally {
            // The session installer reports back asynchronously; its callback is what
            // clears the progress state in that path.
            if (!installingViaSession) setProgress(UpdateProgress.Idle)
        }
    }

    /**
     * Installs [apk] through the server, answering whether it did.
     *
     * The APK goes to `pm install` over stdin (`-S` takes the byte count), which is the one way to
     * hand it a file that leaves nothing behind: a copy in shared storage would be a second 36 MB
     * of the same APK sitting in the app's directory after every update. No `-d`: the updater
     * only ever offers something newer, and silently allowing a downgrade would let a stale or
     * swapped APK roll the app back to a version with known holes.
     *
     * False on any failure - no server, no permission, a refused install - and the caller falls
     * back to the session installer, which asks the user instead.
     */
    private suspend fun installWithShizuku(apk: File): Boolean = withContext(Dispatchers.IO) {
        val process = newShellProcess("pm install -r -S ${apk.length()}")
            ?: return@withContext false

        try {
            process.outputStream.use { out -> apk.inputStream().use { it.copyTo(out) } }
            val output = process.inputStream.bufferedReader().use { it.readText() }
            process.waitFor()

            val installed = output.contains("Success")
            if (!installed) {
                Diag.warn(
                    "UpdateHelper",
                    "the server did not install the update: ${output.trim().takeLast(300)}"
                )
            }
            installed
        } catch (e: Throwable) {
            Diag.warn("UpdateHelper", "the server could not install the update", e)
            false
        } finally {
            runCatching { process.destroy() }
        }
    }

    /**
     * How long a successful response is reused for. The home screen asks on every visit and
     * GitHub allows 60 unauthenticated requests an hour per address, so without this a
     * handful of tab switches is enough to earn a rate limit.
     */
    private const val CACHE_TTL_MS = 5 * 60 * 1000L

    /** The largest update APK accepted, whatever the release listing claims. */
    private const val MAX_UPDATE_BYTES = 512L * 1024 * 1024

    private suspend fun fetchLatestRelease(forceFresh: Boolean = false, revalidate: Boolean = false): Release =
        withContext(Dispatchers.IO) {
            val beta = ShizukuSettings.getUpdateMode() == ShizukuSettings.UpdateMode.BETA
            // The cache is per channel: switching stable<->beta must not keep serving the
            // other channel's answer for the rest of the TTL. A forced (manual) check
            // never serves it at all.
            if (!revalidate && shouldServeFromCache(
                    forceFresh = forceFresh,
                    hasCached = ::latestRelease.isInitialized,
                    cachedForBeta = fetchedForBeta,
                    beta = beta,
                    fetchedAtMs = fetchedAt,
                    nowMs = System.currentTimeMillis(),
                    ttlMs = CACHE_TTL_MS,
                )
            ) {
                return@withContext latestRelease
            }

            try {
                requestLatestRelease(beta, forceFresh).also {
                    latestRelease = it
                    fetchedAt = System.currentTimeMillis()
                    fetchedForBeta = beta
                }
            } catch (e: UpdateCheckException) {
                throw e
            } catch (e: IOException) {
                // No network, DNS failure, TLS trouble: the check never reached GitHub.
                throw UpdateCheckException(appContext.getString(R.string.update_check_offline), e)
            }
        }

    private fun requestLatestRelease(beta: Boolean, forceFresh: Boolean = false): Release {
        // Ten, not GitHub's default thirty: each entry carries its full
        // notes and asset list, and the newest release for either channel
        // is within the last few. Ten leaves room for a run of betas above
        // the stable a stable-channel user is offered.
        val url = "https://api.github.com/repos/XbibzOfficial777/Shizaki/releases?per_page=10"
        val requestBuilder =
            Request.Builder()
                .url(url)
                .header("Accept", "application/vnd.github+json")
        // A conditional request once the TTL has passed: a 304 reuses the
        // release already parsed instead of downloading and decoding the
        // list again. Only for the channel that list was picked for - the
        // other channel's answer is a different pick from the same list.
        // A forced (manual) check sends no validator at all and asks caches
        // not to answer for GitHub either: GitHub's list carries
        // `Cache-Control: public, max-age=60`, so even an unconditional
        // request can be answered by an edge cache up to a minute behind a
        // just-published release.
        val etag = conditionalEtag(
            forceFresh = forceFresh,
            etag = releasesEtag,
            cachedForBeta = fetchedForBeta,
            beta = beta,
            hasCached = ::latestRelease.isInitialized,
        )
        if (etag != null) {
            requestBuilder.header("If-None-Match", etag)
        }
        if (forceFresh) {
            requestBuilder.header("Cache-Control", "no-cache")
        }
        val request = requestBuilder.build()

        client.newCall(request).execute().use { response ->
            if (response.code == 304 && ::latestRelease.isInitialized) {
                return latestRelease
            }
            val body = response.body?.string().orEmpty()

            if (!response.isSuccessful) {
                // An exhausted rate limit comes back as 403 (or 429) with a JSON object
                // describing the limit rather than the release list, so the body cannot be
                // decoded as one. Say so instead of reporting a generic failure.
                if (response.code == 403 || response.code == 429) {
                    throw UpdateCheckException(rateLimitMessage(response))
                }
                throw UpdateCheckException(
                    appContext.getString(R.string.update_check_http_error, response.code)
                )
            }

            val releases =
                try {
                    decodeGitHubReleases(body)
                } catch (e: SerializationException) {
                    throw UpdateCheckException(
                        appContext.getString(R.string.update_check_failed), e
                    )
                }

            val picked = pickLatestRelease(releases, beta, Build.SUPPORTED_ABIS.toList())
                ?: throw UpdateCheckException(
                    appContext.getString(R.string.update_check_no_release)
                )
            releasesEtag = response.header("ETag")
            return picked
        }
    }

    private fun rateLimitMessage(response: Response): String {
        val reset = response.header("X-RateLimit-Reset")?.toLongOrNull()
        if (reset != null) {
            val minutes = ((reset * 1000 - System.currentTimeMillis()) / 60_000L)
            if (minutes in 1L..120L) {
                return appContext.getString(R.string.update_check_rate_limited_minutes, minutes)
            }
        }
        return appContext.getString(R.string.update_check_rate_limited)
    }

    /**
     * The release APK on disk, verified against GitHub's SHA-256 digest, or null when it
     * cannot be obtained verified.
     *
     * A copy already in the cache from an earlier attempt is reused — after its size and
     * digest are re-checked — so retrying an install never downloads twice. A fresh
     * download lands in a `.part` file first and is only renamed into place once complete
     * and verified, so an interrupted download can never be mistaken for a finished one.
     * A release whose asset carries no usable digest is refused outright: installing an
     * unverifiable APK is not an option.
     */
    /**
     * Whether [url] is a release asset of this project on GitHub, and nothing
     * else. The digest already proves the bytes; this proves the address the
     * bytes were asked from, so a tampered or redirected release listing
     * cannot point the updater at an APK hosted somewhere else.
     */
    private fun isTrustedReleaseUrl(url: String): Boolean {
        val parsed = runCatching { java.net.URI(url) }.getOrNull() ?: return false
        if (parsed.scheme != "https" || parsed.host != "github.com") return false
        val segments = parsed.path.orEmpty().split('/').filter { it.isNotEmpty() }
        return segments.size >= 6 &&
            segments[0] == "XbibzOfficial777" &&
            segments[1] == "Shizaki" &&
            segments[2] == "releases" &&
            segments[3] == "download"
    }

    private suspend fun Release.downloadVerified(): File? = withContext(Dispatchers.IO) {
        if (!isTrustedReleaseUrl(url)) {
            Diag.warn("UpdateHelper", "release $version asset URL is not a GitHub release of this project; refusing to download it")
            return@withContext null
        }
        if (filename.isBlank() || filename != File(filename).name) {
            Diag.warn("UpdateHelper", "release $version asset name is not a plain file name; refusing to download it")
            return@withContext null
        }
        if (!isValidSha256Digest(digest)) {
            Diag.warn("UpdateHelper", "release $version asset $filename has no usable SHA-256 digest; refusing to download it")
            return@withContext null
        }

        val target = File(appContext.cacheDir, filename)
        if (target.isFile && (sizeBytes <= 0 || target.length() == sizeBytes) && verifyDigest(target)) {
            Diag.info("UpdateHelper", "reusing already-downloaded verified APK $filename")
            setProgress(UpdateProgress.Downloading(100))
            return@withContext target
        }
        // Stale, truncated, or for a different release under the same asset name.
        target.delete()

        val part = File(appContext.cacheDir, "$filename.part")
        part.delete()
        try {
            val request = Request.Builder().url(url).build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Diag.warn("UpdateHelper", "update download failed with HTTP ${response.code}")
                    return@withContext null
                }
                val body = response.body ?: return@withContext null
                val total = body.contentLength().takeIf { it > 0 } ?: sizeBytes.takeIf { it > 0 }
                body.byteStream().use { input ->
                    part.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var downloaded = 0L
                        var lastPercent = -1
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            if (downloaded > MAX_UPDATE_BYTES ||
                                (sizeBytes > 0 && downloaded > sizeBytes)
                            ) {
                                throw IOException("update download larger than the release asset")
                            }
                            val percent = downloadPercent(downloaded, total)
                            if (percent != null && percent != lastPercent) {
                                lastPercent = percent
                                setProgress(UpdateProgress.Downloading(percent))
                            }
                        }
                    }
                }
            }
        } catch (e: IOException) {
            Diag.warn("UpdateHelper", "update download failed", e)
            part.delete()
            return@withContext null
        }

        if ((sizeBytes > 0 && part.length() != sizeBytes) || !verifyDigest(part)) {
            Diag.warn("UpdateHelper", "downloaded APK failed size/digest verification; discarding it")
            part.delete()
            return@withContext null
        }
        if (!part.renameTo(target)) {
            part.copyTo(target, overwrite = true)
            part.delete()
        }
        setProgress(UpdateProgress.Downloading(100))
        target
    }

    /** Constant-time digest comparison; the digest is not a secret, but there is no
     *  reason for the check to leak how much of a forged digest matched through timing. */
    private fun Release.verifyDigest(file: File): Boolean =
        MessageDigest.isEqual(
            ("sha256:" + file.sha256()).lowercase().toByteArray(Charsets.UTF_8),
            digest.lowercase().toByteArray(Charsets.UTF_8),
        )

    /**
     * Streamed SHA-256 (Rust `libshizaki_hash` when present, streaming
     * [MessageDigest] otherwise — see [NativeHash]). This used to
     * `readBytes()` the whole APK into memory before hashing it.
     */
    fun File.sha256(): String = NativeHash.sha256(this)

}

/**
 * Whether a check may answer from the in-memory release instead of asking GitHub.
 * Only an unforced check, only for the channel the cached pick was made for, and only
 * inside the TTL. A forced (manual) check never serves the cache: the cache is filled
 * by opening the app, so a release published minutes later would otherwise be hidden
 * behind it and the manual check would report the cached list as the latest.
 */
internal fun shouldServeFromCache(
    forceFresh: Boolean,
    hasCached: Boolean,
    cachedForBeta: Boolean?,
    beta: Boolean,
    fetchedAtMs: Long,
    nowMs: Long,
    ttlMs: Long,
): Boolean =
    !forceFresh && hasCached && cachedForBeta == beta && nowMs - fetchedAtMs < ttlMs

/**
 * The `If-None-Match` validator a check may send, or null for an unconditional request.
 * A forced (manual) check sends none, so a 304 can never hand it the pre-release list;
 * an unforced check revalidates only against the channel its cached pick came from.
 * When GitHub's list has changed the ETag differs and the answer is a full 200 with the
 * new release in it (verified against the live API: same ETag answers 304, a stale one
 * answers 200).
 */
/**
 * Whether a realtime poll that found [found] should also post the notification: only
 * when it is newer than what was already on offer, so the same release is not
 * re-notified every two minutes. [checkAndNotify] keeps its own record as well.
 */
internal fun shouldNotifyRealtime(
    alreadyOffered: UpdateHelper.Version?,
    found: UpdateHelper.Version,
): Boolean = alreadyOffered == null || found > alreadyOffered

internal fun conditionalEtag(
    forceFresh: Boolean,
    etag: String?,
    cachedForBeta: Boolean?,
    beta: Boolean,
    hasCached: Boolean,
): String? =
    if (!forceFresh && hasCached && cachedForBeta == beta) etag else null

private val releasesJson = Json { ignoreUnknownKeys = true }

/** Decodes a GitHub release list exactly as the update check does. */
internal fun decodeGitHubReleases(body: String): List<UpdateHelper.GitHubRelease> =
    releasesJson.decodeFromString(body)

/** ABI tokens a release asset name can carry, for telling a wrong-arch split from a plain APK. */
private val knownAbis = listOf("arm64-v8a", "armeabi-v7a", "armeabi", "x86_64", "x86", "riscv64")

private fun String.namesAbi(abi: String): Boolean =
    Regex("""(^|[-_])${Regex.escape(abi)}([-_.]|$)""").containsMatchIn(lowercase())

/**
 * Picks the APK to download from one release's assets for a device supporting
 * [supportedAbis] (in the device's preference order, as `Build.SUPPORTED_ABIS` gives it).
 *
 * Releases carry per-ABI splits plus a universal APK, and some also carry a debug APK.
 * Preference: the split matching the device's first supported ABI, then universal, then
 * the legacy `shizaki-release.apk` universal alias, then any other non-debug APK that does
 * not name a foreign ABI. A debug APK is the last resort only: it is not signed with the
 * release key, so it cannot install over a release build. Null when the release has no
 * usable APK at all, so the caller can fall back to an older release.
 */
internal fun selectReleaseAsset(
    assets: List<UpdateHelper.GitHubAsset>,
    supportedAbis: List<String>,
): UpdateHelper.GitHubAsset? {
    val apks = assets.filter { it.name.lowercase().endsWith(".apk") }
    val releaseApks = apks.filter { !it.name.lowercase().endsWith("-debug.apk") }

    for (abi in supportedAbis) {
        releaseApks.firstOrNull { it.name.namesAbi(abi) }?.let { return it }
    }
    releaseApks.firstOrNull { it.name.lowercase().contains("universal") }?.let { return it }
    releaseApks.firstOrNull { it.name.lowercase() == "shizaki-release.apk" }?.let { return it }
    releaseApks.firstOrNull { asset -> knownAbis.none { asset.name.namesAbi(it) } }?.let { return it }
    // Last resort: a debug APK this device could at least run. A split naming a foreign
    // ABI is never returned — offering it would only fail at install time.
    return apks.firstOrNull { asset ->
        asset.name.lowercase().endsWith("-debug.apk") &&
            (supportedAbis.any { asset.name.namesAbi(it) } || knownAbis.none { asset.name.namesAbi(it) })
    }
}

/**
 * The newest release the channel allows, with its download asset chosen for this device.
 *
 * Drafts are never offered on either channel. The beta channel sees prereleases and stable
 * releases; the stable channel excludes prereleases. "Newest" is by parsed [UpdateHelper.Version]
 * (so `-shizaki.4` beats `-shizaki.3`), not by publish date or list order. A release whose
 * tag does not parse or which has no usable APK is skipped rather than failing the check.
 */
internal fun pickLatestRelease(
    releases: List<UpdateHelper.GitHubRelease>,
    beta: Boolean,
    supportedAbis: List<String>,
): UpdateHelper.Release? =
    releases
        .filter { !it.draft && (beta || !it.prerelease) }
        .mapNotNull { release ->
            val version = UpdateHelper.Version.parse(release.tag_name) ?: return@mapNotNull null
            val asset = selectReleaseAsset(release.assets, supportedAbis) ?: return@mapNotNull null
            UpdateHelper.Release(
                version = version,
                filename = safeAssetFilename(asset.name) ?: return@mapNotNull null,
                url = asset.browser_download_url,
                digest = asset.digest.orEmpty(),
                notes = release.body,
                publishedAt = release.published_at,
                sizeBytes = asset.size,
            )
        }
        .maxByOrNull { it.version }

/**
 * Whether [candidate] may be offered to a build running [current]: strictly newer, never
 * the same version under a different tag spelling and never a downgrade. This is the one
 * comparison both the check and the install-time re-validation go through.
 */
internal fun isUpdateCandidate(
    current: UpdateHelper.Version,
    candidate: UpdateHelper.Version,
): Boolean = candidate > current

/** A GitHub asset digest this updater will trust: exactly `sha256:` plus 64 hex digits. */
internal fun isValidSha256Digest(digest: String?): Boolean =
    digest != null && Regex("""sha256:[0-9a-fA-F]{64}""").matches(digest)

/**
 * Download completion as a whole percent, or null when the total is unknown (no
 * Content-Length and no asset size). Clamped to 0..100: a server that sends more than it
 * promised must not produce 101%.
 */
internal fun downloadPercent(downloadedBytes: Long, totalBytes: Long?): Int? {
    if (totalBytes == null || totalBytes <= 0) return null
    return ((downloadedBytes * 100) / totalBytes).toInt().coerceIn(0, 100)
}

/**
 * The cache filename for a release asset, or null when the asset name is not a plain APK
 * filename. Asset names come from the network; anything carrying a path separator or
 * traversal segment is rejected rather than sanitised into a different file.
 */
internal fun safeAssetFilename(name: String): String? {
    val trimmed = name.trim()
    if (trimmed.isEmpty() || trimmed.contains('/') || trimmed.contains('\\')) return null
    if (trimmed == "." || trimmed == "..") return null
    if (!trimmed.lowercase().endsWith(".apk")) return null
    return trimmed
}
