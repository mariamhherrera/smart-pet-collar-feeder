package com.example.pettracker

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.google.firebase.auth.FirebaseAuth
import com.example.pettracker.feeder.ScheduleActivity

/**
 * UI-3.3 Page navigation: bottom bar with the 5 main pages (Home, Feeder, Collar, History,
 * Settings), and the round profile icon in the top bar (UI-7.1).
 *
 * Every main page includes layout/top_bar.xml and layout/bottom_nav.xml,
 * then calls BottomNav.setUp(this, BottomNav.FEEDER) (with its own tab) in onCreate.
 *
 * Home always stays open underneath. Opening another tab closes the tab you
 * were on, so the phone's Back button always goes back to Home.
 */
object BottomNav {

    const val HOME = 0
    const val FEEDER = 1
    const val COLLAR = 2
    const val HISTORY = 3
    const val SETTINGS = 4

    private val titles = arrayOf("Home", "Feeder", "Collar", "History", "Settings")

    private val tabs = arrayOf(
        intArrayOf(HOME, R.id.navHome, R.id.navHomeIcon, R.id.navHomeText),
        intArrayOf(FEEDER, R.id.navFeeder, R.id.navFeederIcon, R.id.navFeederText),
        intArrayOf(COLLAR, R.id.navCollar, R.id.navCollarIcon, R.id.navCollarText),
        intArrayOf(HISTORY, R.id.navHistory, R.id.navHistoryIcon, R.id.navHistoryText),
        intArrayOf(SETTINGS, R.id.navSettings, R.id.navSettingsIcon, R.id.navSettingsText)
    )

    /** For the 5 main pages: page name, profile icon, and the bottom bar. */
    @JvmStatic
    fun setUp(activity: Activity, current: Int) {
        showTitle(activity, current)

        // Profile circle: the pet's first letter; opens the pet profile on top of this page (Back returns here)
        showPetInitial(activity)
        activity.findViewById<View>(R.id.topBarProfile)?.setOnClickListener {
            activity.startActivity(Intent(activity, ProfileActivity::class.java))
        }

        for (tab in tabs) setUpTab(activity, current, tab[0], tab[1], tab[2], tab[3])

        // Glass bars, capsule that tightens on scroll, springy cards, little vibrations
        Premium.setUp(activity)
    }

    /**
     * Page name in the top bar, plus today's date in small gray ("Home · Tue, Dec 1")
     * when it is turned on in Settings > Appearance. Home calls it again in onResume.
     */
    @JvmStatic
    fun showTitle(activity: Activity, current: Int) {
        val title = activity.findViewById<TextView>(R.id.topBarTitle) ?: return
        val name = titles[current]
        if (!SettingsStorage(activity).showDateInTopBar) {
            title.text = name
            return
        }
        val date = java.text.SimpleDateFormat("EEE, MMM d", java.util.Locale.getDefault()).format(java.util.Date())
        val text = SpannableStringBuilder(name).append("  ·  ").append(date)
        val start = name.length
        text.setSpan(ForegroundColorSpan(activity.getColor(R.color.text_secondary)), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        text.setSpan(AbsoluteSizeSpan(13, true), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        title.text = text
    }

    /**
     * Top bar circle: the pet's first letter ("L" for Locky), or a person icon before
     * the pet profile is made. Home calls it again when the profile changes.
     */
    @JvmStatic
    fun showPetInitial(activity: Activity, petName: String? = null) {
        val initial = activity.findViewById<TextView>(R.id.topBarInitial) ?: return
        val icon = activity.findViewById<View>(R.id.topBarProfileIcon)
        val name = petName ?: FirebaseAuth.getInstance().currentUser?.uid
            ?.let { DatabaseHelper(activity).getPetProfile(it)?.name }
        val letter = name?.trim()?.firstOrNull()?.uppercaseChar()
        initial.text = letter?.toString() ?: ""
        initial.visibility = if (letter != null) View.VISIBLE else View.GONE
        icon?.visibility = if (letter != null) View.GONE else View.VISIBLE
    }

    /** For a page opened from a main page (the pet profile): back arrow, no profile circle. */
    @JvmStatic
    fun setUpDetail(activity: Activity, title: String) {
        activity.findViewById<TextView>(R.id.topBarTitle)?.text = title
        activity.findViewById<View>(R.id.topBarLogo)?.visibility = View.GONE
        activity.findViewById<View>(R.id.topBarProfile)?.visibility = View.GONE
        activity.findViewById<View>(R.id.topBarBack)?.apply {
            visibility = View.VISIBLE
            setOnClickListener { activity.finish() }
        }
    }

    private fun setUpTab(activity: Activity, current: Int, tab: Int,
                         tabId: Int, iconId: Int, textId: Int) {
        val icon = activity.findViewById<ImageView>(iconId) ?: return
        val text = activity.findViewById<TextView>(textId)

        // The open page's tab: teal pill with the icon and the page name; the others are icons only
        if (tab == current) {
            val item = activity.findViewById<LinearLayout>(tabId)
            item.setBackgroundResource(R.drawable.bg_nav_active)
            item.setPadding(dp(activity, 14), 0, dp(activity, 16), 0)
            (item.layoutParams as LinearLayout.LayoutParams).weight = 1.9f
            icon.imageTintList = ColorStateList.valueOf(activity.getColor(R.color.on_primary))
            text.visibility = View.VISIBLE
        }

        activity.findViewById<View>(tabId).setOnClickListener {
            if (tab != current) {
                Haptics.tap(it)   // tiny tick, like an iPhone tab bar
                open(activity, current, tab)
            }
        }
    }

    private fun dp(activity: Activity, value: Int): Int =
        (value * activity.resources.displayMetrics.density).toInt()

    private fun open(activity: Activity, current: Int, tab: Int) {
        val screen = when (tab) {
            FEEDER -> ScheduleActivity::class.java
            COLLAR -> CollarActivity::class.java
            HISTORY -> HistoryActivity::class.java
            SETTINGS -> SettingsActivity::class.java
            else -> HomeActivity::class.java
        }
        val intent = Intent(activity, screen)
        // Going to Home: go back to the Home that is already open, don't make a new one
        if (tab == HOME) intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        activity.startActivity(intent)

        // Close the tab we were on (but never Home), so tabs don't pile up
        if (current != HOME) activity.finish()

        // Quick fade instead of sliding, so the tabs feel like one app (the bars stay still)
        @Suppress("DEPRECATION")
        activity.overridePendingTransition(R.anim.tab_fade_in, R.anim.tab_hold)
    }
}
