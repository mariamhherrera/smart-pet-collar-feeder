package com.example.pettracker

import android.content.Context
import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.content.res.ColorStateList
import android.view.View
import android.view.animation.OvershootInterpolator
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.widget.ImageView
import android.widget.LinearLayout
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.RelativeSizeSpan
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.TextView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.ValueEventListener
import java.util.Date

/**
 * UI-5 Collar vitals page.
 * Main way: the collar sends to Firebase over Wi-Fi (COM-3.2), this page listens to
 * collars/<ID>/latest of the collar linked to the pet (COM-4).
 * Backup: "Connect by Bluetooth" reads the collar directly and writes the readings to Firebase,
 * so Home and History see them the same way.
 * Activity (COL-2.2): resting / walking / running, worked out on the collar every 4 seconds.
 * Today (COL-2.3): minutes of each activity since midnight, counted on the collar.
 * Location and safe zone (COL-6): where the collar is, and whether it is inside the safe zone
 * set in Settings.
 */
class CollarActivity : Activity(), BluetoothSppClient.Listener {

    // Dark mode: use Light / Dark from Settings > Appearance (or follow the phone)
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        Appearance.apply(this, newBase)
    }

    private val auth = FirebaseAuth.getInstance()
    private var cloud: PetCloudRepository? = null
    private var collarListener: ValueEventListener? = null
    private var dayListener: ValueEventListener? = null   // COL-10.3: today's sleep, live
    private var petName = "Your pet"
    private var napPulse: ObjectAnimator? = null
    private var findPulse: ObjectAnimator? = null         // Find my pet button gently "beats" while beeping          // the moon gently "breathes" while napping
    private var collarId: String? = null      // the collar linked to the pet (COM-4)
    private var resumed = false
    private var shownActivity: String? = null  // to "pop" the symbol only when it changes
    private var collarClient: BluetoothSppClient? = null
    private var lastLocation: CollarReading? = null

    private lateinit var textStatus: TextView
    private lateinit var textMotion: TextView

    // The collar sends every 5 seconds, so 30 seconds of silence = offline
    private var lastReadingTime = 0L
    private val clockHandler = Handler(Looper.getMainLooper())
    private val refreshStatus = object : Runnable {
        override fun run() {
            showOnline()
            clockHandler.postDelayed(this, 10_000L)
        }
    }

    private val permissionRequest = 411

    // COL-12.2: Find my pet. The collar stops by itself after 30 s, so the button goes back then too.
    private var finding = false
    private val findOver = Runnable { showFinding(false) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_collar)
        BottomNav.setUp(this, BottomNav.COLLAR)

        textStatus = findViewById(R.id.textCollarStatus)
        textMotion = findViewById(R.id.textCollarMotion)

        // Opens the collar's last position in Google Maps: the app if installed, otherwise the browser.
        // COL-9.4: a Google Maps web link, because some tablets sent the old "geo:" link to other apps (like Zoom).
        findViewById<Button>(R.id.buttonOpenMaps).setOnClickListener {
            val spot = lastLocation ?: return@setOnClickListener
            val place = "${spot.latitude},${spot.longitude}"
            val uri = android.net.Uri.parse("https://www.google.com/maps/search/?api=1&query=$place")
            try {
                startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, uri))
            } catch (e: android.content.ActivityNotFoundException) {
                android.widget.Toast.makeText(this, "No maps app on this phone", android.widget.Toast.LENGTH_SHORT).show()
            }
        }

        // COL-12.2: Find my pet / Stop
        findViewById<Button>(R.id.buttonFindPet).setOnClickListener {
            it.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            val cloud = cloud ?: return@setOnClickListener
            val start = !finding
            showFinding(start)
            cloud.sendFindMyPet(start) { error ->
                if (error != null) runOnUiThread {
                    showFinding(false)
                    android.widget.Toast.makeText(this, "Could not reach the collar: $error",
                        android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }

        // Bluetooth backup, for when the collar has no Wi-Fi
        findViewById<Button>(R.id.buttonSearchCollar).setOnClickListener {
            if (hasBluetoothPermissions()) startBluetoothBackup()
            else requestBluetoothPermissions()
        }
    }

    override fun onResume() {
        super.onResume()
        val user = auth.currentUser ?: return
        resumed = true

        // The phone's copy of the link right away, then check Firebase in case it changed
        val link = CollarLink(this, user.uid)
        listenToCollar(user.uid, link.collarId)
        link.refresh { id ->
            runOnUiThread { if (resumed && id != collarId) listenToCollar(user.uid, id) }
        }
        clockHandler.post(refreshStatus)
        showLocation()
    }

    /** Starts listening to the linked collar (or shows "No collar linked"). */
    private fun listenToCollar(uid: String, id: String?) {
        stopListening()
        collarId = id
        lastReadingTime = 0L
        val cloud = PetCloudRepository(uid, id)
        this.cloud = cloud
        setFindButton(id != null)
        if (id == null) {
            showNoCollar()
            return
        }
        collarListener = cloud.listenToLatestCollar(
            onValue = { row -> runOnUiThread { CollarReading.fromMap(row)?.let { show(it) } } },
            onError = { message -> runOnUiThread { textStatus.text = "Firebase error: $message" } }
        )

        // COL-10.3: last night = today's entry (the collar saves each night under the morning's date).
        // Live: the collar updates today's naps every minute, so the card follows by itself.
        petName = DatabaseHelper(this).getPetProfile(uid)?.name ?: "Your pet"
        val today = HistoryRange.dayKey(System.currentTimeMillis())
        dayListener = cloud.listenToCollarDay(today) { day -> runOnUiThread { showSleep(day) } }
    }

    /** COL-12.2: "Stop" while the collar is flashing and beeping, "Find my pet" otherwise. */
    private fun showFinding(on: Boolean) {
        finding = on
        findViewById<Button>(R.id.buttonFindPet).text = if (on) "Stop" else "Find my pet"
        findViewById<TextView>(R.id.textFindStatus).text =
            if (on) "The collar is flashing and beeping (stops after 30 s)"
            else "The collar flashes, then beeps softly for 30 seconds"
        clockHandler.removeCallbacks(findOver)
        if (on) clockHandler.postDelayed(findOver, 30_000L)

        // Gentle pulse on the button while the collar is beeping
        val button = findViewById<Button>(R.id.buttonFindPet)
        findPulse?.cancel()
        findPulse = null
        button.scaleX = 1f
        button.scaleY = 1f
        if (on) {
            findPulse = ObjectAnimator.ofPropertyValuesHolder(button,
                android.animation.PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.04f),
                android.animation.PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.04f)).apply {
                duration = 600
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                start()
            }
        }
    }

    /**
     * Sleepy dog instead of the activity: while waiting for the first reading, or with no collar linked.
     * (When the collar goes offline, its last activity stays on screen, like before.)
     */
    private fun showWaiting(on: Boolean, title: String = "", detail: String = "") {
        findViewById<View>(R.id.layoutCollarWaiting).visibility = if (on) View.VISIBLE else View.GONE
        findViewById<View>(R.id.rowCollarActivity).visibility = if (on) View.GONE else View.VISIBLE
        textMotion.visibility = if (on) View.GONE else View.VISIBLE
        if (on) {
            findViewById<TextView>(R.id.textWaitingTitle).text = title
            findViewById<TextView>(R.id.textWaitingDetail).text = detail
        }
    }

    /** The pet's name for friendly messages, "your pet" if there is no profile. */
    private fun petNameOrDefault(): String =
        FirebaseAuth.getInstance().currentUser?.uid?.let { DatabaseHelper(this).getPetProfile(it)?.name } ?: "your pet"

    /** The button only works when a collar is linked to the pet. */
    private fun setFindButton(enabled: Boolean) {
        val button = findViewById<Button>(R.id.buttonFindPet)
        button.isEnabled = enabled
        button.alpha = if (enabled) 1f else 0.5f
    }

    /** COL-10.3: sleep card. Total = last night (10 PM to 7 AM) + today's naps. */
    private fun showSleep(today: Map<*, *>?) {
        val night = SleepNights.sleepMinutes(today)    // null = no night sent yet
        val naps = SleepNights.napMinutes(today)
        val hasData = night != null || naps > 0

        findViewById<TextView>(R.id.textSleepHours).text =
            if (hasData) bigHours((night ?: 0L) + naps) else "--"
        findViewById<TextView>(R.id.textSleepNight).text =
            if (night != null) SleepNights.shortText(night) else "--"
        findViewById<TextView>(R.id.textSleepNaps).text =
            if (hasData) SleepNights.shortText(naps) else "--"

        // Bar: each part is as long as its minutes. Both hidden = grey empty bar.
        setSleepBar(R.id.barSleepNight, night ?: 0L)
        setSleepBar(R.id.barSleepNaps, naps)
        val both = (night ?: 0L) > 0 && naps > 0
        findViewById<View>(R.id.barSleepGap).visibility = if (both) View.VISIBLE else View.GONE

        showNapStatus(today)
    }

    /** "1 nap" under the Naps tile, and the pill: "Locky is napping now" or "Nap ended at 4:28 PM". */
    private fun showNapStatus(today: Map<*, *>?) {
        val count = SleepNights.napCount(today)
        val countText = findViewById<TextView>(R.id.textSleepNapCount)
        val pill = findViewById<View>(R.id.layoutNapStatus)
        val icon = findViewById<ImageView>(R.id.imageNapStatus)
        val text = findViewById<TextView>(R.id.textNapStatus)

        if (count == 0L) {                       // no nap yet today: hide both
            countText.visibility = View.GONE
            pill.visibility = View.GONE
            stopNapPulse()
            return
        }
        countText.visibility = View.VISIBLE
        countText.text = SleepNights.napCountText(count)
        pill.visibility = View.VISIBLE

        if (SleepNights.napping(today)) {
            icon.setImageResource(R.drawable.ic_moon_filled)
            text.text = "$petName is napping now"
            startNapPulse(icon)
        } else {
            stopNapPulse()
            icon.setImageResource(R.drawable.ic_sun_dots)
            val ended = SleepNights.napEndedAt(today)
            text.text = if (ended != null) "Nap ended at " +
                        android.text.format.DateFormat.getTimeFormat(this).format(Date(ended * 1000))
                        else "$petName had ${SleepNights.napCountText(count)} today"
        }
    }

    /** The moon slowly fades in and out, like breathing, while the pet naps. */
    private fun startNapPulse(icon: ImageView) {
        if (napPulse != null) return
        napPulse = ObjectAnimator.ofFloat(icon, "alpha", 1f, 0.35f).apply {
            duration = 1400
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            start()
        }
    }

    private fun stopNapPulse() {
        napPulse?.cancel()
        napPulse = null
        findViewById<ImageView>(R.id.imageNapStatus).alpha = 1f
    }

    private fun setSleepBar(id: Int, minutes: Long) {
        val bar = findViewById<View>(id)
        bar.visibility = if (minutes > 0) View.VISIBLE else View.GONE
        (bar.layoutParams as LinearLayout.LayoutParams).weight = minutes.toFloat()
        bar.requestLayout()
    }

    /** "11 h 51 min" with the numbers big and the words smaller, like the design. */
    private fun bigHours(minutes: Long): CharSequence {
        val text = SpannableStringBuilder()
        fun add(part: String, small: Boolean) {
            val from = text.length
            text.append(part)
            if (small) text.setSpan(RelativeSizeSpan(0.65f), from, text.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (minutes >= 60) {
            add("${minutes / 60}", false)
            add(" h ", true)
        }
        add("${minutes % 60}", false)
        add(" min", true)
        return text
    }

    private fun stopListening() {
        collarListener?.let { cloud?.removeCollarListener(it) }
        collarListener = null
        dayListener?.let { cloud?.removeDayListener(it) }
        dayListener = null
        stopNapPulse()
        findPulse?.cancel()
        findPulse = null
        cloud = null
    }

    private fun showNoCollar() {
        textStatus.text = "No collar linked. Pair it in the pet profile."
        textStatus.setTextColor(getColor(R.color.text_secondary))
        findViewById<TextView>(R.id.textCollarActivity).text = "No collar linked"
        showActivitySymbol(null)
        showWaiting(true, "No collar linked yet", "Pair it in the pet profile (top right)")
        textMotion.text = ""
        for (id in listOf(R.id.textMinutesResting, R.id.textMinutesWalking, R.id.textMinutesRunning)) {
            findViewById<TextView>(id).text = "-- min"
        }
    }

    override fun onPause() {
        super.onPause()
        resumed = false
        showFinding(false)   // the collar keeps going; the button just resets
        stopListening()
        clockHandler.removeCallbacks(refreshStatus)
        // Only one page can talk to the collar over Bluetooth at a time, so let go when leaving
        collarClient?.stop()
        collarClient = null
    }

    /** Puts one reading on the page. */
    private fun show(reading: CollarReading) {
        lastReadingTime = if (reading.timeMillis > 0) reading.timeMillis else System.currentTimeMillis()
        showOnline()
        cloud?.saveReadingToHistory(reading) // UI-6.1

        // Location and safe zone (COL-6)
        if (reading.hasLocation()) lastLocation = reading
        showLocation()

        // Battery, once the collar sends it: little icon (green / orange / red) + %
        val batteryText = findViewById<TextView>(R.id.textCollarBattery)
        val batteryIcon = findViewById<BatteryIconView>(R.id.batteryCollar)
        val percent = reading.battery
        batteryText.text = percent?.let { "$it%" } ?: "--%"
        batteryIcon.visibility = if (percent != null) View.VISIBLE else View.GONE
        if (percent != null) {
            batteryIcon.percent = percent
            batteryText.setTextColor(batteryIcon.color)
        }

        // COL-2.2: resting / walking / running ("Measuring…" for the first 4 seconds)
        findViewById<TextView>(R.id.textCollarActivity).text = reading.activityLabel() ?: "Measuring…"
        showActivitySymbol(reading.activity)
        textMotion.text = "Updated " +
            android.text.format.DateFormat.getTimeFormat(this).format(Date(lastReadingTime))

        // COL-2.3: today's minutes of each activity, counted on the collar
        val seconds = reading.secondsToday(HistoryRange.dayKey(System.currentTimeMillis()))
        findViewById<TextView>(R.id.textMinutesResting).text = CollarPairing.formatMinutes(seconds[0])
        findViewById<TextView>(R.id.textMinutesWalking).text = CollarPairing.formatMinutes(seconds[1])
        findViewById<TextView>(R.id.textMinutesRunning).text = CollarPairing.formatMinutes(seconds[2])
    }

    /** "At home" / "Outside the safe zone" / "No GPS signal", with the distance and time. */
    private fun showLocation() {
        val status = findViewById<TextView>(R.id.textLocationStatus)
        val detail = findViewById<TextView>(R.id.textLocationDetail)
        val maps = findViewById<Button>(R.id.buttonOpenMaps)
        val spot = lastLocation
        maps.isEnabled = spot != null
        maps.alpha = if (spot != null) 1f else 0.5f
        if (spot == null) {
            status.text = "No GPS signal"
            status.setTextColor(getColor(R.color.text_primary))
            detail.text = "GPS works outside or near a window"
            return
        }

        val settings = SettingsStorage(this)
        val seen = "Last seen " + android.text.format.DateFormat.getTimeFormat(this).format(Date(spot.timeMillis))
        when (SafeZone.status(spot, settings.homeLatitude, settings.homeLongitude, settings.safeRadius)) {
            SafeZone.Status.INSIDE, SafeZone.Status.OUTSIDE -> {
                val meters = SafeZone.distanceMeters(settings.homeLatitude!!, settings.homeLongitude!!,
                    spot.latitude!!, spot.longitude!!)
                val inside = meters <= settings.safeRadius
                status.text = if (inside) "At home" else "Outside the safe zone"
                status.setTextColor(if (inside) getColor(R.color.good) else getColor(R.color.bad))
                detail.text = "$seen · ${SafeZone.formatDistance(meters)} from home"
            }
            else -> {
                status.text = "Location found"
                status.setTextColor(getColor(R.color.text_primary))
                detail.text = "$seen · Set home in Settings to use the safe zone"
            }
        }
    }

    private fun showOnline() {
        if (collarId == null) return   // "No collar linked" stays
        if (lastReadingTime == 0L) {
            textStatus.text = "Waiting for the collar"
            textStatus.setTextColor(getColor(R.color.text_secondary))
            showWaiting(true, "Waiting for ${petNameOrDefault()}'s collar", "Turn it on and keep it near Wi-Fi")
            return
        }
        showWaiting(false)
        val online = CollarPairing.isOnline(lastReadingTime, System.currentTimeMillis())
        textStatus.text = if (online) "Online\n$collarId" else "Offline since " +
            android.text.format.DateFormat.getTimeFormat(this).format(Date(lastReadingTime)) +
            "\nShowing its last activity"
        textStatus.setTextColor(if (online) getColor(R.color.good) else getColor(R.color.bad))
    }

    // ---------- Bluetooth backup ----------

    private fun startBluetoothBackup() {
        if (collarClient != null) return
        collarClient = BluetoothSppClient(this, this).also { it.start() }
    }

    override fun onStatus(message: String, connected: Boolean) {
        val button = findViewById<Button>(R.id.buttonSearchCollar)
        button.text = if (connected) "Bluetooth backup connected" else "Bluetooth: $message"
    }

    override fun onLineReceived(line: String) {
        val motion = CollarProtocol.parseMotion(line) ?: return
        val reading = CollarReading(
            System.currentTimeMillis(),
            motion.ax, motion.ay, motion.az, motion.gx, motion.gy, motion.gz,
            battery = null
        )
        // Through Firebase, so every page sees it the same way. The page updates from the listener.
        cloud?.writeLatestFromBluetooth(reading)
    }

    private fun hasBluetoothPermissions(): Boolean {
        return if (Build.VERSION.SDK_INT >= 31) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requestBluetoothPermissions() {
        val required = if (Build.VERSION.SDK_INT >= 31) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        ActivityCompat.requestPermissions(this, required, permissionRequest)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == permissionRequest && hasBluetoothPermissions()) startBluetoothBackup()
    }

    /**
     * The symbol beside the activity word: a dog lying down (resting), walking, or running.
     * Same colours as the dots in the Today list. It "pops" when the activity changes.
     * Hidden when there is no activity yet (or no collar).
     */
    private fun showActivitySymbol(activity: String?) {
        val symbol = findViewById<ImageView>(R.id.imageCollarActivity)
        val style = when (activity) {
            "resting" -> Triple(R.drawable.ic_dog_resting, R.color.resting, R.color.resting_light)
            "walking" -> Triple(R.drawable.ic_dog_walking, R.color.primary, R.color.primary_light)
            "running" -> Triple(R.drawable.ic_dog_running, R.color.accent, R.color.accent_light)
            else -> null
        }
        if (style == null) {
            symbol.visibility = View.GONE
            shownActivity = null
            return
        }

        val (image, color, _) = style   // no circle behind the symbol any more, so the light colour is not used
        symbol.setImageResource(image)
        symbol.imageTintList = ColorStateList.valueOf(getColor(color))
        symbol.visibility = View.VISIBLE

        if (activity != shownActivity) {
            // Small "pop" so the owner notices the change
            symbol.scaleX = 0.6f
            symbol.scaleY = 0.6f
            symbol.animate().scaleX(1f).scaleY(1f).setDuration(350)
                .setInterpolator(OvershootInterpolator(3f)).start()
        }
        shownActivity = activity
    }
}
