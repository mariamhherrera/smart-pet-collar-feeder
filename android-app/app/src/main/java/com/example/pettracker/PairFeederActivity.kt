package com.example.pettracker

import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.Query
import com.google.firebase.database.ValueEventListener
import java.util.Date

/**
 * COM-7 Pair your feeder. Step 3 of 3 right after registering (after Pair your collar),
 * or later from "Pair feeder" on the Feeder page if the owner skipped it.
 * Same steps and look as Pair your collar (COM-4.2):
 *
 *  1. Looking for the feeder: listens for feeders that checked in recently
 *     (feeders/<ID>/seenAt, written every 30 s once the feeder is on Wi-Fi).
 *     The owner can also type the ID from the Serial Monitor.
 *  2. Feeder found: shows the ID and whether it is online.
 *     "Link feeder" pairs it, "Not my feeder" goes back to looking.
 *
 * Errors: wrong ID, feeder never connected, paired with another account,
 * or Firebase failed. Every error lets the owner try again.
 */
class PairFeederActivity : Activity() {

    // Dark mode: use Light / Dark from Settings > Appearance (or follow the phone)
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        Appearance.apply(this, newBase)
    }

    companion object {
        /** True right after registering: shows "Step 3 of 3" and "Skip for now". */
        const val EXTRA_SETUP = "setup"

        /** If nothing is found after 45 seconds, give a hint. */
        const val HINT_AFTER_MS = 45_000L
    }

    private val auth = FirebaseAuth.getInstance()
    private lateinit var link: FeederLink
    private lateinit var uid: String

    private var foundId: String? = null                 // null = still looking
    private val skipped = mutableSetOf<String>()        // feeders the owner said "Not my feeder" to
    private var seenFeeders = listOf<FeederPairing.SeenFeeder>()
    private var search: Pair<Query, ValueEventListener>? = null
    private var foundWatch: Pair<Query, ValueEventListener>? = null
    private var foundSeenAt: Long? = null
    private var busy = false                            // waiting for Firebase

    private val handler = Handler(Looper.getMainLooper())
    private val showHint = Runnable {
        if (foundId == null) {
            findViewById<TextView>(R.id.textSearching).text =
                "Still looking… Check that the feeder is plugged in and on Wi-Fi, or type its ID below."
        }
    }
    // The feeder only checks in every 30 s, so "seen 40 s ago" is refreshed every few seconds
    private val refreshFound = object : Runnable {
        override fun run() {
            if (foundId != null) showFoundStatus()
            handler.postDelayed(this, 5_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val user = auth.currentUser ?: run { finish(); return }
        uid = user.uid

        setContentView(R.layout.activity_pair_feeder)
        BottomNav.setUpDetail(this, "Pair your feeder")
        link = FeederLink(uid)
        val setup = intent.getBooleanExtra(EXTRA_SETUP, false)
        findViewById<View>(R.id.textStep).visibility = if (setup) View.VISIBLE else View.GONE

        findViewById<Button>(R.id.buttonPairMain).setOnClickListener {
            if (busy) return@setOnClickListener
            if (foundId == null) checkTypedId() else linkFoundFeeder()
        }
        findViewById<Button>(R.id.buttonPairSecond).setOnClickListener {
            if (busy) return@setOnClickListener
            if (foundId == null) finish()   // Skip for now / Cancel
            else notMyFeeder()
        }

        showSearching()
    }

    override fun onResume() {
        super.onResume()
        search = link.listenForFeeders(
            onValue = { feeders ->
                runOnUiThread {
                    seenFeeders = feeders
                    if (foundId == null && !busy) showNewestFeeder()
                }
            },
            onError = { message -> runOnUiThread { showError("Firebase error: $message") } }
        )
        foundId?.let { watchFoundFeeder(it) }
        handler.postDelayed(showHint, HINT_AFTER_MS)
        handler.post(refreshFound)
    }

    override fun onPause() {
        super.onPause()
        search?.let { (query, listener) -> query.removeEventListener(listener) }
        search = null
        stopWatchingFoundFeeder()
        handler.removeCallbacks(showHint)
        handler.removeCallbacks(refreshFound)
    }

    // ---------- 1. Looking for the feeder ----------

    private fun showSearching() {
        foundId = null
        stopWatchingFoundFeeder()
        findViewById<View>(R.id.layoutSearch).visibility = View.VISIBLE
        findViewById<View>(R.id.layoutFound).visibility = View.GONE
        findViewById<TextView>(R.id.textSearching).text = "Looking for your feeder…"
        findViewById<Button>(R.id.buttonPairMain).text = "Link feeder"
        val setup = intent.getBooleanExtra(EXTRA_SETUP, false)
        findViewById<Button>(R.id.buttonPairSecond).text = if (setup) "Skip for now" else "Cancel"
        hideError()
    }

    /** Shows the newest feeder that is on, not someone else's, and not skipped. */
    private fun showNewestFeeder() {
        val feeder = FeederPairing.pickFound(seenFeeders, uid, skipped, System.currentTimeMillis()) ?: return
        showFound(feeder.id)
    }

    /** "Link feeder" with a typed ID: check it, then show it as found. */
    private fun checkTypedId() {
        val typed = findViewById<EditText>(R.id.editFeederId).text.toString()
        if (typed.isBlank()) {
            showError("Wait for the feeder to be found, or type its ID (like PF-C9EDE0).")
            return
        }
        val id = FeederPairing.normalizeId(typed) ?: run {
            showError("Feeder IDs look like PF-C9EDE0: PF- and then 6 letters or numbers.")
            return
        }

        setBusy(true)
        link.loadFeeder(id,
            onValue = { feeder ->
                runOnUiThread {
                    setBusy(false)
                    when {
                        feeder == null -> showError("No feeder with the ID $id has connected yet. " +
                            "Plug it in, make sure it is on Wi-Fi, and try again.")
                        feeder.owner != null && feeder.owner != uid ->
                            showError("This feeder is paired with another account. Unpair it there first.")
                        else -> showFound(id)
                    }
                }
            },
            onError = { message -> runOnUiThread { setBusy(false); showError("Firebase error: $message") } }
        )
    }

    // ---------- 2. Feeder found ----------

    private fun showFound(id: String) {
        foundId = id
        foundSeenAt = seenFeeders.firstOrNull { it.id == id }?.seenAt
        findViewById<View>(R.id.layoutSearch).visibility = View.GONE
        findViewById<View>(R.id.layoutFound).visibility = View.VISIBLE
        findViewById<TextView>(R.id.textFoundId).text = id
        findViewById<Button>(R.id.buttonPairMain).text = "Link feeder"
        findViewById<Button>(R.id.buttonPairSecond).text = "Not my feeder"
        hideError()
        showFoundStatus()
        watchFoundFeeder(id)
    }

    /** Keeps "Online" up to date while the page is open. */
    private fun watchFoundFeeder(id: String) {
        stopWatchingFoundFeeder()
        foundWatch = link.listenToFeeder(id) { seenAt ->
            runOnUiThread { foundSeenAt = seenAt; showFoundStatus() }
        }
    }

    private fun stopWatchingFoundFeeder() {
        foundWatch?.let { (query, listener) -> query.removeEventListener(listener) }
        foundWatch = null
    }

    private fun showFoundStatus() {
        val status = findViewById<TextView>(R.id.textFoundStatus)
        val now = System.currentTimeMillis()
        val seenAt = foundSeenAt ?: 0L
        if (FeederPairing.isOnline(seenAt, now)) {
            val seconds = ((now - seenAt) / 1000).coerceAtLeast(0)
            status.text = if (seconds < 10) "Online · checked in just now" else "Online · checked in $seconds s ago"
            status.setTextColor(getColor(R.color.primary))
        } else {
            status.text = if (seenAt > 0) "Offline · last seen " +
                TimeText.format(Date(seenAt))
            else "Waiting for the feeder"
            status.setTextColor(getColor(R.color.text_secondary))
        }
    }

    private fun linkFoundFeeder() {
        val id = foundId ?: return
        setBusy(true)
        link.pair(id) { error ->
            runOnUiThread {
                setBusy(false)
                if (error != null) {
                    showError("$error Tap \"Link feeder\" to try again.")
                } else {
                    Toast.makeText(this, "Feeder $id paired", Toast.LENGTH_SHORT).show()
                    finish()
                }
            }
        }
    }

    private fun notMyFeeder() {
        foundId?.let { skipped.add(it) }
        showSearching()
        showNewestFeeder()   // maybe another feeder is on
    }

    // ---------- Small helpers ----------

    private fun setBusy(isBusy: Boolean) {
        busy = isBusy
        listOf(R.id.buttonPairMain, R.id.buttonPairSecond).forEach {
            findViewById<Button>(it).apply { isEnabled = !isBusy; alpha = if (isBusy) 0.5f else 1f }
        }
    }

    private fun showError(message: String) {
        findViewById<TextView>(R.id.textPairError).apply {
            text = message
            visibility = View.VISIBLE
        }
    }

    private fun hideError() {
        findViewById<View>(R.id.textPairError).visibility = View.GONE
    }
}
