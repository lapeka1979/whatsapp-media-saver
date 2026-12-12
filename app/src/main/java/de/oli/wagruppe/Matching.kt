package de.oli.wagruppe

import java.text.Normalizer

/**
 * Reine Logik ohne Android-Abhängigkeiten (deshalb mit Unit-Tests abgesichert):
 * Gruppennamen in WhatsApp-Benachrichtigungen erkennen und Dateien Nachrichten zuordnen.
 */
object Matching {
    private val INVISIBLE = Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2069\\uFEFF\\uFE0F]")
    private val COUNT = Regex("\\s*\\(\\d+[^)]*\\)\\s*$")
    private val QUOTES = Regex("[„“”«»‚‘’\"']")
    private val SPACES = Regex("\\s+")
    private val NON_WORD = Regex("[^\\p{L}\\p{N} ]")

    /** Kleinschreibung, unsichtbare Steuerzeichen, Anführungszeichen und doppelte Leerzeichen entfernen. */
    fun norm(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFC)
        .replace(INVISIBLE, "")
        .replace(QUOTES, "")
        .replace(SPACES, " ")
        .trim().lowercase()

    /** "Gruppe (3 Nachrichten): Anna" -> "Gruppe";  "Anna @ Gruppe" -> "Gruppe" */
    fun cleanTitle(t: String): String {
        var s = t.replace(INVISIBLE, "").trim()
        if (s.contains(" @ ")) s = s.substringAfterLast(" @ ")
        s = s.substringBefore(": ")
        return s.replace(COUNT, "").trim()
    }

    private fun words(s: String) = s.replace(NON_WORD, " ").replace(SPACES, " ").trim()

    fun matches(title: String, group: String): Boolean {
        val g = norm(group)
        if (g.isEmpty()) return false
        val a = norm(title)
        if (a == g || norm(cleanTitle(title)) == g) return true
        if (a.startsWith("$g:") || a.startsWith("$g (") || a.endsWith(" @ $g")) return true
        // Notlösung: Name kommt als ganze Wortfolge im Titel vor (z. B. mit Emoji davor/dahinter)
        val aw = words(a)
        val gw = words(g)
        return gw.length >= 3 && (aw == gw || aw.startsWith("$gw ") || aw.endsWith(" $gw") || aw.contains(" $gw "))
    }

    /** Welche der eingestellten Gruppen steckt in einem der Titel? Die erste passende gewinnt. */
    fun findGroup(titles: List<String>, groups: List<String>): String? =
        groups.firstOrNull { g -> titles.any { matches(it, g) } }

    /**
     * Zu welcher Nachricht gehört eine Datei, die um [mtime] fertig gespeichert wurde?
     * [events] enthält Nachrichten ALLER Chats. Gewählt wird die letzte Medien-Nachricht davor
     * (ersatzweise irgendeine Nachricht). Gehört sie zu einem anderen Chat, ist die Datei nicht von der Gruppe.
     */
    fun eventFor(mtime: Long, events: List<GroupEvent>, windowMs: Long, earlyMs: Long = 10_000L): GroupEvent? {
        val inWindow = events.filter { mtime >= it.time - earlyMs && mtime <= it.time + windowMs }
        return inWindow.filter { it.media }.maxByOrNull { it.time } ?: inWindow.maxByOrNull { it.time }
    }

    /** Eine Nachricht aus einer Benachrichtigung (MessagingStyle): Zeitstempel und Text. */
    class Msg(val time: Long, val text: String?)

    private val MEDIA_EMOJI = listOf("📷", "📸", "🎥", "📹", "🎬", "👾", "📄", "🖼")
    private val MEDIA_WORDS = Regex("\\b(foto|fotos|photo|photos|bild|bilder|image|video|videos|gif|dokument|document)\\b", RegexOption.IGNORE_CASE)

    /** Deutet der Nachrichtentext auf ein Bild/Video hin? (WhatsApp zeigt z. B. „📷 Foto“ oder „🎥 Video“.) */
    fun isMediaText(text: String?): Boolean {
        if (text.isNullOrBlank()) return false
        return MEDIA_EMOJI.any { text.contains(it) } || MEDIA_WORDS.containsMatchIn(text)
    }

    /** Nur Nachrichten, die neuer sind als die zuletzt gesehene – WhatsApp postet alte Benachrichtigungen oft erneut. */
    fun newMessages(msgs: List<Msg>, lastSeen: Long): List<Msg> = msgs.filter { it.time > lastSeen }
}
