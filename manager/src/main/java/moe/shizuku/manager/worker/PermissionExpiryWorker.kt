package moe.shizuku.manager.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import moe.shizuku.manager.authorization.PermissionExpiry
import moe.shizuku.manager.utils.Diag

/**
 * Ends temporary access whose deadline has passed.
 *
 * Queued two ways by [PermissionExpiry.schedule]: a one-time request for the next deadline,
 * and an hourly periodic backstop. The work itself is one call - [PermissionExpiry.enforceExpired]
 * revokes what is due, keeps what it could not revoke yet, and re-arms the next check - so
 * this only reports the outcome. A failure here is unexpected (enforcement handles the server
 * being down itself) and asks WorkManager to retry with the request's backoff.
 */
class PermissionExpiryWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {

    override suspend fun doWork(): Result =
        runCatching { PermissionExpiry.enforceExpired(applicationContext) }
            .fold(
                onSuccess = { Result.success() },
                onFailure = {
                    Diag.warn(TAG, "Permission expiry check failed", it)
                    Result.retry()
                }
            )

    companion object {
        private const val TAG = "PermissionExpiryWorker"
    }
}
