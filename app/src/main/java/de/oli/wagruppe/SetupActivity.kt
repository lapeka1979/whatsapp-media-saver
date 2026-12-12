package de.oli.wagruppe

import android.app.Activity
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Einrichtung in 3 Schritten: Dateizugriff, Benachrichtigungen, Gruppe. */
class SetupActivity : Activity() {

    private var step = 0
    private lateinit var box: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Einrichtung"
        box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(20), dp(20), dp(20)) }
        setContentView(ScrollView(this).apply { addView(box) })
    }

    override fun onResume() {
        super.onResume()
        // automatisch zum ersten offenen Schritt springen
        step = when {
            !MediaCopier.hasStorageAccess(this) -> 0
            !Setup.notificationAccessGranted(this) -> 1
            else -> 2
        }
        render()
    }

    private fun render() {
        box.removeAllViews()
        box.addView(TextView(this).apply { text = "Schritt ${step + 1} von 3"; textSize = 14f })
        when (step) {
            0 -> page("Zugriff auf die WhatsApp-Bilder",
                "WhatsApp speichert Bilder und Videos in einem versteckten Ordner. Damit die App sie findet, braucht sie „Zugriff auf alle Dateien“.\n\nIm nächsten Bildschirm den Schalter einschalten und zurückkommen.",
                "Zugriff erteilen") { Setup.openFileAccess(this) }
            1 -> {
                page("Gruppen erkennen",
                    "Damit die App weiß, welches Bild aus welcher Gruppe kommt, liest sie die WhatsApp-Benachrichtigungen mit. Sie merkt sich nur Gruppenname und Uhrzeit, nichts wird verschickt.\n\nIm nächsten Bildschirm „WA Gruppen-Saver“ einschalten und zurückkommen.",
                    "Benachrichtigungszugriff erteilen") { Setup.openNotificationAccess(this) }
                box.addView(TextView(this).apply {
                    textSize = 14f; setPadding(0, dp(16), 0, dp(4))
                    text = "Schalter grau oder „Eingeschränkte Einstellung“? Dann zuerst in der App-Info oben rechts auf ⋮ tippen und „Eingeschränkte Einstellungen zulassen“ wählen."
                })
                box.addView(Button(this).apply { text = "App-Info öffnen"; setOnClickListener { Setup.openAppInfo(this@SetupActivity) } })
            }
            else -> {
                box.addView(heading("Welche Gruppe?"))
                box.addView(body("Namen genau so eintragen, wie er in WhatsApp oben im Chat steht. Weitere Gruppen kannst du später in den Einstellungen hinzufügen.\n\nWichtig: Die Gruppe nicht stummschalten (Ton auf „Lautlos“ ist ok), sonst gibt es keine Benachrichtigung."))
                val edit = EditText(this).apply {
                    inputType = InputType.TYPE_CLASS_TEXT; setSingleLine(); hint = "Gruppenname"
                    setText(Prefs.groups(this@SetupActivity).firstOrNull() ?: "")
                }
                box.addView(edit)
                Prefs.seenChats(this).take(6).forEach { c ->
                    box.addView(TextView(this).apply {
                        text = "↳ $c"; textSize = 16f; setTextColor(Ui.DARK_GREEN); setPadding(dp(8), dp(6), 0, dp(6))
                        setOnClickListener { edit.setText(c) }
                    })
                }
                box.addView(bigButton("Fertig") {
                    val name = edit.text.toString().trim()
                    if (name.isEmpty()) { edit.error = "Bitte Gruppennamen eintragen"; return@bigButton }
                    if (Prefs.groups(this).none { it.equals(name, true) }) Prefs.setGroups(this, listOf(name) + Prefs.groups(this))
                    Prefs.setSetupDone(this, true)
                    finish()
                })
            }
        }
        box.addView(TextView(this).apply {
            text = "Später einrichten"; textSize = 14f; gravity = Gravity.CENTER; setPadding(0, dp(24), 0, 0)
            setOnClickListener { Prefs.setSetupDone(this@SetupActivity, true); finish() }
        })
    }

    private fun page(h: String, b: String, action: String, onClick: () -> Unit) {
        box.addView(heading(h)); box.addView(body(b)); box.addView(bigButton(action, onClick))
    }

    private fun heading(s: String) = TextView(this).apply {
        text = s; textSize = 24f; setTypeface(typeface, Typeface.BOLD); setPadding(0, dp(8), 0, dp(12))
    }
    private fun body(s: String) = TextView(this).apply { text = s; textSize = 17f; setPadding(0, 0, 0, dp(20)) }
    private fun bigButton(s: String, onClick: () -> Unit): View = Ui.pillButton(this, s).apply {
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        setOnClickListener { onClick() }
    }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
