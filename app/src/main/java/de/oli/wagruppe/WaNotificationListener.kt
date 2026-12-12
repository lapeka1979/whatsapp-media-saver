package de.oli.wagruppe

import android.app.Notification
import android.os.FileObserver
import android.os.Handler
import android.os.HandlerThread
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.io.File

/**
 * Liest nur die WhatsApp-Benachrichtigungen mit. Kommt eine Nachricht aus der eingestellten Gruppe,
 * werden in den folgenden Minuten neu heruntergeladene Bilder/Videos in die Galerie kopiert.
 */
class WaNotificationListener : NotificationListenerService() {

    private lateinit var worker: HandlerThread
    private lateinit var handler: Handler
    private var privateObserver: FileObserver? = null

    override fun onCreate() {
        super.onCreate()
        worker = HandlerThread("wa-copier").apply { start() }
        handler = Handler(worker.looper)
    }

    override fun onDestroy() {
        privateObserver?.stopWatching()
        worker.quitSafely()
        super.onDestroy()
    }

    override fun onListenerConnected() {
        Prefs.log(this, "Benachrichtigungs-Dienst aktiv")
        handler.post { setupPrivateWatcher(); if (Prefs.copyPrivate(this)) MediaCopier.copyAllPrivate(this, "Private-Ordner") }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName != "com.whatsapp" && sbn.packageName != "com.whatsapp.w4b") return
        val n = sbn.notification ?: return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return

        val ex = n.extras
        val candidates = listOfNotNull(
            ex.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString(),
            ex.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
            ex.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString(),
            ex.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString(),
        ).map { it.trim() }.filter { it.isNotEmpty() }
        if (candidates.isEmpty()) return

        Prefs.addSeenChat(this, cleanTitle(candidates.first()))

        if (!Prefs.enabled(this)) return
        val group = Prefs.groupName(this)
        if (group.isEmpty() || candidates.none { matches(it, group) }) return
        if (!MediaCopier.hasStorageAccess(this)) {
            Prefs.log(this, "Nachricht aus \"$group\" erkannt, aber Dateizugriff fehlt")
            return
        }

        val t = sbn.postTime
        val window = Prefs.windowSeconds(this) * 1000L
        Prefs.log(this, "Nachricht aus \"$group\" erkannt, suche neue Medien…")
        // Mehrfach nachsehen, weil der Download nach der Benachrichtigung noch etwas dauern kann.
        val delays = listOf(4_000L, 12_000L, 30_000L, 60_000L, window, window + 30_000L).distinct().sorted()
        for (d in delays) {
            handler.postDelayed({
                val found = MediaCopier.copyInWindow(this, t - 20_000L, t + window, "Gruppe \"$group\"")
                if (found > 0) Prefs.log(this, "$found Datei(en) aus \"$group\" gespeichert")
            }, d)
        }
    }

    /** Beobachtet die Private-Ordner, damit auch später von Hand geladene Medien erfasst werden. */
    private fun setupPrivateWatcher() {
        privateObserver?.stopWatching()
        privateObserver = null
        val dirs = MediaCopier.privateDirs()
        if (dirs.isEmpty()) return
        val obs = object : FileObserver(dirs, CLOSE_WRITE or MOVED_TO) {
            override fun onEvent(event: Int, path: String?) {
                if (path == null || !Prefs.copyPrivate(this@WaNotificationListener)) return
                handler.postDelayed({
                    dirs.map { File(it, path) }.filter { it.isFile }.forEach {
                        MediaCopier.copyIfNew(this@WaNotificationListener, it, "Private-Ordner")
                    }
                }, 2_000L)
            }
        }
        obs.startWatching()
        privateObserver = obs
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
