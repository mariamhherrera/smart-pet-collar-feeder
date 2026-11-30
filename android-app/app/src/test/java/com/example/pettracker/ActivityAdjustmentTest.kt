package com.example.pettracker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import kotlin.math.abs

/** ABF-3: daily calories follow the pet's activity, by at most 10% per week. */
class ActivityAdjustmentTest {

    private fun at(y: Int, m: Int, d: Int, h: Int = 12): Long =
        Calendar.getInstance().apply { clear(); set(y, m - 1, d, h, 0) }.timeInMillis

    private val now = at(2026, 11, 14)      // Saturday, noon
    private val base = 472                  // Charlie: neutered cat, 10 kg (ABF-1)

    /** One collarDays row with [minutes] of activity (2/3 walking, 1/3 running). */
    private fun row(minutes: Int): Map<String, Any> =
        mapOf("restingSeconds" to 60_000L, "walkingSeconds" to minutes * 40L, "runningSeconds" to minutes * 20L)

    /**
     * Collar data for the two compared weeks: [older] for Oct 31 - Nov 6, [recent] for Nov 7 - Nov 13.
     * A null minute value means the collar sent nothing that day. [today] is Nov 14.
     */
    private fun days(older: List<Int?>, recent: List<Int?>, today: Int? = null): Map<String, Map<*, *>> {
        val map = mutableMapOf<String, Map<*, *>>()
        val c = Calendar.getInstance().apply { timeInMillis = at(2026, 10, 31) }
        for (minutes in older + recent + listOf(today)) {
            if (minutes != null) map[HistoryRange.dayKey(c.timeInMillis)] = row(minutes)
            c.add(Calendar.DAY_OF_YEAR, 1)
        }
        return map
    }

    private fun same(minutes: Int?) = List(7) { minutes }

    // ---------- ABF-3.1 ----------

    @Test
    fun weeklyMinutesMatchTheHistoryPageWeek() {
        // History week = Nov 8 to Nov 14 (today): 6 days of 60 min + today 30 min
        val data = days(older = same(10), recent = same(60), today = 30)
        val week = ActivityAdjustment.historyWeek(data, now)
        assertEquals(6 * 60 + 30, week.activeMinutes)
        assertEquals(7, week.daysWithData)

        // Same total as the History page's activity graph for that week
        val bars = HistoryRange.activityMinutesPerBar(data, HistoryRange.Range.WEEK, now)!!
        assertEquals(bars.activeMinutes.sum().toInt(), week.activeMinutes)
    }

    @Test
    fun comparedWeeksAreTheLastSevenCompleteDaysAndTheSevenBefore() {
        val (recent, older) = ActivityAdjustment.comparedWeeks(now)
        assertEquals(listOf("2026-11-07", "2026-11-13"), listOf(recent.first(), recent.last()))
        assertEquals(listOf("2026-10-31", "2026-11-06"), listOf(older.first(), older.last()))
    }

    // ---------- ABF-3.2 ----------

    @Test
    fun sameActivityKeepsTheSameAmount() {
        val s = ActivityAdjustment.suggestion(base, days(same(60), same(60)), now)
        assertEquals(472, s.calories)
        assertEquals(0, s.changePercent)
    }

    @Test
    fun moreActiveWeekGivesMoreFood() {
        // 10% more active -> +5%: 472 x 1.05 = 496
        val s = ActivityAdjustment.suggestion(base, days(same(60), same(66)), now)
        assertEquals(5, s.changePercent)
        assertEquals(496, s.calories)
    }

    @Test
    fun todayDoesNotCountUntilItIsOver() {
        val quietMorning = ActivityAdjustment.suggestion(base, days(same(60), same(60), today = 2), now)
        assertEquals(0, quietMorning.changePercent)
    }

    @Test
    fun aMissingDayIsNotALazyDay() {
        // Collar off one day: 6 days of 60 min is still 60 min per day
        val s = ActivityAdjustment.suggestion(base, days(same(60), List(6) { 60 } + listOf(null)), now)
        assertEquals(0, s.changePercent)
    }

    @Test
    fun notEnoughDataMeansNoChange() {
        val fewDays = days(same(60), List(4) { 120 } + List(3) { null })        // 4 days only
        assertFalse(ActivityAdjustment.suggestion(base, fewDays, now).enoughData)
        assertEquals(472, ActivityAdjustment.suggestion(base, fewDays, now).calories)

        val almostNoActivity = days(same(4), same(60))                            // older week: 28 min
        assertEquals(472, ActivityAdjustment.suggestion(base, almostNoActivity, now).calories)
    }

    // ---------- ABF-3.3: calm week and active week ----------

    @Test
    fun activeWeekStaysWithinTenPercent() {
        // 20% more active -> +10%: 472 x 1.10 = 519
        val active = ActivityAdjustment.suggestion(base, days(same(60), same(72)), now)
        assertEquals(10, active.changePercent)
        assertEquals(519, active.calories)

        // 3 times more active: still only +10%
        val veryActive = ActivityAdjustment.suggestion(base, days(same(60), same(180)), now)
        assertEquals(519, veryActive.calories)
    }

    @Test
    fun calmWeekStaysWithinTenPercent() {
        // 40% less active -> -20%, capped at -10%: 472 x 0.90 = 425
        val calm = ActivityAdjustment.suggestion(base, days(same(60), same(36)), now)
        assertEquals(-10, calm.changePercent)
        assertEquals(425, calm.calories)
    }

    @Test
    fun neverMoreThanTenPercentAwayFromTheFormula() {
        for (recent in listOf(0, 5, 20, 45, 60, 75, 120, 300, 1000)) {
            val s = ActivityAdjustment.suggestion(base, days(same(60), same(recent)), now)
            assertTrue("recent=$recent gave ${s.calories}", abs(s.calories - base) <= base * 0.10 + 0.5)
        }
    }

    // ---------- ABF-3.2 on the Feeder page ----------

    @Test
    fun changeFromTheCollarData() {
        assertEquals(0.05, ActivityAdjustment.changeFromDays(days(same(60), same(66)), now), 0.0001)
        assertEquals(0.0, ActivityAdjustment.changeFromDays(emptyMap(), now), 0.0)     // no collar data
        assertEquals("2026-10-30", ActivityAdjustment.firstDayToLoad(now))
    }

    @Test
    fun adjustedCaloriesStayWithinTenPercent() {
        assertEquals(496, ActivityAdjustment.adjustedCalories(472, 0.05))
        assertEquals(519, ActivityAdjustment.adjustedCalories(472, 0.5))     // capped at +10%
        assertEquals(null, ActivityAdjustment.adjustedCalories(null, 0.05))
    }

    @Test
    fun textsForTheFeederPage() {
        assertEquals("+5%", ActivityAdjustment.changeText(0.05))
        assertEquals("−10%", ActivityAdjustment.changeText(-0.1))
        assertEquals("", ActivityAdjustment.changeText(0.0))
        assertEquals("More active this week: +5%", ActivityAdjustment.reasonText(0.05))
        assertEquals("Calmer this week: −10%", ActivityAdjustment.reasonText(-0.1))
        assertEquals(null, ActivityAdjustment.reasonText(0.0))
    }

    // ---------- SIM-1.3 fix: never past 10% because of rounding ----------

    @Test
    fun roundingStaysInsideTheBand() {
        // Charlie, 3.9 kcal/g, 2 meals, +10%: 519 kcal -> 66.5 g would round to 67 g (+10.7%)
        val up = ActivityAdjustment.safeGramsPerMeal(472, 519, 3.9, 2)
        assertEquals(66, up)
        assertTrue(up * 2 * 3.9 <= 472 * 1.10)
        // -10%: 425 kcal -> 54.5 g would round to 54 g (-10.8%)
        val down = ActivityAdjustment.safeGramsPerMeal(472, 425, 3.9, 2)
        assertEquals(55, down)
        assertTrue(down * 2 * 3.9 >= 472 * 0.90)
        // In the middle nothing changes: 472 kcal -> 60.5 g -> 61 g
        assertEquals(61, ActivityAdjustment.safeGramsPerMeal(472, 472, 3.9, 2))
    }
}
