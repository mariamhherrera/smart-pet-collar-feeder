package com.example.pettracker

import java.util.Calendar
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * ABF-3: the daily calories go up or down with the pet's activity.
 * Plain Kotlin with no Android code, so it can be unit tested.
 *
 * [days] is Firebase collarDays/<collarId>, the same data as the History page:
 *   { "2026-11-14": { restingSeconds: 18000, walkingSeconds: 2520, runningSeconds: 480 }, ... }
 * Active minutes = walking + running.
 *
 * Rule (ABF-3.2):
 *  - Compare the last 7 complete days (today is not over yet) with the 7 days before.
 *  - Use the active minutes per day with collar data, so a day with no data does not count as a lazy day.
 *  - The calories change by half the change in activity, at most 10% up or down.
 *    20% more active -> +10%. 10% more active -> +5%. 40% less active -> -10%.
 *  - Always applied to the ABF-1 number, never stacked week after week,
 *    so the diet never moves more than 10% away from the formula.
 *  - No change without enough data: fewer than 5 days of collar data in either week,
 *    or fewer than 30 active minutes in the older week.
 */
object ActivityAdjustment {

    const val MAX_CHANGE = 0.10          // at most 10% per week (ABF-3)
    const val SHARE_OF_CHANGE = 0.5      // calories move by half the change in activity
    const val MIN_DAYS_WITH_DATA = 5
    const val MIN_OLDER_WEEK_MINUTES = 30

    /** One week of collar data. */
    data class Week(val activeMinutes: Int, val daysWithData: Int) {
        val minutesPerDay: Double get() = if (daysWithData == 0) 0.0 else activeMinutes.toDouble() / daysWithData
    }

    /** What ABF-2 shows: the suggested calories and why. */
    data class Suggestion(
        val baseCalories: Int,       // ABF-1, from the profile
        val calories: Int,           // after the activity change
        val changePercent: Int,      // for example +5 or -10, 0 when there is not enough data
        val thisWeek: Week,
        val olderWeek: Week,
        val enoughData: Boolean
    )

    // ---------- ABF-3.1: weekly active minutes ----------

    /** Walking + running minutes over [dayKeys] ("2026-11-14", ...). */
    @JvmStatic
    fun week(days: Map<String, Map<*, *>>, dayKeys: List<String>): Week {
        var seconds = 0L
        var withData = 0
        for (key in dayKeys) {
            val row = days[key] ?: continue
            seconds += HistoryRange.seconds(row["walkingSeconds"]) + HistoryRange.seconds(row["runningSeconds"])
            withData++
        }
        return Week((seconds / 60).toInt(), withData)
    }

    /** ABF-3.1: the last 7 days with today, the same week as the History page. */
    @JvmStatic
    fun historyWeek(days: Map<String, Map<*, *>>, now: Long): Week =
        week(days, HistoryRange.barKeys(HistoryRange.Range.WEEK, now))

    // ---------- ABF-3.2: adjust the amount ----------

    /** The day keys of the last 7 complete days, and of the 7 days before those. */
    @JvmStatic
    fun comparedWeeks(now: Long): Pair<List<String>, List<String>> {
        val yesterday = daysBefore(now, 1)
        val weekBefore = daysBefore(now, 8)
        return Pair(
            HistoryRange.barKeys(HistoryRange.Range.WEEK, yesterday),
            HistoryRange.barKeys(HistoryRange.Range.WEEK, weekBefore)
        )
    }

    /** The change as a fraction (0.05 = +5%), or 0 when there is not enough data. */
    @JvmStatic
    fun change(thisWeek: Week, olderWeek: Week): Double {
        if (!enoughData(thisWeek, olderWeek)) return 0.0
        val activity = (thisWeek.minutesPerDay - olderWeek.minutesPerDay) / olderWeek.minutesPerDay
        return (activity * SHARE_OF_CHANGE).coerceIn(-MAX_CHANGE, MAX_CHANGE)
    }

    @JvmStatic
    fun enoughData(thisWeek: Week, olderWeek: Week): Boolean =
        thisWeek.daysWithData >= MIN_DAYS_WITH_DATA &&
                olderWeek.daysWithData >= MIN_DAYS_WITH_DATA &&
                olderWeek.activeMinutes >= MIN_OLDER_WEEK_MINUTES

    /** The suggested daily calories for this week (shown with Approve / Keep current in ABF-2). */
    @JvmStatic
    fun suggestion(baseCalories: Int, days: Map<String, Map<*, *>>, now: Long): Suggestion {
        val (recent, older) = comparedWeeks(now)
        val thisWeek = week(days, recent)
        val olderWeek = week(days, older)
        val change = change(thisWeek, olderWeek)
        return Suggestion(
            baseCalories = baseCalories,
            calories = (baseCalories * (1 + change)).roundToInt(),
            changePercent = (change * 100).roundToInt(),
            thisWeek = thisWeek,
            olderWeek = olderWeek,
            enoughData = enoughData(thisWeek, olderWeek)
        )
    }

    // ---------- ABF-3.2: used by the Feeder page (suggestion, tiles, Feed now) ----------

    /** The first day to load from Firebase: 15 days ago covers both compared weeks. */
    @JvmStatic
    fun firstDayToLoad(now: Long): String = HistoryRange.dayKey(daysBefore(now, 15))

    /** This week's change from the collar data, as a fraction (0.05 = +5%), 0 without enough data. */
    @JvmStatic
    fun changeFromDays(days: Map<String, Map<*, *>>, now: Long): Double {
        val (recent, older) = comparedWeeks(now)
        return change(week(days, recent), week(days, older))
    }

    /** The ABF-1 calories with this week's change (never more than 10% away). Null without a profile. */
    @JvmStatic
    fun adjustedCalories(baseCalories: Int?, change: Double): Int? =
        baseCalories?.let { (it * (1 + change.coerceIn(-MAX_CHANGE, MAX_CHANGE))).roundToInt() }

    /**
     * SIM-1.3 fix: grams per meal for [calories] (ABF-4.2), kept inside ±10% of the formula
     * ([baseCalories], ABF-1). Normal rounding can push a meal just past 10%
     * (66.6 g -> 67 g = +10.7% for Charlie), so near the edges it rounds towards the middle.
     * Same rule as simulation/portion_rules.py safe_grams_per_meal().
     */
    @JvmStatic
    fun safeGramsPerMeal(baseCalories: Int, calories: Int, kcalPerGram: Double, mealsPerDay: Int): Int {
        val grams = (calories / kcalPerGram / mealsPerDay).roundToInt()
        val lowest = ceil(baseCalories * (1 - MAX_CHANGE) / kcalPerGram / mealsPerDay).toInt()
        val highest = floor(baseCalories * (1 + MAX_CHANGE) / kcalPerGram / mealsPerDay).toInt()
        return grams.coerceIn(lowest, maxOf(lowest, highest))
    }

    /** "+5%" / "−10%" for the Calories tile, or "" when nothing changed. */
    @JvmStatic
    fun changeText(change: Double): String {
        val percent = (change * 100).roundToInt()
        return when {
            percent > 0 -> "+$percent%"
            percent < 0 -> "−${-percent}%"
            else -> ""
        }
    }

    /** The line in the suggestion card, or null when nothing changed. */
    @JvmStatic
    fun reasonText(change: Double): String? {
        val percent = (change * 100).roundToInt()
        return when {
            percent > 0 -> "More active this week: +$percent%"
            percent < 0 -> "Calmer this week: −${-percent}%"
            else -> null
        }
    }

    private fun daysBefore(now: Long, days: Int): Long =
        Calendar.getInstance().apply {
            timeInMillis = now
            add(Calendar.DAY_OF_YEAR, -days)
        }.timeInMillis
}