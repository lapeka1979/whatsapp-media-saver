package de.oli.wagruppe

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var statusNotif: TextView
    private lateinit var statusFiles: TextView
    private lateinit var btnNotif: Button
    private lateinit var btnFiles: Button
    private lateinit var groupEdit: EditText
    private lateinit var seenText: TextView
    private lateinit var logText: TextView
    private lateinit var countText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = dp(16)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad) }

        root.addView(title("1. Berechtigungen"))
        statusNotif = text("")
        root.addView(statusNotif)
        btnNotif = button("Benachrichtigungszugriff erteilen") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        root.addView(btnNotif)
        statusFiles = text("")
        root.addView(statusFiles)
        btnFiles = button("Dateizugriff erteilen") { requestFileAccess() }
        root.addView(btnFiles)

        root.addView(title("2. Gruppe"))
        root.addView(text("Name der WhatsApp-Gruppe, genau wie er in WhatsApp oben steht:"))
        groupEdit = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine()
            hint = "z. B. Familie"
            setText(Prefs.groupName(this@MainActivity))
        }
        root.addView(groupEdit)
        root.addView(button("Speichern") {
            Prefs.setGroupName(this, groupEdit.text.toString())
            Toast.makeText(this, "Gespeichert", Toast.LENGTH_SHORT).show()
            refresh()
        })
        seenText = text("")
        root.addView(seenText)

        root.addView(title("3. Optionen"))
        root.addView(CheckBox(this).apply {
            text = "Speichern eingeschaltet"
            isChecked = Prefs.enabled(this@MainActivity)
            setOnCheckedChangeListener { _, v -> Prefs.setEnabled(this@MainActivity, v) }
        })
        root.addView(CheckBox(this).apply {
            text = "Zusätzlich alles aus den „Private“-Ordnern kopieren (nur sinnvoll, wenn bei nur dieser Gruppe die Medien-Sichtbarkeit aus ist; erfasst auch später von Hand geladene Medien)"
            isChecked = Prefs.copyPrivate(this@MainActivity)
            setOnCheckedChangeListener { _, v -> Prefs.setCopyPrivate(this@MainActivity, v) }
        })
        root.addView(button("Private-Ordner jetzt kopieren") {
            if (!MediaCopier.hasStorageAccess(this)) { toast("Erst Dateizugriff erteilen"); return@button }
            Thread {
                val n = MediaCopier.copyAllPrivate(this, "von Hand")
                runOnUiThread { toast("$n neue Datei(en) gespeichert"); refresh() }
            }.start()
        })

        root.addView(title("Protokoll"))
        countText = text("")
        root.addView(countText)
        logText = text("").apply { textSize = 12f; setTextIsSelectable(true) }
        root.addView(logText)

        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val notifOk = notificationAccessGranted()
        statusNotif.text = if (notifOk) "✅ Benachrichtigungszugriff erteilt" else "❌ Benachrichtigungszugriff fehlt"
        btnNotif.visibility = if (notifOk) View.GONE else View.VISIBLE

        val filesOk = MediaCopier.hasStorageAccess(this)
        statusFiles.text = when {
            !filesOk -> "❌ Dateizugriff fehlt"
            MediaCopier.whatsAppFolderFound() -> "✅ Dateizugriff erteilt, WhatsApp-Medienordner gefunden"
            else -> "⚠️ Dateizugriff erteilt, aber kein WhatsApp-Medienordner gefunden"
        }
        btnFiles.visibility = if (filesOk) View.GONE else View.VISIBLE

        val seen = Prefs.seenChats(this)
        seenText.text = if (seen.isEmpty()) "Zuletzt gesehene WhatsApp-Chats: noch keine"
        else "Zuletzt gesehene WhatsApp-Chats (zum Abgleichen des Namens):\n• " + seen.joinToString("\n• ")

        countText.text = "Bisher gespeichert: ${Prefs.copiedCount(this)} Datei(en) in Galerie › Alben › „${MediaCopier.ALBUM}“"
        logText.text = Prefs.logText(this).ifEmpty { "Noch keine Einträge." }
    }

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

    // ---- kleine UI-Helfer ----
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
    private fun text(s: String) = TextView(this).apply { text = s; textSize = 15f; setPadding(0, dp(4), 0, dp(4)) }
    private fun title(s: String) = TextView(this).apply {
        text = s; textSize = 19f; setTypeface(typeface, android.graphics.Typeface.BOLD); setPadding(0, dp(18), 0, dp(6))
    }
    private fun button(s: String, onClick: () -> Unit) = Button(this).apply {
        text = s
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        setOnClickListener { onClick() }
    }
}
