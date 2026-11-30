package com.example.pettracker

/**
 * Which pictures to show for the pet: dog or cat, from the Species in the pet profile.
 * No species yet (or anything else) = dog pictures.
 * The "Hi, Locky!" card keeps its cat-and-dog picture for everyone.
 *
 * Used by the Activity card on Home (scene + pet) and "Activity now" on the Collar page
 * (small symbol, and the sleepy pet while waiting for the collar).
 */
object PetPictures {

    /** True when the pet profile says Cat. */
    fun isCat(species: String?): Boolean = species.equals("Cat", ignoreCase = true)

    /** Small symbol after the activity word on the Collar page. Null when there is no activity yet. */
    fun symbol(activity: String?, cat: Boolean): Int? = when (activity) {
        "resting" -> if (cat) R.drawable.ic_cat_resting else R.drawable.ic_dog_resting
        "walking" -> if (cat) R.drawable.ic_cat_walking else R.drawable.ic_dog_walking
        "running" -> if (cat) R.drawable.ic_cat_running else R.drawable.ic_dog_running
        else -> null
    }

    /** The pet drawing on the Home Activity card (asleep, walking or running). */
    fun pet(activity: String?, cat: Boolean): Int? = when (activity) {
        "resting" -> if (cat) R.drawable.ill_cat_resting else R.drawable.ill_dog_resting
        "walking" -> if (cat) R.drawable.ill_cat_walking else R.drawable.ill_dog_walking
        "running" -> if (cat) R.drawable.ill_cat_running else R.drawable.ill_dog_running
        else -> null
    }

    /** The background behind it: cozy cushion, park (dog) or garden fence (cat), playground. */
    fun scene(activity: String?, cat: Boolean): Int? = when (activity) {
        "resting" -> R.drawable.scene_act_rest
        "walking" -> if (cat) R.drawable.scene_act_walk_cat else R.drawable.scene_act_walk_dog
        "running" -> R.drawable.scene_act_run
        else -> null
    }

    /** Sleepy pet shown on the Collar page while waiting for the collar. */
    fun sleepy(cat: Boolean): Int = if (cat) R.drawable.ill_sleepy_cat else R.drawable.ill_sleepy_dog
}
