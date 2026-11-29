package com.example.pettracker

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Every clock time in the app, always in 24-hour format (15:50, 08:05),
 * the same as the schedule picker on the Feeder page, whatever the phone's own setting is.
 */
object TimeText {

    /** A new 24-hour formatter ("HH:mm"). SimpleDateFormat is not thread safe, so one per use. */
    @JvmStatic
    fun formatter(): SimpleDateFormat = SimpleDateFormat("HH:mm", Locale.getDefault())

    /** 15:50 */
    @JvmStatic
    fun format(date: Date): String = formatter().format(date)

    /** 15:50, from a time in ms */
    @JvmStatic
    fun format(timeMillis: Long): String = format(Date(timeMillis))

    /** 08:05, from an hour and minute (the saved schedule) */
    @JvmStatic
    fun format(hour: Int, minute: Int): String = String.format(Locale.US, "%02d:%02d", hour, minute)
}
