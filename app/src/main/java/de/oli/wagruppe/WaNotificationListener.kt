package de.oli.wagruppe

import android.app.Notification
import android.os.Bundle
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
        val active = try { activeNotifications?.count { it.packageName == "com.whatsapp" || it.packageName == "com.whatsapp.w4b" } ?: 0 } catch (_: Exception) { -1 }
        Diag.log(this, "Benachrichtigungs-Dienst verbunden (gerade sichtbare WhatsApp-Benachrichtigungen: $active)")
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
        val chat = group ?: name
        val isGroup = ex.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false)

        // Nachrichten mit Zeitstempel (MessagingStyle); sonst Zeit und Text der Benachrichtigung
        val msgs = ArrayList<Matching.Msg>()
        ex.getParcelableArray(Notification.EXTRA_MESSAGES)?.forEach { p ->
            val b = p as? Bundle ?: return@forEach
            val t = b.getLong("time", 0L)
            if (t > 0) msgs.add(Matching.Msg(t, b.getCharSequence("text")?.toString()))
        }
        if (msgs.isEmpty()) msgs.add(Matching.Msg(if (n.`when` > 0) n.`when` else sbn.postTime,
            ex.getCharSequence(Notification.EXTRA_TEXT)?.toString()))

        val lastSeen = Prefs.lastMsgTime(this, chat)
        val fresh = Matching.newMessages(msgs, lastSeen)
        val label = titles.distinct().joinToString(" | ") { "„$it“" } + (if (isGroup) " [Gruppe]" else "")
        if (fresh.isEmpty()) {
            Diag.log(this, "WhatsApp: $label → nur Aktualisierung, keine neue Nachricht (ignoriert)")
            return
        }
        Prefs.setLastMsgTime(this, chat, fresh.maxOf { it.time })
        val media = fresh.any { Matching.isMediaText(it.text) }
        // Zeitpunkt = jetzt (Ankunft), nicht der Sendezeitpunkt: so passt er zur Download-Zeit der Datei
        Prefs.addEvent(this, chat, sbn.postTime, media, group != null)
        Diag.log(this, "WhatsApp: $label → ${fresh.size} neue Nachricht(en)" + (if (media) ", mit Bild/Video" else "") +
            " → " + (group?.let { "Gruppe „$it“" } ?: "anderer Chat"))
    }

}
