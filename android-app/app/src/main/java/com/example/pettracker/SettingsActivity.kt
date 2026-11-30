package com.example.pettracker

import android.content.Context
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.RadioGroup
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.google.firebase.auth.FirebaseAuth

/**
 * UI-8 Settings page.
 *  - UI-8.1 layout: meals per day, food calories (ABF-4.1), low food alert, less active alert, safe zone (COL-6), account.
 *  - UI-8.2 save: on the phone (SettingsStorage) and a copy in Firebase (settings).
 *  - UI-8.3 the meal limit is checked by Feed Now on Home and on the Feeder page.
 * Log out moved here from Home.
 */
class SettingsActivity : Activity() {

    // Dark mode: use Light / Dark from Settings > Appearance (or follow the phone)
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        Appearance.apply(this, newBase)
    }

    private val auth = FirebaseAuth.getInstance()
    private lateinit var settings: SettingsStorage
    private lateinit var textMealLimit: TextView
    private var mealLimit = SettingsStorage.DEFAULT_MEAL_LIMIT

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (auth.currentUser == null) {
            returnToLogin()
            return
        }
        setContentView(R.layout.activity_settings)
        BottomNav.setUp(this, BottomNav.SETTINGS)
        settings = SettingsStorage(this)

        // Dark mode: Light / Dark / Same as phone. Changes right away (the page redraws itself).
        val appearanceGroup = findViewById<RadioGroup>(R.id.appearanceGroup)
        appearanceGroup.check(when (settings.appearance) {
            Appearance.LIGHT -> R.id.appearanceLight
            Appearance.DARK -> R.id.appearanceDark
            else -> R.id.appearanceSystem
        })
        appearanceGroup.setOnCheckedChangeListener { _, checkedId ->
            settings.appearance = when (checkedId) {
                R.id.appearanceLight -> Appearance.LIGHT
                R.id.appearanceDark -> Appearance.DARK
                else -> Appearance.SYSTEM
            }
            recreate()
        }

        // Meals per day: - and + buttons, 1 to 6
        textMealLimit = findViewById(R.id.textMealLimit)
        mealLimit = chosenMealLimit()
        showMealLimit()
        showNextMealLimit()
        // UI-8.3: show the limit the feeder really uses (Firebase), in case this phone's copy is old
        MealLimitSync.pull(this) {
            mealLimit = chosenMealLimit()
            showMealLimit()
            showNextMealLimit()
        }
        findViewById<Button>(R.id.buttonMealLimitMinus).setOnClickListener {
            if (mealLimit > 1) mealLimit--
            showMealLimit()
        }
        findViewById<Button>(R.id.buttonMealLimitPlus).setOnClickListener {
            if (mealLimit < SettingsStorage.MAX_MEAL_LIMIT) mealLimit++
            showMealLimit()
        }

        // ABF-4.1: kcal per gram from the food label
        val editKcalPerGram = findViewById<EditText>(R.id.editKcalPerGram)
        editKcalPerGram.setText(FoodLabel.boxText(settings.kcalPerGram))

        // Show the saved alert settings
        val lowFoodGroup = findViewById<RadioGroup>(R.id.lowFoodGroup)
        lowFoodGroup.check(
            when (settings.lowFoodPercent) {
                10 -> R.id.lowFood10
                30 -> R.id.lowFood30
                else -> R.id.lowFood20
            }
        )
        val switchLessActive = findViewById<Switch>(R.id.switchLessActive)
        switchLessActive.isChecked = settings.lessActiveAlerts

        // Safe zone (COL-6)
        val radiusGroup = findViewById<RadioGroup>(R.id.safeRadiusGroup)
        radiusGroup.check(
            when (settings.safeRadius) {
                50 -> R.id.radius50
                200 -> R.id.radius200
                else -> R.id.radius100
            }
        )
        val switchSafeZone = findViewById<Switch>(R.id.switchSafeZone)
        switchSafeZone.isChecked = settings.safeZoneAlerts
        showHome()
        findViewById<Button>(R.id.buttonSetHome).setOnClickListener { setHomeFromCollar() }

        findViewById<Button>(R.id.buttonSaveSettings).setOnClickListener {
            save(editKcalPerGram, lowFoodGroup, switchLessActive, radiusGroup, switchSafeZone)
        }

        // Account
        findViewById<TextView>(R.id.textAccountEmail).text =
            "Logged in as ${auth.currentUser?.email ?: "unknown"}"
        findViewById<Button>(R.id.buttonLogout).setOnClickListener {
            auth.signOut()
            Toast.makeText(this, "Logged out successfully", Toast.LENGTH_SHORT).show()
            returnToLogin()
        }
    }

    private fun showMealLimit() {
        textMealLimit.text = mealLimit.toString()
    }

    /** The limit the owner picked: the one waiting for tomorrow if there is one, otherwise today's. */
    private fun chosenMealLimit(): Int =
        if (settings.nextMealLimit > 0) settings.nextMealLimit else settings.mealLimit

    /** UI-8.3: "Today stays at 6 meals (already given). 3 from tomorrow." under the Save button. */
    private fun showNextMealLimit() {
        if (settings.nextMealLimit > 0) {
            findViewById<TextView>(R.id.textSettingsSaved).text =
                "Today stays at ${settings.mealLimit} meals (already given). ${settings.nextMealLimit} per day from tomorrow."
        }
    }

    /** "Not set yet" or the saved home coordinates. */
    private fun showHome() {
        val lat = settings.homeLatitude
        val lon = settings.homeLongitude
        findViewById<TextView>(R.id.textHomeSet).text =
            if (lat == null || lon == null) "Not set yet. Put the collar at home (outside or near a window), then tap the button."
            else "Set (%.5f, %.5f)".format(lat, lon)
    }

    /** COL-6: saves the collar's current GPS position as home. */
    private fun setHomeFromCollar() {
        val uid = auth.currentUser?.uid ?: return
        val collarId = CollarLink(this, uid).collarId ?: run {
            Toast.makeText(this, "No collar linked. Pair it in the pet profile first.", Toast.LENGTH_LONG).show()
            return
        }
        PetCloudRepository(uid, collarId).loadLatestCollar(
            onValue = { row ->
                runOnUiThread {
                    val reading = CollarReading.fromMap(row)
                    if (reading == null || !reading.hasLocation()) {
                        Toast.makeText(this, "The collar has no GPS position yet. Try outside or near a window.",
                            Toast.LENGTH_LONG).show()
                    } else {
                        settings.setHome(reading.latitude!!, reading.longitude!!)
                        showHome()
                        Toast.makeText(this, "Home saved. Tap Save settings to keep a copy online.", Toast.LENGTH_LONG).show()
                    }
                }
            },
            onError = { message -> runOnUiThread { Toast.makeText(this, "Firebase error: $message", Toast.LENGTH_LONG).show() } }
        )
    }

    /** UI-8.2: save on the phone first (works offline), then a copy in Firebase. */
    private fun save(editKcalPerGram: EditText, lowFoodGroup: RadioGroup, switchLessActive: Switch,
                     radiusGroup: RadioGroup, switchSafeZone: Switch) {
        val saved = findViewById<TextView>(R.id.textSettingsSaved)
        // ABF-4.1: check the kcal per gram first. If it is wrong, nothing is saved.
        val kcalPerGram = FoodLabel.parseKcalPerGram(editKcalPerGram.text.toString())
        if (kcalPerGram == null) {
            editKcalPerGram.error = FoodLabel.ERROR
            saved.text = FoodLabel.ERROR
            return
        }
        settings.kcalPerGram = kcalPerGram
        settings.lowFoodPercent = when (lowFoodGroup.checkedRadioButtonId) {
            R.id.lowFood10 -> 10
            R.id.lowFood30 -> 30
            else -> 20
        }
        settings.lessActiveAlerts = switchLessActive.isChecked
        settings.safeRadius = when (radiusGroup.checkedRadioButtonId) {
            R.id.radius50 -> 50
            R.id.radius200 -> 200
            else -> 100
        }
        settings.safeZoneAlerts = switchSafeZone.isChecked

        saved.text = "Saving…"
        // UI-8.3: raising the meal limit works now; lowering it under today's meals starts tomorrow
        MealLimitSync.change(this, mealLimit) { plan ->
            val limitNote = if (plan.tomorrow != null)
                " Your pet already had more than ${plan.tomorrow} meals today, so the limit of ${plan.tomorrow} starts tomorrow."
            else ""
            saved.text = "Saved on this phone.$limitNote"
            val uid = auth.currentUser?.uid ?: return@change
            PetCloudRepository(uid).saveSettings(settings.toMap()) { error ->
                runOnUiThread {
                    saved.text = (if (error == null) "Settings saved." else "Saved on this phone only ($error).") + limitNote
                }
            }
        }
    }

    private fun returnToLogin() {
        val intent = Intent(this, MainActivity::class.java)
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        startActivity(intent)
        finish()
    }
}
