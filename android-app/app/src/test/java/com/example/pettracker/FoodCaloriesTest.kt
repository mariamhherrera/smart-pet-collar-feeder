package com.example.pettracker

import com.example.pettracker.feeder.FoodCalories
import com.example.pettracker.feeder.FoodCalories.FoodUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** ABF-4.1: the owner types what the bag says and picks the unit. No math. */
class FoodCaloriesTest {

    @Test
    fun allUnitsGiveTheSameFood() {
        assertEquals(3.5, FoodCalories.toKcalPerGram("3500", FoodUnit.PER_KG)!!, 0.0)
        assertEquals(3.5, FoodCalories.toKcalPerGram("350", FoodUnit.PER_100G)!!, 0.0)
        assertEquals(3.5, FoodCalories.toKcalPerGram("3.5", FoodUnit.PER_G)!!, 0.0)
    }

    @Test
    fun typedTheWayBagsWriteIt() {
        assertEquals(3.5, FoodCalories.toKcalPerGram(" 3 500 ", FoodUnit.PER_KG)!!, 0.0)
        assertEquals(3.5, FoodCalories.toKcalPerGram("3,5", FoodUnit.PER_G)!!, 0.0)
        assertEquals(3.86, FoodCalories.toKcalPerGram("3857", FoodUnit.PER_KG)!!, 0.0)
    }

    @Test
    fun wrongUnitIsCaught() {
        // 3.5 with kcal/kg picked would be 0.0035 kcal/g: not a real food
        assertNull(FoodCalories.toKcalPerGram("3.5", FoodUnit.PER_KG))
        assertNull(FoodCalories.toKcalPerGram("3500", FoodUnit.PER_G))
        assertNull(FoodCalories.toKcalPerGram("abc", FoodUnit.PER_KG))
        assertNull(FoodCalories.toKcalPerGram("", FoodUnit.PER_KG))
    }

    @Test
    fun shownBackTheWayItWasTyped() {
        assertEquals("3500 kcal/kg", FoodCalories.display(3.5, FoodUnit.PER_KG))
        assertEquals("350 kcal/100 g", FoodCalories.display(3.5, FoodUnit.PER_100G))
        assertEquals("3.5 kcal/g", FoodCalories.display(3.5, FoodUnit.PER_G))
    }

    @Test
    fun errorUsesThePickedUnit() {
        assertEquals("Enter the number on the bag, from 500 to 6000 kcal/kg", FoodCalories.error(FoodUnit.PER_KG))
        assertEquals("Enter the number on the bag, from 0.5 to 6 kcal/g", FoodCalories.error(FoodUnit.PER_G))
    }

    @Test
    fun savedUnitOrKgByDefault() {
        assertEquals(FoodUnit.PER_100G, FoodCalories.unitFrom("PER_100G"))
        assertEquals(FoodUnit.PER_KG, FoodCalories.unitFrom(null))
        assertEquals(FoodUnit.PER_KG, FoodCalories.unitFrom("cups"))
    }
}
