package com.example.pettracker

import com.example.pettracker.FeederPairing.SeenFeeder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** COM-7: the rules behind the Pair your feeder page. */
class FeederPairingTest {

    private val now = 1_800_000_000_000L
    private val me = "uid-me"

    @Test
    fun cleansTypedIds() {
        assertEquals("PF-C9EDE0", FeederPairing.normalizeId("pf-c9ede0"))
        assertEquals("PF-C9EDE0", FeederPairing.normalizeId(" PF C9EDE0 "))
        assertEquals("PF-C9EDE0", FeederPairing.normalizeId("c9ede0"))
        assertNull(FeederPairing.normalizeId("PC-3C71F2"))   // a collar ID
        assertNull(FeederPairing.normalizeId("PF-C9ED"))
        assertNull(FeederPairing.normalizeId("PF-C9EDEZ"))
    }

    @Test
    fun onlineFor90Seconds() {
        assertTrue(FeederPairing.isOnline(now - 30_000, now))
        assertTrue(FeederPairing.isOnline(now - 89_000, now))
        assertFalse(FeederPairing.isOnline(now - 91_000, now))
        assertFalse(FeederPairing.isOnline(null, now))
        assertFalse(FeederPairing.isOnline(0, now))
    }

    @Test
    fun picksNewestFreeFeeder() {
        val feeders = listOf(
            SeenFeeder("PF-000001", now - 20_000, null),
            SeenFeeder("PF-000002", now - 5_000, "someone-else"),   // another account's
            SeenFeeder("PF-000003", now - 10_000, null),
            SeenFeeder("PF-000004", now - 200_000, null)            // not seen lately
        )
        assertEquals("PF-000003", FeederPairing.pickFound(feeders, me, emptySet(), now)?.id)
        assertEquals("PF-000001", FeederPairing.pickFound(feeders, me, setOf("PF-000003"), now)?.id)
        assertNull(FeederPairing.pickFound(feeders, me, setOf("PF-000001", "PF-000003"), now))
    }

    @Test
    fun myOwnFeederCanBeFoundAgain() {
        val feeders = listOf(SeenFeeder("PF-C9EDE0", now - 5_000, me))
        assertEquals("PF-C9EDE0", FeederPairing.pickFound(feeders, me, emptySet(), now)?.id)
    }
}
