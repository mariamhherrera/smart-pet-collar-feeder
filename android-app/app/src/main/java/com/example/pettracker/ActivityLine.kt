package com.example.pettracker

/**
 * The friendly line under the activity on the Home Activity card:
 *   Resting -> "Chilling since 18:15"
 *   Walking -> "Out for a stroll · 12 min"  (cat: "Out exploring · 12 min")
 *   Running -> "Zoomies! · 3 min"
 */
object ActivityLine {

    private const val MINUTE = 60_000L
    private const val LONG_REST = 12 * 60 * MINUTE   // after 12 h of rest, no clock time (it may be yesterday's)

    /**
     * When the current activity started.
     * Same activity as the one saved: keep the saved start. A new activity: it starts now.
     */
    fun since(savedActivity: String?, savedSince: Long, activity: String, nowMillis: Long): Long =
        if (activity == savedActivity && savedSince in 1..nowMillis) savedSince else nowMillis

    /** "12 min", "1 h 05 min" */
    fun minutesText(minutes: Long): String =
        if (minutes < 60) "$minutes min" else "${minutes / 60} h %02d min".format(minutes % 60)

    /** The line for this activity. [clock] writes a time like 18:15 (TimeText.format). */
    fun text(activity: String?, cat: Boolean, sinceMillis: Long, nowMillis: Long, clock: (Long) -> String): String {
        val minutes = (nowMillis - sinceMillis) / MINUTE
        val forHowLong = if (minutes >= 1) " · " + minutesText(minutes) else " · just started"
        return when (activity) {
            "resting" -> if (nowMillis - sinceMillis > LONG_REST) "Taking it easy" else "Chilling since " + clock(sinceMillis)
            "walking" -> (if (cat) "Out exploring" else "Out for a stroll") + forHowLong
            "running" -> "Zoomies!$forHowLong"
            else -> ""
        }
    }
}
