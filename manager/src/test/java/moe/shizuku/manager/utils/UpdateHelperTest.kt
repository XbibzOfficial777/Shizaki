package moe.shizuku.manager.utils

import moe.shizuku.manager.utils.UpdateHelper.GitHubAsset
import moe.shizuku.manager.utils.UpdateHelper.GitHubRelease
import moe.shizuku.manager.utils.UpdateHelper.Version
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The updater's pure logic: fork-revision ordering, channel filtering, and ABI asset
 * selection. The revision cases are the regression that shipped — `-shizaki.3` parsed the
 * same as the bare base, so `.3` users were never offered `.4`.
 */
class UpdateHelperTest {

    private fun asset(name: String) =
        GitHubAsset(name = name, browser_download_url = "https://example.invalid/$name", digest = "sha256:0")

    private fun release(
        tag: String,
        prerelease: Boolean = false,
        draft: Boolean = false,
        assets: List<GitHubAsset> = listOf(asset("shizaki-universal.apk")),
    ) = GitHubRelease(tag_name = tag, prerelease = prerelease, assets = assets, draft = draft)

    // --- Version parsing and ordering ---

    @Test
    fun `shizaki revision is parsed from tags and versionNames`() {
        assertEquals(4, Version.parse("v14.0.46-next-shizaki.4")!!.revision)
        assertEquals(3, Version.parse("14.0.46-next-shizaki.3")!!.revision)
        assertEquals(4, Version.parse("14.0.46-beta-next-shizaki.4")!!.revision)
        assertEquals(0, Version.parse("v14.0.46-next-shizaki")!!.revision)
        assertEquals(0, Version.parse("14.0.46-next")!!.revision)
        assertEquals(0, Version.parse("14.0.46")!!.revision)
        // The current scheme has no "-next": 14.0.47-shizaki.10 is revision 10,
        // and the parser shipped in .9 already accepts it (the -next was optional).
        assertEquals(10, Version.parse("v14.0.47-shizaki.10")!!.revision)
        assertEquals(10, Version.parse("14.0.47-beta-shizaki.10")!!.revision)
    }

    @Test
    fun `newer revision beats older revision and no suffix`() {
        val rev4 = Version.parse("v14.0.46-next-shizaki.4")!!
        val rev3 = Version.parse("v14.0.46-next-shizaki.3")!!
        val bare = Version.parse("v14.0.46-next-shizaki")!!
        val next = Version.parse("14.0.46-next")!!

        assertTrue(rev4 > rev3)
        assertTrue(rev3 > bare)
        assertEquals(bare, next)
        // The shipped bug: a .3 install must see .4 as an update.
        assertTrue(rev4 > Version.parse("14.0.46-next-shizaki.3")!!)
        // A .9 install on the old "-next-shizaki" scheme must see .10 on the new
        // scheme as an update, never as a downgrade or an equal version.
        assertTrue(
            Version.parse("v14.0.47-shizaki.10")!! >
                Version.parse("14.0.47-next-shizaki.9")!!
        )
        assertTrue(
            Version.parse("14.0.47-next-shizaki.9")!! <
                Version.parse("v14.0.47-shizaki.10")!!
        )
        // And a .5 install must see .6 (same base, next revision).
        assertTrue(
            Version.parse("v14.0.47-next-shizaki.6")!! >
                Version.parse("14.0.47-next-shizaki.5")!!
        )
    }

    @Test
    fun `base version still outranks revision`() {
        assertTrue(Version.parse("v14.0.47-next")!! > Version.parse("v14.0.46-next-shizaki.99")!!)
        assertTrue(Version.parse("v14.1.0-next-shizaki.1")!! > Version.parse("v14.0.46-next-shizaki.4")!!)
    }

    @Test
    fun `legacy r suffix still parses and orders below a revision`() {
        assertEquals(5, Version.parse("14.0.46.r5")!!.commit)
        assertTrue(Version.parse("14.0.46.r9")!! > Version.parse("14.0.46.r5")!!)
        assertTrue(Version.parse("v14.0.46-next-shizaki.1")!! > Version.parse("14.0.46.r9")!!)
    }

    @Test
    fun `unparseable tags return null and toString round-trips`() {
        assertNull(Version.parse("nightly"))
        assertNull(Version.parse(""))
        val rev4 = Version.parse("v14.0.46-next-shizaki.4")!!
        assertEquals("14.0.46-shizaki.4", rev4.toString())
        assertEquals(rev4, Version.parse(rev4.toString()))
        assertEquals("14.0.46", Version.parse("14.0.46-next")!!.toString())
    }

    // --- Channel filtering ---

    @Test
    fun `stable channel excludes prereleases and drafts`() {
        val releases = listOf(
            release("v14.0.46-next-shizaki.4", prerelease = true),
            release("v14.0.46-next-shizaki.3"),
            release("v14.0.47-next-shizaki.1", draft = true),
        )
        assertEquals(
            "14.0.46-shizaki.3",
            pickLatestRelease(releases, beta = false, supportedAbis = listOf("arm64-v8a"))!!.version.toString(),
        )
    }

    @Test
    fun `beta channel sees prereleases and stable but never drafts`() {
        val releases = listOf(
            release("v14.0.46-next-shizaki.3"),
            release("v14.0.46-next-shizaki.4", prerelease = true),
            release("v14.0.47-next-shizaki.1", draft = true),
            release("v14.0.48-next-shizaki.1", prerelease = true, draft = true),
        )
        assertEquals(
            "14.0.46-shizaki.4",
            pickLatestRelease(releases, beta = true, supportedAbis = listOf("arm64-v8a"))!!.version.toString(),
        )
    }

    @Test
    fun `newest is by version not list order, unparseable and asset-less releases are skipped`() {
        val releases = listOf(
            release("v14.0.46-next-shizaki.4"),
            release("not-a-version"),
            release("v14.0.47-next-shizaki.1", assets = listOf(asset("notes.txt"))),
            release("v14.0.46-next-shizaki.3"),
        )
        assertEquals(
            "14.0.46-shizaki.4",
            pickLatestRelease(releases, beta = false, supportedAbis = listOf("arm64-v8a"))!!.version.toString(),
        )
        assertNull(pickLatestRelease(emptyList(), beta = true, supportedAbis = listOf("arm64-v8a")))
    }

    // --- ABI asset selection ---

    private val splitAssets = listOf(
        asset("shizaki-universal.apk"),
        asset("shizaki-release.apk"),
        asset("shizaki-arm64-v8a.apk"),
        asset("shizaki-armeabi-v7a.apk"),
        asset("shizaki-x86_64.apk"),
    )

    @Test
    fun `asset matching the device ABI wins over universal`() {
        assertEquals(
            "shizaki-arm64-v8a.apk",
            selectReleaseAsset(splitAssets, listOf("arm64-v8a", "armeabi-v7a", "armeabi"))!!.name,
        )
        assertEquals(
            "shizaki-x86_64.apk",
            selectReleaseAsset(splitAssets, listOf("x86_64", "x86"))!!.name,
        )
        // 32-bit-only device: armeabi-v7a split, not the arm64 one listed earlier.
        assertEquals(
            "shizaki-armeabi-v7a.apk",
            selectReleaseAsset(splitAssets, listOf("armeabi-v7a", "armeabi"))!!.name,
        )
    }

    @Test
    fun `universal is the fallback for an unmatched ABI`() {
        assertEquals(
            "shizaki-universal.apk",
            selectReleaseAsset(splitAssets, listOf("riscv64"))!!.name,
        )
        // Legacy versioned asset names still match their ABI token.
        val legacy = listOf(
            asset("shizaki-v14.0.46-next-universal-release.apk"),
            asset("shizaki-v14.0.46-next-arm64-v8a-release.apk"),
        )
        assertEquals(
            "shizaki-v14.0.46-next-arm64-v8a-release.apk",
            selectReleaseAsset(legacy, listOf("arm64-v8a"))!!.name,
        )
    }

    @Test
    fun `debug APK is last resort and foreign splits are not picked`() {
        val withDebug = listOf(asset("shizaki-arm64-v8a-debug.apk"), asset("shizaki-universal.apk"))
        assertEquals("shizaki-universal.apk", selectReleaseAsset(withDebug, listOf("arm64-v8a"))!!.name)

        val onlyDebug = listOf(asset("shizaki-universal-debug.apk"))
        assertEquals("shizaki-universal-debug.apk", selectReleaseAsset(onlyDebug, listOf("arm64-v8a"))!!.name)

        // Only a foreign split and no universal: not usable on this device.
        val foreignOnly = listOf(asset("shizaki-x86_64.apk"))
        assertNull(selectReleaseAsset(foreignOnly, listOf("arm64-v8a")))

        assertNull(selectReleaseAsset(listOf(asset("mapping.txt")), listOf("arm64-v8a")))
        assertNull(selectReleaseAsset(emptyList(), listOf("arm64-v8a")))
    }

    // --- Strict validation: no false triggers, no downgrades ---

    @Test
    fun `malformed or unexpected tags do not parse`() {
        for (tag in listOf(
            "14.0", "14.0.46.1", "v14.0.46-next-shizaki.4-evil", "14.0.46-rc1",
            "14.0.46-next-beta", "014.0.46", "14.0.46-next-shizaki.",
            "14.0.46-next-shizaki.04", "v14.0.46 ", "release-14.0.46",
            "99999999999999999999.0.0", "14.0.46-next-shizaki.99999999999999999999",
        )) {
            assertNull("expected null for $tag", Version.parse(tag))
        }
        // Shapes this fork actually ships still parse.
        for (tag in listOf(
            "14.0.46", "14.0.46.r5", "14.0.46-next", "14.0.46-beta-next",
            "v14.0.46-next-shizaki", "v14.0.46-next-shizaki.4", "14.0.46-beta-next-shizaki.4",
            "14.0.46-shizaki.4",
        )) {
            assertTrue("expected parse for $tag", Version.parse(tag) != null)
        }
    }

    @Test
    fun `same version under another spelling is not an update, older is a downgrade`() {
        val current = Version.parse("14.0.46-next-shizaki.4")!!
        assertFalse(isUpdateCandidate(current, Version.parse("v14.0.46-next-shizaki.4")!!))
        assertFalse(isUpdateCandidate(current, Version.parse("14.0.46-beta-next-shizaki.4")!!))
        assertFalse(isUpdateCandidate(current, Version.parse("v14.0.46-next-shizaki.3")!!))
        assertFalse(isUpdateCandidate(current, Version.parse("v14.0.45-next-shizaki.99")!!))
        assertTrue(isUpdateCandidate(current, Version.parse("v14.0.46-next-shizaki.5")!!))
        assertTrue(isUpdateCandidate(current, Version.parse("v14.0.47-next")!!))
    }

    @Test
    fun `beta channel newest can still be a downgrade and is not a candidate`() {
        // Running a beta prerelease .5; stable channel's newest is .4, beta's is .5.
        val current = Version.parse("14.0.46-beta-next-shizaki.5")!!
        val releases = listOf(
            release("v14.0.46-next-shizaki.4"),
            release("v14.0.46-next-shizaki.5", prerelease = true),
        )
        val stable = pickLatestRelease(releases, beta = false, supportedAbis = listOf("arm64-v8a"))!!
        val beta = pickLatestRelease(releases, beta = true, supportedAbis = listOf("arm64-v8a"))!!
        assertFalse(isUpdateCandidate(current, stable.version))
        assertFalse(isUpdateCandidate(current, beta.version))
    }

    // --- Digest, progress, filename helpers ---

    @Test
    fun `only a full sha256 digest is trusted`() {
        assertTrue(isValidSha256Digest("sha256:" + "a".repeat(64)))
        assertTrue(isValidSha256Digest("sha256:" + "0123456789abcdef".repeat(4)))
        assertFalse(isValidSha256Digest(null))
        assertFalse(isValidSha256Digest(""))
        assertFalse(isValidSha256Digest("sha256:" + "a".repeat(63)))
        assertFalse(isValidSha256Digest("sha256:" + "g".repeat(64)))
        assertFalse(isValidSha256Digest("md5:" + "a".repeat(32)))
        assertFalse(isValidSha256Digest("a".repeat(64)))
    }

    @Test
    fun `download percent is clamped and unknown total is null`() {
        assertEquals(0, downloadPercent(0, 1000))
        assertEquals(42, downloadPercent(420, 1000))
        assertEquals(100, downloadPercent(1000, 1000))
        assertEquals(100, downloadPercent(1500, 1000))
        assertNull(downloadPercent(420, null))
        assertNull(downloadPercent(420, 0))
        assertNull(downloadPercent(420, -1))
    }

    // --- The .11 trigger bug: manual check served the pre-release cache ---

    /**
     * The live GitHub release list as fetched on 2026-12-20 after .11 was published
     * (fields the updater reads, values verbatim), decoded with the same decoder the
     * check uses. A phone running .10 on the stable channel must be offered .11 with
     * its arm64 split; on beta the same, since .11 outranks the .9/.8 prereleases.
     */
    @Test
    fun `real release list offers 11 to a 10 install on both channels`() {
        val body = javaClass.getResourceAsStream("/github-releases-2026-12-20.json")!!
            .bufferedReader().use { it.readText() }
        val releases = decodeGitHubReleases(body)
        val current = Version.parse("14.0.47-shizaki.10")!!

        for (beta in listOf(false, true)) {
            val picked = pickLatestRelease(releases, beta, listOf("arm64-v8a", "armeabi-v7a"))!!
            assertEquals("14.0.47-shizaki.11", picked.version.toString())
            assertEquals("shizaki-arm64-v8a.apk", picked.filename)
            assertTrue(isUpdateCandidate(current, picked.version))
        }
        // And a .11 install is offered nothing from the same list.
        val picked = pickLatestRelease(releases, beta = false, listOf("arm64-v8a"))!!
        assertFalse(isUpdateCandidate(Version.parse("14.0.47-shizaki.11")!!, picked.version))
    }

    @Test
    fun `manual check never serves the cache or sends a validator`() {
        val ttl = 5 * 60 * 1000L
        // Cache filled one minute ago, same channel: an unforced check reuses it,
        // a manual (forced) check does not - this is the .11 regression.
        assertTrue(shouldServeFromCache(false, true, false, false, 0L, 60_000L, ttl))
        assertFalse(shouldServeFromCache(true, true, false, false, 0L, 60_000L, ttl))
        // Past the TTL, other channel, or nothing cached: never served.
        assertFalse(shouldServeFromCache(false, true, false, false, 0L, ttl, ttl))
        assertFalse(shouldServeFromCache(false, true, true, false, 0L, 60_000L, ttl))
        assertFalse(shouldServeFromCache(false, false, null, false, 0L, 60_000L, ttl))

        val etag = "W/\"1a57225518bb58c4e7a449ab474566289d0121836b146668e877007f74e53518\""
        // Unforced revalidation sends the stored ETag; GitHub answers 304 while the
        // list is unchanged and 200 once a release changes it, so the new release is
        // picked up. A manual check sends no validator, so no 304 can hand it the
        // pre-release list.
        assertEquals(etag, conditionalEtag(false, etag, false, false, true))
        assertNull(conditionalEtag(true, etag, false, false, true))
        assertNull(conditionalEtag(false, etag, true, false, true))
        assertNull(conditionalEtag(false, null, false, false, true))
        assertNull(conditionalEtag(false, etag, false, false, false))
    }

    @Test
    fun `realtime poll notifies only for a release newer than the one on offer`() {
        val v15 = Version.parse("14.0.47-shizaki.15")!!
        val v16 = Version.parse("14.0.47-shizaki.16")!!
        // Nothing on offer yet, then a release appears while the app is open: notify.
        assertTrue(shouldNotifyRealtime(null, v15))
        // The same release found again by the next poll: no repeat notification.
        assertFalse(shouldNotifyRealtime(v15, v15))
        // A newer one published while waiting: notify again.
        assertTrue(shouldNotifyRealtime(v15, v16))
        assertFalse(shouldNotifyRealtime(v16, v15))
        // The poll interval is the realtime contract: minutes, not the 12-hour
        // background notification cadence.
        assertEquals(2 * 60 * 1000L, UpdateHelper.REALTIME_POLL_MS)
    }

    @Test
    fun `asset filenames must be plain apk names`() {
        assertEquals("shizaki-arm64-v8a.apk", safeAssetFilename("shizaki-arm64-v8a.apk"))
        assertNull(safeAssetFilename("../shizaki.apk"))
        assertNull(safeAssetFilename("a/b.apk"))
        assertNull(safeAssetFilename("a\\b.apk"))
        assertNull(safeAssetFilename("shizaki.zip"))
        assertNull(safeAssetFilename(""))
        assertNull(safeAssetFilename(".."))
    }
}
