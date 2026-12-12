package de.oli.wagruppe

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Bewusst minimal: Android weckt diesen Dienst nur kurz, wenn eine Benachrichtigung erscheint.
 * Er merkt sich dann lediglich "Nachricht aus Gruppe X um Uhrzeit Y" und die Namen der zuletzt
 * gesehenen WhatsApp-Chats. Er kopiert nichts, liest keine Dateien und läuft nicht dauerhaft.
 */
class WaNotificationListener : NotificationListenerService() {

    override fun onListenerDisconnected() {
        Diag.log(this, "Benachrichtigungs-Dienst getrennt")
    }

    override fun onListenerConnected() {
        Prefs.setListenerConnected(this)
        Diag.log(this, "Benachrichtigungs-Dienst verbunden")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        // Ein Fehler hier darf nie die App oder WhatsApp-Benachrichtigungen stören
        try { handle(sbn) } catch (e: Throwable) { Diag.log(this, "Fehler im Benachrichtigungs-Dienst: $e") }
    }

    private fun handle(sbn: StatusBarNotification) {
        if (sbn.packageName != "com.whatsapp" && sbn.packageName != "com.whatsapp.w4b") return
        val n = sbn.notification ?: return
        val ex = n.extras
        val titles = ArrayList<String>()
        fun add(cs: CharSequence?) { cs?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { titles.add(it) } }
        add(ex.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE))
        add(ex.getCharSequence(Notification.EXTRA_TITLE))
        add(ex.getCharSequence(Notification.EXTRA_TITLE_BIG))
        add(ex.getCharSequence(Notification.EXTRA_SUB_TEXT))
        add(ex.getCharSequence(Notification.EXTRA_SUMMARY_TEXT))
        if (titles.isEmpty()) return

        // Sammel-Benachrichtigung ("5 Nachrichten aus 3 Chats") nicht auswerten: sie enthält auch alte Zeilen
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val name = Matching.cleanTitle(titles.first())
        if (!name.equals("WhatsApp", true)) Prefs.addSeenChat(this, name)

        val group = Matching.findGroup(titles, Prefs.groups(this))
        val isGroup = ex.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false)
        Diag.log(this, "WhatsApp-Benachrichtigung: " + titles.distinct().joinToString(" | ") { "„$it“" } +
            (if (isGroup) " [Gruppe]" else "") + " → " + (group?.let { "erkannt als „$it“" } ?: "keine eingestellte Gruppe"))
        if (group != null) Prefs.addEvent(this, group, sbn.postTime)
    }

}
