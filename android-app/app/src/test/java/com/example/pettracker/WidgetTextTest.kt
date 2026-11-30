package com.example.pettracker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WidgetTextTest {

    private val minute = 60_000L
    private val clock: (Long) -> String = { "18:15" }

    @Test
    fun status_line_for_each_activity() {
        assertEquals("Resting · since 18:15", WidgetText.status("resting", 0, 40 * minute, clock))
        assertEquals("Walking · 12 min", WidgetText.status("walking", 0, 12 * minute, clock))
        assertEquals("Running · just started", WidgetText.status("running", 0, 20_000, clock))
        assertEquals("Waiting for the collar", WidgetText.status(null, 0, 0, clock))
    }

    @Test
    fun titles_use_the_pet_name() {
        assertEquals("Locky’s day", WidgetText.title("Locky"))
        assertEquals("Your pet’s day", WidgetText.title(null))
        assertEquals("🔔 Find Locky", WidgetText.findButton("Locky"))
        assertEquals("🔔 Find my pet", WidgetText.findButton(""))
    }

    @Test
    fun streak_and_battery() {
        assertEquals("🔥 6 days", WidgetText.streak(6))
        assertEquals("🔥 1 day", WidgetText.streak(1))
        assertEquals("✨ New streak", WidgetText.streak(0))
        assertNull(WidgetText.streak(null))
        assertEquals("95%", WidgetText.battery(95))
        assertEquals("–", WidgetText.battery(null))
    }
}
