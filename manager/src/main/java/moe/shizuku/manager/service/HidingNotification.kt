package moe.shizuku.manager.service

import android.os.Build

internal enum class HidingChannel(val id: String, val notificationId: Int) {
    HIDING("hiding", 1452),
    IDLE("hiding_idle", 1456)
}

/** Choose the message and its channel from the same pass of the shared watch. */
internal class HidingNotification(
    sdk: Int,
    val hidingFor: String?,
    val paused: Boolean,
    val unavailable: Boolean,
    hiding: Boolean,
    val rotatingFor: String?,
    rotationWaiting: Boolean,
    val forcingDark: Boolean,
    darkWaiting: Boolean
) {
    private val channels = sdk >= Build.VERSION_CODES.O
    private val applied = rotatingFor != null || forcingDark

    // On Android 7 keep the original order of the three messages. With separate channels,
    // a waiting list must never mask a rotation lock or force dark already in effect.
    val showHidingWatch = hiding && (!channels || !applied)
    val showRotationWatch = rotationWaiting && (!channels || !forcingDark)

    val channel = when {
        !channels || unavailable || paused || hidingFor != null || applied -> HidingChannel.HIDING
        hiding || rotationWaiting || darkWaiting -> HidingChannel.IDLE
        else -> HidingChannel.HIDING
    }

    // Equality over everything the rendered notification depends on, so the
    // watch can skip re-posting the same state every poll. The channel and
    // the two show* flags are derived, but they are what the text is chosen
    // from, so they belong in the comparison.
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is HidingNotification) return false
        return hidingFor == other.hidingFor &&
            paused == other.paused &&
            unavailable == other.unavailable &&
            rotatingFor == other.rotatingFor &&
            forcingDark == other.forcingDark &&
            showHidingWatch == other.showHidingWatch &&
            showRotationWatch == other.showRotationWatch &&
            channel == other.channel
    }

    override fun hashCode(): Int {
        var result = hidingFor?.hashCode() ?: 0
        result = 31 * result + paused.hashCode()
        result = 31 * result + unavailable.hashCode()
        result = 31 * result + (rotatingFor?.hashCode() ?: 0)
        result = 31 * result + forcingDark.hashCode()
        result = 31 * result + showHidingWatch.hashCode()
        result = 31 * result + showRotationWatch.hashCode()
        result = 31 * result + channel.hashCode()
        return result
    }

    enum class Change { FOREGROUND, UPDATE, DETACH, REMOVE }

    fun changeFrom(previous: HidingChannel?): Change = when {
        channels && unavailable -> if (previous == channel) Change.DETACH else Change.REMOVE
        previous == channel -> Change.UPDATE
        else -> Change.FOREGROUND
    }
}
