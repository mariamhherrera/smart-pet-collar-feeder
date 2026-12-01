package com.example.pettracker

import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import com.google.firebase.database.ValueEventListener
import com.example.pettracker.feeder.MealPlan


/**
 * [collarId] is the collar linked to the pet (COM-4, CollarLink), or null if none is linked.
 * The collar writes under collars/<collarId>; everything else is under owners/<uid>.
 */
class PetCloudRepository @JvmOverloads constructor(uid: String, private val collarId: String? = null) {
    // "owners" matches database.rules.json.
    // ("users" was refused by the rules, so nothing could be read or written.)
    private val root: DatabaseReference = FirebaseDatabase.getInstance().reference
    private val userRoot: DatabaseReference = root.child("owners").child(uid)

    /** The pet profile shared by every phone on this account: owners/<uid>/pet/profile */
    fun savePetProfile(profile: PetProfile) {
        userRoot.child("pet").child("profile").setValue(PetProfileCloud.toMap(profile))
    }

    fun loadPetProfile(onValue: (PetProfile?) -> Unit, onError: (String) -> Unit) {
        userRoot.child("pet").child("profile").addListenerForSingleValueEvent(object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                onValue(PetProfileCloud.fromMap(snapshot.value as? Map<*, *>))
            }
            override fun onCancelled(error: DatabaseError) { onError(error.message) }
        })
    }

    /** The linked collar's newest reading (the collar overwrites it every 5 seconds). Null if no collar is linked. */
    private val collarLatest: DatabaseReference? =
        collarId?.let { root.child("collars").child(it).child("latest") }

    /** The newest collar reading. Gives null right away if no collar is linked. */
    fun listenToLatestCollar(onValue: (Map<String, Any>?) -> Unit,
                             onError: (String) -> Unit): ValueEventListener {
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                @Suppress("UNCHECKED_CAST")
                onValue(snapshot.value as? Map<String, Any>)
            }
            override fun onCancelled(error: DatabaseError) { onError(error.message) }
        }
        if (collarLatest == null) onValue(null) else collarLatest.addValueEventListener(listener)
        return listener
    }

    /**
     * COL-2.3: the collar's totals per day, from [fromDay] to [toDay] (like "2026-11-14").
     * collarDays/<collarId>/2026-11-14 = { restingSeconds, walkingSeconds, runningSeconds }
     */
    fun loadCollarDays(fromDay: String, toDay: String,
                       onValue: (Map<String, Map<*, *>>) -> Unit, onError: (String) -> Unit) {
        val id = collarId ?: run { onValue(emptyMap()); return }
        root.child("collarDays").child(id).orderByKey().startAt(fromDay).endAt(toDay)
            .get()   // asks Firebase, not the copy saved on the phone
            .addOnSuccessListener { snapshot ->
                val days = mutableMapOf<String, Map<*, *>>()
                for (day in snapshot.children) {
                    val row = day.value as? Map<*, *> ?: continue
                    days[day.key ?: continue] = row
                }
                onValue(days)
            }
            .addOnFailureListener { e -> onError(e.message ?: "Could not load sleep data") }
    }

    private var dayRef: DatabaseReference? = null

    /**
     * COL-10.3: listens to one day's entry, collarDays/<collarId>/<day>, so the Sleep card
     * updates by itself every minute. Gives null when there is no collar or no data yet.
     */
    fun listenToCollarDay(day: String, onValue: (Map<*, *>?) -> Unit): ValueEventListener? {
        val id = collarId ?: run { onValue(null); return null }
        val ref = root.child("collarDays").child(id).child(day)
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) { onValue(snapshot.value as? Map<*, *>) }
            override fun onCancelled(error: DatabaseError) { }
        }
        ref.addValueEventListener(listener)
        dayRef = ref
        return listener
    }

    fun removeDayListener(listener: ValueEventListener) {
        dayRef?.removeEventListener(listener)
    }

    /**
     * COL-12.2: Find my pet (on = true) or Stop (on = false).
     * Writes collars/<collarId>/find = { on, at }. The collar reads it every 5 s
     * and ignores a command older than 1 minute. [onDone] gets null when it worked.
     */
    fun sendFindMyPet(on: Boolean, onDone: (String?) -> Unit) {
        val id = collarId ?: run { onDone("No collar paired"); return }
        root.child("collars").child(id).child("find")
            .setValue(mapOf("on" to on, "at" to ServerValue.TIMESTAMP))
            .addOnSuccessListener { onDone(null) }
            .addOnFailureListener { e -> onDone(e.message ?: "Could not reach Firebase") }
    }

    /** COL-6: reads the newest collar reading once (used by "Set home" in Settings). */
    fun loadLatestCollar(onValue: (Map<String, Any>?) -> Unit, onError: (String) -> Unit) {
        val latest = collarLatest ?: run { onValue(null); return }
        latest.addListenerForSingleValueEvent(object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                @Suppress("UNCHECKED_CAST")
                onValue(snapshot.value as? Map<String, Any>)
            }
            override fun onCancelled(error: DatabaseError) { onError(error.message) }
        })
    }

    /**
     * UI-6.1: Saves a reading in the history with its time, so the graphs can show it later.
     * collar/latest only keeps the newest one. Same time = already saved, so it is skipped.
     */
    fun saveReadingToHistory(reading: CollarReading) {
        if (reading.timeMillis <= 0 || reading.timeMillis == lastSavedTime) return
        lastSavedTime = reading.timeMillis
        userRoot.child("collar").child("readings").child(reading.timeMillis.toString())
            .setValue(reading.toHistoryRow())

        // UI-6.1: also count it in that day's summary, so the month and year graphs
        // only load one small row per day instead of every reading.
        // history/days/2026-11-14 = { readings: 120, activeReadings: 30 }
        val count = mutableMapOf<String, Any>("readings" to ServerValue.increment(1L))
        if (HistoryRange.isActive(reading)) count["activeReadings"] = ServerValue.increment(1L)
        userRoot.child("history").child("days").child(HistoryRange.dayKey(reading.timeMillis))
            .updateChildren(count)
    }
    private var lastSavedTime = 0L

    /** UI-6.2: Loads the day summaries from [fromDay] to [toDay] (like "2026-11-14"). */
    fun loadDaySummaries(fromDay: String, toDay: String,
                         onValue: (Map<String, Map<*, *>>) -> Unit, onError: (String) -> Unit) {
        userRoot.child("history").child("days").orderByKey().startAt(fromDay).endAt(toDay)
            .addListenerForSingleValueEvent(object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    val days = mutableMapOf<String, Map<*, *>>()
                    for (day in snapshot.children) {
                        val row = day.value as? Map<*, *> ?: continue
                        days[day.key ?: continue] = row
                    }
                    onValue(days)
                }
                override fun onCancelled(error: DatabaseError) { onError(error.message) }
            })
    }

    /**
     * Bluetooth backup: a reading that came over Bluetooth goes to collar/latest,
     * the same place the Wi-Fi collar writes, so every screen sees it the same way.
     */
    fun writeLatestFromBluetooth(reading: CollarReading) {
        val row = reading.toHistoryRow().toMutableMap()
        row["receivedAt"] = reading.timeMillis
        row["source"] = "bluetooth_backup"
        // updateChildren, not setValue: keeps fields the Wi-Fi collar wrote (like batteryPercent)
        collarLatest?.updateChildren(row)
    }

    /** History for the graphs (UI-6.2): the last [count] saved readings, oldest first. */
    fun listenToReadings(count: Int, onValue: (List<CollarReading>) -> Unit,
                         onError: (String) -> Unit): ValueEventListener {
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                onValue(snapshot.children.mapNotNull { CollarReading.fromMap(it.value as? Map<*, *>) })
            }
            override fun onCancelled(error: DatabaseError) { onError(error.message) }
        }
        userRoot.child("collar").child("readings").limitToLast(count).addValueEventListener(listener)
        return listener
    }

    /**
     * UI-6.1: Loads the readings of one day (from [dayStart] to [dayEnd], in ms).
     * Each reading is saved under its time in ms (13 digits), so the keys are in time order.
     */
    fun loadReadingsBetween(dayStart: Long, dayEnd: Long,
                            onValue: (List<CollarReading>) -> Unit, onError: (String) -> Unit) {
        userRoot.child("collar").child("readings").orderByKey()
            .startAt(dayStart.toString()).endAt(dayEnd.toString())
            .addListenerForSingleValueEvent(object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    onValue(snapshot.children.mapNotNull { CollarReading.fromMap(it.value as? Map<*, *>) })
                }
                override fun onCancelled(error: DatabaseError) { onError(error.message) }
            })
    }

    /** UI-6.1: Loads the meals of one day, using the "time" saved with each feeding. */
    fun loadFeedingsBetween(dayStart: Long, dayEnd: Long,
                            onValue: (List<Map<String, Any>>) -> Unit, onError: (String) -> Unit) {
        // get() asks the server first: a single-value listener can answer from the phone's cache,
        // which may miss today's newest meals (then lowering the limit thought 0 meals were given)
        userRoot.child("feeder").child("feedings").orderByChild("time")
            .startAt(dayStart.toDouble()).endAt(dayEnd.toDouble())
            .get()
            .addOnSuccessListener { snapshot ->
                onValue(snapshot.children.mapNotNull {
                    @Suppress("UNCHECKED_CAST")
                    it.value as? Map<String, Any>
                })
            }
            .addOnFailureListener { error -> onError(error.message ?: "Could not load the meals") }
    }

    fun removeReadingsListener(count: Int, listener: ValueEventListener) {
        userRoot.child("collar").child("readings").limitToLast(count).removeEventListener(listener)
    }

    /** The meal limit saved in Firebase (settings/mealLimit), null if none or unreadable. */
    fun loadMealLimit(onDone: (Int?) -> Unit) {
        userRoot.child("settings").child("mealLimit")
            .addListenerForSingleValueEvent(object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) { onDone(MealLimit.limitFromCloud(snapshot.value)) }
                override fun onCancelled(error: DatabaseError) { onDone(null) }
            })
    }

    /**
     * UI-8.3: the limit now (settings/mealLimit) and a lower one waiting for tomorrow
     * (feeder/nextLimit = {limit, from}), which the feeder also reads.
     * onDone(current, next, nextFrom): null for anything not saved.
     */
    fun loadMealLimits(onDone: (Int?, Int?, Long?) -> Unit) {
        userRoot.child("settings").child("mealLimit")
            .addListenerForSingleValueEvent(object : ValueEventListener {
                override fun onDataChange(current: DataSnapshot) {
                    userRoot.child("feeder").child("nextLimit")
                        .addListenerForSingleValueEvent(object : ValueEventListener {
                            override fun onDataChange(next: DataSnapshot) {
                                onDone(MealLimit.limitFromCloud(current.value),
                                    MealLimit.limitFromCloud(next.child("limit").value),
                                    (next.child("from").value as? Number)?.toLong())
                            }
                            override fun onCancelled(error: DatabaseError) {
                                onDone(MealLimit.limitFromCloud(current.value), null, null)
                            }
                        })
                }
                override fun onCancelled(error: DatabaseError) { onDone(null, null, null) }
            })
    }

    /** Saves the limit now, and the lower one for tomorrow (or removes it when [next] is null). */
    fun saveMealLimits(current: Int, next: Int?, nextFrom: Long?) {
        userRoot.updateChildren(mapOf<String, Any?>(
            "settings/mealLimit" to current,
            "feeder/nextLimit" to if (next != null && nextFrom != null) mapOf("limit" to next, "from" to nextFrom) else null
        ))
    }

    /** Only the meal limit (the other settings are left as they are). */
    fun saveMealLimit(limit: Int) {
        userRoot.child("settings").child("mealLimit").setValue(limit)
    }

    /** UI-8.2: copy of the settings, so the feeder can read the meal limit. */
    fun saveSettings(settings: Map<String, Any>, onComplete: (String?) -> Unit) {
        userRoot.child("settings").setValue(settings)
            .addOnSuccessListener { onComplete(null) }
            .addOnFailureListener { onComplete(it.localizedMessage ?: "Firebase write failed") }
    }

    fun collarReadingsRef(): DatabaseReference =
        userRoot.child("collar").child("readings")
    fun collarLatestRef(): DatabaseReference? = collarLatest

    fun listenToCollarStatus(onValue: (Map<String, Any>?) -> Unit,
                             onError: (String) -> Unit): ValueEventListener =
        listenToDeviceStatus("collar", onValue, onError)

    fun listenToFeederStatus(onValue: (Map<String, Any>?) -> Unit,
                             onError: (String) -> Unit): ValueEventListener =
        listenToDeviceStatus("feeder", onValue, onError)

    private fun listenToDeviceStatus(device: String,
                                     onValue: (Map<String, Any>?) -> Unit,
                                     onError: (String) -> Unit): ValueEventListener {
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                @Suppress("UNCHECKED_CAST")
                onValue(snapshot.value as? Map<String, Any>)
            }
            override fun onCancelled(error: DatabaseError) { onError(error.message) }
        }
        userRoot.child(device).child("status").addValueEventListener(listener)
        return listener
    }

    fun removeCollarStatusListener(listener: ValueEventListener) {
        userRoot.child("collar").child("status").removeEventListener(listener)
    }

    fun removeFeederStatusListener(listener: ValueEventListener) {
        userRoot.child("feeder").child("status").removeEventListener(listener)
    }

    fun listenToFeedings(onValue: (List<Map<String, Any>>) -> Unit,
                         onError: (String) -> Unit): ValueEventListener =
        listenToFeedings(10, onValue, onError)

    /** The last [count] feedings, newest first. */
    fun listenToFeedings(count: Int, onValue: (List<Map<String, Any>>) -> Unit,
                         onError: (String) -> Unit): ValueEventListener {
        val query = userRoot.child("feeder").child("feedings").limitToLast(count)
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val rows = snapshot.children.mapNotNull {
                    @Suppress("UNCHECKED_CAST")
                    it.value as? Map<String, Any>
                }.reversed()
                onValue(rows)
            }
            override fun onCancelled(error: DatabaseError) { onError(error.message) }
        }
        query.addValueEventListener(listener)
        return listener
    }

    /** ABF-4: Feed Now with [grams] (10 to 500). */
    fun createFeedNow(grams: Int, onComplete: (String?, String?) -> Unit) {
        val commands = userRoot.child("feeder").child("commands")
        val commandRef = commands.push()
        val feedingRef = userRoot.child("feeder").child("feedings").push()
        val now = System.currentTimeMillis()
        val commandId = commandRef.key ?: run {
            onComplete(null, "Could not create command ID"); return
        }
        val feedingId = feedingRef.key ?: run {
            onComplete(null, "Could not create feeding ID"); return
        }
        val command = mapOf(
            "type" to "FEED_NOW",
            "command" to "FEED",
            "source" to "manual",
            "targetGrams" to grams,
            "status" to "pending",
            "createdAt" to now,
            "feedingId" to feedingId
        )
        val feeding = mapOf(
            "time" to now,
            "targetGrams" to grams,
            "status" to "pending",
            "source" to "feed_now",
            "commandId" to commandId
        )
        userRoot.updateChildren(
            mapOf(
                "feeder/commands/$commandId" to command,
                "feeder/feedings/$feedingId" to feeding
            )
        ).addOnSuccessListener { onComplete(commandId, null) }
            .addOnFailureListener { onComplete(null, it.localizedMessage ?: "Firebase write failed") }
    }

    /**
     * FD-1.3: saves the daily meals (up to 6) in feeder/schedule, and tells the feeder right away
     * with a SET_SCHEDULE command. The feeder also reads feeder/schedule every minute, in case
     * it missed the command. An empty list turns the schedule off.
     * The first meal is also written as hour/minute/targetGrams, for feeders with the one-meal code.
     * The feeder adds each meal to feeder/feedings when it gives it.
     */
    fun saveSchedule(meals: List<MealPlan.Meal>, onComplete: (String?, String?) -> Unit) {
        val commandRef = userRoot.child("feeder").child("commands").push()
        val commandId = commandRef.key ?: run {
            onComplete(null, "Could not create command ID"); return
        }
        val now = System.currentTimeMillis()
        val list = MealPlan.toFirebase(meals)
        val first = MealPlan.sorted(meals).firstOrNull()
        val schedule = mapOf(
            "enabled" to meals.isNotEmpty(),
            "meals" to list.ifEmpty { null },
            "hour" to first?.hour,
            "minute" to first?.minute,
            "targetGrams" to first?.grams,
            "updatedAt" to now,
            "nextFeedingId" to null       // older versions made a planned meal here, no longer used
        )
        val command = mapOf(
            "type" to "SET_SCHEDULE",
            "command" to "MEALS",
            "source" to "app",
            "enabled" to meals.isNotEmpty(),
            "meals" to list.ifEmpty { null },
            "status" to "pending",
            "createdAt" to now
        )
        userRoot.updateChildren(
            mapOf(
                "feeder/schedule" to schedule,
                "feeder/commands/$commandId" to command
            )
        ).addOnSuccessListener { onComplete(commandId, null) }
            .addOnFailureListener { onComplete(null, it.localizedMessage ?: "Firebase write failed") }
    }

    fun updateFeedingStatus(feedingId: String, status: String) {
        userRoot.child("feeder").child("feedings").child(feedingId).updateChildren(
            mapOf("status" to status, "updatedAt" to System.currentTimeMillis())
        )
    }

    fun addAlert(type: String, message: String) {
        userRoot.child("alerts").push().setValue(
            mapOf("type" to type, "message" to message, "time" to System.currentTimeMillis(), "status" to "new")
        )
    }

    fun removeCollarListener(listener: ValueEventListener) {
        collarLatest?.removeEventListener(listener)
    }

    fun removeFeedingsListener(listener: ValueEventListener) = removeFeedingsListener(10, listener)

    fun removeFeedingsListener(count: Int, listener: ValueEventListener) {
        userRoot.child("feeder").child("feedings").limitToLast(count).removeEventListener(listener)
    }
}
