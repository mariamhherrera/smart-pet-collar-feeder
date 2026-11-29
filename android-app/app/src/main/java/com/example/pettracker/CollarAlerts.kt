package com.example.pettracker

/**
 * COM-6.2: when to send the low battery and offline phone notifications.
 * Plain Kotlin (no Android), so it is tested in CollarAlertsTest.
 *
 *  - Low battery: once when the battery is 20% or lower,
 *    then again only after it went back above 30% (charged) and drops again.
 *  - Offline: once when the collar has sent nothing for more than 1 minute,
 *    then again only after it came back online and goes quiet again.
 */
object CollarAlerts {

    const val LOW_BATTERY_PERCENT = 20
    const val BATTERY_OK_AGAIN_PERCENT = 30
    const val OFFLINE_AFTER_MS = 60_000L

    /** [notify]: send a notification now. [alerted]: remember it was already sent. */
    data class Decision(val notify: Boolean, val alerted: Boolean)

    fun battery(percent: Int?, alreadyAlerted: Boolean): Decision = when {
        percent == null -> Decision(notify = false, alerted = alreadyAlerted)                // no battery value
        percent <= LOW_BATTERY_PERCENT -> Decision(notify = !alreadyAlerted, alerted = true)
        percent > BATTERY_OK_AGAIN_PERCENT -> Decision(notify = false, alerted = false)      // charged: alert again next time
        else -> Decision(notify = false, alerted = alreadyAlerted)                          // 21-30%: wait
    }

    /** [lastReadingMillis]: time of the newest collar reading, 0 if the collar never sent. */
    fun offline(lastReadingMillis: Long, nowMillis: Long, alreadyAlerted: Boolean): Decision = when {
        lastReadingMillis <= 0L -> Decision(notify = false, alerted = alreadyAlerted)
        nowMillis - lastReadingMillis > OFFLINE_AFTER_MS -> Decision(notify = !alreadyAlerted, alerted = true)
        else -> Decision(notify = false, alerted = false)                                   // online: alert again next time
    }
}
