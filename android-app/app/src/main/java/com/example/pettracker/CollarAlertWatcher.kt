package com.example.pettracker

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener
import java.util.Date

/**
 * COM-6.2: phone notifications when the collar battery is low or the collar goes offline.
 * Started from Home after login, like SafeZoneWatcher. Watches the collar's newest reading,
 * and checks every 15 s whether it went quiet (offline).
 * Like the safe zone alert, it stops if Android closes the app completely.
 */
object CollarAlertWatcher {

    private var watching: Pair<DatabaseReference, ValueEventListener>? = null
    private var watchedCollar: String? = null
    private var lastReadingMillis = 0L
    private val handler = Handler(Looper.getMainLooper())
    private var offlineCheck: Runnable? = null

    fun start(context: Context, uid: String, collarId: String?) {
        if (collarId == watchedCollar && watching != null) return
        stop()
        if (collarId == null) return

        val app = context.applicationContext
        val ref = FirebaseDatabase.getInstance().reference.child("collars").child(collarId).child("latest")
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val reading = CollarReading.fromMap(snapshot.value as? Map<*, *>) ?: return
                lastReadingMillis = reading.timeMillis
                checkBattery(app, uid, reading.battery)
                checkOffline(app, uid)
            }
            override fun onCancelled(error: DatabaseError) { }
        }
        ref.addValueEventListener(listener)
        watching = ref to listener
        watchedCollar = collarId

        // No new reading = no onDataChange, so check for "offline" on a timer too
        val check = object : Runnable {
            override fun run() {
                checkOffline(app, uid)
                handler.postDelayed(this, 15_000L)
            }
        }
        offlineCheck = check
        handler.postDelayed(check, 15_000L)
    }

    fun stop() {
        watching?.let { (ref, listener) -> ref.removeEventListener(listener) }
        watching = null
        watchedCollar = null
        lastReadingMillis = 0L
        offlineCheck?.let { handler.removeCallbacks(it) }
        offlineCheck = null
    }

    private fun checkBattery(context: Context, uid: String, percent: Int?) {
        if (!stillLoggedIn(uid)) return
        val prefs = context.getSharedPreferences("pet_alerts", Context.MODE_PRIVATE)
        val decision = CollarAlerts.battery(percent, prefs.getBoolean(KEY_BATTERY, false))
        prefs.edit().putBoolean(KEY_BATTERY, decision.alerted).apply()
        if (!decision.notify) return

        PetNotifications.show(
            context, PetNotifications.ID_LOW_BATTERY,
            "${petName(context, uid)}'s collar battery is low",
            "$percent% left. Charge it with the USB-C cable soon."
        )
    }

    private fun checkOffline(context: Context, uid: String) {
        if (!stillLoggedIn(uid)) return
        val prefs = context.getSharedPreferences("pet_alerts", Context.MODE_PRIVATE)
        val decision = CollarAlerts.offline(lastReadingMillis, System.currentTimeMillis(),
            prefs.getBoolean(KEY_OFFLINE, false))
        prefs.edit().putBoolean(KEY_OFFLINE, decision.alerted).apply()
        if (!decision.notify) return

        val since = android.text.format.DateFormat.getTimeFormat(context).format(Date(lastReadingMillis))
        PetNotifications.show(
            context, PetNotifications.ID_OFFLINE,
            "${petName(context, uid)}'s collar is offline",
            "No data since $since. Check that it is on, charged and near Wi-Fi."
        )
    }

    /** Logged out or another account: stop watching. */
    private fun stillLoggedIn(uid: String): Boolean {
        if (FirebaseAuth.getInstance().currentUser?.uid == uid) return true
        stop()
        return false
    }

    private fun petName(context: Context, uid: String): String =
        DatabaseHelper(context).getPetProfile(uid)?.name ?: "Your pet"

    // Saved on the phone, so reopening the app does not alert again for the same problem
    private const val KEY_BATTERY = "low_battery_alerted"
    private const val KEY_OFFLINE = "offline_alerted"
}
