package com.example.pettracker

/**
 * COM-7: the small rules behind pairing a feeder (same idea as [CollarPairing]).
 * No Android code here, so they can be tested with plain unit tests.
 *
 * Every feeder has an ID made from its chip, like PF-C9EDE0 (printed in the Serial Monitor
 * when it starts). Once on Wi-Fi it writes feeders/<ID>/seenAt every 30 seconds.
 */
object FeederPairing {

    /** The feeder writes seenAt every 30 seconds, so 90 seconds of silence = offline. */
    const val ONLINE_MS = 90_000L

    /** "Feeder found" only shows feeders seen in the last 90 seconds. */
    const val FOUND_WITHIN_MS = ONLINE_MS

    /** One feeder seen in Firebase: its ID, when it last checked in (ms), and who it is paired with. */
    data class SeenFeeder(val id: String, val seenAt: Long, val owner: String?)

    /**
     * Cleans up a typed ID: "pf-c9ede0", "PF C9EDE0" or "c9ede0" all give "PF-C9EDE0".
     * Returns null if it is not a feeder ID.
     */
    @JvmStatic
    fun normalizeId(text: String): String? {
        val hex = text.trim().uppercase().replace(" ", "").replace("-", "").removePrefix("PF")
        if (hex.length != 6 || hex.any { it !in "0123456789ABCDEF" }) return null
        return "PF-$hex"
    }

    /** True if the feeder checked in during the last 90 seconds. */
    @JvmStatic
    fun isOnline(seenAt: Long?, now: Long): Boolean =
        seenAt != null && seenAt > 0 && now - seenAt < ONLINE_MS

    /**
     * Picks the feeder to show on the "Feeder found" screen: seen recently,
     * not paired with another account, and not one the owner said "Not my feeder" to.
     * The newest one wins.
     */
    @JvmStatic
    fun pickFound(feeders: List<SeenFeeder>, myUid: String, skipped: Set<String>, now: Long): SeenFeeder? =
        feeders.filter {
            now - it.seenAt < FOUND_WITHIN_MS &&
                (it.owner == null || it.owner == myUid) &&
                it.id !in skipped
        }.maxByOrNull { it.seenAt }
}
