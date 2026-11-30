package com.example.pettracker

import kotlin.math.roundToInt

/**
 * ABF-4.1: the kcal per gram of the food, from the food bag's label.
 * Typed in Settings, saved on the phone and in Firebase (settings/kcalPerGram).
 * ABF-4.2 uses it to turn the daily calories into grams per meal.
 *
 * Labels often show kcal/kg: divide by 1000 (3500 kcal/kg = 3.5 kcal/g).
 * Dry food is usually 3 to 4.5 kcal/g, wet food about 1 kcal/g.
 */
object FoodLabel {

    const val NOT_SET = 0.0
    const val MIN_KCAL_PER_GRAM = 0.5
    const val MAX_KCAL_PER_GRAM = 6.0

    /**
     * What the owner typed in the box. "3.5" and "3,5" both work.
     * Empty = NOT_SET (allowed). A number from 0.5 to 6 = that number (2 decimals). Anything else = null (error).
     */
    fun parseKcalPerGram(typed: String): Double? {
        val text = typed.trim().replace(',', '.')
        if (text.isEmpty()) return NOT_SET
        val kcal = text.toDoubleOrNull() ?: return null
        if (!kcal.isFinite() || kcal < MIN_KCAL_PER_GRAM || kcal > MAX_KCAL_PER_GRAM) return null
        return (kcal * 100).roundToInt() / 100.0
    }

    /** What to show in the box: empty when not set, "3.5" (not "3.50"). */
    fun boxText(kcalPerGram: Double): String {
        if (kcalPerGram == NOT_SET) return ""
        val text = "%.2f".format(java.util.Locale.US, kcalPerGram)
        return text.trimEnd('0').trimEnd('.')
    }

    const val ERROR = "Enter the kcal per gram from the food label (0.5 to 6, like 3.5), or leave it empty."
}
