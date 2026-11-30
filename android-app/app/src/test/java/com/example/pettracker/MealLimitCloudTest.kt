package com.example.pettracker

import org.junit.Assert.assertEquals
import org.junit.Test

/** UI-8.3: the meal limit saved in Firebase is the one every page uses. */
class MealLimitCloudTest {

    @Test
    fun readsTheLimitFirebaseSends() {
        assertEquals(4, MealLimit.limitFromCloud(4L))      // Firebase sends whole numbers as Long
        assertEquals(1, MealLimit.limitFromCloud(1))
        assertEquals(6, MealLimit.limitFromCloud(6.0))
        assertEquals(3, MealLimit.limitFromCloud(" 3 "))
    }

    @Test
    fun ignoresMissingOrWrongLimits() {
        assertEquals(null, MealLimit.limitFromCloud(null))  // nothing saved online yet
        assertEquals(null, MealLimit.limitFromCloud(0))
        assertEquals(null, MealLimit.limitFromCloud(7))     // the feeder never gives more than 6
        assertEquals(null, MealLimit.limitFromCloud("lots"))
    }

    @Test
    fun raisingTheLimitWorksRightAway() {
        // Limit 3, fed 3 times, raised to 6: the 3 extra meals are allowed today
        assertEquals(MealLimit.LimitChange(6, null), MealLimit.planChange(6, 3, 3))
    }

    @Test
    fun loweringUnderTodaysMealsStartsTomorrow() {
        // Limit 6, already fed 6 times, lowered to 3: today stays 6 (no "6 of 3"), 3 from tomorrow
        assertEquals(MealLimit.LimitChange(6, 3), MealLimit.planChange(3, 6, 6))
        // Fed only twice: 3 works right away
        assertEquals(MealLimit.LimitChange(3, null), MealLimit.planChange(3, 6, 2))
        // Fed exactly 3 times: 3 works right away ("3 of 3", no more meals today)
        assertEquals(MealLimit.LimitChange(3, null), MealLimit.planChange(3, 6, 3))
    }

    @Test
    fun theWaitingLimitStartsAtMidnight() {
        val midnight = 1_764_478_800_000L
        assertEquals(6, MealLimit.effectiveLimit(6, 3, midnight, midnight - 1))
        assertEquals(3, MealLimit.effectiveLimit(6, 3, midnight, midnight))
        assertEquals(6, MealLimit.effectiveLimit(6, null, null, midnight))
        val evening = java.util.Calendar.getInstance().apply { set(2026, 10, 29, 21, 30, 0) }.timeInMillis
        val tomorrow = java.util.Calendar.getInstance().apply { set(2026, 10, 30, 0, 0, 0); set(java.util.Calendar.MILLISECOND, 0) }.timeInMillis
        assertEquals(tomorrow, MealLimit.startOfTomorrow(evening))
    }
}
