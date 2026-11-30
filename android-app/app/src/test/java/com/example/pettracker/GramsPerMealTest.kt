package com.example.pettracker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GramsPerMealTest {

    @Test
    fun dividesByKcalPerGramAndMeals() {
        // 600 kcal / 3.5 kcal/g / 3 meals = 57.1 -> 57 g
        val result = GramsPerMeal.perMeal(600, 3.5, 3)!!
        assertEquals(57, result.grams)
        assertTrue(result.isSafe)
        // A day of meals gives the daily calories (rounding only): 57 g x 3 x 3.5 = 598.5 kcal
        assertEquals(600.0, result.grams * 3 * 3.5, 5.0)
    }

    @Test
    fun wetFood() {
        // 400 kcal / 1.0 kcal/g / 2 meals = 200 g
        assertEquals(200, GramsPerMeal.perMeal(400, 1.0, 2)!!.grams)
    }

    @Test
    fun outsideTheSafeRange() {
        // Big dog, wet food, 1 meal: 1800 / 1.0 / 1 = 1800 g
        val big = GramsPerMeal.perMeal(1800, 1.0, 1)!!
        assertEquals(GramsPerMeal.Problem.TOO_BIG, big.problem)
        assertEquals(1800, big.grams)                       // never changed to fit
        // Tiny kitten, rich food, 6 meals: 150 / 5.0 / 6 = 5 g
        assertEquals(GramsPerMeal.Problem.TOO_SMALL, GramsPerMeal.perMeal(150, 5.0, 6)!!.problem)
        // The limits themselves are safe
        assertTrue(GramsPerMeal.perMeal(500, 1.0, 1)!!.isSafe)
        assertTrue(GramsPerMeal.perMeal(10, 1.0, 1)!!.isSafe)
    }

    @Test
    fun missingValues() {
        assertNull(GramsPerMeal.perMeal(null, 3.5, 3))
        assertNull(GramsPerMeal.perMeal(600, FoodLabel.NOT_SET, 3))
        assertNull(GramsPerMeal.perMeal(600, 3.5, 0))
    }

    @Test
    fun textOnTheFeederPage() {
        assertEquals("57 g per meal, 3 meals a day", GramsPerMeal.text(600, 3.5, 3))
        assertEquals("171 g per meal, 1 meal a day", GramsPerMeal.text(600, 3.5, 1))
        assertEquals("Set the food's kcal per gram in Settings to get the grams per meal",
            GramsPerMeal.text(600, FoodLabel.NOT_SET, 3))
        assertEquals("Fill in the pet profile to get the grams per meal", GramsPerMeal.text(null, 3.5, 3))
        assertTrue(GramsPerMeal.text(1800, 1.0, 1).startsWith("1800 g per meal is more than"))
        assertTrue(GramsPerMeal.isWarning(1800, 1.0, 1))
        assertFalse(GramsPerMeal.isWarning(600, 3.5, 3))
        assertFalse(GramsPerMeal.isWarning(600, FoodLabel.NOT_SET, 3))
    }
}
