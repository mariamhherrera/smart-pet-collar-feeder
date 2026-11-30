package com.example.pettracker

import com.example.pettracker.feeder.MealPlan
import com.example.pettracker.feeder.MealPlan.Meal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** FD-1.3: several meal times a day. */
class MealPlanTest {

    private val breakfast = Meal(8, 0, 60)
    private val lunch = Meal(15, 50, 90)
    private val dinner = Meal(19, 30, 90)

    @Test
    fun addKeepsMealsInTimeOrder() {
        var meals = MealPlan.add(emptyList(), dinner, 6).meals
        meals = MealPlan.add(meals, breakfast, 6).meals
        meals = MealPlan.add(meals, lunch, 6).meals
        assertEquals(listOf(breakfast, lunch, dinner), meals)
    }

    @Test
    fun addRefusesTheSameTimeTwice() {
        val result = MealPlan.add(listOf(breakfast), Meal(8, 0, 150), 6)
        assertEquals(listOf(breakfast), result.meals)
        assertEquals("There's already a meal at 08:00.", result.error)
    }

    @Test
    fun addStopsAtTheMealLimitFromSettings() {
        val result = MealPlan.add(listOf(breakfast, dinner), lunch, 2)
        assertEquals(2, result.meals.size)
        assertEquals("Your limit is 2 meals a day. You can change it in Settings.", result.error)
        // Never more than the feeder can hold, even with a higher limit
        val six = (1..6).map { Meal(it, 0, 50) }
        assertTrue(MealPlan.add(six, Meal(12, 0, 50), 10).error != null)
    }

    @Test
    fun removeTakesOutOneMeal() {
        assertEquals(listOf(breakfast, dinner), MealPlan.remove(listOf(breakfast, lunch, dinner), 1))
    }

    @Test
    fun nextMealAndThen() {
        val meals = listOf(breakfast, lunch, dinner)
        // 12:00: next 15:50, then 19:30
        val noon = MealPlan.next(meals, 12 * 60)!!
        assertEquals(lunch, noon.meal)
        assertEquals(false, noon.tomorrow)
        assertEquals(dinner, noon.then)
        // 17:00: dinner is the last one today, nothing after it
        val evening = MealPlan.next(meals, 17 * 60)!!
        assertEquals(dinner, evening.meal)
        assertEquals(null, evening.then)
        // At 08:00 exactly the feeder is giving breakfast: show the next one
        assertEquals(lunch, MealPlan.next(meals, 8 * 60)!!.meal)
    }

    @Test
    fun afterTheLastMealItIsTomorrowsFirst() {
        val late = MealPlan.next(listOf(breakfast, dinner), 21 * 60)!!
        assertEquals(breakfast, late.meal)
        assertEquals(true, late.tomorrow)
        assertEquals(null, late.then)
        assertEquals(null, MealPlan.next(emptyList(), 600))
    }

    @Test
    fun textRoundTrip() {
        val text = MealPlan.toText(listOf(dinner, breakfast))
        assertEquals("08:00,60;19:30,90", text)
        assertEquals(listOf(breakfast, dinner), MealPlan.fromText(text))
        assertEquals(emptyList<Meal>(), MealPlan.fromText(""))
        assertEquals(emptyList<Meal>(), MealPlan.fromText(null))
        // Wrong parts are skipped
        assertEquals(listOf(breakfast), MealPlan.fromText("08:00,60;25:00,90;09:00,7;10:00,501;junk"))
    }

    @Test
    fun labels() {
        assertEquals("08:00 60 g", breakfast.chipText)
        assertEquals("19:30 90 g", dinner.chipText)
        assertEquals("3 of 4 meals a day", MealPlan.countText(3, 4))
        assertEquals(
            listOf(mapOf("hour" to 8, "minute" to 0, "targetGrams" to 60), mapOf("hour" to 19, "minute" to 30, "targetGrams" to 90)),
            MealPlan.toFirebase(listOf(dinner, breakfast))
        )
    }

    // ---------- ABF-4: grams ----------

    @Test
    fun oldPortionMealsAreSkipped() {
        // Saved before grams: "08:00,1" = small. The feeder refuses it, so the app drops it too.
        assertEquals(emptyList<Meal>(), MealPlan.fromText("08:00,1;19:30,2"))
    }

    @Test
    fun gramsFromWhatTheOwnerTyped() {
        assertEquals(120, MealPlan.gramsFromInput(" 120 "))
        assertEquals(null, MealPlan.gramsFromInput("9"))
        assertEquals(null, MealPlan.gramsFromInput("501"))
        assertEquals(null, MealPlan.gramsFromInput("abc"))
        assertEquals(null, MealPlan.gramsFromInput(null))
    }

    @Test
    fun foodPerDayIsAllTheMeals() {
        assertEquals(240, MealPlan.gramsPerDay(listOf(breakfast, lunch, dinner)))
    }

    @Test
    fun shareDailyGivesEveryMealTheSameAmount() {
        val shared = MealPlan.shareDaily(listOf(dinner, breakfast), 130)!!
        assertEquals(listOf(Meal(8, 0, 65), Meal(19, 30, 65)), shared)
        assertEquals(null, MealPlan.shareDaily(emptyList(), 130))                 // no meals
        assertEquals(null, MealPlan.shareDaily(listOf(breakfast, dinner), 15))    // 7.5 g each: too small
    }
}
