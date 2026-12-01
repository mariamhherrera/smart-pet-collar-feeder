package com.example.pettracker

import android.content.Context
import com.example.pettracker.feeder.MealPlan
import com.example.pettracker.feeder.ScheduleStorage
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.FirebaseDatabase

/**
 * The phone keeps copies of an account's data (settings, calorie content, meals, feeder and collar
 * info) so pages open fast. They were not tied to an account: a new account on the same phone
 * showed the other account's feeder and calorie content.
 *
 * Now the phone remembers whose copies it has. When a different account logs in (or signs up),
 * the copies are emptied, then refilled from that account's Firebase data (settings and meals).
 * Appearance (dark mode) and the top bar date stay: they belong to the phone, not the account.
 */
object AccountData {

    private const val OWNER_FILE = "account_owner"
    private const val KEY_UID = "uid"

    /** The phone's copies of one account's data (SharedPreferences file names). */
    private val perAccountFiles = listOf(
        "feeding_schedule", "food_level", "collar_link", "pet_widget", "activity_card",
        "goal_ring", "pet_alerts", "meal_alerts"
    )

    /** True when the copies on this phone belong to another account (or to nobody known yet). */
    @JvmStatic
    fun isDifferentAccount(lastUid: String?, uid: String): Boolean = lastUid != uid

    /** Call after login or sign up, before opening Home. [onDone] runs once the account's data is back. */
    @JvmStatic
    fun useAccount(context: Context, uid: String, onDone: () -> Unit = {}) {
        val app = context.applicationContext
        val owner = app.getSharedPreferences(OWNER_FILE, Context.MODE_PRIVATE)
        if (!isDifferentAccount(owner.getString(KEY_UID, null), uid)) { onDone(); return }

        clearCopies(app)
        owner.edit().putString(KEY_UID, uid).apply()
        restoreFromCloud(app, uid, onDone)
    }

    /** Empties every copy, except the phone's own choices (dark mode, date in the top bar). */
    private fun clearCopies(app: Context) {
        for (file in perAccountFiles) app.getSharedPreferences(file, Context.MODE_PRIVATE).edit().clear().apply()
        val settings = SettingsStorage(app)
        val appearance = settings.appearance
        val showDate = settings.showDateInTopBar
        app.getSharedPreferences("pet_settings", Context.MODE_PRIVATE).edit().clear().apply()
        settings.appearance = appearance
        settings.showDateInTopBar = showDate
    }

    /** Refills the settings and the meals from owners/<uid>/settings and feeder/schedule/meals. */
    private fun restoreFromCloud(app: Context, uid: String, onDone: () -> Unit) {
        val root = FirebaseDatabase.getInstance().reference.child("owners").child(uid)
        var waiting = 2
        fun oneDone() { if (--waiting == 0) onDone() }

        root.child("settings").get()
            .addOnSuccessListener { applySettings(SettingsStorage(app), it); oneDone() }
            .addOnFailureListener { oneDone() }
        root.child("feeder").child("schedule").child("meals").get()
            .addOnSuccessListener { snapshot ->
                val meals = snapshot.children.mapNotNull { meal(it) }
                if (meals.isNotEmpty()) ScheduleStorage(app).saveMeals(MealPlan.sorted(meals))
                oneDone()
            }
            .addOnFailureListener { oneDone() }
    }

    private fun applySettings(settings: SettingsStorage, s: DataSnapshot) {
        if (!s.exists()) return
        number(s, "mealLimit")?.let { settings.mealLimit = it.toInt() }
        number(s, "lowFoodPercent")?.let { settings.lowFoodPercent = it.toInt() }
        number(s, "safeRadiusMeters")?.let { settings.safeRadius = it.toInt() }
        (s.child("lessActiveAlerts").value as? Boolean)?.let { settings.lessActiveAlerts = it }
        (s.child("safeZoneAlerts").value as? Boolean)?.let { settings.safeZoneAlerts = it }
        number(s, "kcalPerGram")?.let { settings.kcalPerGram = it.toDouble() }
        number(s, "vetGramsPerDay")?.let { settings.vetGramsPerDay = it.toInt() }
        val lat = number(s, "homeLatitude")
        val lon = number(s, "homeLongitude")
        if (lat != null && lon != null) settings.setHome(lat.toDouble(), lon.toDouble())
    }

    private fun meal(s: DataSnapshot): MealPlan.Meal? {
        val hour = number(s, "hour")?.toInt() ?: return null
        val minute = number(s, "minute")?.toInt() ?: return null
        val grams = number(s, "targetGrams")?.toInt() ?: return null
        if (hour !in 0..23 || minute !in 0..59 || !MealPlan.gramsAreValid(grams)) return null
        return MealPlan.Meal(hour, minute, grams)
    }

    private fun number(s: DataSnapshot, key: String): Number? = s.child(key).value as? Number
}
