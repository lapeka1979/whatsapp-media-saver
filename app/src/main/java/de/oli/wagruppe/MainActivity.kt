package de.oli.wagruppe

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.media.ThumbnailUtils
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.util.LruCache
import android.util.Size
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.MediaController
import android.widget.TextView
import android.widget.VideoView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Hauptbildschirm: zeigt die gefundenen Bilder/Videos der Gruppen als Raster, nach Tagen sortiert.
 * Antippen = auswählen/abwählen, „Alle“ beim Tag = ganzen Tag auswählen, lange drücken = groß ansehen.
 */
class MainActivity : Activity() {

    private val cols = 3
    private var candidates: List<MediaCopier.Candidate> = emptyList()
    private val selected = LinkedHashSet<String>()     // Schlüssel der ausgewählten Dateien
    private var rows: List<Any> = emptyList()           // DayHeader oder List<Candidate>
    @Volatile private var busy = false

    private lateinit var banner: TextView
    private lateinit var info: TextView
    private lateinit var list: ListView
    private lateinit var saveButton: Button
    private lateinit var selectAllButton: Button
    private val adapter = GridAdapter()

    private val thumbPool = Executors.newFixedThreadPool(3)
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    private class DayHeader(val label: String, val items: List<MediaCopier.Candidate>)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        banner = TextView(this).apply {
            textSize = 15f; setPadding(dp(12), dp(10), dp(12), dp(10)); visibility = View.GONE
        }
        root.addView(banner)

        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(8), 0, dp(8), 0) }
        info = TextView(this).apply {
            textSize = 14f; gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, MATCH_PARENT, 1f)
        }
        bar.addView(info)
        selectAllButton = Button(this).apply { text = "Alle auswählen"; setOnClickListener { toggleAll() } }
        bar.addView(selectAllButton)
        root.addView(bar)

        list = ListView(this).apply {
            adapter = this@MainActivity.adapter
            divider = null
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f)
        }
        root.addView(list)

        saveButton = Button(this).apply {
            textSize = 17f
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(dp(8), dp(4), dp(8), dp(8)) }
            setOnClickListener { saveSelected() }
        }
        root.addView(saveButton)
        setContentView(root)
        updateBar()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add("Einstellungen").setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        openSettings(); return true
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    override fun onDestroy() {
        thumbPool.shutdownNow()
        super.onDestroy()
    }

    // ---------- Daten laden ----------
    private fun load() {
        if (busy) return
        val problem = setupProblem()
        if (problem != null) {
            banner.text = "⚠️ $problem\nHier tippen zum Einrichten."
            banner.setBackgroundColor(Color.argb(60, 255, 170, 0))
            banner.visibility = View.VISIBLE
            banner.setOnClickListener { openSettings() }
        } else banner.visibility = View.GONE

        if (!MediaCopier.hasStorageAccess(this) || Prefs.groups(this).isEmpty()) {
            candidates = emptyList(); buildRows(); return
        }
        busy = true
        info.text = "Suche Bilder und Videos…"
        Thread {
            val found = try { MediaCopier.findCandidates(this) } catch (e: Exception) { emptyList() }
            if (Prefs.autoSave(this)) {
                val r = MediaCopier.save(this, found.filter { !it.saved })
                val again = MediaCopier.findCandidates(this)
                runOnUiThread { busy = false; setCandidates(again); if (r.total > 0 || r.errors > 0) showResult(r) }
            } else runOnUiThread { busy = false; setCandidates(found) }
        }.start()
    }

    private fun setCandidates(found: List<MediaCopier.Candidate>) {
        candidates = found
        val keys = found.filter { !it.saved }.map { it.key }.toSet()
        selected.retainAll(keys)
        buildRows()
    }

    private fun buildRows() {
        val out = ArrayList<Any>()
        val dayFmt = SimpleDateFormat("EEEE, d. MMMM", Locale.GERMANY)
        val byDay = candidates.groupBy { dayKey(it.time) }
        for ((_, items) in byDay) {
            out.add(DayHeader(dayLabel(items.first().time, dayFmt), items))
            items.chunked(cols).forEach { out.add(it) }
        }
        rows = out
        adapter.notifyDataSetChanged()
        updateBar()
    }

    private fun dayKey(t: Long): Int {
        val c = Calendar.getInstance().apply { timeInMillis = t }
        return c.get(Calendar.YEAR) * 1000 + c.get(Calendar.DAY_OF_YEAR)
    }

    private fun dayLabel(t: Long, f: SimpleDateFormat): String {
        val today = dayKey(System.currentTimeMillis())
        val yesterday = dayKey(System.currentTimeMillis() - 86_400_000L)
        return when (dayKey(t)) { today -> "Heute"; yesterday -> "Gestern"; else -> f.format(Date(t)) }
    }

    // ---------- Auswahl ----------
    private fun selectable() = candidates.filter { !it.saved }

    private fun toggle(c: MediaCopier.Candidate) {
        if (c.saved) return
        if (!selected.remove(c.key)) selected.add(c.key)
        adapter.notifyDataSetChanged(); updateBar()
    }

    private fun toggleDay(h: DayHeader) {
        val keys = h.items.filter { !it.saved }.map { it.key }
        if (keys.all { it in selected }) selected.removeAll(keys.toSet()) else selected.addAll(keys)
        adapter.notifyDataSetChanged(); updateBar()
    }

    private fun toggleAll() {
        val keys = selectable().map { it.key }
        if (keys.isNotEmpty() && keys.all { it in selected }) selected.clear() else selected.addAll(keys)
        adapter.notifyDataSetChanged(); updateBar()
    }

    private fun updateBar() {
        val open = selectable().size
        val saved = candidates.size - open
        info.text = when {
            busy -> "Suche Bilder und Videos…"
            candidates.isEmpty() -> "Noch nichts gefunden"
            else -> "$open neu, $saved schon gespeichert"
        }
        selectAllButton.visibility = if (open > 0) View.VISIBLE else View.GONE
        selectAllButton.text = if (open > 0 && selected.size == open) "Keine auswählen" else "Alle auswählen"
        saveButton.isEnabled = selected.isNotEmpty() && !busy
        saveButton.text = if (selected.isEmpty()) "Bilder antippen zum Auswählen" else "${selected.size} speichern"
    }

    // ---------- Speichern ----------
    private fun saveSelected() {
        val todo = candidates.filter { it.key in selected }
        if (todo.isEmpty() || busy) return
        busy = true
        saveButton.isEnabled = false
        Thread {
            val r = MediaCopier.save(this, todo) { n -> runOnUiThread { saveButton.text = "Speichere $n von ${todo.size}…" } }
            val again = try { MediaCopier.findCandidates(this) } catch (e: Exception) { candidates }
            runOnUiThread {
                busy = false
                selected.clear()
                setCandidates(again)
                showResult(r)
            }
        }.start()
    }

    private fun showResult(r: MediaCopier.Result) {
        val msg = (if (r.total == 0) "Nichts Neues gespeichert."
        else "✅ ${r.total} gespeichert:\n" + r.perGroup.entries.joinToString("\n") { "• ${it.value} im Album „WhatsApp ${it.key}“" }) +
            (if (r.duplicates > 0) "\n\n${r.duplicates} waren schon vorhanden (doppelt) und wurden übersprungen." else "") +
            (if (r.errors > 0) "\n\n⚠️ ${r.errors} Datei(en) konnten nicht kopiert werden." else "")
        AlertDialog.Builder(this).setMessage(msg).setPositiveButton("OK", null).show()
    }

    // ---------- Vorschau (lange drücken) ----------
    private fun preview(c: MediaCopier.Candidate) {
        val view: View = if (c.video) {
            VideoView(this).apply {
                setVideoURI(Uri.fromFile(c.file))
                setMediaController(MediaController(this@MainActivity).also { it.setAnchorView(this) })
                setOnPreparedListener { start() }
            }
        } else {
            ImageView(this).apply {
                adjustViewBounds = true
                setImageBitmap(decodeSampled(c.file.path, resources.displayMetrics.widthPixels))
            }
        }
        val frame = FrameLayout(this).apply { addView(view, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER)) }
        val fmt = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.GERMANY)
        val b = AlertDialog.Builder(this)
            .setTitle("${c.group} · ${fmt.format(Date(c.time))}")
            .setView(frame)
            .setNegativeButton("Schließen", null)
        if (!c.saved) b.setPositiveButton(if (c.key in selected) "Abwählen" else "Auswählen") { _, _ -> toggle(c) }
        b.show()
    }

    private fun decodeSampled(path: String, target: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, o)
        var s = 1
        while (o.outWidth / (s * 2) >= target) s *= 2
        return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = s })
    }

    // ---------- Raster ----------
    private inner class GridAdapter : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(p: Int) = rows[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getViewTypeCount() = 2
        override fun getItemViewType(p: Int) = if (rows[p] is DayHeader) 0 else 1

        override fun getView(p: Int, convert: View?, parent: ViewGroup): View {
            val item = rows[p]
            if (item is DayHeader) {
                val v = (convert as? LinearLayout) ?: headerView()
                (v.getChildAt(0) as TextView).text = item.label + "  ·  " + item.items.map { it.group }.distinct().joinToString(", ")
                val btn = v.getChildAt(1) as Button
                val open = item.items.filter { !it.saved }
                btn.visibility = if (open.isEmpty()) View.GONE else View.VISIBLE
                btn.text = if (open.isNotEmpty() && open.all { it.key in selected }) "Keine" else "Alle"
                btn.setOnClickListener { toggleDay(item) }
                return v
            }
            @Suppress("UNCHECKED_CAST") val cells = item as List<MediaCopier.Candidate>
            val row = (convert as? LinearLayout) ?: rowView()
            for (i in 0 until cols) {
                val cell = row.getChildAt(i) as FrameLayout
                if (i >= cells.size) { cell.visibility = View.INVISIBLE; continue }
                cell.visibility = View.VISIBLE
                bindCell(cell, cells[i])
            }
            return row
        }
    }

    private fun headerView() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(12), dp(14), dp(8), dp(4))
        addView(TextView(this@MainActivity).apply {
            textSize = 16f; setTypeface(typeface, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        })
        addView(Button(this@MainActivity).apply { textSize = 13f })
    }

    private fun rowView(): LinearLayout {
        val size = (resources.displayMetrics.widthPixels - dp(4) * (cols + 1)) / cols
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(2), dp(2), dp(2), dp(2))
            repeat(cols) {
                val cell = FrameLayout(this@MainActivity).apply {
                    layoutParams = LinearLayout.LayoutParams(size, size).apply { setMargins(dp(2), 0, dp(2), 0) }
                    setBackgroundColor(Color.argb(30, 128, 128, 128))
                }
                cell.addView(ImageView(this@MainActivity).apply { scaleType = ImageView.ScaleType.CENTER_CROP },
                    FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                // Auswahl-Rahmen/Abdunklung
                cell.addView(View(this@MainActivity), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                // Häkchen oben rechts
                cell.addView(TextView(this@MainActivity).apply {
                    textSize = 20f; setPadding(dp(4), dp(2), dp(6), dp(2))
                }, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.END))
                // Video-Symbol unten links
                cell.addView(TextView(this@MainActivity).apply {
                    text = "▶"; textSize = 16f; setTextColor(Color.WHITE); setShadowLayer(4f, 0f, 0f, Color.BLACK)
                    setPadding(dp(6), dp(2), dp(4), dp(4))
                }, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.START))
                addView(cell)
            }
        }
    }

    private fun bindCell(cell: FrameLayout, c: MediaCopier.Candidate) {
        val img = cell.getChildAt(0) as ImageView
        val overlay = cell.getChildAt(1)
        val mark = cell.getChildAt(2) as TextView
        val videoIcon = cell.getChildAt(3) as TextView
        val isSel = c.key in selected

        videoIcon.visibility = if (c.video) View.VISIBLE else View.GONE
        when {
            c.saved -> {
                overlay.setBackgroundColor(Color.argb(140, 0, 0, 0))
                mark.text = "✔"; mark.setTextColor(Color.rgb(37, 211, 102)); mark.setShadowLayer(4f, 0f, 0f, Color.BLACK)
            }
            isSel -> {
                overlay.setBackgroundColor(Color.argb(90, 37, 211, 102))
                mark.text = "☑"; mark.setTextColor(Color.WHITE); mark.setShadowLayer(4f, 0f, 0f, Color.BLACK)
            }
            else -> {
                overlay.setBackgroundColor(Color.TRANSPARENT)
                mark.text = "☐"; mark.setTextColor(Color.WHITE); mark.setShadowLayer(4f, 0f, 0f, Color.BLACK)
            }
        }
        cell.setOnClickListener { toggle(c) }
        cell.setOnLongClickListener { preview(c); true }

        val key = c.file.path
        img.tag = key
        val cached = cache.get(key)
        if (cached != null) { img.setImageBitmap(cached); return }
        img.setImageDrawable(null)
        val px = cell.layoutParams.width.coerceAtLeast(96)
        thumbPool.execute {
            val bmp = try {
                if (c.video) ThumbnailUtils.createVideoThumbnail(c.file, Size(px, px), null)
                else ThumbnailUtils.createImageThumbnail(c.file, Size(px, px), null)
            } catch (e: Exception) { null }
            if (bmp != null) {
                cache.put(key, bmp)
                img.post { if (img.tag == key) img.setImageBitmap(bmp) }
            }
        }
    }

    // ---------- Einrichtung ----------
    private fun openSettings() = startActivity(Intent(this, SettingsActivity::class.java))

    private fun setupProblem(): String? = when {
        !notificationAccessGranted() -> "Benachrichtigungszugriff fehlt."
        !MediaCopier.hasStorageAccess(this) -> "Dateizugriff fehlt."
        Prefs.groups(this).isEmpty() -> "Noch keine Gruppe eingetragen."
        Prefs.groups(this).any { Prefs.lastEventTime(this, it) == 0L } -> "Für eine Gruppe wurde noch keine Nachricht erkannt."
        else -> null
    }

    private fun notificationAccessGranted(): Boolean {
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        val me = ComponentName(this, WaNotificationListener::class.java)
        return flat.split(':').mapNotNull { ComponentName.unflattenFromString(it) }.any { it == me }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
