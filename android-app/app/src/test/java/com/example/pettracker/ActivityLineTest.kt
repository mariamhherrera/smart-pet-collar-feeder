package com.example.pettracker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActivityLineTest {

    private val minute = 60_000L
    private val clock: (Long) -> String = { "18:15" }

    @Test
    fun resting_says_since_when() {
        assertEquals("Chilling since 18:15", ActivityLine.text("resting", false, 0, 30 * minute, clock))
    }

    @Test
    fun walking_is_a_stroll_for_dogs_and_exploring_for_cats() {
        assertEquals("Out for a stroll · 12 min", ActivityLine.text("walking", false, 0, 12 * minute, clock))
        assertEquals("Out exploring · 12 min", ActivityLine.text("walking", true, 0, 12 * minute, clock))
    }

    @Test
    fun running_is_zoomies() {
        assertEquals("Zoomies! · 3 min", ActivityLine.text("running", false, 0, 3 * minute, clock))
        assertEquals("Zoomies! · just started", ActivityLine.text("running", true, 0, 20_000, clock))
    }

    @Test
    fun long_walks_show_hours() {
        assertEquals("Out for a stroll · 1 h 05 min", ActivityLine.text("walking", false, 0, 65 * minute, clock))
    }

    @Test
    fun very_long_rest_has_no_clock_time() {
        assertEquals("Taking it easy", ActivityLine.text("resting", false, 0, 13 * 60 * minute, clock))
    }

    @Test
    fun since_keeps_the_start_while_the_activity_is_the_same() {
        assertEquals(1_000L, ActivityLine.since("walking", 1_000L, "walking", 5_000L))
        assertEquals(5_000L, ActivityLine.since("resting", 1_000L, "walking", 5_000L))   // changed: starts now
        assertEquals(5_000L, ActivityLine.since(null, 0L, "walking", 5_000L))             // nothing saved yet
    }

    @Test
    fun cat_only_when_the_profile_says_cat() {
        assertTrue(PetPictures.isCat("Cat"))
        assertTrue(PetPictures.isCat("cat"))
        assertFalse(PetPictures.isCat("Dog"))
        assertFalse(PetPictures.isCat(null))
        assertFalse(PetPictures.isCat("Select species"))
    }
}
