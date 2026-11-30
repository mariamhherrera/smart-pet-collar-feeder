package com.example.pettracker

import com.example.pettracker.feeder.MealApproval
import com.example.pettracker.feeder.MealPlan.Meal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** ABF-2: the portion never changes without the owner's approval. */
class MealApprovalTest {

    private val meals = listOf(Meal(8, 0, 60), Meal(19, 30, 60))      // 120 g a day now

    @Test
    fun cardShowsBothAmounts() {                     // ABF-2.1
        val card = MealApproval.card(meals, 130, null)!!
        assertEquals(130, card.suggestedPerDay)
        assertEquals(120, card.currentPerDay)
        assertEquals(65, card.suggestedPerMeal)
        assertEquals("Suggested: 130 g a day (65 g × 2 meals)", card.suggestedText)
        assertEquals("Now: 120 g a day", card.currentText)
    }

    @Test
    fun portionStaysTheSameUntilApprove() {          // ABF-2.3
        MealApproval.card(meals, 130, null)
        assertEquals(120, meals.sumOf { it.grams })   // showing the card changes nothing
    }

    @Test
    fun approveUsesTheNewAmountForTheNextMeals() {   // ABF-2.2 / ABF-2.3
        val approved = MealApproval.approve(meals, 130)!!
        assertEquals(listOf(Meal(8, 0, 65), Meal(19, 30, 65)), approved)
    }

    @Test
    fun keepCurrentHidesThatSuggestion() {
        assertNull(MealApproval.card(meals, 130, keptSuggestion = 130))
        // A new, different suggestion is shown again
        assertEquals(140, MealApproval.card(meals, 140, keptSuggestion = 130)!!.suggestedPerDay)
    }

    @Test
    fun noCardWhenThereIsNothingToAsk() {
        assertNull(MealApproval.card(meals, null, null))           // no suggestion yet (ABF-4.2)
        assertNull(MealApproval.card(emptyList(), 130, null))      // no meals
        assertNull(MealApproval.card(meals, 123, null))            // only 3 g more
        assertNull(MealApproval.card(meals, 1200, null))           // 600 g a meal: too much
    }

    // ---------- Feed now: one meal, automatically ----------

    @Test
    fun feedNowGivesThePerMealTileAmount() {
        // 436 kcal / 3.5 kcal/g / 2 meals = 62 g (same as the orange Per meal tile)
        assertEquals(62, MealApproval.feedNowGrams(436, 0.0, 3.5, meals, 4, null))
        // No meals yet: divided by the meal limit from Settings (436 / 3.5 / 4 = 31 g)
        assertEquals(31, MealApproval.feedNowGrams(436, 0.0, 3.5, emptyList(), 4, null))
    }

    @Test
    fun feedNowWithoutFoodLabelUsesTheScheduledMeal() {
        assertEquals(60, MealApproval.feedNowGrams(436, 0.0, 0.0, meals, 4, null))
        assertNull(MealApproval.feedNowGrams(436, 0.0, 0.0, emptyList(), 4, null))
        assertEquals("Gives one meal: 62 g", MealApproval.feedNowText(62))
    }

    @Test
    fun feedNowNeverGivesAnAmountTheFeederRefuses() {
        // 4000 kcal / 3.5 / 2 = 571 g: too much, so it falls back to the scheduled 60 g
        assertEquals(60, MealApproval.feedNowGrams(4000, 0.0, 3.5, meals, 4, null))
    }

    // ---------- Amount from the vet ----------

    @Test
    fun vetAmountComesFirst() {
        // Vet says 150 g a day, 2 meals: 75 g each, even though the estimate is 62 g
        assertEquals(75, MealApproval.feedNowGrams(436, 0.0, 3.5, meals, 4, 150))
        // No meals yet: shared by the meal limit (150 / 3 = 50 g)
        assertEquals(50, MealApproval.feedNowGrams(436, 0.0, 3.5, emptyList(), 3, 150))
    }

    @Test
    fun vetAmountThatCantBeSharedFallsBack() {
        // 15 g a day for 2 meals = 7.5 g each, too small for the feeder: use the estimate
        assertEquals(62, MealApproval.feedNowGrams(436, 0.0, 3.5, meals, 4, 15))
    }

    @Test
    fun vetAmountFromWhatTheOwnerTyped() {
        assertEquals(150, MealApproval.vetGramsFromInput(" 150 "))
        assertNull(MealApproval.vetGramsFromInput("9"))
        assertNull(MealApproval.vetGramsFromInput("3001"))
        assertNull(MealApproval.vetGramsFromInput("lots"))
        assertEquals(75, MealApproval.perMealFromDaily(150, 2))
        assertNull(MealApproval.perMealFromDaily(1200, 2))       // 600 g a meal
    }

    // ---------- SIM-1.3 fix in Feed now ----------

    @Test
    fun feedNowFollowsActivityButStaysInsideTenPercent() {
        // Charlie at +10% (3.9 kcal/g, 2 meals): 66 g, not 67 g (which would be +10.7%)
        assertEquals(66, MealApproval.feedNowGrams(472, 0.10, 3.9, meals, 4, null))
        assertEquals(55, MealApproval.feedNowGrams(472, -0.10, 3.9, meals, 4, null))
    }

    // ---------- Adding or removing a meal time shares the day again ----------

    @Test
    fun addingAMealSharesTheSameDay() {
        // 1 meal of 130 g, add a 2nd (typed 130 g): no estimate, so the same 130 g a day in 2
        val twoMeals = listOf(Meal(8, 0, 130), Meal(18, 0, 130))
        assertEquals(listOf(Meal(8, 0, 65), Meal(18, 0, 65)),
            MealApproval.reshare(twoMeals, 130, null, 0.0, 0.0, null))
    }

    @Test
    fun removingAMealSharesTheSameDay() {
        val oneLeft = listOf(Meal(8, 0, 65))
        assertEquals(listOf(Meal(8, 0, 130)), MealApproval.reshare(oneLeft, 130, null, 0.0, 0.0, null))
    }

    @Test
    fun reshareUsesTheEstimateOrTheVet() {
        val two = listOf(Meal(8, 0, 130), Meal(18, 0, 130))
        // Charlie 472 kcal, 3.36 kcal/g: 70 g each (the Per meal tile)
        assertEquals(70, MealApproval.reshare(two, 130, 472, 0.0, 3.36, null).first().grams)
        // Vet says 150 g a day: 75 g each
        assertEquals(75, MealApproval.reshare(two, 130, 472, 0.0, 3.36, 150).first().grams)
    }

    @Test
    fun firstMealStaysAsTyped() {
        val first = listOf(Meal(8, 0, 90))
        assertEquals(first, MealApproval.reshare(first, 0, null, 0.0, 0.0, null))
    }
}
