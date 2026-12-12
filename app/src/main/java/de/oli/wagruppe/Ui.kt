package de.oli.wagruppe

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.widget.Button

object Ui {
    val GREEN = Color.rgb(37, 211, 102)
    val DARK_GREEN = Color.rgb(18, 140, 126)

    fun dp(c: Context, v: Int) = (v * c.resources.displayMetrics.density).toInt()

    /** Großer, runder grüner Knopf. Schrift skaliert mit der System-Schriftgröße (sp). */
    fun pillButton(c: Context, text: String): Button = Button(c).apply {
        this.text = text
        textSize = 17f
        isAllCaps = false
        setTextColor(Color.WHITE)
        val r = dp(c, 28).toFloat()
        fun shape(col: Int) = GradientDrawable().apply { cornerRadius = r; setColor(col) }
        background = StateListDrawable().apply {
            addState(intArrayOf(-android.R.attr.state_enabled), shape(Color.argb(120, 128, 128, 128)))
            addState(intArrayOf(android.R.attr.state_pressed), shape(DARK_GREEN))
            addState(intArrayOf(), shape(GREEN))
        }
        minHeight = dp(c, 56)
        setPadding(dp(c, 20), dp(c, 12), dp(c, 20), dp(c, 12))
    }

    fun formatDuration(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s / 60) % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }
}
