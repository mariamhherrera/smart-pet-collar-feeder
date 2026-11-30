package com.example.pettracker

import org.junit.Assert.assertEquals
import org.junit.Test

/** Home greeting by time of day, and the battery icon colours. */
class GreetingTest {

    @Test
    fun partOfDay() {
        assertEquals(Greeting.Part.EVENING, Greeting.partOfDay(4))
        assertEquals(Greeting.Part.MORNING, Greeting.partOfDay(5))
        assertEquals(Greeting.Part.MORNING, Greeting.partOfDay(11))
        assertEquals(Greeting.Part.AFTERNOON, Greeting.partOfDay(12))
        assertEquals(Greeting.Part.AFTERNOON, Greeting.partOfDay(17))
        assertEquals(Greeting.Part.EVENING, Greeting.partOfDay(18))
        assertEquals("Good evening", Greeting.hello(Greeting.Part.EVENING))
    }

    @Test
    fun linesUseRealData() {
        assertEquals("Locky slept 8 h 03 min last night",
            Greeting.line(Greeting.Part.MORNING, "Locky", 483, 0, 0, 3))
        assertEquals("Have a great day with Locky",
            Greeting.line(Greeting.Part.MORNING, "Locky", null, 0, 0, 3))
        assertEquals("Locky has been active 42 min today",
            Greeting.line(Greeting.Part.AFTERNOON, "Locky", null, 42, 0, 3))
        assertEquals("Locky is taking it easy today",
            Greeting.line(Greeting.Part.AFTERNOON, "Locky", null, 0, 0, 3))
        assertEquals("Locky had 2 of 3 meals today",
            Greeting.line(Greeting.Part.EVENING, "Locky", null, 0, 2, 3))
        assertEquals("Add your pet in the profile (top right)",
            Greeting.line(Greeting.Part.EVENING, null, null, 0, 0, 3))
    }

    @Test
    fun batteryColours() {
        assertEquals(BatteryLevel.Level.GOOD, BatteryLevel.of(100))
        assertEquals(BatteryLevel.Level.GOOD, BatteryLevel.of(41))
        assertEquals(BatteryLevel.Level.MEDIUM, BatteryLevel.of(40))
        assertEquals(BatteryLevel.Level.MEDIUM, BatteryLevel.of(21))
        assertEquals(BatteryLevel.Level.LOW, BatteryLevel.of(20))
        assertEquals(BatteryLevel.Level.LOW, BatteryLevel.of(5))
    }
}
