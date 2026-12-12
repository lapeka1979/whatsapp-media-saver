package de.oli.wagruppe

import android.content.Context
import android.content.SharedPreferences
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Einstellungen, Protokoll und die Liste schon kopierter Dateien. */
object Prefs {
    private const val NAME = "settings"
    private const val KEY_GROUP = "group_name"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_PRIVATE = "copy_private_folders"
    private const val KEY_WINDOW = "window_seconds"
    private const val KEY_LOG = "log"
    private const val KEY_SEEN = "seen_chats"
    private const val KEY_COPIED = "copied_files"

    private fun sp(c: Context): SharedPreferences = c.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun groupName(c: Context): String = sp(c).getString(KEY_GROUP, "") ?: ""
    fun setGroupName(c: Context, v: String) = sp(c).edit().putString(KEY_GROUP, v.trim()).apply()

    fun enabled(c: Context): Boolean = sp(c).getBoolean(KEY_ENABLED, true)
    fun setEnabled(c: Context, v: Boolean) = sp(c).edit().putBoolean(KEY_ENABLED, v).apply()

    fun copyPrivate(c: Context): Boolean = sp(c).getBoolean(KEY_PRIVATE, false)
    fun setCopyPrivate(c: Context, v: Boolean) = sp(c).edit().putBoolean(KEY_PRIVATE, v).apply()

    /** Wie lange nach einer Gruppen-Nachricht neue Dateien dieser Gruppe zugeordnet werden. */
    fun windowSeconds(c: Context): Int = sp(c).getInt(KEY_WINDOW, 120)
    fun setWindowSeconds(c: Context, v: Int) = sp(c).edit().putInt(KEY_WINDOW, v.coerceIn(15, 900)).apply()

    // ---- schon kopierte Dateien (Pfad|Größe) ----
    @Synchronized
    fun isCopied(c: Context, key: String): Boolean =
        sp(c).getStringSet(KEY_COPIED, emptySet())!!.contains(key)

    @Synchronized
    fun markCopied(c: Context, key: String) {
        val set = HashSet(sp(c).getStringSet(KEY_COPIED, emptySet())!!)
        set.add(key)
        sp(c).edit().putStringSet(KEY_COPIED, set).apply()
    }

    @Synchronized
    fun copiedCount(c: Context): Int = sp(c).getStringSet(KEY_COPIED, emptySet())!!.size

    // ---- Protokoll ----
    @Synchronized
    fun log(c: Context, msg: String) {
        val time = SimpleDateFormat("dd.MM. HH:mm:ss", Locale.GERMANY).format(Date())
        val lines = (sp(c).getString(KEY_LOG, "") ?: "").split('\n').filter { it.isNotBlank() }
        val newLines = (listOf("$time  $msg") + lines).take(60)
        sp(c).edit().putString(KEY_LOG, newLines.joinToString("\n")).apply()
    }

    fun logText(c: Context): String = sp(c).getString(KEY_LOG, "") ?: ""

    // ---- zuletzt gesehene WhatsApp-Chatnamen (hilft, den Gruppennamen exakt zu finden) ----
    @Synchronized
    fun addSeenChat(c: Context, name: String) {
        if (name.isBlank()) return
        val list = (sp(c).getString(KEY_SEEN, "") ?: "").split('\n').filter { it.isNotBlank() && it != name }
        sp(c).edit().putString(KEY_SEEN, (listOf(name) + list).take(8).joinToString("\n")).apply()
    }

    fun seenChats(c: Context): List<String> =
        (sp(c).getString(KEY_SEEN, "") ?: "").split('\n').filter { it.isNotBlank() }
}
