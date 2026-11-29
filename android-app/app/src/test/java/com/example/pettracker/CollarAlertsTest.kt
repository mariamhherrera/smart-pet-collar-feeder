package com.example.pettracker

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** COM-6.2: low battery and offline alerts appear once, then again only after things got better. */
class CollarAlertsTest {

    @Test
    fun lowBatteryAlertsOnce() {
        val first = CollarAlerts.battery(15, alreadyAlerted = false)
        assertTrue(first.notify)
        assertFalse(CollarAlerts.battery(12, first.alerted).notify)   // still low: no second one
        assertTrue(CollarAlerts.battery(20, false).notify)            // 20% counts as low
        assertFalse(CollarAlerts.battery(21, false).notify)
    }

    @Test
    fun batteryAlertsAgainOnlyAfterGoingAbove30() {
        val low = CollarAlerts.battery(15, false)
        val at25 = CollarAlerts.battery(25, low.alerted)               // went up a bit, still alerted
        assertFalse(CollarAlerts.battery(18, at25.alerted).notify)     // dips again: no new alert
        val charged = CollarAlerts.battery(50, at25.alerted)           // charged above 30%
        assertTrue(CollarAlerts.battery(19, charged.alerted).notify)   // low again: new alert
    }

    @Test
    fun noBatteryValueChangesNothing() {
        assertFalse(CollarAlerts.battery(null, false).notify)
        assertTrue(CollarAlerts.battery(null, true).alerted)
    }

    @Test
    fun offlineAfterOneMinuteOnce() {
        val now = 1_800_000_000_000L
        assertFalse(CollarAlerts.offline(now - 59_000, now, false).notify)   // 59 s: still fine
        val first = CollarAlerts.offline(now - 61_000, now, false)
        assertTrue(first.notify)
        assertFalse(CollarAlerts.offline(now - 120_000, now, first.alerted).notify)
    }

    @Test
    fun offlineAlertsAgainAfterComingBack() {
        val now = 1_800_000_000_000L
        val back = CollarAlerts.offline(now - 5_000, now, alreadyAlerted = true)   // sending again
        assertFalse(back.alerted)
        assertTrue(CollarAlerts.offline(now - 90_000, now + 90_000, back.alerted).notify)
    }

    @Test
    fun neverSentIsNotOffline() {
        assertFalse(CollarAlerts.offline(0L, 1_800_000_000_000L, false).notify)
    }
}
