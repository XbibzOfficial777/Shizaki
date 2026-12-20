package moe.shizuku.manager.authorization

import android.content.Context
import android.content.SharedPreferences
import androidx.work.BackoffPolicy
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.ktx.ensureWorkManager
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.worker.PermissionExpiryWorker
import rikka.shizuku.Shizuku

/**
 * Temporary access: a grant with an end date.
 *
 * The grant itself still lives where it always has - the server's per-uid flags, through
 * [AuthorizationManager]. What is kept here is only when it should stop being a grant: one
 * wall-clock deadline per (package, uid) in the settings preferences, under
 * `permission_expiry_<uid>_<package>`. That prefix is part of the settings backup on purpose
 * (see SettingsBackup): "this app until Friday" is a choice the user made, and an expiry
 * restored already in the past reads as expired, which is the safe direction.
 *
 * The deadline is also pushed to the server (see [AuthorizationManager.setPermissionExpiry]),
 * which stores it in its own grant record and refuses the client once it passes - including
 * mid-session and across manager restarts. Enforcement here is the backstop for a server that
 * was down when the deadline was set: [enforceExpired], run by [PermissionExpiryWorker]: a
 * one-time request armed
 * for the next deadline, plus an hourly periodic backstop for everything a single alarm
 * cannot promise - the server being down when the deadline passes, the clock moving, the
 * device being off. An expired entry is removed only after its revoke actually ran; while
 * the server is unavailable the entry stays and the check retries, so a deadline that passes
 * with Shizuku stopped still ends the grant once Shizuku is back, instead of being forgotten.
 */
object PermissionExpiry {

    /** One stored deadline. [expiresAtMillis] is wall-clock epoch milliseconds. */
    data class Entry(val packageName: String, val uid: Int, val expiresAtMillis: Long)

    private const val TAG = "PermissionExpiry"
    private const val PREFIX = "permission_expiry_"
    private const val UNIQUE_ONE_TIME = "permission_expiry_once"
    private const val UNIQUE_PERIODIC = "permission_expiry_periodic"
    private const val PERIODIC_INTERVAL_HOURS = 1L
    private const val RETRY_DELAY_MINUTES = 15L

    /**
     * Gives [packageName] until [expiresAtMillis], replacing any deadline it already had.
     *
     * A deadline in the past is stored as it stands and enforced promptly rather than
     * refused: the safe reading of "until yesterday" is expired, not permanent. A
     * non-positive [expiresAtMillis] means no deadline and is the same as [clear].
     * Granting the access itself stays the caller's job, through [AuthorizationManager.grant].
     */
    fun set(context: Context, packageName: String, uid: Int, expiresAtMillis: Long) {
        if (packageName.isBlank() || uid < 0) {
            Diag.warn(TAG, "Ignoring expiry for blank package or negative uid ($packageName, $uid)")
            return
        }
        if (expiresAtMillis <= 0L) {
            clear(context, packageName, uid)
            return
        }
        prefs(context).edit().putLong(key(packageName, uid), expiresAtMillis).apply()
        pushToServer(uid, expiresAtMillis)
        Diag.info(TAG, "Access for $packageName (uid $uid) expires at $expiresAtMillis")
        schedule(context)
    }

    /** Makes the access permanent again by forgetting its deadline. The grant is untouched. */
    fun clear(context: Context, packageName: String, uid: Int) {
        prefs(context).edit().remove(key(packageName, uid)).apply()
        pushToServer(uid, 0L)
        schedule(context)
    }

    /**
     * Hands a deadline to the server off the calling thread. A failure is not
     * fatal: the stored copy stays, and [enforceExpired] re-pushes every
     * deadline whenever it runs, so a server that was down catches up.
     */
    private fun pushToServer(uid: Int, expiresAtMillis: Long) {
        Thread {
            if (!AuthorizationManager.setPermissionExpiry(uid, expiresAtMillis)) {
                Diag.warn(TAG, "Server did not take the expiry for uid $uid yet")
            }
        }.apply { isDaemon = true }.start()
    }

    /** The deadline for this app, or null when its access is permanent (or not granted). */
    fun expiryFor(context: Context, packageName: String, uid: Int): Long? =
        prefs(context).getLong(key(packageName, uid), 0L).takeIf { it > 0L }

    /** Every stored deadline, soonest first. Malformed keys are skipped, never guessed at. */
    fun all(context: Context): List<Entry> =
        prefs(context).all.entries.mapNotNull { (key, value) ->
            if (!key.startsWith(PREFIX)) return@mapNotNull null
            val expiresAt = (value as? Number)?.toLong()?.takeIf { it > 0L }
                ?: return@mapNotNull null
            val rest = key.removePrefix(PREFIX)
            val separator = rest.indexOf('_')
            if (separator <= 0 || separator == rest.lastIndex) return@mapNotNull null
            val uid = rest.substring(0, separator).toIntOrNull() ?: return@mapNotNull null
            Entry(rest.substring(separator + 1), uid, expiresAt)
        }.sortedBy { it.expiresAtMillis }

    /**
     * Revokes every grant whose deadline has passed, and returns how many were revoked.
     *
     * Does binder work, so call it off the main thread - the worker is the usual caller.
     * With the server unavailable nothing is revoked and nothing is forgotten: the entries
     * stay, a retry is armed, and the count is zero. Either way the next check is scheduled
     * before returning, so callers never have to remember to re-arm after enforcing.
     */
    fun enforceExpired(context: Context): Int {
        // Re-push every deadline first: one set while the server was down is
        // only in these preferences until now, and the server enforcing it is
        // the point. Already-expired deadlines are pushed too; the server
        // ends those grants on receipt.
        for (entry in all(context)) {
            AuthorizationManager.setPermissionExpiry(entry.uid, entry.expiresAtMillis)
        }
        val now = System.currentTimeMillis()
        val expired = all(context).filter { it.expiresAtMillis <= now }
        if (expired.isEmpty()) {
            schedule(context)
            return 0
        }
        if (!serverAvailable()) {
            Diag.warn(TAG, "${expired.size} expired grant(s) waiting for the server to return")
            scheduleInternal(context, TimeUnit.MINUTES.toMillis(RETRY_DELAY_MINUTES))
            return 0
        }

        var revoked = 0
        val editor = prefs(context).edit()
        for (entry in expired) {
            val done = runCatching { AuthorizationManager.revoke(entry.packageName, entry.uid) }
                .onFailure {
                    Diag.warn(TAG, "Could not revoke expired access for ${entry.packageName}", it)
                }
                .isSuccess
            if (done) {
                editor.remove(key(entry.packageName, entry.uid))
                revoked++
            }
        }
        editor.apply()
        if (revoked > 0) Diag.info(TAG, "Revoked $revoked expired grant(s)")

        // Whatever is still expired failed above; retry it later instead of spinning on it.
        val remaining = all(context).any { it.expiresAtMillis <= System.currentTimeMillis() }
        scheduleInternal(
            context,
            if (remaining) TimeUnit.MINUTES.toMillis(RETRY_DELAY_MINUTES) else 0L
        )
        return revoked
    }

    /**
     * Arms the worker for the stored deadlines, or disarms it when there are none.
     *
     * Safe to call often and from anywhere - app start, boot, a clock change, after a backup
     * restore: the one-time request is replaced with one for the next deadline (immediately,
     * if that deadline has already passed) and the periodic backstop is kept, not pushed back.
     * If WorkManager is not available in this process yet, the deadlines stay stored and the
     * next call here is what arms them.
     */
    fun schedule(context: Context) = scheduleInternal(context, expiredDelayMs = 0L)

    private fun scheduleInternal(context: Context, expiredDelayMs: Long) {
        if (!context.ensureWorkManager()) {
            Diag.warn(TAG, "WorkManager unavailable; expiry deadlines stay stored, unarmed")
            return
        }
        val workManager = runCatching { WorkManager.getInstance(context) }.getOrNull() ?: return

        val entries = all(context)
        if (entries.isEmpty()) {
            workManager.cancelUniqueWork(UNIQUE_ONE_TIME)
            workManager.cancelUniqueWork(UNIQUE_PERIODIC)
            return
        }

        val next = entries.first().expiresAtMillis
        val now = System.currentTimeMillis()
        val delayMs = if (next <= now) expiredDelayMs else next - now
        val oneTime = OneTimeWorkRequestBuilder<PermissionExpiryWorker>()
            .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, RETRY_DELAY_MINUTES, TimeUnit.MINUTES)
            .build()
        val periodic = PeriodicWorkRequestBuilder<PermissionExpiryWorker>(
            PERIODIC_INTERVAL_HOURS,
            TimeUnit.HOURS
        )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, RETRY_DELAY_MINUTES, TimeUnit.MINUTES)
            .build()

        runCatching {
            workManager.enqueueUniqueWork(UNIQUE_ONE_TIME, ExistingWorkPolicy.REPLACE, oneTime)
            workManager.enqueueUniquePeriodicWork(
                UNIQUE_PERIODIC,
                ExistingPeriodicWorkPolicy.KEEP,
                periodic
            )
        }.onFailure {
            Diag.warn(TAG, "Could not schedule permission expiry checks", it)
        }
    }

    private fun serverAvailable(): Boolean =
        runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    private fun key(packageName: String, uid: Int): String = "$PREFIX${uid}_$packageName"

    private fun prefs(context: Context): SharedPreferences {
        ShizukuSettings.initialize(context.applicationContext)
        return ShizukuSettings.getPreferences()
    }
}
