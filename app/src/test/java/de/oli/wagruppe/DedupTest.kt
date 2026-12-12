package de.oli.wagruppe

import de.oli.wagruppe.Dedup.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DedupTest {
    private fun item(id: String, t: Long, fp: String?, h: Long? = null, saved: Boolean = false) = Dedup.Item(id, t, fp, h, saved)

    @Test fun sameContentDifferentNameIsDuplicate() {
        val a = item("IMG-1.jpg", 100, "X")
        val b = item("IMG-1-1.jpg", 200, "X")   // WhatsApp-Kopie mit "-1"
        Dedup.classify(listOf(b, a), emptySet())
        assertEquals(State.NEW, a.state)          // älteste = Original
        assertEquals(State.DUP_LIST, b.state)
    }

    @Test fun differentContentStaysNew() {
        val a = item("a", 1, "X"); val b = item("b", 2, "Y")
        Dedup.classify(listOf(a, b), emptySet())
        assertEquals(State.NEW, a.state); assertEquals(State.NEW, b.state)
    }

    @Test fun alreadyInGalleryIsDuplicate() {
        val a = item("a", 1, "X")
        Dedup.classify(listOf(a), setOf("X"))
        assertEquals(State.DUP_SAVED, a.state)
    }

    @Test fun savedWinsOverDuplicate() {
        val a = item("a", 1, "X", saved = true)
        val b = item("b", 2, "X")
        Dedup.classify(listOf(a, b), setOf("X"))
        assertEquals(State.SAVED, a.state)
        assertEquals(State.DUP_SAVED, b.state)
    }

    @Test fun missingFingerprintNeverDuplicate() {
        val a = item("a", 1, null); val b = item("b", 2, null)
        Dedup.classify(listOf(a, b), emptySet())
        assertEquals(State.NEW, b.state)
    }

    @Test fun similarImageFlaggedNotSkipped() {
        val a = item("a", 1, "X", h = 0b1011_0000L)
        val b = item("b", 2, "Y", h = 0b1011_0011L)   // 2 Bits Unterschied
        val c = item("c", 3, "Z", h = -1L)             // ganz anders
        Dedup.classify(listOf(a, b, c), emptySet())
        assertFalse(a.similar)
        assertTrue(b.similar); assertEquals(State.NEW, b.state)
        assertFalse(c.similar)
    }

    @Test fun similarToSavedImage() {
        val a = item("a", 1, "Y", h = 0x0FL)
        Dedup.classify(listOf(a), emptySet(), listOf(0x0EL))
        assertTrue(a.similar)
    }

    @Test fun dhashGradient() {
        val left = IntArray(72) { i -> 255 - (i % 9) * 20 }   // nach rechts dunkler -> alle Bits 1
        assertEquals(-1L, Dedup.dhash(left))
        val right = IntArray(72) { i -> (i % 9) * 20 }        // nach rechts heller -> alle Bits 0
        assertEquals(0L, Dedup.dhash(right))
        assertEquals(64, Dedup.distance(Dedup.dhash(left), Dedup.dhash(right)))
    }
}
