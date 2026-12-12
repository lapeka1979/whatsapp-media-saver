package de.oli.wagruppe

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SettingsActivity : Activity() {

    private lateinit var statusBox: LinearLayout
    private lateinit var groupsBox: LinearLayout
    private lateinit var historyBox: LinearLayout
    private lateinit var sizeEdit: EditText

    private val fmt = SimpleDateFormat("dd.MM. HH:mm", Locale.GERMANY)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = dp(16)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad) }

        title = "Einstellungen"
        root.addView(title("Ansicht"))
        val layouts = listOf(
            Prefs.LAYOUT_CLEAN to "Klar & ruhig: großes Raster, großer Speichern-Knopf",
            Prefs.LAYOUT_DAYS to "Nach Tagen: Gruppen oben zum Umschalten, Tage mit „Alle ✓“",
            Prefs.LAYOUT_SWIPE to "Wischen: ein Bild groß, rechts = speichern, links = überspringen",
        )
        val radios = android.widget.RadioGroup(this)
        layouts.forEachIndexed { i, (key, label) ->
            radios.addView(android.widget.RadioButton(this).apply {
                id = 1000 + i; text = label; textSize = 15f; isChecked = Prefs.layout(this@SettingsActivity) == key
                setPadding(0, dp(6), 0, dp(6))
            })
        }
        radios.setOnCheckedChangeListener { _, id -> Prefs.setLayout(this, layouts[id - 1000].first) }
        root.addView(radios)

        root.addView(title("Status"))
        statusBox = vbox(); root.addView(statusBox)

        root.addView(title("Gruppen"))
        root.addView(text("Name genau wie in WhatsApp. Jede Gruppe bekommt ein eigenes Album „WhatsApp <Name>“."))
        groupsBox = vbox(); root.addView(groupsBox)
        val newGroup = EditText(this).apply { inputType = InputType.TYPE_CLASS_TEXT; setSingleLine(); hint = "Gruppenname" }
        root.addView(newGroup)
        root.addView(button("Gruppe hinzufügen") {
            val name = newGroup.text.toString().trim()
            if (name.isEmpty()) return@button
            Prefs.setGroups(this, Prefs.groups(this) + name)
            newGroup.setText("")
            refresh()
        })

        root.addView(title("Was speichern?"))
        root.addView(check("Beim Öffnen automatisch alles Neue speichern (statt selbst auswählen)", Prefs.autoSave(this)) {
            Prefs.setAutoSave(this, it)
        })
        root.addView(check("Doppelte automatisch ausblenden (gleicher Inhalt, auch mit anderem Namen oder schon in der Galerie)", Prefs.hideDuplicates(this)) {
            Prefs.setHideDuplicates(this, it)
        })
        root.addView(check("Ähnliche Bilder markieren (z. B. dasselbe Foto neu komprimiert)", Prefs.markSimilar(this)) {
            Prefs.setMarkSimilar(this, it)
        })
        root.addView(check("Bilder", Prefs.copyImages(this)) { Prefs.setCopyImages(this, it) })
        root.addView(check("Videos", Prefs.copyVideos(this)) { Prefs.setCopyVideos(this, it) })
        root.addView(check("GIFs", Prefs.copyGifs(this)) { Prefs.setCopyGifs(this, it) })
        root.addView(check("Als Dokument gesendete Bilder/Videos (unkomprimierte Originale)", Prefs.copyDocuments(this)) {
            Prefs.setCopyDocuments(this, it)
        })
        root.addView(check("Alles aus den „Private“-Ordnern ins Album der ersten Gruppe (nur sinnvoll, wenn nur diese Gruppe die Medien-Sichtbarkeit aus hat)", Prefs.copyPrivate(this)) {
            Prefs.setCopyPrivate(this, it)
        })
        val sizeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        sizeRow.addView(text("Dateien kleiner als "))
        sizeEdit = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER; setText(Prefs.minSizeKb(this@SettingsActivity).toString()); minEms = 3
            setOnFocusChangeListener { _, has -> if (!has) save(this) }
        }
        sizeRow.addView(sizeEdit)
        sizeRow.addView(text(" KB ignorieren (Sticker)"))
        root.addView(sizeRow)

        root.addView(button("Übersprungene (Wisch-Ansicht) wieder anzeigen") {
            Prefs.clearSkipped(this); Toast.makeText(this, "Erledigt", Toast.LENGTH_SHORT).show()
        })
        root.addView(button("Einrichtungs-Assistent erneut starten") {
            startActivity(Intent(this, SetupActivity::class.java))
        })

        root.addView(title("Diagnose"))
        root.addView(small("Falls etwas nicht klappt: Protokoll teilen und an Claude schicken. Es enthält Chat-Namen und Zeiten, keine Nachrichtentexte."))
        root.addView(button("Diagnose-Protokoll teilen") {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, "WA Gruppen-Saver Diagnose")
                .putExtra(Intent.EXTRA_TEXT, Diag.text(this))
            startActivity(Intent.createChooser(send, "Protokoll teilen"))
        })
        root.addView(button("Diagnose-Protokoll anzeigen") {
            android.app.AlertDialog.Builder(this).setMessage(Diag.text(this)).setPositiveButton("OK", null)
                .setNeutralButton("Leeren") { _, _ -> Diag.clear(this) }.show()
        })

        root.addView(title("Verlauf"))
        historyBox = vbox(); root.addView(historyBox)

        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun save(e: EditText) {
        Prefs.setMinSizeKb(this, e.text.toString().toIntOrNull() ?: 30)
    }

    override fun onPause() {
        super.onPause()
        save(sizeEdit)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    // ---------- Anzeige ----------
    private fun refresh() {
        refreshStatus()
        refreshGroups()
        refreshHistory()
    }

    private fun refreshStatus() {
        statusBox.removeAllViews()
        val notifOk = notificationAccessGranted()
        val filesOk = MediaCopier.hasStorageAccess(this)

        if (notifOk) statusBox.addView(text("✅ Benachrichtigungszugriff erteilt"))
        else {
            statusBox.addView(text("❌ Benachrichtigungszugriff fehlt. Ohne ihn weiß die App nicht, welche Medien aus welcher Gruppe kommen."))
            statusBox.addView(button("Benachrichtigungszugriff erteilen") {
                Setup.openNotificationAccess(this)
            })
            statusBox.addView(small("Schalter grau? Einstellungen › Apps › WA Gruppen-Saver › ⋮ › „Eingeschränkte Einstellungen zulassen“."))
        }

        when {
            !filesOk -> {
                statusBox.addView(text("❌ Dateizugriff fehlt"))
                statusBox.addView(button("Dateizugriff erteilen") { requestFileAccess() })
            }
            MediaCopier.whatsAppFolderFound() -> statusBox.addView(text("✅ Dateizugriff erteilt, WhatsApp-Medienordner gefunden"))
            else -> statusBox.addView(text("⚠️ Kein WhatsApp-Medienordner gefunden. Ist WhatsApp installiert und wurden schon Medien geladen?"))
        }

        val groups = Prefs.groups(this)
        if (groups.isEmpty()) statusBox.addView(text("❌ Noch keine Gruppe eingetragen"))
        var stale = false
        for (g in groups) {
            val t = Prefs.lastEventTime(this, g)
            if (t == 0L) {
                stale = true
                statusBox.addView(text("⚠️ „$g“: noch keine Nachricht erkannt. Name genau wie in WhatsApp? Gruppe nicht stummgeschaltet?"))
            } else {
                val days = (System.currentTimeMillis() - t) / 86_400_000L
                if (days >= 3) stale = true
                statusBox.addView(text((if (days >= 3) "⚠️ " else "✅ ") + "„$g“: letzte Nachricht erkannt am ${fmt.format(Date(t))}" +
                    if (days >= 3) ". Lange her: ist die Gruppe stummgeschaltet?" else ""))
            }
        }
        if (stale && notifOk) {
            statusBox.addView(small("Stummgeschaltete Gruppen zeigen keine Benachrichtigung, dann sieht die App nichts. Lieber in WhatsApp den Ton der Gruppe auf „Lautlos“ stellen."))
            val pm = getSystemService(PowerManager::class.java)
            if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                statusBox.addView(small("Manche Handys (z. B. Xiaomi, Huawei) schalten den Benachrichtigungs-Dienst ab. Falls Nachrichten nicht erkannt werden: Akku-Optimierung für die App ausschalten."))
                statusBox.addView(button("Akku-Einstellungen öffnen") {
                    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                })
            }
        }
        val last = Prefs.lastRun(this)
        if (last > 0) statusBox.addView(small("Zuletzt gesucht: ${fmt.format(Date(last))}"))
    }

    private fun refreshGroups() {
        groupsBox.removeAllViews()
        val seen = Prefs.seenChats(this).filter { c -> Prefs.groups(this).none { it.equals(c, true) } }
        if (seen.isNotEmpty()) {
            groupsBox.addView(small("Zuletzt gesehene WhatsApp-Chats, antippen zum Hinzufügen (übernimmt den Namen exakt):"))
            for (c in seen) groupsBox.addView(TextView(this).apply {
                text = "＋ $c"; textSize = 16f; setTextColor(Ui.DARK_GREEN); setPadding(dp(8), dp(8), 0, dp(8))
                setOnClickListener { Prefs.setGroups(this@SettingsActivity, Prefs.groups(this@SettingsActivity) + c); refresh() }
            })
        } else groupsBox.addView(small("Tipp: Sobald eine WhatsApp-Nachricht kommt, erscheint der Chatname hier zum Antippen."))
        for (g in Prefs.groups(this)) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(TextView(this).apply {
                text = "• $g"; textSize = 16f
                layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
            })
            row.addView(Button(this).apply {
                text = "Entfernen"
                setOnClickListener {
                    AlertDialog.Builder(this@SettingsActivity)
                        .setMessage("„$g“ entfernen? Bereits gespeicherte Bilder bleiben in der Galerie.")
                        .setPositiveButton("Entfernen") { _, _ ->
                            Prefs.setGroups(this@SettingsActivity, Prefs.groups(this@SettingsActivity).filter { it != g }); refresh()
                        }
                        .setNegativeButton("Abbrechen", null).show()
                }
            })
            groupsBox.addView(row)
        }
    }

    private fun refreshHistory() {
        historyBox.removeAllViews()
        val h = Prefs.history(this)
        historyBox.addView(small("Insgesamt gespeichert: ${Prefs.copiedCount(this)} Datei(en). „Rückgängig“ löscht nur die Kopie in der Galerie, nicht das Original in WhatsApp."))
        if (h.isEmpty()) { historyBox.addView(text("Noch nichts gespeichert.")); return }
        for (e in h.take(40)) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(TextView(this).apply {
                text = (if (e.video) "🎥 " else "📷 ") + "${fmt.format(Date(e.time))} · ${e.group}\n${e.name}"
                textSize = 13f
                if (e.undone) setTextColor(Color.GRAY)
                layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
            })
            if (e.undone) row.addView(small("entfernt"))
            else row.addView(Button(this).apply {
                text = "Rückgängig"; textSize = 12f
                setOnClickListener {
                    if (MediaCopier.undo(this@SettingsActivity, e)) toast("Aus der Galerie entfernt") else toast("Konnte nicht entfernt werden")
                    refreshHistory()
                }
            })
            historyBox.addView(row)
        }
    }

    // ---------- Berechtigungen ----------
    private fun notificationAccessGranted(): Boolean {
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        val me = ComponentName(this, WaNotificationListener::class.java)
        return flat.split(':').mapNotNull { ComponentName.unflattenFromString(it) }.any { it == me }
    }

    private fun requestFileAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
            } catch (e: Exception) {
                startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        } else {
            requestPermissions(arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE), 1)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refresh()
    }

    // ---------- kleine UI-Helfer ----------
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
    private fun vbox() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun text(s: String) = TextView(this).apply { text = s; textSize = 15f; setPadding(0, dp(4), 0, dp(4)) }
    private fun small(s: String) = TextView(this).apply { text = s; textSize = 13f; setTextColor(Color.GRAY); setPadding(0, dp(2), 0, dp(4)) }
    private fun title(s: String) = TextView(this).apply {
        text = s; textSize = 19f; setTypeface(typeface, Typeface.BOLD); setPadding(0, dp(18), 0, dp(6))
    }
    private fun button(s: String, onClick: () -> Unit) = Button(this).apply {
        text = s
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        setOnClickListener { onClick() }
    }
    private fun check(s: String, v: Boolean, onChange: (Boolean) -> Unit) = CheckBox(this).apply {
        text = s; isChecked = v
        setOnCheckedChangeListener { _, b -> onChange(b) }
    }
}
