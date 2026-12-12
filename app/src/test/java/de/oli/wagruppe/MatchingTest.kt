package de.oli.wagruppe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Titel-Formate, wie WhatsApp sie in Benachrichtigungen verwendet (verschiedene Versionen/Android-Versionen). */
class MatchingTest {
    private val g = "Die glorreichen Sieben"

    @Test fun exactTitle() = assertTrue(Matching.matches("Die glorreichen Sieben", g))
    @Test fun caseAndSpaces() = assertTrue(Matching.matches("  die  Glorreichen sieben ", g))
    @Test fun messageCount() = assertTrue(Matching.matches("Die glorreichen Sieben (3 Nachrichten)", g))
    @Test fun messageCountEnglish() = assertTrue(Matching.matches("Die glorreichen Sieben (12 messages)", g))
    @Test fun groupColonSender() = assertTrue(Matching.matches("Die glorreichen Sieben: Anna", g))
    @Test fun countAndSender() = assertTrue(Matching.matches("Die glorreichen Sieben (2 Nachrichten): Anna", g))
    @Test fun senderAtGroup() = assertTrue(Matching.matches("Anna @ Die glorreichen Sieben", g))
    @Test fun invisibleChars() = assertTrue(Matching.matches("‎Die glorreichen Sieben‏", g))
    @Test fun emojiAround() = assertTrue(Matching.matches("🍻 Die glorreichen Sieben 🍻", g))
    @Test fun emojiInConfiguredName() = assertTrue(Matching.matches("Die glorreichen Sieben", "🍻 Die glorreichen Sieben"))
    @Test fun quotesTyped() = assertTrue(Matching.matches("Die glorreichen Sieben", "„Die glorreichen Sieben“"))
    @Test fun nfdUmlaut() = assertTrue(Matching.matches("Müller Familie", "Müller Familie"))

    @Test fun otherGroup() = assertFalse(Matching.matches("Die glorreichen Acht", g))
    @Test fun personChat() = assertFalse(Matching.matches("Anna", g))
    @Test fun summary() = assertFalse(Matching.matches("5 Nachrichten aus 3 Chats", g))
    @Test fun prefixOnlyIsNotEnough() = assertFalse(Matching.matches("Die glorreichen", g))
    @Test fun emptyGroup() = assertFalse(Matching.matches("Irgendwas", ""))
    @Test fun shortNameNoFuzzy() = assertFalse(Matching.matches("Haus am See", "am"))
    @Test fun shortNameExact() = assertTrue(Matching.matches("AB", "ab"))

    @Test fun cleanTitles() {
        assertEquals("Die glorreichen Sieben", Matching.cleanTitle("Die glorreichen Sieben (3 Nachrichten): Anna"))
        assertEquals("Die glorreichen Sieben", Matching.cleanTitle("Anna @ Die glorreichen Sieben"))
        assertEquals("Anna", Matching.cleanTitle("Anna"))
    }

    @Test fun findGroupPicksConfigured() {
        val groups = listOf("Verein", g)
        assertEquals(g, Matching.findGroup(listOf("Die glorreichen Sieben", "Anna"), groups))
        assertEquals("Verein", Matching.findGroup(listOf("Verein (2 Nachrichten)"), groups))
        assertNull(Matching.findGroup(listOf("Mama"), groups))
    }

    @Test fun eventWindow() {
        val e1 = GroupEvent(g, 1_000_000L)
        val e2 = GroupEvent("Verein", 1_100_000L)
        val events = listOf(e1, e2)
        val win = 120_000L
        assertEquals(e1, Matching.eventFor(1_000_000L + 5_000, events, win))      // kurz nach Nachricht
        assertEquals(e1, Matching.eventFor(1_000_000L - 10_000, events, win))     // Datei minimal vor Benachrichtigung
        assertNull(Matching.eventFor(1_000_000L - 30_000, events, win))           // zu früh
        assertEquals(e2, Matching.eventFor(1_100_000L + 1_000, events, win))      // neuere Nachricht gewinnt
        assertNull(Matching.eventFor(1_100_000L + 200_000, events, win))          // zu spät
    }
}
