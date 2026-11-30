package com.example.pettracker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class GoalStreakTest {

    private fun minutes(walking: Int, running: Int = 0): Map<String, Any> =
        mapOf("walkingSeconds" to walking * 60L, "runningSeconds" to running * 60L, "restingSeconds" to 3600L)

    // Sunday 29 Nov 2026, noon
    private val now = Calendar.getInstance().apply { set(2026, Calendar.NOVEMBER, 29, 12, 0, 0) }.timeInMillis
    private val previous = GoalStreak.daysBefore(now, 10)

    @Test
    fun goal_is_60_minutes_for_dogs_and_30_for_cats() {
        assertEquals(60, GoalStreak.goalMinutes(cat = false))
        assertEquals(30, GoalStreak.goalMinutes(cat = true))
    }

    @Test
    fun active_minutes_are_walking_plus_running() {
        assertEquals(47L, GoalStreak.activeMinutes(minutes(40, 7)))
        assertEquals(0L, GoalStreak.activeMinutes(null))
    }

    @Test
    fun days_before_start_with_yesterday() {
        assertEquals("2026-11-28", previous[0])
        assertEquals("2026-11-27", previous[1])
    }

    @Test
    fun streak_counts_days_in_a_row_and_today_once_closed() {
        val days = mapOf(
            "2026-11-28" to minutes(65), "2026-11-27" to minutes(50, 15), "2026-11-26" to minutes(61),
            "2026-11-25" to minutes(20),                       // missed: the streak stops here
            "2026-11-24" to minutes(90)
        )
        assertEquals(3, GoalStreak.streak(days, previous, 60, todayMinutes = 42))   // today not done yet
        assertEquals(4, GoalStreak.streak(days, previous, 60, todayMinutes = 60))   // today closed
    }

    @Test
    fun missed_yesterday_means_a_new_streak() {
        val days = mapOf("2026-11-28" to minutes(10), "2026-11-27" to minutes(80))
        assertEquals(0, GoalStreak.streak(days, previous, 60, todayMinutes = 5))
        assertEquals("✨ Start a new streak today", GoalStreak.streakText(0))
        assertEquals("🔥 6-day streak", GoalStreak.streakText(6))
    }

    @Test
    fun week_ends_today_with_the_right_letters() {
        val days = mapOf("2026-11-28" to minutes(70), "2026-11-23" to minutes(60))
        val week = GoalStreak.week(days, now, 60, todayMinutes = 12)
        assertEquals(listOf("M", "T", "W", "T", "F", "S", "S"), week.map { it.letter })
        assertTrue(week[0].met)        // Monday 23
        assertFalse(week[1].met)
        assertTrue(week[5].met)        // Saturday 28
        assertTrue(week[6].today)
        assertFalse(week[6].met)       // today: 12 of 60
    }

    @Test
    fun titles_and_lines() {
        assertEquals("18 min to go", GoalStreak.title(42, 60))
        assertEquals("Goal reached! 🎉", GoalStreak.title(64, 60))
        assertEquals("Locky is one happy pup", GoalStreak.line(64, 60, "Locky", cat = false))
        assertEquals("Luna is one happy kitty", GoalStreak.line(31, 30, "Luna", cat = true))
        assertEquals("A short walk will close the ring", GoalStreak.line(42, 60, "Locky", cat = false))
    }
}
