package de.oli.wagruppe

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Bewusst minimal: Android weckt diesen Dienst nur kurz, wenn eine Benachrichtigung erscheint.
 * Er merkt sich dann lediglich "Nachricht aus Gruppe X um Uhrzeit Y". Er kopiert nichts,
 * liest keine Dateien, läuft nicht dauerhaft und hat keine Internet-Berechtigung.
 * Das eigentliche Kopieren passiert erst, wenn du die App öffnest.
 */
class WaNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        Prefs.setListenerConnected(this)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName != "com.whatsapp" && sbn.packageName != "com.whatsapp.w4b") return
        val n = sbn.notification ?: return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val groups = Prefs.groups(this)
        if (groups.isEmpty()) return

        val ex = n.extras
        val titles = listOfNotNull(
            ex.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString(),
            ex.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
            ex.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString(),
        )
        val group = groups.firstOrNull { g -> titles.any { matches(it, g) } } ?: return
        Prefs.addEvent(this, group, sbn.postTime)
    }

    companion object {
        /** "Gruppe (3 Nachrichten): Anna" -> "Gruppe" */
        fun cleanTitle(t: String): String =
            t.substringBefore(": ").replace(Regex("\\s*\\(\\d+[^)]*\\)\\s*$"), "").trim()

        fun matches(title: String, group: String): Boolean {
            val a = title.trim().lowercase()
            val g = group.trim().lowercase()
            if (g.isEmpty()) return false
            return a == g || a.startsWith("$g:") || a.startsWith("$g (") || cleanTitle(a) == g
        }
    }
}
