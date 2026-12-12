package de.oli.wagruppe

/**
 * Reine Logik ohne Android (mit Unit-Tests): erkennt doppelte und ähnliche Dateien.
 *  - gleicher Inhalts-Fingerabdruck = doppelt (auch bei anderem Dateinamen, weitergeleitet, „-1“ usw.)
 *  - ähnlicher Bild-Hash (dHash, Abstand ≤ [SIMILAR_BITS]) = „ähnlich“ (z. B. neu komprimiert); nur markiert
 */
object Dedup {
    const val SIMILAR_BITS = 6

    enum class State { NEW, SAVED, DUP_SAVED, DUP_LIST }

    class Item(
        val id: String,           // Pfad|Größe
        val time: Long,
        val fp: String?,          // Inhalts-Fingerabdruck
        val dhash: Long?,         // Bild-Ähnlichkeits-Hash (nur Bilder)
        val alreadySaved: Boolean,
    ) {
        var state = State.NEW
        var similar = false
    }

    /**
     * @param savedFps Fingerabdrücke schon gespeicherter oder in der Galerie vorhandener Dateien
     * @param savedHashes Bild-Hashes schon gespeicherter Dateien (für „ähnlich“)
     * Das älteste Exemplar gilt als Original, spätere Kopien als doppelt.
     */
    fun classify(items: List<Item>, savedFps: Set<String>, savedHashes: Collection<Long> = emptyList()): List<Item> {
        val seenFps = HashSet<String>()
        val keptHashes = ArrayList<Long>(savedHashes)
        for (it in items.sortedBy { it.time }) {
            it.state = when {
                it.alreadySaved -> State.SAVED
                it.fp != null && it.fp in savedFps -> State.DUP_SAVED
                it.fp != null && it.fp in seenFps -> State.DUP_LIST
                else -> State.NEW
            }
            if (it.fp != null) seenFps.add(it.fp)
            val h = it.dhash
            if (h != null && it.state != State.DUP_LIST && it.state != State.DUP_SAVED) {
                if (it.state == State.NEW) it.similar = keptHashes.any { k -> distance(k, h) <= SIMILAR_BITS }
                keptHashes.add(h)
            }
        }
        return items
    }

    fun distance(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)

    /** dHash aus einem 9×8-Graustufenbild (Zeilen nacheinander, Werte 0..255). */
    fun dhash(gray: IntArray): Long {
        require(gray.size == 72)
        var h = 0L
        var bit = 0
        for (y in 0 until 8) for (x in 0 until 8) {
            if (gray[y * 9 + x] > gray[y * 9 + x + 1]) h = h or (1L shl bit)
            bit++
        }
        return h
    }
}
