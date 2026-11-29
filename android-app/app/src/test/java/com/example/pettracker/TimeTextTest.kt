package com.example.pettracker

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar

/** Every clock time in the app is 24-hour. */
class TimeTextTest {

    private fun at(hour: Int, minute: Int): Long = Calendar.getInstance().apply {
        set(2026, Calendar.NOVEMBER, 29, hour, minute, 0)
    }.timeInMillis

    @Test
    fun afternoonIs24Hour() {
        assertEquals("15:50", TimeText.format(at(15, 50)))
        assertEquals("00:05", TimeText.format(at(0, 5)))
        assertEquals("08:00", TimeText.format(at(8, 0)))
    }

    @Test
    fun scheduleHourAndMinute() {
        assertEquals("07:30", TimeText.format(7, 30))
        assertEquals("19:05", TimeText.format(19, 5))
    }
}
