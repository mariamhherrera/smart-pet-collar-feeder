package com.example.pettracker

import android.animation.ObjectAnimator
import android.content.Context
import android.app.Activity
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.content.res.ColorStateList
import android.view.HapticFeedbackConstants
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioGroup
import android.widget.TextView
import com.example.pettracker.bluetooth.BluetoothLink
import com.example.pettracker.bluetooth.ClassicBluetoothConnector
import com.example.pettracker.bluetooth.FeederMessage
import com.example.pettracker.bluetooth.FeederReply
import com.example.pettracker.bluetooth.LinkConfig
import com.example.pettracker.bluetooth.LinkListener
import com.example.pettracker.bluetooth.LinkState
import com.example.pettracker.feeder.ScheduleActivity
import com.example.pettracker.feeder.MealApproval
import com.example.pettracker.feeder.MealPlan
import com.example.pettracker.feeder.ScheduleStorage
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.ValueEventListener
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import java.util.concurrent.Executors

class HomeActivity : Activity() {

    private var shownAppearance: String? = null   // the look Home was drawn with

    // Dark mode: use Light / Dark from Settings > Appearance (or follow the phone)
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        Appearance.apply(this, newBase)
    }

    private lateinit var auth: FirebaseAuth
    private lateinit var database: DatabaseHelper
    private lateinit var textConnection: TextView
    private lateinit var textActivity: TextView
    private var cloud: PetCloudRepository? = null
    private var collarListener: ValueEventListener? = null
    private var feedingListener: ValueEventListener? = null
    private var feederStatusListener: ValueEventListener? = null
    private var lastFeederStatus: Map<String, Any>? = null
    private var collarId: String? = null   // the collar linked to the pet (COM-4)
    private var feederPaired: Boolean? = null   // Get started checklist: null until Firebase answers
    private var resumed = false

    // Collar online check: the collar sends every 5 seconds, so 30 seconds of silence = offline
    private var lastCollarReadingTime = 0L
    private var lastBattery: Int? = null   // COM-5.2: newest battery % from the collar
    private val clockHandler = Handler(Looper.getMainLooper())
    private val refreshCollarStatus = object : Runnable {
        override fun run() {
            showCollarOnline()
            showFeederOnline()   // COM-3.3: turns Offline when the feeder stops writing
            showLocationAndAlerts()
            clockHandler.postDelayed(this, 10_000L)
        }
    }

    // UI-8.3: meals given today, from the feeding history in Firebase
    private var mealsToday = 0
    private var lastNightSleepMinutes: Long? = null   // greeting: last night's sleep (COL-10)
    private var activeMinutesToday = 0L               // greeting: walking + running today (COL-2.3)
    private var lastLocation: CollarReading? = null // newest reading that had a GPS position

    // Activity card: dog or cat pictures (pet profile Species), and the newest activity from the collar
    private var petIsCat = false
    private var lastActivity: String? = null
    private var lastStepsPerSecond: Double? = null

    // Today's goal ring: the collar's totals for the days before today, for the streak (GoalStreak)
    private var goalDays: Map<String, Map<*, *>> = emptyMap()
    private var goalDaysLoaded = false
    private var lastStreak: Int? = null               // for the widgets, once the earlier days are loaded

    // Home-screen widgets: the Location box's words and look, as shown on Home
    private var widgetPlace = "No GPS signal"
    private var widgetPlaceLook = PetWidgets.PLACE_UNKNOWN
    private val goalDayIds = intArrayOf(R.id.goalDay0, R.id.goalDay1, R.id.goalDay2, R.id.goalDay3,
        R.id.goalDay4, R.id.goalDay5, R.id.goalDay6)

    // Feeder (FD-2.1): one Bluetooth link to PetFeeder_ESP32
    private var feederLink: BluetoothLink? = null
    private var feederConnected = false
    private var feederConnectionNumber = 0 // goes up for every new connection, to ignore messages from old ones
    private val feederSender = Executors.newSingleThreadExecutor() // sending can block, so not on the main thread
    private lateinit var textFeeder: TextView
    private lateinit var buttonFeedNow: Button

    private lateinit var swipeRefresh: SwipeRefreshLayout   // pull down to refresh
    private lateinit var feedAmountText: TextView   // "Gives one meal: 62 g" (same as the Feeder page)
    private lateinit var textMealsToday: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        auth = FirebaseAuth.getInstance()
        database = DatabaseHelper(this)

        if (auth.currentUser == null) {
            returnToLogin()
            return
        }

        setContentView(R.layout.activity_home)
        shownAppearance = SettingsStorage(this).appearance
        PetNotifications.askPermission(this) // COM-6.1: Android 13+ asks once for notifications

        // Location and Next meal boxes: cut the scene drawings to the round corners
        findViewById<View>(R.id.cardLocation).clipToOutline = true
        findViewById<View>(R.id.cardNextMeal).clipToOutline = true
        findViewById<View>(R.id.cardActivity).clipToOutline = true
        findViewById<View>(R.id.cardGoal).clipToOutline = true
        findViewById<View>(R.id.imageGoalPet).setOnClickListener { wigglePet() }   // tap the happy pet

        // Pencil on the Next meal box: opens the meal schedule
        findViewById<View>(R.id.buttonSchedule).setOnClickListener {
            startActivity(Intent(this, ScheduleActivity::class.java))
        }

        textConnection = findViewById(R.id.textConnection)
        textActivity = findViewById(R.id.textActivity)
        textFeeder = findViewById(R.id.textFeeder)
        textMealsToday = findViewById(R.id.textMealsToday)
        buttonFeedNow = findViewById(R.id.buttonFeedNow)
        feedAmountText = findViewById(R.id.textHomeFeedAmount)
        buttonFeedNow.setOnClickListener {
            Haptics.tap(buttonFeedNow)
            sendFeedNowToCloud()
        }

        // UI-3.3: bottom bar and profile icon. Pet profile opens from the icon, Log out is in
        // Settings, and "Search for collar" (Bluetooth backup) is on the Collar page.
        BottomNav.setUp(this, BottomNav.HOME)
        findViewById<View>(R.id.topBarStatus).visibility = View.VISIBLE   // live status pills: Home only

        // Shortcut from the Next meal card to the feeding schedule
        findViewById<Button>(R.id.buttonSeeHistory).setOnClickListener {
            startActivity(Intent(this, FeedingHistoryActivity::class.java))
        }

        // Pull down to refresh, like Gmail or Instagram
        swipeRefresh = findViewById(R.id.swipeRefreshHome)
        swipeRefresh.setColorSchemeColors(getColor(R.color.primary))
        swipeRefresh.setProgressBackgroundColorSchemeColor(getColor(R.color.surface))
        swipeRefresh.setOnRefreshListener {
            Haptics.tap(swipeRefresh)
            refreshHome()
        }

        // Get started checklist: "Hide" keeps it hidden for this account on this phone
        findViewById<View>(R.id.buttonSetupHide).setOnClickListener {
            val uid = auth.currentUser?.uid ?: return@setOnClickListener
            getSharedPreferences(SETUP_PREFS, MODE_PRIVATE).edit().putBoolean("hidden_$uid", true).apply()
            showSetupChecklist()
        }

        showPetInformation()
    }

    /**
     * Pull down on Home: reload the pet profile, the meal limit, the paired collar and
     * the live collar, feeder and meal data. The spinner stops when the collar check
     * answers, or after 4 seconds if there is no internet.
     */
    private fun refreshHome() {
        val user = auth.currentUser ?: return
        showPetInformation()
        MealLimitSync.pull(this) { showMealsToday() }
        detachCloudListeners()
        attachCloudListeners()
        CollarLink(this, user.uid).refresh { id ->
            runOnUiThread {
                if (resumed && id != collarId) {
                    detachCloudListeners()
                    attachCloudListeners()
                }
                // Keep the spinner a moment so the refresh is visible even on fast internet
                swipeRefresh.postDelayed({ swipeRefresh.isRefreshing = false }, 500)
            }
        }
        swipeRefresh.postDelayed({ swipeRefresh.isRefreshing = false }, 4000)
    }

    override fun onResume() {
        super.onResume()

        // Dark mode changed in Settings while Home was open underneath: redraw Home in the new look
        if (shownAppearance != null && shownAppearance != SettingsStorage(this).appearance) {
            recreate()
            return
        }

        if (!::auth.isInitialized) return

        if (auth.currentUser == null) {
            returnToLogin()
            return
        }

        BottomNav.showTitle(this, BottomNav.HOME)   // the date may have been turned on/off in Settings
        showPetInformation()
        // UI-8.3: same meal limit as the feeder and the other pages (from Firebase)
        MealLimitSync.pull(this) { showMealsToday() }
        resumed = true
        attachCloudListeners()
        // The link may have changed on another phone: if so, listen to the new collar
        val uid = auth.currentUser!!.uid
        CollarLink(this, uid).refresh { id ->
            runOnUiThread {
                if (resumed && id != collarId) {
                    detachCloudListeners()
                    attachCloudListeners()
                }
                showSetupChecklist()
            }
        }
        // Get started checklist: is a feeder paired with this account?
        FeederLink(uid).load { feederId ->
            runOnUiThread { feederPaired = feederId != null; showSetupChecklist() }
        }
        showSetupChecklist()
        clockHandler.post(refreshCollarStatus)
        if (hasBluetoothPermissions()) startFeeder() // Bluetooth backup for Feed Now
    }

    /** True if Bluetooth may be used. The Collar page asks for it; Home only checks. */
    private fun hasBluetoothPermissions(): Boolean {
        return if (android.os.Build.VERSION.SDK_INT >= 31) {
            checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) == android.content.pm.PackageManager.PERMISSION_GRANTED
        } else {
            checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED
        }
    }

    override fun onPause() {
        super.onPause()
        resumed = false
        detachCloudListeners()
        clockHandler.removeCallbacks(refreshCollarStatus)
        stopFeeder()
    }

    override fun onDestroy() {
        super.onDestroy()
        feederSender.shutdown()
    }

    // ---------- Feeder (FD-2.1) ----------

    /** Starts connecting to the feeder in the background. */
    private fun startFeeder() {
        if (feederLink != null || !hasBluetoothPermissions()) return
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null || !adapter.isEnabled) return // Firebase still works without it
        val connector = ClassicBluetoothConnector(this, adapter, FeederMessage.DEVICE_NAME)
        feederConnectionNumber++
        // No silence timeout: the feeder only talks when it answers a command
        feederLink = BluetoothLink(connector, LinkConfig(), feederListener(feederConnectionNumber))
            .also { it.start() }
    }

    /** Disconnects from the feeder. A link can only be started once, so a new one is made next time. */
    private fun stopFeeder() {
        feederLink?.stop()
        feederLink = null
        feederConnected = false
        feederConnectionNumber++ // from now on, messages from the old connection are ignored
    }

    /** Called only when the Firebase Feed Now write fails: sends Feed Now by Bluetooth instead. */
    private fun feedNow(grams: Int) {
        val link = feederLink ?: run {
            setFeedNowEnabled(true)
            showFeederStatus("Could not reach the feeder (Firebase and Bluetooth backup are off)", false)
            return
        }
        setFeedNowEnabled(false)              // one tap = one command, no double taps
        showFeederStatus("Firebase unavailable · sending by Bluetooth backup…", true)

        feederSender.execute {
            val sent = link.send(FeederMessage.feedCommand(grams))
            runOnUiThread {
                if (!sent) showFeederStatus("Could not reach the feeder", false)
                // Same 3 seconds as the feeder's cooldown, then the button works again
                buttonFeedNow.postDelayed({ setFeedNowEnabled(true) }, FEED_LOCK_MS)
            }
        }
    }

    // BluetoothLink calls these on its own thread, so every screen change goes through runOnUiThread.
    // [number] is the connection this listener belongs to: messages from an older connection are ignored.
    private fun feederListener(number: Int) = object : LinkListener {
        override fun onState(state: LinkState, deviceName: String?) {
            runOnUiThread {
                if (number != feederConnectionNumber) return@runOnUiThread
                feederConnected = state == LinkState.CONNECTED
                // Firebase sends the schedule now; Bluetooth only gives the feeder its clock and meal limit
                if (feederConnected) sendTimeAndLimit()
            }
        }

        override fun onLine(line: String) {
            runOnUiThread {
                if (number != feederConnectionNumber) return@runOnUiThread
                // Turn the feeder's reply (like "OK FED 1") into a sentence for the owner
                val reply = FeederMessage.parse(line) ?: return@runOnUiThread // not a reply, ignore it
                // Answers to the automatic TIME and SCHEDULE: keep showing "Feeder connected"
                if (reply is FeederReply.TimeSet || reply is FeederReply.ScheduleSaved ||
                    reply is FeederReply.LimitSet) return@runOnUiThread
                val good = reply is FeederReply.Fed || reply is FeederReply.ScheduledFed
                showFeederStatus(FeederMessage.screenText(reply), good)
            }
        }
    }

    /**
     * Over the Bluetooth backup: gives the feeder the current time and the meal limit (UI-8.3).
     * The feeder forgets the time when it restarts, and needs the limit for scheduled meals.
     */
    private fun sendTimeAndLimit() {
        val link = feederLink ?: return
        val limit = FeederMessage.limitCommand(SettingsStorage(this).mealLimit)
        feederSender.execute {
            link.send(FeederMessage.timeCommandNow())
            link.send(limit)
        }
    }

    /** Turns Feed Now on or off. The teal button looks the same either way, so it is faded when off. */
    private fun setFeedNowEnabled(enabled: Boolean) {
        buttonFeedNow.isEnabled = enabled
        buttonFeedNow.alpha = if (enabled) 1f else 0.5f
    }

    private fun showFeederStatus(message: String, good: Boolean) {
        textFeeder.text = message
        textFeeder.setTextColor(if (good) getColor(R.color.good) else getColor(R.color.bad))
    }

    private companion object {
        private const val LOOK_PLAIN = 0   // Location box: white, no scene
        private const val LOOK_HOME = 1    // cozy house
        private const val LOOK_AWAY = 2    // nature

        const val FEED_LOCK_MS = 3_000L
        const val SETUP_PREFS = "setup_checklist"   // Get started checklist: "Hide" per account
        const val FEEDINGS_TO_LOAD = 20
    }

    private fun showPetInformation() {
        val user = auth.currentUser ?: return
        val profile = database.getPetProfile(user.uid)
        showPetKind(profile?.species)

        findViewById<TextView>(R.id.textPetName).text =
            profile?.name?.let { "Hi, $it!" } ?: "Add your pet"
        showGreeting()

        // Same pet on every phone of this account: use the online profile if another phone changed it
        PetProfileSync.sync(this, user.uid) { synced ->
            runOnUiThread {
                if (!isFinishing && synced != null && synced.name != profile?.name) {
                    findViewById<TextView>(R.id.textPetName).text = "Hi, ${synced.name}!"
                    showGreeting()
                    BottomNav.showPetInitial(this, synced.name)
                }
                if (!isFinishing && synced != null) showPetKind(synced.species)
                if (!isFinishing) showSetupChecklist()
            }
        }

        showNextMeal()
        showMealsToday()
        feedAmountText.text = MealApproval.feedNowText(feedNowGrams())
    }

    /**
     * Next meal card: the next of the meals saved on the Feeder page (FD-1.3), with its grams.
     * "then 19:30" when another meal comes later today. After the last meal: tomorrow's first one.
     */
    private fun showNextMeal() {
        val textNextMeal = findViewById<TextView>(R.id.textNextMeal)
        val textNextPortion = findViewById<TextView>(R.id.textNextPortion)
        val now = Calendar.getInstance()
        // FD-1.3: the next of the meals saved on the Feeder page (after the last one: tomorrow's first)
        val next = MealPlan.next(ScheduleStorage(this).meals,
            now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE))

        if (next == null) {
            textNextMeal.text = "Not set"
            textNextPortion.text = "Set a schedule"
            updateWidgets()
            return
        }

        textNextMeal.text = next.meal.timeText          // always 24-hour, like the rest of the app
        val grams = MealPlan.gramsText(next.meal.grams)  // ABF-4
        // One short line under the time: "120 g · then 19:30", or "Tomorrow · 120 g" after the last meal
        val then = next.then
        textNextPortion.text = when {
            next.tomorrow -> "Tomorrow · $grams"
            then != null -> "$grams · then ${then.timeText}"
            else -> grams
        }
        updateWidgets()
    }

    /** Feed now gives one meal: the same grams as the Per meal tile on the Feeder page. */
    private fun feedNowGrams(): Int? {
        val profile = auth.currentUser?.uid?.let { database.getPetProfile(it) }
        val settings = SettingsStorage(this)
        // Same amount as the Feeder page: this week's activity (ABF-3), inside ±10% (SIM-1.3)
        val meals = ScheduleStorage(this).meals
        val chosen = if (settings.nextMealLimit > 0) settings.nextMealLimit else settings.mealLimit
        return MealApproval.feedNowGrams(DailyCalories.forProfile(profile), ScheduleStorage(this).activityChange,
            settings.kcalPerGram,
            meals, maxOf(chosen, meals.size), settings.vetGramsPerDay)
    }

    /** UI-8.3: "1 of 3 meals today", using the limit from Settings. */
    private fun showMealsToday() {
        val limit = SettingsStorage(this).mealLimit
        // UI-8.3: a warning once the limit is reached (the feeder skips scheduled meals too)
        val reached = !MealLimit.canFeed(mealsToday, limit)
        textMealsToday.text = if (reached) "Limit reached ($mealsToday of $limit)" else "$mealsToday of $limit meals today"
        textMealsToday.setTextColor(if (reached) getColor(R.color.bad) else getColor(R.color.text_secondary))
        showGreeting()
    }

    /**
     * Greeting card: "Good morning / afternoon / evening" with a sun, cloud or moon and its own colour,
     * plus one line from real data (Greeting.kt). Only shows data the app already has.
     */
    private fun showGreeting() {
        val part = Greeting.partOfDay(Calendar.getInstance().get(Calendar.HOUR_OF_DAY))
        val pet = findViewById<TextView>(R.id.textPetName).text.toString()
            .removePrefix("Hi, ").removeSuffix("!").takeIf { it != "Add your pet" }

        val (cardColor, icon, textColor) = when (part) {
            Greeting.Part.MORNING -> Triple(R.color.hero, R.drawable.ic_sun_dots, R.color.greeting_morning)
            Greeting.Part.AFTERNOON -> Triple(R.color.hero_afternoon, R.drawable.ic_cloud_sun, R.color.greeting_afternoon)
            Greeting.Part.EVENING -> Triple(R.color.hero_evening, R.drawable.ic_moon_filled, R.color.greeting_evening)
        }
        findViewById<View>(R.id.cardHero).backgroundTintList = ColorStateList.valueOf(getColor(cardColor))

        val iconView = findViewById<ImageView>(R.id.iconGreeting)
        iconView.setImageResource(icon)
        iconView.imageTintList = ColorStateList.valueOf(getColor(textColor))

        val hello = findViewById<TextView>(R.id.textWelcome)
        hello.text = Greeting.hello(part)
        hello.setTextColor(getColor(textColor))

        findViewById<TextView>(R.id.textGreetingLine).text = Greeting.line(
            part, pet, lastNightSleepMinutes, activeMinutesToday, mealsToday, SettingsStorage(this).mealLimit)
    }

    /** Collar tile: online if a reading came in the last 30 seconds. */
    /** Feeder tile. COM-3.3: online only if the feeder wrote its status in the last 90 s. */
    private fun showFeederOnline() {
        showTopStatus()
        showNextMeal()   // FD-1.3: moves on to the next meal once a meal time has passed
        val status = lastFeederStatus
        val text = findViewById<TextView>(R.id.textFeederConnection)
        val connected = FeederStatus.isOnline(status, System.currentTimeMillis())
        text.text = when {
            status == null -> "Waiting for the feeder"
            connected -> "Online"
            else -> "Offline"
        }
        text.setTextColor(
            when {
                status == null -> getColor(R.color.text_secondary)
                connected -> getColor(R.color.good)
                else -> getColor(R.color.bad)
            }
        )
    }

    private fun showCollarOnline() {
        showTopStatus()
        val batteryRow = findViewById<View>(R.id.rowBatteryHome)
        if (collarId == null) {
            textConnection.text = "No collar paired"
            textConnection.setTextColor(getColor(R.color.text_secondary))
            batteryRow.visibility = View.GONE
            return
        }
        if (lastCollarReadingTime == 0L) {
            textConnection.text = "Waiting for the collar"
            textConnection.setTextColor(getColor(R.color.text_secondary))
            batteryRow.visibility = View.GONE
            return
        }
        val online = System.currentTimeMillis() - lastCollarReadingTime < 30_000L
        textConnection.text = if (online) "Online" else "Offline since " + clock(lastCollarReadingTime)
        textConnection.setTextColor(if (online) getColor(R.color.good) else getColor(R.color.bad))

        // COM-5.2: battery under the status, same number as the Collar page, now as a little icon
        val percent = lastBattery
        batteryRow.visibility = if (percent != null) View.VISIBLE else View.GONE
        if (percent != null) {
            val icon = findViewById<BatteryIconView>(R.id.batteryHome)
            icon.percent = percent
            val text = findViewById<TextView>(R.id.textBatteryHome)
            text.text = "$percent%"
            text.setTextColor(icon.color)
        }
    }


    /**
     * Top bar on Home: two live pills with a coloured dot.
     * Collar: "Collar 61%" (green) / "Collar offline" (red) / "No collar" or "Collar waiting" (grey).
     * Feeder: "Feeder online" (green) / "Feeder offline" (red) / "Feeder waiting" (grey).
     */
    private fun showTopStatus() {
        val collar = findViewById<TextView>(R.id.topBarCollarStatus) ?: return
        val feeder = findViewById<TextView>(R.id.topBarFeederStatus) ?: return
        val now = System.currentTimeMillis()

        val collarSeen = collarId != null && lastCollarReadingTime != 0L
        val collarOnline = collarSeen && now - lastCollarReadingTime < 30_000L
        collar.text = when {
            collarId == null -> "No collar"
            !collarSeen -> "Collar waiting"
            collarOnline -> lastBattery?.let { "Collar $it%" } ?: "Collar online"
            else -> "Collar offline"
        }
        setStatusDot(collar, when { collarOnline -> R.color.good; collarSeen -> R.color.bad; else -> R.color.text_muted })

        val status = lastFeederStatus
        val feederOnline = FeederStatus.isOnline(status, now)
        feeder.text = when {
            status == null -> "Feeder waiting"
            feederOnline -> "Feeder online"
            else -> "Feeder offline"
        }
        setStatusDot(feeder, when { status == null -> R.color.text_muted; feederOnline -> R.color.good; else -> R.color.bad })
    }

    private fun setStatusDot(pill: TextView, color: Int) {
        pill.compoundDrawablesRelative[0]?.mutate()?.setTint(getColor(color))
    }

    /** "4:05 PM" for today, or "Nov 10, 2026, 4:05 PM" for another day. */
    private fun clock(time: Long): String {
        val timeText = TimeText.format(Date(time))     // always 24-hour
        return if (MealLimit.startOfDay(time) == MealLimit.startOfDay(System.currentTimeMillis())) timeText
        else DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(time)) + ", " + timeText
    }

    private fun attachCloudListeners() {
        if (collarListener != null || feedingListener != null) return
        val uid = auth.currentUser?.uid ?: return
        collarId = CollarLink(this, uid).collarId
        lastCollarReadingTime = 0L
        lastBattery = null
        val cloud = PetCloudRepository(uid, collarId)
        this.cloud = cloud
        SafeZoneWatcher.start(this, uid, collarId) // COL-13.1: notification when the pet leaves the safe zone
        CollarAlertWatcher.start(this, uid, collarId) // COM-6.2: low battery and offline notifications

        if (collarId == null) {
            showCollarOnline()
            showActivityPlain("No collar paired", "Pair it in the pet profile (top right)")
        }

        // Today's goal: the days before today, for the streak and the 7 day circles
        goalDaysLoaded = false
        showGoal()
        val earlier = GoalStreak.daysBefore(System.currentTimeMillis(), GoalStreak.DAYS_TO_LOAD)
        cloud.loadCollarDays(earlier.last(), earlier.first(),
            onValue = { days -> runOnUiThread { goalDays = days; goalDaysLoaded = true; showGoal() } },
            onError = { }
        )

        // Greeting: last night's sleep (the collar saves it under this morning's date)
        val todayKey = HistoryRange.dayKey(System.currentTimeMillis())
        cloud.loadCollarDays(todayKey, todayKey,
            onValue = { days -> runOnUiThread { lastNightSleepMinutes = SleepNights.sleepMinutes(days[todayKey]); showGreeting() } },
            onError = { }
        )

        // Collar: newest reading (activity, location), also saved in the history (UI-6.1)
        collarListener = cloud.listenToLatestCollar(
            onValue = { row ->
                runOnUiThread {
                    val reading = CollarReading.fromMap(row) ?: return@runOnUiThread
                    lastCollarReadingTime = if (reading.timeMillis > 0) reading.timeMillis else System.currentTimeMillis()
                    if (reading.battery != null) lastBattery = reading.battery
                    val today = reading.secondsToday(HistoryRange.dayKey(System.currentTimeMillis()))
                    activeMinutesToday = (today[1] + today[2]) / 60   // walking + running
                    showCollarOnline()
                    showGreeting()
                    showGoal()
                    cloud.saveReadingToHistory(reading)

                    // COL-2.2: Resting / Walking / Running ("Measuring…" for the first 4 seconds)
                    showActivityCard(reading.activity, reading.stepsPerSecond)
                    if (reading.hasLocation()) lastLocation = reading
                    showLocationAndAlerts()
                }
            },
            onError = { message -> runOnUiThread { textConnection.text = "Firebase error: $message" } }
        )

        // Feeder: online or offline, once the feeder writes its status to Firebase
        feederStatusListener = cloud.listenToFeederStatus(
            onValue = { status ->
                runOnUiThread {
                    lastFeederStatus = status
                    showFeederOnline()
                }
            },
            onError = { }
        )

        // Feedings: the 3 newest on Home, and today's count for the meal limit (UI-8.3)
        feedingListener = cloud.listenToFeedings(FEEDINGS_TO_LOAD,
            onValue = { rows ->
                runOnUiThread {
                    mealsToday = MealLimit.mealsToday(rows)
                    showMealsToday()
                    showLastMeal(rows)
                }
            },
            onError = { message -> runOnUiThread { textFeeder.text = "Firebase feed history error: $message" } }
        )
    }

    /**
     * Location card (COL-6) and the alert box at the top of Home.
     * Alerts: the pet left the safe zone (if turned on in Settings), or the collar went offline.
     */
    private fun showLocationAndAlerts() {
        val settings = SettingsStorage(this)
        val note = findViewById<TextView>(R.id.textHomeLocationNote)
        val spot = lastLocation
        var outside = false

        when (SafeZone.status(spot, settings.homeLatitude, settings.homeLongitude, settings.safeRadius)) {
            SafeZone.Status.NO_GPS -> {
                showLocationLook(LOOK_PLAIN, "No GPS signal")
                note.text = "Try near a window"
                widgetPlace = "No GPS signal"; widgetPlaceLook = PetWidgets.PLACE_UNKNOWN
            }
            SafeZone.Status.NO_HOME -> {
                // COL-9.4: "Found" only when the collar really sent a position (same as the Collar page)
                showLocationLook(LOOK_PLAIN, if (spot != null) "Found" else "No GPS signal")
                note.text = if (spot != null) "Set home in Settings" else "Try near a window"
                widgetPlace = if (spot != null) "Found" else "No GPS signal"; widgetPlaceLook = PetWidgets.PLACE_UNKNOWN
            }
            else -> {
                val meters = SafeZone.distanceMeters(settings.homeLatitude!!, settings.homeLongitude!!,
                    spot!!.latitude!!, spot.longitude!!)
                outside = meters > settings.safeRadius
                if (outside) showLocationLook(LOOK_AWAY, "Out exploring")
                else showLocationLook(LOOK_HOME, "Home, safe")
                widgetPlace = if (outside) "Out exploring" else "Home, safe"
                widgetPlaceLook = if (outside) PetWidgets.PLACE_AWAY else PetWidgets.PLACE_HOME
                note.text = SafeZone.formatDistance(meters) + " from home"
            }
        }

        // Alert box: only shown when something needs the owner's attention
        val alerts = mutableListOf<String>()
        val petName = findViewById<TextView>(R.id.textPetName).text.toString()
            .removePrefix("Hi, ").removeSuffix("!").takeIf { it != "Add your pet" } ?: "Your pet"
        if (outside && settings.safeZoneAlerts) alerts.add("$petName left the safe zone. Check the Collar page.")
        if (lastCollarReadingTime > 0 && System.currentTimeMillis() - lastCollarReadingTime > 30_000L)
            alerts.add("The collar is offline since " + clock(lastCollarReadingTime).removeSuffix(".") + ".")
        val alertBox = findViewById<TextView>(R.id.textAlert)
        alertBox.text = alerts.joinToString("\n")
        alertBox.visibility = if (alerts.isEmpty()) android.view.View.GONE else android.view.View.VISIBLE
        updateWidgets()
    }

    /** Dog or cat pictures, from the Species in the pet profile. Redraws the Activity card if it changed. */
    private fun showPetKind(species: String?) {
        val cat = PetPictures.isCat(species)
        if (cat == petIsCat) return
        petIsCat = cat
        if (lastActivity != null) showActivityCard(lastActivity, lastStepsPerSecond)
        showGoal()   // 30 min goal and the happy cat for a cat
    }

    /**
     * Today's goal card: a ring of today's active minutes (walking + running) against the
     * daily goal (60 min for a dog, 30 for a cat), the streak and the last 7 days (GoalStreak).
     * Goal reached: the happy pet in the ring, and confetti + a wiggle once a day.
     */
    private fun showGoal() {
        val card = findViewById<View>(R.id.cardGoal)
        if (collarId == null) { card.visibility = View.GONE; return }
        card.visibility = View.VISIBLE

        val now = System.currentTimeMillis()
        val goal = GoalStreak.goalMinutes(petIsCat)
        val minutes = activeMinutesToday
        val closed = minutes >= goal
        val pet = findViewById<TextView>(R.id.textPetName).text.toString()
            .removePrefix("Hi, ").removeSuffix("!").takeIf { it.isNotBlank() && it != "Add your pet" }

        findViewById<GoalRingView>(R.id.ringGoal).setProgress(minutes.toFloat() / goal)
        findViewById<View>(R.id.layoutGoalNumbers).visibility = if (closed) View.GONE else View.VISIBLE
        findViewById<TextView>(R.id.textGoalMinutes).text = minutes.toString()
        findViewById<TextView>(R.id.textGoalOf).text = "of $goal min"
        findViewById<ImageView>(R.id.imageGoalPet).apply {
            setImageResource(if (petIsCat) R.drawable.ill_happy_cat else R.drawable.ill_happy_dog)
            visibility = if (closed) View.VISIBLE else View.GONE
        }
        findViewById<TextView>(R.id.textGoalTitle).text = GoalStreak.title(minutes, goal)
        findViewById<TextView>(R.id.textGoalLine).text = GoalStreak.line(minutes, goal, pet, petIsCat)

        // Streak and day circles: only once the earlier days are loaded (no "new streak" flash)
        val streakView = findViewById<TextView>(R.id.textGoalStreak)
        streakView.visibility = if (goalDaysLoaded) View.VISIBLE else View.INVISIBLE
        val streak = GoalStreak.streak(goalDays, GoalStreak.daysBefore(now, GoalStreak.DAYS_TO_LOAD), goal, minutes)
        lastStreak = if (goalDaysLoaded) streak else null
        streakView.text = GoalStreak.streakText(streak)
        streakView.backgroundTintList = ColorStateList.valueOf(getColor(if (streak > 0) R.color.streak_bg else R.color.streak_new_bg))
        streakView.setTextColor(getColor(if (streak > 0) R.color.streak_text else R.color.text_secondary))
        showGoalWeek(GoalStreak.week(goalDays, now, goal, minutes))
        card.contentDescription = "Today's goal: $minutes of $goal active minutes. " +
            GoalStreak.title(minutes, goal) + ". " + if (goalDaysLoaded) GoalStreak.streakText(streak) else ""

        // Celebrate once a day, the first time the goal is seen reached
        val todayKey = HistoryRange.dayKey(now)
        val saved = getSharedPreferences("goal_ring", MODE_PRIVATE)
        if (closed && saved.getString("celebrated", null) != todayKey) {
            saved.edit().putString("celebrated", todayKey).apply()
            card.post {
                findViewById<ConfettiView>(R.id.confettiGoal).burst()
                wigglePet()
            }
        }
        updateWidgets()
    }

    /** The 7 day circles: teal = goal met, outline = today (not yet), grey = missed. */
    /**
     * Get started checklist (SetupChecklist): add the pet, pair the collar, pair the feeder,
     * set a meal schedule. Done steps get a check; tap a step that is not done to open its page.
     * Hidden once all 4 are done, after "Hide", and until we know whether a feeder is paired.
     */
    private fun showSetupChecklist() {
        val card = findViewById<View>(R.id.cardSetup)
        val uid = auth.currentUser?.uid ?: return
        val feeder = feederPaired
        if (feeder == null) { card.visibility = View.GONE; return }

        val state = SetupChecklist.State(
            pet = database.getPetProfile(uid) != null,
            collar = collarId != null,
            feeder = feeder,
            schedule = ScheduleStorage(this).meals.isNotEmpty()
        )
        val hidden = getSharedPreferences(SETUP_PREFS, MODE_PRIVATE).getBoolean("hidden_$uid", false)
        if (!SetupChecklist.shouldShow(state, hidden)) { card.visibility = View.GONE; return }
        card.visibility = View.VISIBLE

        findViewById<TextView>(R.id.textSetupProgress).text = SetupChecklist.progressText(state)
        findViewById<ProgressBar>(R.id.progressSetup).progress = SetupChecklist.doneCount(state)

        val list = findViewById<LinearLayout>(R.id.layoutSetupSteps)
        list.removeAllViews()
        val next = SetupChecklist.nextStep(state)
        for (step in SetupChecklist.Step.values()) {
            val done = state.isDone(step)
            val row = layoutInflater.inflate(R.layout.item_setup_step, list, false)
            val status = row.findViewById<ImageView>(R.id.imageStepStatus)
            status.setBackgroundResource(if (done) R.drawable.bg_step_done else R.drawable.bg_step_todo)
            if (done) status.setImageResource(R.drawable.ic_check) else status.setImageDrawable(null)
            val title = row.findViewById<TextView>(R.id.textStepTitle)
            title.text = step.title
            title.alpha = if (done) 0.55f else 1f
            if (step == next) title.setTextColor(getColor(R.color.primary))   // the step to do now
            row.findViewById<TextView>(R.id.textStepHint).text = if (done) "Done" else step.hint
            row.findViewById<View>(R.id.imageStepGo).visibility = if (done) View.INVISIBLE else View.VISIBLE
            if (done) row.isClickable = false else row.setOnClickListener { openSetupStep(step) }
            row.contentDescription = step.title + if (done) ", done" else ""
            list.addView(row)
        }
    }

    private fun openSetupStep(step: SetupChecklist.Step) {
        val page = when (step) {
            SetupChecklist.Step.PET -> ProfileActivity::class.java
            SetupChecklist.Step.COLLAR -> PairCollarActivity::class.java
            SetupChecklist.Step.FEEDER -> PairFeederActivity::class.java
            SetupChecklist.Step.SCHEDULE -> ScheduleActivity::class.java
        }
        startActivity(Intent(this, page))
    }


    private fun showGoalWeek(dots: List<GoalStreak.Dot>) {
        dots.forEachIndexed { i, dot ->
            val view = findViewById<TextView>(goalDayIds[i])
            view.text = dot.letter
            when {
                dot.met -> {
                    view.setBackgroundResource(R.drawable.bg_goal_dot)
                    view.backgroundTintList = ColorStateList.valueOf(getColor(R.color.primary))
                    view.setTextColor(getColor(R.color.on_primary))
                }
                dot.today -> {
                    view.setBackgroundResource(R.drawable.bg_goal_dot_today)
                    view.backgroundTintList = null
                    view.setTextColor(getColor(R.color.text_secondary))
                }
                else -> {
                    view.setBackgroundResource(R.drawable.bg_goal_dot)
                    view.backgroundTintList = ColorStateList.valueOf(getColor(R.color.goal_dot_empty))
                    view.setTextColor(getColor(R.color.text_secondary))
                }
            }
        }
    }

    /** The happy pet in the goal ring wiggles and hearts float up (tap it, or when the goal is reached). */
    private fun wigglePet() {
        val pet = findViewById<View>(R.id.imageGoalPet)
        if (pet.visibility != View.VISIBLE) return
        pet.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        pet.pivotX = pet.width / 2f
        pet.pivotY = pet.height * 0.9f
        ObjectAnimator.ofFloat(pet, View.ROTATION, 0f, -14f, 11f, -8f, 5f, 0f).setDuration(700).start()
        pet.animate().scaleX(1.08f).scaleY(1.08f).setDuration(150)
            .withEndAction { pet.animate().scaleX(1f).scaleY(1f).setDuration(250).start() }
            .start()
        findViewById<HeartsView>(R.id.heartsGoal).burst()
    }

    /**
     * COL-2.2 Activity card: a little scene with the pet asleep, walking or running
     * (dog or cat, PetPictures), the word, a friendly line from ActivityLine
     * ("Chilling since 18:15", "Out for a stroll · 12 min", "Zoomies! · 3 min") and a steps/s pill.
     */
    private fun showActivityCard(activity: String?, stepsPerSecond: Double?) {
        val scene = PetPictures.scene(activity, petIsCat)
        val pet = PetPictures.pet(activity, petIsCat)
        val label = when (activity) {
            "resting" -> "Resting"
            "walking" -> "Walking"
            "running" -> "Running"
            else -> null
        }
        if (scene == null || pet == null || label == null) {
            // The collar needs its first 4 seconds to know
            showActivityPlain("Measuring…", "Updated " + clock(lastCollarReadingTime))
            return
        }
        lastActivity = activity
        lastStepsPerSecond = stepsPerSecond

        // When did this activity start? Saved, so it is still right after the app is closed and opened.
        val now = if (lastCollarReadingTime > 0) lastCollarReadingTime else System.currentTimeMillis()
        val saved = getSharedPreferences("activity_card", MODE_PRIVATE)
        val since = ActivityLine.since(saved.getString("activity", null), saved.getLong("since", 0L), activity!!, now)
        saved.edit().putString("activity", activity).putLong("since", since).apply()

        val color = getColor(when (activity) {
            "resting" -> R.color.resting
            "walking" -> R.color.primary
            else -> R.color.accent
        })
        findViewById<ImageView>(R.id.imageActivityScene).apply { setImageResource(scene); visibility = View.VISIBLE }
        findViewById<ImageView>(R.id.imageActivityPet).apply { setImageResource(pet); visibility = View.VISIBLE }
        textActivity.text = label
        findViewById<TextView>(R.id.textActivityTime).text =
            ActivityLine.text(activity, petIsCat, since, now) { TimeText.format(it) }
        findViewById<TextView>(R.id.textActivityPace).apply {
            visibility = if (stepsPerSecond != null) View.VISIBLE else View.GONE
            text = stepsPerSecond?.let { "%.1f steps/s".format(it) } ?: ""
            setTextColor(color)
        }
        findViewById<View>(R.id.cardActivity).contentDescription =
            "Activity now: $label. " + findViewById<TextView>(R.id.textActivityTime).text
        updateWidgets()
    }

    /**
     * Home-screen widgets: saves what Home shows right now (pet, activity, battery, goal, streak,
     * location, next meal). PetWidgets redraws the widgets only when something changed.
     */
    private fun updateWidgets() {
        val card = getSharedPreferences("activity_card", MODE_PRIVATE)
        val pet = findViewById<TextView>(R.id.textPetName).text.toString()
            .removePrefix("Hi, ").removeSuffix("!").takeIf { it.isNotBlank() && it != "Add your pet" }
        PetWidgets.save(this, PetWidgets.Snapshot(
            hasCollar = collarId != null,
            pet = pet,
            cat = petIsCat,
            activity = lastActivity,
            since = if (lastActivity != null && card.getString("activity", null) == lastActivity) card.getLong("since", 0L) else 0L,
            battery = lastBattery,
            minutes = activeMinutesToday,
            streak = lastStreak,
            place = widgetPlace,
            placeLook = widgetPlaceLook,
            nextMeal = findViewById<TextView>(R.id.textNextMeal).text.toString()
        ))
    }

    /** Activity card with no scene: "No collar paired" or "Measuring…". */
    private fun showActivityPlain(title: String, detail: String) {
        findViewById<View>(R.id.imageActivityScene).visibility = View.GONE
        findViewById<View>(R.id.imageActivityPet).visibility = View.GONE
        findViewById<View>(R.id.textActivityPace).visibility = View.GONE
        textActivity.text = title
        findViewById<TextView>(R.id.textActivityTime).text = detail
        findViewById<View>(R.id.cardActivity).contentDescription = "Activity now: $title. $detail"
    }

    /**
     * The Location box's look: the scene behind it, its border, and the pill's icon, words and colour.
     * LOOK_HOME = cozy house + green house icon + "Home, safe", LOOK_AWAY = nature + rose paw icon + "Out exploring",
     * LOOK_PLAIN = white box (no GPS yet, or home not set).
     */
    private fun showLocationLook(look: Int, words: String) {
        val box = findViewById<View>(R.id.cardLocation)
        val scene = findViewById<ImageView>(R.id.imageLocationScene)
        val icon = findViewById<ImageView>(R.id.iconLocationPill)
        val place = findViewById<TextView>(R.id.textHomeLocation)

        val color = when (look) {
            LOOK_HOME -> getColor(R.color.good)
            LOOK_AWAY -> getColor(R.color.rose)
            else -> getColor(R.color.text_primary)
        }
        place.text = words
        place.setTextColor(getColor(R.color.text_primary))   // words always black, easy to read
        icon.setColorFilter(color)                            // the icon keeps the green / rose colour
        icon.setImageResource(when (look) {
            LOOK_HOME -> R.drawable.ic_home
            LOOK_AWAY -> R.drawable.ic_pets
            else -> R.drawable.ic_location_on
        })

        scene.visibility = if (look == LOOK_PLAIN) View.GONE else View.VISIBLE
        if (look == LOOK_HOME) scene.setImageResource(R.drawable.scene_home)
        if (look == LOOK_AWAY) scene.setImageResource(R.drawable.scene_nature)
        box.foreground = getDrawable(when (look) {
            LOOK_HOME -> R.drawable.fg_scene_border_home
            LOOK_AWAY -> R.drawable.fg_scene_border_nature
            else -> R.drawable.fg_scene_border_plain
        })
    }

    private fun detachCloudListeners() {
        collarListener?.let { cloud?.removeCollarListener(it) }
        feedingListener?.let { cloud?.removeFeedingsListener(FEEDINGS_TO_LOAD, it) }
        feederStatusListener?.let { cloud?.removeFeederStatusListener(it) }
        collarListener = null
        feedingListener = null
        feederStatusListener = null
        cloud = null
    }

    private fun sendFeedNowToCloud() {
        // ABF-4: one meal, automatically
        val grams = feedNowGrams()
        if (grams == null) {
            textFeeder.text = "Set the amount on the Feeder page first"
            textFeeder.setTextColor(getColor(R.color.bad))
            Haptics.error(buttonFeedNow)
            return
        }
        // UI-8.3: stop at the daily meal limit from Settings
        val limit = SettingsStorage(this).mealLimit
        if (!MealLimit.canFeed(mealsToday, limit)) {
            textFeeder.text = "Daily limit reached ($mealsToday of $limit meals). You can change it in Settings."
            textFeeder.setTextColor(getColor(R.color.bad))
            Haptics.error(buttonFeedNow)
            return
        }
        textFeeder.setTextColor(getColor(R.color.text_secondary))

        setFeedNowEnabled(false)
        textFeeder.text = "Sending Feed Now…"
        cloud?.createFeedNow(grams) { _, error ->
            runOnUiThread {
                if (error != null) {
                    cloud?.addAlert("command_error", error)
                    if (feederConnected) feedNow(grams) else {
                        setFeedNowEnabled(true)
                        showFeederStatus("Could not send Feed Now: $error. Bluetooth backup is off.", false)
                        Haptics.error(buttonFeedNow)
                    }
                } else {
                    // Same 3 seconds as the feeder's cooldown, so one tap = one meal
                    buttonFeedNow.postDelayed({ setFeedNowEnabled(true) }, FEED_LOCK_MS)
                    textFeeder.text = "Feed Now sent. Waiting for the feeder to confirm."
                    playFeedAnimation()
                }
            }
        } ?: run {
            if (feederConnected) feedNow(grams) else {
                setFeedNowEnabled(true)
                showFeederStatus("Firebase is not connected and Bluetooth backup is off.", false)
                Haptics.error(buttonFeedNow)
            }
        }
    }

    /**
     * Last meal card: the newest feeding ("63 g", "Today 6:02 p.m. · Given"),
     * or the empty bowl when there is none yet.
     */
    private fun showLastMeal(rows: List<Map<String, Any>>) {
        val now = System.currentTimeMillis()
        val meal = FeedingHistory.fromRows(rows, now).firstOrNull()
        val bowl = findViewById<View>(R.id.imageLastMealEmpty)
        val title = findViewById<TextView>(R.id.textLastMealTime)
        val detail = findViewById<TextView>(R.id.textLastMealDetail)

        if (meal == null) {
            bowl.visibility = View.VISIBLE
            title.text = "No meals yet"
            detail.text = "Tap Feed now, or set a schedule"
            return
        }
        bowl.visibility = View.GONE
        title.text = FeedingHistory.amountText(meal)                     // ABF-4
        val day = if (MealLimit.startOfDay(meal.time) == MealLimit.startOfDay(now)) "Today"
                  else java.text.SimpleDateFormat("MMM d", java.util.Locale.getDefault()).format(Date(meal.time))
        detail.text = "$day ${clock(meal.time)} · ${FeedingHistory.stateName(meal.state)}"
    }

    /** Feed now was sent: the button bounces, 3 paw prints float up, and the phone gives a "done" buzz. */
    private fun playFeedAnimation() {
        Haptics.success(buttonFeedNow)

        buttonFeedNow.animate().scaleX(0.92f).scaleY(0.92f).setDuration(120).withEndAction {
            buttonFeedNow.animate().scaleX(1.05f).scaleY(1.05f).setDuration(140).withEndAction {
                buttonFeedNow.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
            }.start()
        }.start()

        val rise = -80f * resources.displayMetrics.density
        listOf(R.id.paw1, R.id.paw2, R.id.paw3).forEachIndexed { i, id ->
            val paw = findViewById<View>(id)
            paw.translationY = 0f
            paw.alpha = 0f
            paw.animate().setStartDelay(i * 150L).setDuration(250).alpha(1f).withEndAction {
                paw.animate().setStartDelay(0).setDuration(1000).translationY(rise).alpha(0f).start()
            }.start()
        }
    }

    private fun returnToLogin() {
        val intent = Intent(
            this,
            MainActivity::class.java
        )

        intent.flags =
            Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TASK

        startActivity(intent)
        finish()
    }
}
