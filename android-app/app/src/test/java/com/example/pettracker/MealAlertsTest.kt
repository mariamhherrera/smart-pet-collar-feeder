package com.example.pettracker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** FD-7.1: which meals get a "meal failed" notification. */
class MealAlertsTest {

    private val now = 1_800_000_000_000L
    private val min = 60_000L

    private fun row(status: String, result: String?, updatedAt: Long = now - 1 * min, source: String = "feed_now") =
        mapOf<String, Any?>("time" to now - 2 * min, "status" to status, "result" to result,
            "updatedAt" to updatedAt, "portion" to 2L, "source" to source)

    @Test
    fun failedMealWithNoFoodGetsOneAlert() {
        val alerts = MealAlerts.newAlerts(listOf("m1" to row("failed", "ERR NO FOOD")), emptySet(), now)
        assertEquals(1, alerts.size)
        assertEquals("m1", alerts[0].id)
        assertTrue(alerts[0].text.contains("hopper may be empty"))
    }

    @Test
    fun mealThatWorkedGetsNoAlert() {
        assertTrue(MealAlerts.newAlerts(listOf("m1" to row("fed", "OK FED 2")), emptySet(), now).isEmpty())
    }

    @Test
    fun alreadyShownMealIsNotAnnouncedAgain() {
        assertTrue(MealAlerts.newAlerts(listOf("m1" to row("failed", "ERR NO FOOD")), setOf("m1"), now).isEmpty())
    }

    @Test
    fun safetyRuleSkipsGetNoAlert() {
        val rows = listOf("a" to row("failed", "ERR DAILY LIMIT"), "b" to row("failed", "ERR COOLDOWN"))
        assertTrue(MealAlerts.newAlerts(rows, emptySet(), now).isEmpty())
    }

    @Test
    fun oldFailuresAreNotAnnounced() {
        val old = row("failed", "ERR NO FOOD", updatedAt = now - MealAlerts.RECENT_MS - min)
        assertTrue(MealAlerts.newAlerts(listOf("m1" to old), emptySet(), now).isEmpty())
    }

    @Test
    fun offlineAndScheduledMealsSayWhatHappened() {
        val alert = MealAlerts.newAlerts(listOf("m1" to row("failed", "ERR OFFLINE", source = "scheduled")), emptySet(), now).single()
        assertTrue(alert.text.contains("scheduled"))
        assertTrue(alert.text.contains("offline"))
    }

    @Test
    fun usesMealTimeWhenThereIsNoUpdatedAt() {
        val noUpdate = mapOf<String, Any?>("time" to now - 3 * min, "status" to "failed", "result" to "ERR NO FOOD")
        assertEquals(1, MealAlerts.newAlerts(listOf("m1" to noUpdate), emptySet(), now).size)
    }

    @Test
    fun reasonsAndHistoryText() {
        assertNull(MealAlerts.reason("ERR DAILY LIMIT"))
        assertEquals("Daily meal limit reached", FeedingHistory.failReason("ERR DAILY LIMIT"))
        assertTrue(FeedingHistory.failReason("ERR NO FOOD")!!.startsWith("No food came out"))
        assertNull(FeedingHistory.failReason(null))
    }

    // ---------- SIM-2 fix: scheduled meal with no answer ----------

    private val due = now - 20 * min          // the meal was due 20 minutes ago
    private val savedBefore = due - 24 * 60 * min

    private fun scheduled(status: String, time: Long = due) =
        mapOf<String, Any?>("time" to time, "status" to status, "source" to "scheduled", "portion" to 2L)

    @Test
    fun feederOffAtMealTimeGetsOneAlert() {
        val alert = MealAlerts.missedScheduleAlert(due, savedBefore, emptyList(), emptySet(), now)
        assertEquals("noreply_$due", alert!!.id)
        assertTrue(alert.text.contains("no answer from the feeder"))
        assertNull(MealAlerts.missedScheduleAlert(due, savedBefore, emptyList(), setOf(alert.id), now))
    }

    @Test
    fun plannedRowStillWaitingGetsAnAlert() {
        val rows = listOf("p" to scheduled("scheduled"))
        assertTrue(MealAlerts.missedScheduleAlert(due, savedBefore, rows, emptySet(), now) != null)
    }

    @Test
    fun feederAnswerMeansNoNoReplyAlert() {
        assertNull(MealAlerts.missedScheduleAlert(due, savedBefore, listOf("m" to scheduled("fed")), emptySet(), now))
        // A failed meal already gets its own alert from newAlerts, so no second one
        assertNull(MealAlerts.missedScheduleAlert(due, savedBefore, listOf("m" to scheduled("failed")), emptySet(), now))
    }

    @Test
    fun yesterdaysAnswerDoesNotCountForToday() {
        val rows = listOf("m" to scheduled("fed", time = due - 24 * 60 * min))
        assertTrue(MealAlerts.missedScheduleAlert(due, savedBefore, rows, emptySet(), now) != null)
    }

    @Test
    fun noAlertBeforeTheWaitOrLongAfter() {
        assertNull(MealAlerts.missedScheduleAlert(due, savedBefore, emptyList(), emptySet(), due + 5 * min))
        val late = due + MealAlerts.NO_REPLY_MS + MealAlerts.RECENT_MS + min
        assertNull(MealAlerts.missedScheduleAlert(due, savedBefore, emptyList(), emptySet(), late))
    }

    @Test
    fun scheduleSavedAfterMealTimeStartsTomorrow() {
        assertNull(MealAlerts.missedScheduleAlert(due, due + min, emptyList(), emptySet(), now))
    }

    @Test
    fun mealTimeIsTodayInThePhoneTimeZone() {
        val zone = java.util.TimeZone.getTimeZone("America/Toronto")
        val t = MealAlerts.todaysMealTime(8, 0, now, zone)
        val cal = java.util.Calendar.getInstance(zone).apply { timeInMillis = t }
        assertEquals(8, cal.get(java.util.Calendar.HOUR_OF_DAY))
        assertEquals(0, cal.get(java.util.Calendar.MINUTE))
        assertTrue(kotlin.math.abs(t - now) < 24 * 60 * min)
    }

    @Test
    fun rememberedIdsStaySmall() {
        val ids = (1..80).map { "m$it" }
        assertEquals(50, MealAlerts.trim(ids).size)
        assertEquals("m80", MealAlerts.trim(ids).last())
    }

    // ---------- ABF-4: grams ----------

    @Test
    fun shortMealSaysHowMuchCameOut() {
        val row = mapOf<String, Any?>("time" to now - 2 * min, "status" to "failed", "result" to "ERR SHORT 60/120",
            "updatedAt" to now - min, "targetGrams" to 120L, "source" to "scheduled")
        val alert = MealAlerts.newAlerts(listOf("m1" to row), emptySet(), now).single()
        assertTrue(alert.text.contains("scheduled 120 g meal failed"))
        assertTrue(alert.text.contains("Only 60 g of 120 g came out"))
        assertTrue(alert.text.contains("Check the bowl before feeding again"))
    }

    @Test
    fun noScaleGetsAnAlert() {
        assertTrue(MealAlerts.reason("ERR NO SCALE")!!.contains("scale is not working"))
    }
}
