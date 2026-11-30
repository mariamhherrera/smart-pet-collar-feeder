package com.example.pettracker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FoodLabelTest {

    @Test
    fun emptyMeansNotSet() {
        assertEquals(FoodLabel.NOT_SET, FoodLabel.parseKcalPerGram("")!!, 0.0)
        assertEquals(FoodLabel.NOT_SET, FoodLabel.parseKcalPerGram("   ")!!, 0.0)
    }

    @Test
    fun normalLabelValues() {
        assertEquals(3.5, FoodLabel.parseKcalPerGram("3.5")!!, 0.0)
        assertEquals(3.5, FoodLabel.parseKcalPerGram("3,5")!!, 0.0)       // French keyboard
        assertEquals(4.0, FoodLabel.parseKcalPerGram(" 4 ")!!, 0.0)
        assertEquals(1.05, FoodLabel.parseKcalPerGram("1.05")!!, 0.0)     // wet food
        assertEquals(3.57, FoodLabel.parseKcalPerGram("3.567")!!, 0.0)    // kept to 2 decimals
        assertEquals(0.5, FoodLabel.parseKcalPerGram("0.5")!!, 0.0)
        assertEquals(6.0, FoodLabel.parseKcalPerGram("6")!!, 0.0)
    }

    @Test
    fun wrongValuesAreErrors() {
        assertNull(FoodLabel.parseKcalPerGram("abc"))
        assertNull(FoodLabel.parseKcalPerGram("0.4"))
        assertNull(FoodLabel.parseKcalPerGram("6.1"))
        assertNull(FoodLabel.parseKcalPerGram("3500"))   // kcal/kg typed by mistake
        assertNull(FoodLabel.parseKcalPerGram("-3.5"))
    }

    @Test
    fun boxText() {
        assertEquals("", FoodLabel.boxText(FoodLabel.NOT_SET))
        assertEquals("3.5", FoodLabel.boxText(3.5))
        assertEquals("4", FoodLabel.boxText(4.0))
        assertEquals("1.05", FoodLabel.boxText(1.05))
    }
}
