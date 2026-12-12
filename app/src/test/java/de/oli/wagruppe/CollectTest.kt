package de.oli.wagruppe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CollectTest {
    private fun f(p: String, m: Long) = Collect.FileInfo(p, m)

    @Test fun onlyNewFilesCount() {
        val before = setOf("/a.jpg", "/b.jpg")
        val d = Collect.diff(before, listOf(f("/a.jpg", 0), f("/b.jpg", 0), f("/c.jpg", 1_000)), nowMs = 100_000)
        assertEquals(listOf("/c.jpg"), d.ready.map { it.path })
        assertEquals(0, d.stillLoading)
    }

    @Test fun oldTimestampOnNewFileStillCounts() {
        // WhatsApp könnte das alte Sendedatum als Zeitstempel setzen – zählt trotzdem als neu
        val d = Collect.diff(emptySet(), listOf(f("/alt.jpg", 1L)), nowMs = 100_000)
        assertEquals(1, d.ready.size)
    }

    @Test fun fileStillLoadingIsHeldBack() {
        val d = Collect.diff(emptySet(), listOf(f("/v.mp4", 99_000), f("/x.jpg", 50_000)), nowMs = 100_000)
        assertEquals(listOf("/x.jpg"), d.ready.map { it.path })
        assertEquals(1, d.stillLoading)
    }

    @Test fun expiry() {
        assertFalse(Collect.expired(0, 999_999_999))
        assertFalse(Collect.expired(1_000, 1_000 + 3_600_000))
        assertTrue(Collect.expired(1_000, 1_000 + Collect.MAX_AGE_MS + 1))
    }
}
