package moe.shizuku.manager.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import moe.shizuku.manager.authorization.PermissionExpiry

/**
 * Re-arms temporary-access expiry when the ground under its schedule moves.
 *
 * WorkManager's own jobs survive a reboot, but a deadline that passed while the device was
 * off should end the grant at boot, not at the next periodic window - and a clock change
 * makes every armed delay wrong in one direction or the other, because deadlines are
 * wall-clock and delays are not. All three broadcasts are protected, so being exported for
 * the system to reach this receiver does not let another app fire it; and the worst a stray
 * call could do is re-arm a schedule that is already correct.
 */
class PermissionExpiryReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED -> PermissionExpiry.schedule(context)
        }
    }
}
