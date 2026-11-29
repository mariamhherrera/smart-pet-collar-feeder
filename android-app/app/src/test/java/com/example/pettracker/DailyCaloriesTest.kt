package com.example.pettracker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ABF-1.1: daily calories from the pet profile. Done when these pass for a dog and a cat. */
class DailyCaloriesTest {

    @Test
    fun restingEnergyMatchesAahaExample() {
        // AAHA example: a 10 lb (4.5 kg) dog has an RER of about 216 kcal/day
        assertEquals(216.0, DailyCalories.resting(4.5), 1.0)
    }

    @Test
    fun neuteredAdultDog() {
        // 20 kg: 70 x 20^0.75 = 662 kcal, x 1.6 = 1059
        assertEquals(1059, DailyCalories.perDay("Dog", 20.0, 5.0, neutered = true))
    }

    @Test
    fun intactDogNeedsMoreThanNeutered() {
        val neutered = DailyCalories.perDay("Dog", 20.0, 5.0, neutered = true)!!
        val intact = DailyCalories.perDay("Dog", 20.0, 5.0, neutered = false)!!
        assertEquals(1192, intact)          // 662.0 x 1.8 = 1191.7
        assertTrue(intact > neutered)
    }

    @Test
    fun puppyFactorsByAge() {
        assertEquals(3.0, DailyCalories.factor("Dog", 0.2, neutered = false)!!, 0.0)   // under 4 months
        assertEquals(2.0, DailyCalories.factor("Dog", 0.5, neutered = false)!!, 0.0)   // 4 to 12 months
        assertEquals(1.6, DailyCalories.factor("Dog", 1.0, neutered = true)!!, 0.0)    // adult from 1 year
    }

    @Test
    fun neuteredAdultCat() {
        // 4 kg: 70 x 4^0.75 = 198 kcal, x 1.2 = 238
        assertEquals(238, DailyCalories.perDay("Cat", 4.0, 3.0, neutered = true))
    }

    @Test
    fun catFactors() {
        assertEquals(2.5, DailyCalories.factor("Cat", 0.5, neutered = false)!!, 0.0)   // kitten
        assertEquals(1.4, DailyCalories.factor("Cat", 3.0, neutered = false)!!, 0.0)   // intact adult
    }

    @Test
    fun changesWhenTheWeightChanges() {
        val before = DailyCalories.perDay("Dog", 20.0, 5.0, neutered = true)!!
        val after = DailyCalories.perDay("Dog", 22.0, 5.0, neutered = true)!!
        assertTrue(after > before)
    }

    @Test
    fun speciesIsNotCaseSensitive() {
        assertEquals(DailyCalories.perDay("Dog", 20.0, 5.0, true), DailyCalories.perDay(" dog ", 20.0, 5.0, true))
    }

    // ---------- ABF-1.3: Feeder page ----------

    private val charlie = PetProfile("Charlie", "Cat", "Blue", 10.0, 9.0, "none", neutered = true)

    @Test
    fun profileGivesTheFeederPageNumber() {
        // 70 x 10^0.75 = 393.6, x 1.2 = 472
        assertEquals(472, DailyCalories.forProfile(charlie))
    }

    @Test
    fun valueChangesAfterTheWeightIsEdited() {   // ABF-1.3: Done when
        val before = DailyCalories.forProfile(charlie)!!
        val after = DailyCalories.forProfile(charlie.copy(weight = 9.0))!!
        assertTrue(after < before)
    }

    @Test
    fun noProfileGivesNoNumber() {
        assertNull(DailyCalories.forProfile(null))
        assertNull(DailyCalories.forProfile(charlie.copy(species = "Select species")))
    }

    @Test
    fun noteUnderTheNumber() {
        assertEquals("Neutered cat, 10 kg, 9 years", DailyCalories.describe(charlie))
        assertEquals("Not neutered dog, 4.5 kg, 1 year",
            DailyCalories.describe(PetProfile("Max", "Dog", "Pug", 4.5, 1.0, "None")))
    }

    @Test
    fun badProfileGivesNoCalories() {
        assertNull(DailyCalories.perDay("Select species", 20.0, 5.0, true))
        assertNull(DailyCalories.perDay("Dog", 0.0, 5.0, true))
        assertNull(DailyCalories.perDay("Dog", -3.0, 5.0, true))
        assertNull(DailyCalories.perDay("Dog", 20.0, -1.0, true))
        assertNull(DailyCalories.perDay("Dog", Double.NaN, 5.0, true))
    }
}