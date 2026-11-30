package com.example.pettracker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MovementLevelTest {

    @Test
    fun usesTheCollarActivityFirst() {
        assertTrue(MovementLevel.isMoving("walking", 0.0))
        assertTrue(MovementLevel.isMoving("running", 0.0))
        assertFalse(MovementLevel.isMoving("resting", 0.5))
    }

    @Test
    fun oldReadingsUseTheShake() {
        assertFalse(MovementLevel.isMoving(null, 0.01))
        assertTrue(MovementLevel.isMoving(null, 0.10))
    }

    @Test
    fun percentAndWords() {
        val day = List(96) { false } + List(4) { true }
        assertEquals(4, MovementLevel.percentActive(day))
        assertEquals("Mostly resting · 4% active", MovementLevel.summary(day))
        assertEquals("Lightly active", MovementLevel.levelName(10))
        assertEquals("Active", MovementLevel.levelName(30))
        assertEquals("Very active", MovementLevel.levelName(60))
        assertEquals(0, MovementLevel.percentActive(emptyList()))
    }

    @Test
    fun graphPoints() {
        val points = MovementLevel.points(listOf(true, false))
        assertEquals(100f, points[0], 0f)
        assertEquals(0f, points[1], 0f)
    }
}
