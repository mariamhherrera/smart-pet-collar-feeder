package com.example.pettracker

/**
 * The words on the home-screen widgets (PetWidgets).
 * Small widget:  "Locky" / "Resting · since 18:15" / "95%"
 * Medium widget: "Locky's day", "🔥 6 days", "Home, safe", "18:00", "🔔 Find Locky"
 */
object WidgetText {

    private const val MINUTE = 60_000L

    /** "Resting · since 18:15", "Walking · 12 min", "Running · just started". [clock] = TimeText.format */
    fun status(activity: String?, since: Long, now: Long, clock: (Long) -> String): String {
        val minutes = (now - since) / MINUTE
        val forHowLong = if (minutes >= 1) ActivityLine.minutesText(minutes) else "just started"
        return when (activity) {
            "resting" -> "Resting · since " + clock(since)
            "walking" -> "Walking · $forHowLong"
            "running" -> "Running · $forHowLong"
            else -> "Waiting for the collar"
        }
    }

    fun name(pet: String?): String = pet?.takeIf { it.isNotBlank() } ?: "Your pet"

    /** "Locky's day" */
    fun title(pet: String?): String = name(pet) + "’s day"

    /** "🔔 Find Locky" */
    fun findButton(pet: String?): String = "🔔 Find " + (pet?.takeIf { it.isNotBlank() } ?: "my pet")

    /** "🔥 6 days", "🔥 1 day", or "✨ New streak". Null while the streak is not known yet. */
    fun streak(days: Int?): String? = when {
        days == null -> null
        days == 1 -> "🔥 1 day"
        days > 1 -> "🔥 $days days"
        else -> "✨ New streak"
    }

    fun battery(percent: Int?): String = percent?.let { "$it%" } ?: "–"
}
