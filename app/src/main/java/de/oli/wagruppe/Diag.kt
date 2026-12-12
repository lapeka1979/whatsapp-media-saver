package de.oli.wagruppe

import android.content.Context
import android.os.Build
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Kleines Diagnose-Protokoll (letzte 150 Zeilen), das man aus den Einstellungen teilen kann. Keine Nachrichtentexte. */
object Diag {
    private const val FILE = "diag.log"
    private const val MAX = 150

    @Synchronized
    fun log(c: Context, msg: String) {
        try {
            val f = c.getFileStreamPath(FILE)
            val old = if (f.exists()) f.readLines() else emptyList()
            val time = SimpleDateFormat("dd.MM. HH:mm:ss", Locale.GERMANY).format(Date())
            f.writeText((old.takeLast(MAX - 1) + "$time  $msg").joinToString("\n"))
        } catch (_: Exception) { }
    }

    fun text(c: Context): String {
        val f = c.getFileStreamPath(FILE)
        val body = if (f.exists()) f.readText() else "(noch leer)"
        val v = try { c.packageManager.getPackageInfo(c.packageName, 0).versionName } catch (_: Exception) { "?" }
        val wa = try { c.packageManager.getPackageInfo("com.whatsapp", 0).versionName } catch (_: Exception) { "nicht gefunden" }
        return "WA Gruppen-Saver $v · Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL} · WhatsApp $wa\n" +
            "Gruppen: ${Prefs.groups(c).joinToString { "„$it“" }}\n" +
            "Dateizugriff: ${MediaCopier.hasStorageAccess(c)} · Benachrichtigungszugriff: ${Setup.notificationAccessGranted(c)} · " +
            "Medienordner: ${MediaCopier.mediaRoots().joinToString { it.path.substringAfter("/0/") }}\n" +
            "Dateien in WhatsApp-Ordnern: ${safeCount(86_400_000L)} (24 h), ${safeCount(7 * 86_400_000L)} (7 Tage)\n" +
            "Gemerkte Nachrichten: ${Prefs.events(c).size} (davon Gruppe: ${Prefs.events(c).count { e -> Prefs.groups(c).any { it.equals(e.group, true) } }})\n\n" + body
    }

    private fun safeCount(ms: Long) = try { MediaCopier.countFiles(System.currentTimeMillis() - ms).toString() } catch (e: Exception) { "?" }

    fun clear(c: Context) { c.getFileStreamPath(FILE).delete() }
}
