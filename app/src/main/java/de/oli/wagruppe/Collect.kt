package de.oli.wagruppe

/**
 * Reine Logik für den Sammel-Modus (mit Unit-Tests).
 * Beim Start merkt sich die App, welche Dateien es schon gibt. Alles, was danach neu
 * dazukommt, hat man in der Zwischenzeit in WhatsApp angetippt und heruntergeladen.
 * Das funktioniert unabhängig von Datei-Zeitstempeln (die WhatsApp evtl. auf das Sendedatum setzt).
 */
object Collect {
    /** Sitzungen älter als das werden automatisch beendet. */
    const val MAX_AGE_MS = 12L * 3600 * 1000
    /** Dateien, die gerade erst geschrieben wurden, könnten noch laden. */
    const val SETTLE_MS = 4_000L

    class FileInfo(val path: String, val modified: Long)

    class Diff(val ready: List<FileInfo>, val stillLoading: Int)

    fun diff(before: Set<String>, now: List<FileInfo>, nowMs: Long): Diff {
        val fresh = now.filter { it.path !in before }
        val loading = fresh.count { nowMs - it.modified in 0 until SETTLE_MS }
        return Diff(fresh.filter { nowMs - it.modified !in 0 until SETTLE_MS }, loading)
    }

    fun expired(startMs: Long, nowMs: Long) = startMs > 0 && nowMs - startMs > MAX_AGE_MS
}
