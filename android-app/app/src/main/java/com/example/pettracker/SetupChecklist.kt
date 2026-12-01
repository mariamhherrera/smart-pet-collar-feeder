package com.example.pettracker

/**
 * Home: "Get started" checklist for owners who skipped part of the first setup.
 *   1. Add your pet   2. Pair the collar   3. Pair the feeder   4. Set a meal schedule
 * Each step done gets a check. The card goes away by itself when all 4 are done,
 * or when the owner taps "Hide".
 * Plain Kotlin (no Android), so it is unit tested.
 */
object SetupChecklist {

    enum class Step(val title: String, val hint: String) {
        PET("Add your pet", "Name, kind, weight and age"),
        COLLAR("Pair the collar", "See activity, sleep and location"),
        FEEDER("Pair the feeder", "Feed now and meal history"),
        SCHEDULE("Set a meal schedule", "Meal times and grams per meal"),
    }

    data class State(val pet: Boolean, val collar: Boolean, val feeder: Boolean, val schedule: Boolean) {
        fun isDone(step: Step): Boolean = when (step) {
            Step.PET -> pet
            Step.COLLAR -> collar
            Step.FEEDER -> feeder
            Step.SCHEDULE -> schedule
        }
    }

    @JvmStatic
    fun doneCount(state: State): Int = Step.values().count { state.isDone(it) }

    @JvmStatic
    fun isComplete(state: State): Boolean = doneCount(state) == Step.values().size

    /** The first step not done yet (shown a little bolder), or null when all are done. */
    @JvmStatic
    fun nextStep(state: State): Step? = Step.values().firstOrNull { !state.isDone(it) }

    /** "2 of 4 done" */
    @JvmStatic
    fun progressText(state: State): String = "${doneCount(state)} of ${Step.values().size} done"

    /** Show the card only while something is left to do and the owner has not hidden it. */
    @JvmStatic
    fun shouldShow(state: State, hidden: Boolean): Boolean = !hidden && !isComplete(state)
}
