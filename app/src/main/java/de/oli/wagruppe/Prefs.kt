package de.oli.wagruppe

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** Ein Treffer: eine Nachricht aus einer der Gruppen kam zu Zeitpunkt [time] an. */
data class GroupEvent(val group: String, val time: Long, val media: Boolean = true)

/** Eine kopierte Datei (für Verlauf und Rückgängig). */
data class HistoryEntry(
    val time: Long, val group: String, val name: String, val uri: String,
    val video: Boolean, val undone: Boolean,
    val fileKey: String = "", val hash: String = "",
)

/** Einstellungen, erkannte Gruppen-Nachrichten, Verlauf und schon kopierte Dateien. */
object Prefs {
    private const val NAME = "settings"

    private fun sp(c: Context): SharedPreferences = c.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    // ---- Gruppen ----
    fun groups(c: Context): List<String> {
        val raw = sp(c).getString("groups", null)
        if (raw == null) {
            // Übernahme aus Version 1
            val old = sp(c).getString("group_name", "") ?: ""
            return if (old.isBlank()) emptyList() else listOf(old)
        }
        val a = JSONArray(raw)
        return (0 until a.length()).map { a.getString(it) }.filter { it.isNotBlank() }
    }

    fun setGroups(c: Context, list: List<String>) {
        val clean = list.map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }
        sp(c).edit().putString("groups", JSONArray(clean).toString()).apply()
    }

    // ---- Optionen ----
    private fun bool(c: Context, k: String, d: Boolean) = sp(c).getBoolean(k, d)
    private fun setBool(c: Context, k: String, v: Boolean) = sp(c).edit().putBoolean(k, v).apply()

    fun autoSave(c: Context) = bool(c, "auto_save", false)
    fun setAutoSave(c: Context, v: Boolean) = setBool(c, "auto_save", v)
    fun copyImages(c: Context) = bool(c, "copy_images", true)
    fun setCopyImages(c: Context, v: Boolean) = setBool(c, "copy_images", v)
    fun copyVideos(c: Context) = bool(c, "copy_videos", true)
    fun setCopyVideos(c: Context, v: Boolean) = setBool(c, "copy_videos", v)
    fun copyGifs(c: Context) = bool(c, "copy_gifs", false)
    fun setCopyGifs(c: Context, v: Boolean) = setBool(c, "copy_gifs", v)
    fun copyDocuments(c: Context) = bool(c, "copy_documents", true)
    fun setCopyDocuments(c: Context, v: Boolean) = setBool(c, "copy_documents", v)
    fun copyPrivate(c: Context) = bool(c, "copy_private_folders", false)
    fun setCopyPrivate(c: Context, v: Boolean) = setBool(c, "copy_private_folders", v)

    /** Kleinere Dateien werden ignoriert (Sticker, Mini-Vorschaubilder). */
    fun minSizeKb(c: Context): Int = sp(c).getInt("min_size_kb", 30)
    fun setMinSizeKb(c: Context, v: Int) = sp(c).edit().putInt("min_size_kb", v.coerceIn(0, 10_000)).apply()

    /** Wie lange nach einer Gruppen-Nachricht neue Dateien dieser Gruppe zugeordnet werden. */
    fun windowSeconds(c: Context): Int = sp(c).getInt("window_seconds_v2", 60)

    // ---- erkannte Nachrichten (schreibt der Benachrichtigungs-Dienst, sonst nichts) ----
    /**
     * Neue Nachricht(en) aus einem WhatsApp-Chat (jeder Chat, nicht nur die eingestellten Gruppen –
     * so kann man später entscheiden, zu welchem Chat eine Datei am besten passt).
     */
    @Synchronized
    fun addEvent(c: Context, chat: String, time: Long, media: Boolean, configured: Boolean) {
        val keepFrom = System.currentTimeMillis() - 14L * 24 * 3600 * 1000
        val list = events(c).filter { it.time >= keepFrom }.toMutableList()
        if (list.any { it.group == chat && kotlin.math.abs(it.time - time) < 2_000L && (it.media || !media) }) return
        list.add(GroupEvent(chat, time, media))
        val a = JSONArray()
        list.sortedBy { it.time }.takeLast(6000).forEach { a.put(JSONObject().put("g", it.group).put("t", it.time).put("m", it.media)) }
        val e = sp(c).edit().putString("events", a.toString())
        if (configured) e.putLong("last_event_" + chat.lowercase(), time)
        e.apply()
    }

    /** Zeitstempel der neuesten Nachricht, die wir von diesem Chat schon gesehen haben. */
    fun lastMsgTime(c: Context, chat: String): Long = sp(c).getLong("last_msg_" + chat.lowercase(), 0L)
    fun setLastMsgTime(c: Context, chat: String, t: Long) = sp(c).edit().putLong("last_msg_" + chat.lowercase(), t).apply()

    fun events(c: Context): List<GroupEvent> {
        val a = JSONArray(sp(c).getString("events", "[]"))
        return (0 until a.length()).map { val o = a.getJSONObject(it); GroupEvent(o.getString("g"), o.getLong("t"), o.optBoolean("m", true)) }
    }

    /** Zuletzt gesehene WhatsApp-Chatnamen (nur Namen), damit man den Gruppennamen exakt übernehmen kann. */
    @Synchronized
    fun addSeenChat(c: Context, name: String) {
        if (name.isBlank()) return
        val list = seenChats(c).filter { it != name }
        sp(c).edit().putString("seen_chats", JSONArray(listOf(name) + list.take(9)).toString()).apply()
    }

    fun seenChats(c: Context): List<String> {
        val a = JSONArray(sp(c).getString("seen_chats", "[]"))
        return (0 until a.length()).map { a.getString(it) }
    }

    fun lastEventTime(c: Context, group: String): Long = sp(c).getLong("last_event_" + group.lowercase(), 0L)

    fun lastListenerTime(c: Context): Long = sp(c).getLong("listener_connected", 0L)
    fun setListenerConnected(c: Context) = sp(c).edit().putLong("listener_connected", System.currentTimeMillis()).apply()

    fun lastRun(c: Context): Long = sp(c).getLong("last_run", 0L)
    fun setLastRun(c: Context, t: Long) = sp(c).edit().putLong("last_run", t).apply()

    // ---- schon kopierte Dateien ----
    @Synchronized
    fun isSeenFile(c: Context, key: String) = sp(c).getStringSet("copied_files", emptySet())!!.contains(key)

    @Synchronized
    fun hashes(c: Context): Set<String> = HashSet(sp(c).getStringSet("hashes", emptySet())!!)

    fun hideDuplicates(c: Context) = bool(c, "hide_duplicates", true)
    fun setHideDuplicates(c: Context, v: Boolean) = setBool(c, "hide_duplicates", v)
    fun markSimilar(c: Context) = bool(c, "mark_similar", true)
    fun setMarkSimilar(c: Context, v: Boolean) = setBool(c, "mark_similar", v)

    @Synchronized
    fun hasHash(c: Context, h: String) = sp(c).getStringSet("hashes", emptySet())!!.contains(h)

    @Synchronized
    fun markFile(c: Context, key: String, hash: String?) {
        val files = HashSet(sp(c).getStringSet("copied_files", emptySet())!!).apply { add(key) }
        val e = sp(c).edit().putStringSet("copied_files", files)
        if (hash != null) e.putStringSet("hashes", HashSet(sp(c).getStringSet("hashes", emptySet())!!).apply { add(hash) })
        e.apply()
    }

    // ---- Verlauf ----
    @Synchronized
    fun history(c: Context): List<HistoryEntry> {
        val a = JSONArray(sp(c).getString("history", "[]"))
        return (0 until a.length()).map {
            val o = a.getJSONObject(it)
            HistoryEntry(o.getLong("t"), o.getString("g"), o.getString("n"), o.getString("u"),
                o.optBoolean("v"), o.optBoolean("x"), o.optString("k"), o.optString("h"))
        }
    }

    @Synchronized
    private fun saveHistory(c: Context, list: List<HistoryEntry>) {
        val a = JSONArray()
        list.take(300).forEach {
            a.put(JSONObject().put("t", it.time).put("g", it.group).put("n", it.name).put("u", it.uri)
                .put("v", it.video).put("x", it.undone).put("k", it.fileKey).put("h", it.hash))
        }
        sp(c).edit().putString("history", a.toString()).apply()
    }

    @Synchronized
    fun addHistory(c: Context, e: HistoryEntry) = saveHistory(c, listOf(e) + history(c))

    @Synchronized
    fun markUndone(c: Context, uri: String) =
        saveHistory(c, history(c).map { if (it.uri == uri) it.copy(undone = true) else it })

    /** Nach "Rückgängig": Datei gilt wieder als neu und kann erneut ausgewählt werden. */
    @Synchronized
    fun unmarkFile(c: Context, key: String, hash: String) {
        val e = sp(c).edit()
        if (key.isNotEmpty()) e.putStringSet("copied_files", HashSet(sp(c).getStringSet("copied_files", emptySet())!!).apply { remove(key) })
        if (hash.isNotEmpty()) e.putStringSet("hashes", HashSet(sp(c).getStringSet("hashes", emptySet())!!).apply { remove(hash) })
        e.apply()
    }

    // ---- Ansicht, Einrichtung, übersprungene (Wisch-Ansicht) ----
    const val LAYOUT_CLEAN = "klar"
    const val LAYOUT_DAYS = "tage"
    const val LAYOUT_SWIPE = "wischen"
    fun layout(c: Context): String = sp(c).getString("layout", LAYOUT_DAYS) ?: LAYOUT_DAYS
    fun setLayout(c: Context, v: String) = sp(c).edit().putString("layout", v).apply()

    fun collectGroup(c: Context): String = sp(c).getString("collect_group", "") ?: ""
    fun collectStart(c: Context): Long = sp(c).getLong("collect_start", 0L)
    fun setCollect(c: Context, group: String, start: Long) =
        sp(c).edit().putString("collect_group", group).putLong("collect_start", start).apply()

    fun setupDone(c: Context) = bool(c, "setup_done", false)
    fun setSetupDone(c: Context, v: Boolean) = setBool(c, "setup_done", v)

    @Synchronized
    fun isSkipped(c: Context, key: String) = sp(c).getStringSet("skipped", emptySet())!!.contains(key)
    @Synchronized
    fun skip(c: Context, key: String) =
        sp(c).edit().putStringSet("skipped", HashSet(sp(c).getStringSet("skipped", emptySet())!!).apply { add(key) }).apply()
    @Synchronized
    fun unskip(c: Context, key: String) =
        sp(c).edit().putStringSet("skipped", HashSet(sp(c).getStringSet("skipped", emptySet())!!).apply { remove(key) }).apply()
    fun clearSkipped(c: Context) = sp(c).edit().remove("skipped").apply()

    fun copiedCount(c: Context): Int = history(c).count { !it.undone }
}
