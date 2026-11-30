package com.example.pettracker

/**
 * Home greeting that changes with the time of day, plus one friendly line from real data:
 *   Morning (5 AM to noon):      "Good morning"   + last night's sleep
 *   Afternoon (noon to 6 PM):    "Good afternoon" + active minutes today (walking + running)
 *   Evening (6 PM to 5 AM):      "Good evening"   + meals today
 * Plain Kotlin (no Android), so it is tested in GreetingTest.
 */
object Greeting {

    enum class Part { MORNING, AFTERNOON, EVENING }

    fun partOfDay(hour: Int): Part = when (hour) {
        in 5..11 -> Part.MORNING
        in 12..17 -> Part.AFTERNOON
        else -> Part.EVENING
    }

    fun hello(part: Part): String = when (part) {
        Part.MORNING -> "Good morning"
        Part.AFTERNOON -> "Good afternoon"
        Part.EVENING -> "Good evening"
    }

    /**
     * [pet]: the pet's name, null if no profile yet.
     * [sleepMinutes]: last night's sleep, null if the collar has not sent it.
     */
    fun line(part: Part, pet: String?, sleepMinutes: Long?, activeMinutes: Long,
             mealsToday: Int, mealLimit: Int): String {
        if (pet == null) return "Add your pet in the profile (top right)"
        return when (part) {
            Part.MORNING ->
                if (sleepMinutes != null && sleepMinutes > 0) "$pet slept ${SleepNights.hoursText(sleepMinutes)} last night"
                else "Have a great day with $pet"
            Part.AFTERNOON ->
                if (activeMinutes > 0) "$pet has been active $activeMinutes min today"
                else "$pet is taking it easy today"
            Part.EVENING -> "$pet had $mealsToday of $mealLimit meals today"
        }
    }
}
