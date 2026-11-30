package com.example.pettracker

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.RemoteViews
import android.widget.Toast
import com.google.firebase.auth.FirebaseAuth
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Home-screen widgets:
 *  - Small (2x2): the Activity scene with the pet asleep, walking or running, and the battery.
 *  - Medium (4x2): today's goal ring + streak, location, next meal, battery and a Find button.
 *
 * The app saves what it shows on Home (save()); the widgets draw from that (refresh()).
 * Every 30 min Android also wakes the widgets, and they read the newest collar reading
 * from Firebase themselves (fetchLatest()).
 */
object PetWidgets {

    const val ACTION_FIND = "com.example.pettracker.widget.FIND"

    // Location look: same as the Location box on Home
    const val PLACE_UNKNOWN = 0
    const val PLACE_HOME = 1
    const val PLACE_AWAY = 2

    /** Everything the widgets show. */
    data class Snapshot(
        val hasCollar: Boolean = false,
        val pet: String? = null,
        val cat: Boolean = false,
        val activity: String? = null,      // "resting", "walking", "running" or null
        val since: Long = 0L,              // when that activity started
        val battery: Int? = null,
        val minutes: Long = 0L,            // active minutes today (walking + running)
        val streak: Int? = null,           // null until known
        val place: String = "No GPS signal",
        val placeLook: Int = PLACE_UNKNOWN,
        val nextMeal: String = "Not set"
    )

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences("pet_widget", Context.MODE_PRIVATE)

    fun load(context: Context): Snapshot {
        val p = prefs(context)
        return Snapshot(
            hasCollar = p.getBoolean("hasCollar", false),
            pet = p.getString("pet", null),
            cat = p.getBoolean("cat", false),
            activity = p.getString("activity", null),
            since = p.getLong("since", 0L),
            battery = p.getInt("battery", -1).takeIf { it >= 0 },
            minutes = p.getLong("minutes", 0L),
            streak = p.getInt("streak", -1).takeIf { it >= 0 },
            place = p.getString("place", null) ?: "No GPS signal",
            placeLook = p.getInt("placeLook", PLACE_UNKNOWN),
            nextMeal = p.getString("nextMeal", null) ?: "Not set"
        )
    }

    /** Saves what the app shows and redraws the widgets, only when something changed. */
    fun save(context: Context, snapshot: Snapshot) {
        if (snapshot == load(context)) return
        prefs(context).edit()
            .putBoolean("hasCollar", snapshot.hasCollar)
            .putString("pet", snapshot.pet)
            .putBoolean("cat", snapshot.cat)
            .putString("activity", snapshot.activity)
            .putLong("since", snapshot.since)
            .putInt("battery", snapshot.battery ?: -1)
            .putLong("minutes", snapshot.minutes)
            .putInt("streak", snapshot.streak ?: -1)
            .putString("place", snapshot.place)
            .putInt("placeLook", snapshot.placeLook)
            .putString("nextMeal", snapshot.nextMeal)
            .apply()
        refresh(context)
    }

    /** Redraws every PetTracker widget on the home screen. */
    fun refresh(context: Context) {
        val app = context.applicationContext   // phone's light/dark mode, not the app's own setting
        val manager = AppWidgetManager.getInstance(app)
        val snapshot = load(app)
        val small = manager.getAppWidgetIds(ComponentName(app, SmallPetWidget::class.java))
        if (small.isNotEmpty()) manager.updateAppWidget(small, smallViews(app, snapshot))
        val medium = manager.getAppWidgetIds(ComponentName(app, MediumPetWidget::class.java))
        if (medium.isNotEmpty()) manager.updateAppWidget(medium, mediumViews(app, snapshot))
    }

    private fun now() = System.currentTimeMillis()

    // ---------- Small widget ----------

    private fun smallViews(context: Context, s: Snapshot): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_small)
        views.setOnClickPendingIntent(R.id.widgetSmallRoot, openApp(context))
        views.setTextViewText(R.id.widgetSmallName, WidgetText.name(s.pet))
        views.setTextViewText(R.id.widgetSmallBattery, WidgetText.battery(s.battery))
        views.setTextColor(R.id.widgetSmallBattery, batteryColor(context, s.battery))
        if (!s.hasCollar) {
            views.setTextViewText(R.id.widgetSmallStatus, "Pair a collar in the app")
        } else {
            views.setTextViewText(R.id.widgetSmallStatus,
                WidgetText.status(s.activity, s.since, now()) { TimeText.format(it) })
        }
        // Scene + pet: resting when the activity is not known yet (it looks calm, never wrong)
        val activity = s.activity ?: "resting"
        PetPictures.scene(activity, s.cat)?.let { views.setImageViewResource(R.id.widgetSmallScene, it) }
        PetPictures.pet(activity, s.cat)?.let { views.setImageViewResource(R.id.widgetSmallPet, it) }
        return views
    }

    // ---------- Medium widget ----------

    private fun mediumViews(context: Context, s: Snapshot): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_medium)
        views.setOnClickPendingIntent(R.id.widgetMediumRoot, openApp(context))
        views.setOnClickPendingIntent(R.id.widgetFind, findPet(context))
        views.setTextViewText(R.id.widgetTitle, WidgetText.title(s.pet))
        views.setTextViewText(R.id.widgetFind, WidgetText.findButton(s.pet))

        // Goal ring: numbers while open, the happy pet once the goal is reached
        val goal = GoalStreak.goalMinutes(s.cat)
        val closed = s.minutes >= goal
        views.setImageViewBitmap(R.id.widgetRing, ringBitmap(context, s.minutes.toFloat() / goal))
        views.setViewVisibility(R.id.widgetRingNumbers, if (closed) View.GONE else View.VISIBLE)
        views.setTextViewText(R.id.widgetRingMinutes, s.minutes.toString())
        views.setTextViewText(R.id.widgetRingOf, "of $goal min")
        views.setViewVisibility(R.id.widgetRingPet, if (closed) View.VISIBLE else View.GONE)
        views.setImageViewResource(R.id.widgetRingPet, if (s.cat) R.drawable.ill_happy_cat else R.drawable.ill_happy_dog)

        val streak = WidgetText.streak(s.streak)
        views.setViewVisibility(R.id.widgetStreak, if (streak == null) View.INVISIBLE else View.VISIBLE)
        views.setTextViewText(R.id.widgetStreak, streak ?: "")
        val onStreak = (s.streak ?: 0) > 0
        views.setInt(R.id.widgetStreak, "setBackgroundResource",
            if (onStreak) R.drawable.bg_widget_streak else R.drawable.bg_widget_streak_new)
        views.setTextColor(R.id.widgetStreak, context.getColor(if (onStreak) R.color.streak_text else R.color.text_secondary))

        // Rows: a coloured dot, a label and the value
        val placeColor = when (s.placeLook) {
            PLACE_HOME -> R.color.good
            PLACE_AWAY -> R.color.rose
            else -> R.color.text_secondary
        }
        views.setInt(R.id.widgetDotPlace, "setColorFilter", context.getColor(placeColor))
        views.setTextViewText(R.id.widgetPlace, if (s.hasCollar) s.place else "No collar")
        views.setTextViewText(R.id.widgetMeal, s.nextMeal)
        views.setInt(R.id.widgetDotBattery, "setColorFilter", batteryColor(context, s.battery))
        views.setTextViewText(R.id.widgetBattery, WidgetText.battery(s.battery))
        views.setViewVisibility(R.id.widgetFind, if (s.hasCollar) View.VISIBLE else View.GONE)
        return views
    }

    private fun batteryColor(context: Context, percent: Int?): Int = context.getColor(
        when {
            percent == null -> R.color.text_secondary
            BatteryLevel.of(percent) == BatteryLevel.Level.GOOD -> R.color.good
            BatteryLevel.of(percent) == BatteryLevel.Level.MEDIUM -> R.color.battery_medium
            else -> R.color.bad
        })

    /** The goal ring as a picture (widgets cannot use custom views): grey track + teal-to-green arc. */
    private fun ringBitmap(context: Context, progress: Float): Bitmap {
        val density = context.resources.displayMetrics.density
        val size = (84 * density).toInt()
        val stroke = 10 * density
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val box = RectF(stroke / 2, stroke / 2, size - stroke / 2, size - stroke / 2)
        val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = stroke; color = context.getColor(R.color.goal_track)
        }
        canvas.drawArc(box, 0f, 360f, false, track)
        val shown = progress.coerceIn(0f, 1f)
        if (shown > 0f) {
            val gradient = SweepGradient(size / 2f, size / 2f,
                intArrayOf(context.getColor(R.color.primary), context.getColor(R.color.goal_end), context.getColor(R.color.primary)),
                floatArrayOf(0f, 0.75f, 1f))
            gradient.setLocalMatrix(Matrix().apply { setRotate(-90f, size / 2f, size / 2f) })
            val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeWidth = stroke; strokeCap = Paint.Cap.ROUND; shader = gradient
            }
            canvas.drawArc(box, -90f, 360f * shown, false, arc)
        }
        return bitmap
    }

    // ---------- Taps ----------

    /** Tapping a widget opens the app (the login page skips ahead when already signed in). */
    private fun openApp(context: Context): PendingIntent {
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: Intent(context, MainActivity::class.java)
        return PendingIntent.getActivity(context, 0, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    /** The Find button sends ACTION_FIND to the medium widget (MediumPetWidget.onReceive). */
    private fun findPet(context: Context): PendingIntent {
        val intent = Intent(context, MediumPetWidget::class.java).setAction(ACTION_FIND)
        return PendingIntent.getBroadcast(context, 1, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    /** COL-12.2 from the home screen: the collar beeps for 30 s (it stops by itself). */
    fun sendFind(context: Context, pending: BroadcastReceiver.PendingResult) {
        val app = context.applicationContext
        val uid = FirebaseAuth.getInstance().currentUser?.uid
        val collarId = uid?.let { CollarLink(app, it).collarId }
        if (uid == null || collarId == null) {
            Toast.makeText(app, "Open PetTracker and pair a collar first", Toast.LENGTH_SHORT).show()
            pending.finish(); return
        }
        val finished = AtomicBoolean(false)
        val finishOnce = { if (finished.compareAndSet(false, true)) pending.finish() }
        Handler(Looper.getMainLooper()).postDelayed(finishOnce, 9_000L)   // never hold the broadcast too long
        PetCloudRepository(uid, collarId).sendFindMyPet(true) { error ->
            val pet = WidgetText.name(load(app).pet)
            Toast.makeText(app, if (error == null) "$pet’s collar is beeping (30 s)"
                else "Could not reach the collar: $error", Toast.LENGTH_SHORT).show()
            finishOnce()
        }
    }

    /**
     * Every 30 min (and when a widget is added): read the newest collar reading from Firebase,
     * so the widgets stay fresh even when the app is closed.
     */
    fun fetchLatest(context: Context, pending: BroadcastReceiver.PendingResult) {
        val app = context.applicationContext
        val uid = FirebaseAuth.getInstance().currentUser?.uid
        val collarId = uid?.let { CollarLink(app, it).collarId }
        if (uid == null || collarId == null) {
            save(app, load(app).copy(hasCollar = false))
            pending.finish(); return
        }
        val finished = AtomicBoolean(false)
        val finishOnce = { if (finished.compareAndSet(false, true)) pending.finish() }
        Handler(Looper.getMainLooper()).postDelayed(finishOnce, 9_000L)
        PetCloudRepository(uid, collarId).loadLatestCollar(
            onValue = { row ->
                val reading = CollarReading.fromMap(row)
                if (reading != null) save(app, fromReading(app, load(app).copy(hasCollar = true), reading))
                finishOnce()
            },
            onError = { finishOnce() }
        )
    }

    /** Updates the snapshot with a new collar reading (activity, battery, minutes, location). */
    private fun fromReading(context: Context, old: Snapshot, reading: CollarReading): Snapshot {
        val now = now()
        val today = reading.secondsToday(HistoryRange.dayKey(now))
        // Same "since" as the Activity card on Home (saved there)
        val card = context.getSharedPreferences("activity_card", Context.MODE_PRIVATE)
        val since = reading.activity?.let {
            val start = ActivityLine.since(card.getString("activity", null), card.getLong("since", 0L), it,
                if (reading.timeMillis > 0) reading.timeMillis else now)
            card.edit().putString("activity", it).putLong("since", start).apply()
            start
        } ?: old.since
        var place = old.place
        var look = old.placeLook
        if (reading.hasLocation()) {
            val settings = SettingsStorage(context)
            when (SafeZone.status(reading, settings.homeLatitude, settings.homeLongitude, settings.safeRadius)) {
                SafeZone.Status.INSIDE -> { place = "Home, safe"; look = PLACE_HOME }
                SafeZone.Status.OUTSIDE -> { place = "Out exploring"; look = PLACE_AWAY }
                else -> { place = "Found"; look = PLACE_UNKNOWN }
            }
        }
        return old.copy(
            activity = reading.activity ?: old.activity,
            since = since,
            battery = reading.battery ?: old.battery,
            minutes = (today[1] + today[2]) / 60,
            place = place,
            placeLook = look
        )
    }
}

/** Small home-screen widget (2x2): the pet's Activity scene. */
class SmallPetWidget : android.appwidget.AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        PetWidgets.refresh(context)
        PetWidgets.fetchLatest(context, goAsync())
    }
}

/** Medium home-screen widget (4x2): goal ring, streak, location, next meal, battery, Find button. */
class MediumPetWidget : android.appwidget.AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        PetWidgets.refresh(context)
        PetWidgets.fetchLatest(context, goAsync())
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == PetWidgets.ACTION_FIND) PetWidgets.sendFind(context, goAsync())
        else super.onReceive(context, intent)
    }
}
