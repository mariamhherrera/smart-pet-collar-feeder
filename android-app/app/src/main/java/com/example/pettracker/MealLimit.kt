package com.example.pettracker

import java.util.Calendar

/**
 * UI-8.3: The daily meal limit from Settings, applied before Feed Now.
 * Counts the meals given today from the feeding history in Firebase.
 */
object MealLimit {

    /** These do not count as a meal given: planned, failed or skipped feedings. */
    private val notGiven = setOf("scheduled", "failed", "skipped", "error", "cancelled")

    /**
     * True if this feeding counts as a meal given, the same way the feeder counts it.
     * A meal where only part came out ("ERR SHORT 60/120") is marked failed so the owner gets
     * an alert, but food did come out and the feeder counts it toward its daily limit.
     * So the app counts it too, or Home could say "2 of 3" while the feeder is at 3 of 3.
     */
    private fun counts(row: Map<*, *>): Boolean {
        val status = row["status"]?.toString()?.lowercase() ?: ""
        if (status !in notGiven) return true
        return status == "failed" && row["result"]?.toString()?.trim()?.uppercase()?.startsWith("ERR SHORT") == true
    }

    /** Number of meals given since midnight (phone time). */
    @JvmStatic
    fun mealsToday(feedings: List<Map<*, *>>, now: Long = System.currentTimeMillis()): Int {
        val midnight = startOfDay(now)
        return feedings.count { row ->
            val time = (row["time"] as? Number)?.toLong() ?: (row["time"] as? String)?.toLongOrNull() ?: 0L
            time in midnight..now && counts(row)
        }
    }

    @JvmStatic
    fun canFeed(mealsToday: Int, limit: Int): Boolean = mealsToday < limit

    /**
     * A change of the meal limit in Settings. [today] is the limit to use now,
     * [tomorrow] is a lower limit that starts at midnight (null = nothing waiting).
     */
    data class LimitChange(val today: Int, val tomorrow: Int?)

    /**
     * UI-8.3: raising the limit always works right away. Lowering it under the meals already
     * given today would read "6 of 3", so then today keeps its limit and the new one starts tomorrow.
     */
    @JvmStatic
    fun planChange(chosen: Int, current: Int, mealsToday: Int): LimitChange =
        if (chosen < current && mealsToday > chosen) LimitChange(current, chosen)
        else LimitChange(chosen, null)

    /** The limit to use at [now]: the waiting one once its day has started, otherwise the current one. */
    @JvmStatic
    fun effectiveLimit(current: Int, next: Int?, nextFrom: Long?, now: Long): Int =
        if (next != null && nextFrom != null && now >= nextFrom) next else current

    /** Midnight at the start of tomorrow (phone time), when a lowered limit starts. */
    @JvmStatic
    fun startOfTomorrow(now: Long): Long {
        val c = Calendar.getInstance()
        c.timeInMillis = startOfDay(now)
        c.add(Calendar.DAY_OF_YEAR, 1)
        return c.timeInMillis
    }

    /**
     * The meal limit saved in Firebase (settings/mealLimit), or null if it is missing or wrong.
     * Firebase is the one place every phone and the feeder read, so it wins over the phone's copy.
     */
    @JvmStatic
    fun limitFromCloud(value: Any?): Int? {
        val limit = when (value) {
            is Number -> value.toInt()
            is String -> value.trim().toIntOrNull()
            else -> null
        } ?: return null
        return if (limit in 1..SettingsStorage.MAX_MEAL_LIMIT) limit else null
    }

    /** True if this feeding was really given (used by the History graphs, UI-6.2). */
    @JvmStatic
    fun wasGiven(row: Map<*, *>): Boolean = counts(row)

    /** Meals given on each of the last [days] days, oldest first (for the History graph). */
    @JvmStatic
    fun mealsPerDay(feedings: List<Map<*, *>>, days: Int, now: Long = System.currentTimeMillis()): IntArray {
        val counts = IntArray(days)
        val today = startOfDay(now)
        for (row in feedings) {
            val time = (row["time"] as? Number)?.toLong() ?: continue
            if (!counts(row) || time > now) continue
            val daysAgo = daysBetween(startOfDay(time), today)
            if (daysAgo in 0 until days) counts[days - 1 - daysAgo]++
        }
        return counts
    }

    @JvmStatic
    fun startOfDay(time: Long): Long {
        val c = Calendar.getInstance()
        c.timeInMillis = time
        c.set(Calendar.HOUR_OF_DAY, 0)
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    /** Whole days from one midnight to another (works across daylight saving changes). */
    private fun daysBetween(fromMidnight: Long, toMidnight: Long): Int {
        val c = Calendar.getInstance()
        c.timeInMillis = fromMidnight
        var days = 0
        while (c.timeInMillis < toMidnight && days < 400) {
            c.add(Calendar.DAY_OF_YEAR, 1)
            days++
        }
        return days
    }
}
