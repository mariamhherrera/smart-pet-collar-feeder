package com.example.pettracker

import java.util.Calendar

/**
 * Today's goal ring on Home: the pet's active minutes today (walking + running, COL-2.3)
 * against a daily goal, and the streak of days in a row the goal was met.
 *
 * The collar saves its totals per day:
 *   collarDays/<collarId>/2026-11-14 = { restingSeconds, walkingSeconds, runningSeconds }
 */
object GoalStreak {

    const val DOG_GOAL = 60          // active minutes a day
    const val CAT_GOAL = 30
    const val DAYS_TO_LOAD = 100     // how far back the streak can count

    fun goalMinutes(cat: Boolean): Int = if (cat) CAT_GOAL else DOG_GOAL

    /** Walking + running minutes in one day's totals (null = no data that day). */
    fun activeMinutes(row: Map<*, *>?): Long =
        if (row == null) 0L
        else (HistoryRange.seconds(row["walkingSeconds"]) + HistoryRange.seconds(row["runningSeconds"])) / 60

    /** The [count] days before [now], newest first: yesterday, the day before, ... ("2026-11-28") */
    fun daysBefore(now: Long, count: Int): List<String> {
        val cal = Calendar.getInstance().apply { timeInMillis = now }
        return List(count) {
            cal.add(Calendar.DAY_OF_YEAR, -1)
            HistoryRange.dayKey(cal.timeInMillis)
        }
    }

    /**
     * Days in a row the goal was met: counted back from yesterday, plus today once today's ring is closed.
     * Today not done yet does not break the streak (there is still time).
     */
    fun streak(days: Map<String, Map<*, *>>, previousDays: List<String>, goal: Int, todayMinutes: Long): Int {
        var count = 0
        for (day in previousDays) {
            if (activeMinutes(days[day]) >= goal) count++ else break
        }
        return count + if (todayMinutes >= goal) 1 else 0
    }

    /** One of the 7 little day circles: M T W T F S S. */
    data class Dot(val letter: String, val met: Boolean, val today: Boolean)

    /** The last 7 days, oldest first, ending with today. */
    fun week(days: Map<String, Map<*, *>>, now: Long, goal: Int, todayMinutes: Long): List<Dot> {
        val cal = Calendar.getInstance().apply { timeInMillis = now }
        val dots = mutableListOf(Dot(letter(cal), todayMinutes >= goal, today = true))
        repeat(6) {
            cal.add(Calendar.DAY_OF_YEAR, -1)
            val met = activeMinutes(days[HistoryRange.dayKey(cal.timeInMillis)]) >= goal
            dots.add(0, Dot(letter(cal), met, today = false))
        }
        return dots
    }

    private fun letter(cal: Calendar): String = "SMTWTFS"[cal.get(Calendar.DAY_OF_WEEK) - 1].toString()

    /** "18 min to go" or "Goal reached! 🎉" */
    fun title(minutes: Long, goal: Int): String =
        if (minutes >= goal) "Goal reached! 🎉" else "${goal - minutes} min to go"

    /** The small line under the title. */
    fun line(minutes: Long, goal: Int, pet: String?, cat: Boolean): String = when {
        minutes >= goal -> "${pet ?: "Your pet"} is one happy ${if (cat) "kitty" else "pup"}"
        cat -> "A little play time will close it"
        else -> "A short walk will close the ring"
    }

    /** Celebrates a streak, never shames a lost one. */
    fun streakText(streak: Int): String =
        if (streak > 0) "🔥 $streak-day streak" else "✨ Start a new streak today"
}
