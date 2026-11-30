package com.example.pettracker

import java.util.Calendar
import java.util.TimeZone
import kotlin.math.abs

/**
 * FD-7.1: decides which meals in Firebase (feeder/feedings) need a "meal failed" notification.
 * Kept apart from Android so it can be unit tested.
 *
 * The feeder marks a meal "failed" with a result such as:
 *  - "ERR NO FOOD"     less than 5 g reached the bowl (empty hopper or jammed plate) (FD-3.3)
 *  - "ERR OFFLINE"     the feeder was offline when the meal was due
 *  - "ERR SHORT 60/120"  only part of the meal came out (ABF-4: the container ran low)
 *  - "ERR NO SCALE"    the bowl scale did not answer, so the feeder did not pour (SIM-2)
 *  - "ERR DAILY LIMIT" / "ERR COOLDOWN"  the feeder's own safety rules skipped the meal on purpose
 *
 * Rules:
 *  - Only failed meals get an alert, never a meal that worked.
 *  - The safety-rule skips get no alert: nothing went wrong, and Feed Now would not help.
 *  - Each meal gets one alert at most ([alreadyShown] holds the ids already notified).
 *  - Only recent failures: opening the app for the first time does not alert about old meals.
 */
object MealAlerts {

    data class Alert(val id: String, val title: String, val text: String)

    /** Failures older than this are not announced. */
    const val RECENT_MS = 30 * 60_000L

    private val failedStatuses = setOf("failed", "error")
    private val ruleSkips = setOf("ERR DAILY LIMIT", "ERR COOLDOWN")

    /** The reason shown to the owner, or null when this result needs no alert. */
    @JvmStatic
    fun reason(result: String?): String? {
        val r = result?.trim()?.uppercase() ?: ""
        return when {
            r in ruleSkips -> null
            r.startsWith("ERR NO FOOD") -> "No food came out. The hopper may be empty or the plate is jammed."
            r.startsWith("ERR OFFLINE") -> "The feeder was offline, so the meal was not given."
            r.startsWith("ERR SHORT ") -> shortText(r.removePrefix("ERR SHORT ").trim())
            r.startsWith("ERR NO SCALE") -> "The bowl scale is not working, so the feeder did not pour."
            else -> "The feeder could not give this meal."
        }
    }

    /** "ERR SHORT 60/120" -> "Only 60 g of 120 g came out. The food container may be running low." */
    private fun shortText(amounts: String): String {
        val parts = amounts.split("/")
        val given = parts.getOrNull(0)?.toIntOrNull()
        val target = parts.getOrNull(1)?.toIntOrNull()
        val start = if (given != null && target != null) "Only $given g of $target g came out."
                    else "Only part of the meal came out."
        return "$start The food container may be running low."
    }

    /**
     * The alerts to show now. [rows] are (feeding id, feeding values) pairs from Firebase.
     * A row is announced when its status is failed, its reason needs an alert, it is recent,
     * and its id is not in [alreadyShown].
     */
    @JvmStatic
    fun newAlerts(rows: List<Pair<String, Map<String, Any?>>>, alreadyShown: Set<String>, now: Long): List<Alert> =
        rows.mapNotNull { (id, row) ->
            if (id in alreadyShown) return@mapNotNull null
            val status = row["status"]?.toString()?.lowercase() ?: return@mapNotNull null
            if (status !in failedStatuses) return@mapNotNull null
            val text = reason(row["result"]?.toString()) ?: return@mapNotNull null
            // updatedAt = when the feeder wrote the result; time = when the meal was due.
            val whenFailed = (row["updatedAt"] as? Number)?.toLong() ?: (row["time"] as? Number)?.toLong() ?: 0L
            if (whenFailed <= 0 || now - whenFailed > RECENT_MS) return@mapNotNull null
            val target = (row["targetGrams"] as? Number)?.toInt()
            val oldPortion = (row["portion"] as? Number)?.toInt()
            val amount = when {
                target != null -> "$target g"                                       // ABF-4
                oldPortion != null -> FeedingHistory.oldPortionName(oldPortion).lowercase()
                else -> null
            }
            val source = if (row["source"]?.toString() == "scheduled") "scheduled" else "Feed Now"
            val meal = if (amount != null) "$source $amount meal" else "$source meal"
            Alert(id, "Meal not given", "The $meal failed. $text Check the bowl before feeding again.")
        }

    // ---------- SIM-2 fix: scheduled meal with no answer from the feeder ----------

    /** How long to wait for the feeder's answer before saying the scheduled meal was not given. */
    const val NO_REPLY_MS = 15 * 60_000L

    /** A feeder answer this close to the meal time is the answer for that meal. */
    private const val NEAR_MS = 60 * 60_000L

    /** When today's scheduled meal is (or was) due, in the phone's time zone. */
    @JvmStatic
    @JvmOverloads
    fun todaysMealTime(hour: Int, minute: Int, now: Long, zone: TimeZone = TimeZone.getDefault()): Long =
        Calendar.getInstance(zone).apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    /**
     * SIM-2 found that a scheduled meal gets no alert when the feeder is off at that minute:
     * the feeder never writes a result, so [newAlerts] has nothing to announce.
     * This gives one alert when [NO_REPLY_MS] has passed since [due] and no scheduled meal
     * near [due] was marked fed or failed.
     *
     * [scheduleSavedAt]: when the schedule was last saved. If it was saved after [due],
     * the first meal is tomorrow, so nothing was missed today.
     * Like [newAlerts], only recent misses are announced.
     */
    @JvmStatic
    fun missedScheduleAlert(
        due: Long, scheduleSavedAt: Long, rows: List<Pair<String, Map<String, Any?>>>,
        alreadyShown: Set<String>, now: Long
    ): Alert? {
        val id = "noreply_$due"
        if (id in alreadyShown) return null
        if (scheduleSavedAt >= due) return null
        if (now < due + NO_REPLY_MS || now - due > NO_REPLY_MS + RECENT_MS) return null
        val answered = rows.any { (_, row) ->
            val status = row["status"]?.toString()?.lowercase() ?: return@any false
            val time = (row["time"] as? Number)?.toLong() ?: return@any false
            row["source"]?.toString() == "scheduled" && status != "scheduled" && abs(time - due) <= NEAR_MS
        }
        if (answered) return null
        return Alert(id, "Meal not given",
            // SIM-2: the meal may still have been given if only the Wi-Fi was down,
            // so the owner checks the bowl instead of feeding again right away.
            "The scheduled meal got no answer from the feeder. It may be off or offline. Check the bowl before feeding again.")
    }

    /** Keeps the remembered ids from growing forever: only the newest [max] are kept. */
    @JvmStatic
    fun trim(ids: List<String>, max: Int = 50): List<String> = if (ids.size <= max) ids else ids.takeLast(max)
}