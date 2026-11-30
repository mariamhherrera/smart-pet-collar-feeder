package com.example.pettracker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A meal where only part came out counts toward the limit, like the feeder counts it. */
class ShortMealCountTest {

    private val now = System.currentTimeMillis()

    private fun meal(status: String, result: String? = null): Map<String, Any?> =
        mapOf("time" to now - 60_000L, "status" to status, "result" to result)

    @Test
    fun shortMealCountsLikeTheFeederDoes() {
        val rows = listOf(
            meal("fed", "OK FED 1"),
            meal("failed", "ERR SHORT 60/120"),   // food came out: the feeder counted it
            meal("failed", "ERR NO FOOD"),        // nothing came out: not counted
            meal("failed", "ERR DAILY LIMIT")     // skipped: not counted
        )
        assertEquals(2, MealLimit.mealsToday(rows, now))
        assertTrue(MealLimit.wasGiven(meal("failed", "ERR SHORT 60/120")))
        assertFalse(MealLimit.wasGiven(meal("failed", "ERR NO FOOD")))
        assertFalse(MealLimit.wasGiven(meal("scheduled")))
    }

    @Test
    fun historyGraphCountsItToo() {
        val counts = MealLimit.mealsPerDay(listOf(meal("fed"), meal("failed", "ERR SHORT 30/90")), 7, now)
        assertEquals(2, counts[6])
    }
}
