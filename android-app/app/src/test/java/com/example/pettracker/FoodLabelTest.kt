package com.example.pettracker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FoodLabelTest {

    @Test
    fun emptyMeansNotSet() {
        assertEquals(FoodLabel.NOT_SET, FoodLabel.parseKcalPerCup(""))
        assertEquals(FoodLabel.NOT_SET, FoodLabel.parseKcalPerCup("   "))
    }

    @Test
    fun normalLabelValues() {
        assertEquals(350, FoodLabel.parseKcalPerCup("350"))
        assertEquals(420, FoodLabel.parseKcalPerCup(" 420 "))
        assertEquals(100, FoodLabel.parseKcalPerCup("100"))
        assertEquals(1000, FoodLabel.parseKcalPerCup("1000"))
    }

    @Test
    fun wrongValuesAreErrors() {
        assertNull(FoodLabel.parseKcalPerCup("abc"))
        assertNull(FoodLabel.parseKcalPerCup("99"))
        assertNull(FoodLabel.parseKcalPerCup("1001"))
        assertNull(FoodLabel.parseKcalPerCup("-350"))
        assertNull(FoodLabel.parseKcalPerCup("35.5"))
    }

    @Test
    fun boxShowsEmptyWhenNotSet() {
        assertEquals("", FoodLabel.boxText(FoodLabel.NOT_SET))
        assertEquals("350", FoodLabel.boxText(350))
    }
}
