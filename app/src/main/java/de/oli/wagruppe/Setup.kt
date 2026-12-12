package de.oli.wagruppe

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Berechtigungen prüfen und direkt zur passenden Systemeinstellung springen. */
object Setup {

    enum class Level { RED, YELLOW, GREEN }

    class Status(val level: Level, val text: String, val fix: ((Activity) -> Unit)?)

    fun notificationAccessGranted(c: Context): Boolean {
        val flat = Settings.Secure.getString(c.contentResolver, "enabled_notification_listeners") ?: return false
        val me = ComponentName(c, WaNotificationListener::class.java)
        return flat.split(':').mapNotNull { ComponentName.unflattenFromString(it) }.any { it == me }
    }

    fun openNotificationAccess(a: Activity) {
        val me = ComponentName(a, WaNotificationListener::class.java)
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                a.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                    .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, me.flattenToString()))
                return
            }
        } catch (_: Exception) { }
        a.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    }

    fun openFileAccess(a: Activity) {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                a.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${a.packageName}")))
            } catch (e: Exception) {
                a.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        } else {
            a.requestPermissions(arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE), 1)
        }
    }

    /** App-Info öffnen (dort gibt es unter ⋮ "Eingeschränkte Einstellungen zulassen"). */
    fun openAppInfo(a: Activity) {
        a.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${a.packageName}")))
    }

    fun openSettings(a: Activity) = a.startActivity(Intent(a, SettingsActivity::class.java))

    /** Ampel: das wichtigste Problem zuerst. */
    fun status(c: Context): Status {
        if (!MediaCopier.hasStorageAccess(c))
            return Status(Level.RED, "Dateizugriff fehlt: die App kommt nicht an die WhatsApp-Bilder.") { openFileAccess(it) }
        if (!notificationAccessGranted(c))
            return Status(Level.RED, "Benachrichtigungszugriff fehlt: die App erkennt die Gruppen nicht.") { openNotificationAccess(it) }
        val groups = Prefs.groups(c)
        if (groups.isEmpty())
            return Status(Level.RED, "Noch keine Gruppe eingetragen.") { openSettings(it) }
        if (!MediaCopier.whatsAppFolderFound())
            return Status(Level.YELLOW, "Kein WhatsApp-Medienordner gefunden.", null)
        val never = groups.filter { Prefs.lastEventTime(c, it) == 0L }
        if (never.isNotEmpty())
            return Status(Level.YELLOW, "Aus „${never.first()}“ wurde noch keine Nachricht erkannt. Name richtig? Gruppe nicht stummgeschaltet?") { openSettings(it) }
        val old = groups.filter { System.currentTimeMillis() - Prefs.lastEventTime(c, it) > 3 * 86_400_000L }
        if (old.isNotEmpty())
            return Status(Level.YELLOW, "Aus „${old.first()}“ seit Tagen nichts erkannt. Stummgeschaltet?") { openSettings(it) }
        val last = groups.maxOf { Prefs.lastEventTime(c, it) }
        val fmt = SimpleDateFormat("dd.MM. HH:mm", Locale.GERMANY)
        return Status(Level.GREEN, "Alles bereit · zuletzt erkannt: ${fmt.format(Date(last))}", null)
    }

    fun complete(c: Context) = MediaCopier.hasStorageAccess(c) && notificationAccessGranted(c) && Prefs.groups(c).isNotEmpty()
}
