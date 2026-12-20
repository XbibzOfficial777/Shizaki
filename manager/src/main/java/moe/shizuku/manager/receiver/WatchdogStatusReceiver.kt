package moe.shizuku.manager.receiver

import android.content.Context
import android.content.Intent
import moe.shizuku.manager.ShizukuSettings

/**
 * Answers whether the watchdog is on, to a sender that proves itself the same
 * way the start/stop/toggle intents require: with the auth token, when the
 * settings ask for one. An unauthenticated query gets no answer at all -
 * whether the watchdog is running is this app's business, not any app's.
 */
class WatchdogStatusReceiver : AuthenticatedReceiver() {
    override fun onAuthenticated(context: Context, intent: Intent) {
        resultData = if (ShizukuSettings.getWatchdog()) "1" else "0"
    }
}
