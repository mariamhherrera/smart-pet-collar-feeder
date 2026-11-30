package com.example.pettracker

/**
 * ABF-4.1: the kcal per cup written on the food bag's label.
 * Typed in Settings, saved on the phone and in Firebase (settings/kcalPerCup).
 * ABF-4.2 uses it to turn the daily calories into grams per meal.
 */
object FoodLabel {

    const val NOT_SET = 0
    const val MIN_KCAL_PER_CUP = 100     // dry pet food is usually 300 to 600 kcal per cup
    const val MAX_KCAL_PER_CUP = 1000

    /**
     * What the owner typed in the box.
     * Empty = NOT_SET (allowed). A number from 100 to 1000 = that number. Anything else = null (error).
     */
    fun parseKcalPerCup(typed: String): Int? {
        val text = typed.trim()
        if (text.isEmpty()) return NOT_SET
        val kcal = text.toIntOrNull() ?: return null
        return if (kcal in MIN_KCAL_PER_CUP..MAX_KCAL_PER_CUP) kcal else null
    }

    /** What to show in the box: empty when not set. */
    fun boxText(kcalPerCup: Int): String = if (kcalPerCup == NOT_SET) "" else kcalPerCup.toString()

    const val ERROR = "Enter the kcal per cup from the food label (100 to 1000), or leave it empty."
}
