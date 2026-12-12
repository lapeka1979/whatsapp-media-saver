package de.oli.wagruppe

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadataRetriever
import android.media.ThumbnailUtils
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.util.Size
import android.view.GestureDetector
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * Hauptbildschirm mit drei wählbaren Ansichten:
 *  A „Klar & ruhig“: ein großes Raster, großer Speichern-Knopf
 *  B „Nach Tagen“:   Gruppen-Chips oben, Tagesabschnitte mit „Alle ✓“
 *  C „Wischen“:      ein Bild groß, nach rechts = speichern, nach links = überspringen
 * Überall: antippen = auswählen, lange drücken = groß ansehen.
 */
class MainActivity : Activity() {

    private var candidates: List<MediaCopier.Candidate> = emptyList()
    private val selected = LinkedHashSet<String>()
    private var groupFilter: String? = null
    private var rows: List<Any> = emptyList()
    private var cols = 3
    @Volatile private var busy = false
    private var layoutMode = Prefs.LAYOUT_DAYS
    private var setupShown = false
    private var catchUpSince = 0L          // > 0: „Nachholen“-Modus (alle Chats ab diesem Zeitpunkt)
    private var catchUpGroup = ""

    private lateinit var collectBar: LinearLayout
    private var collectLoading = 0
    private val autoSelected = HashSet<String>()
    private lateinit var banner: LinearLayout
    private lateinit var bannerText: TextView
    private lateinit var bannerFix: Button
    private lateinit var content: FrameLayout
    private lateinit var undoBar: LinearLayout
    private lateinit var undoText: TextView
    private val handler = Handler(Looper.getMainLooper())
    private var lastSaved: List<HistoryEntry> = emptyList()

    // Raster-Ansichten
    private var info: TextView? = null
    private var selectAllButton: Button? = null
    private var saveButton: Button? = null
    private var chipsBox: LinearLayout? = null
    private val adapter = GridAdapter()

    // Wisch-Ansicht
    private var swipeIndex = 0
    private var swipeList: List<MediaCopier.Candidate> = emptyList()

    private val thumbPool = Executors.newFixedThreadPool(3)
    private val durations = ConcurrentHashMap<String, Long>()
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    private class DayHeader(val label: String, val items: List<MediaCopier.Candidate>)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        banner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(8), dp(8))
        }
        bannerText = TextView(this).apply { textSize = 14f; layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f) }
        bannerFix = Button(this).apply { text = "Beheben"; isAllCaps = false }
        banner.addView(bannerText); banner.addView(bannerFix)
        root.addView(banner)

        collectBar = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(6), dp(12), dp(6)) }
        root.addView(collectBar)

        content = FrameLayout(this).apply { layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f) }
        root.addView(content)

        undoBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(6), dp(8), dp(6)); setBackgroundColor(Color.rgb(50, 50, 50)); visibility = View.GONE
        }
        undoText = TextView(this).apply { setTextColor(Color.WHITE); textSize = 15f; layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f) }
        undoBar.addView(undoText)
        undoBar.addView(Button(this).apply {
            text = "Rückgängig"; isAllCaps = false; setTextColor(Ui.GREEN); setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener { undoLast() }
        })
        root.addView(undoBar)
        setContentView(root)
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(0, 1, 0, "Nachholen").setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
        menu.add(0, 2, 1, "Einstellungen").setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        menu.findItem(1)?.title = if (catchUpSince > 0) "Nachholen beenden" else "Ältere Bilder nachholen"
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            1 -> if (catchUpSince > 0) { catchUpSince = 0; load(force = true) } else askCatchUp()
            else -> Setup.openSettings(this)
        }
        return true
    }

    /** „Nachholen“: Medien aus allen Chats eines Zeitraums anzeigen, man wählt selbst aus. */
    private fun askCatchUp() {
        if (collecting()) { android.widget.Toast.makeText(this, "Erst das Sammeln beenden", android.widget.Toast.LENGTH_LONG).show(); return }
        val groups = Prefs.groups(this)
        if (groups.isEmpty() || !MediaCopier.hasStorageAccess(this)) { Setup.openSettings(this); return }
        val now = System.currentTimeMillis()
        val day = 86_400_000L
        val ranges = arrayOf("Letzte 24 Stunden", "Letzte 7 Tage", "Letzte 30 Tage", "Letzte 90 Tage",
            "Letzte 6 Monate", "Letztes Jahr", "Letzte 2 Jahre", "Alles (so weit wie vorhanden)", "Ab Datum wählen…")
        val since = longArrayOf(now - day, now - 7 * day, now - 30 * day, now - 90 * day,
            now - 182 * day, now - 365 * day, now - 730 * day, 0L, -1L)
        fun start(from: Long) {
            fun go(g: String) { catchUpGroup = g; catchUpSince = from.coerceAtLeast(1L); load(force = true) }
            if (groups.size == 1) go(groups.first())
            else AlertDialog.Builder(this).setTitle("In welches Album speichern?")
                .setItems(groups.toTypedArray()) { _, j -> go(groups[j]) }.show()
        }
        AlertDialog.Builder(this)
            .setTitle("Ältere Bilder nachholen")
            .setItems(ranges) { _, i ->
                if (since[i] >= 0) start(since[i])
                else {
                    val cal = Calendar.getInstance().apply { add(Calendar.MONTH, -12) }
                    android.app.DatePickerDialog(this, { _, y, m, d ->
                        start(Calendar.getInstance().apply { set(y, m, d, 0, 0, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis)
                    }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)).apply {
                        datePicker.maxDate = now
                    }.show()
                }
            }
            .setNegativeButton("Abbrechen", null)
            .show()
    }

    override fun onResume() {
        super.onResume()
        if (!setupShown && !Prefs.setupDone(this) && !Setup.complete(this)) {
            setupShown = true
            startActivity(Intent(this, SetupActivity::class.java))
            return
        }
        updateBanner()
        if (Collect.expired(Prefs.collectStart(this), System.currentTimeMillis())) MediaCopier.endCollect(this)
        updateCollectBar()
        val mode = Prefs.layout(this)
        if (mode != layoutMode || content.childCount == 0) { layoutMode = mode; buildLayout() }
        load()
    }

    override fun onStop() {
        super.onStop()
        // „Nachholen“ (alle Chats) nie beim nächsten Öffnen weiterlaufen lassen
        if (catchUpSince > 0) { catchUpSince = 0; candidates = emptyList(); selected.clear() }
    }

    override fun onDestroy() {
        thumbPool.shutdownNow()
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    // ---------- Ampel ----------
    private fun updateBanner() {
        val s = Setup.status(this)
        val col = when (s.level) {
            Setup.Level.RED -> Color.argb(70, 230, 60, 60)
            Setup.Level.YELLOW -> Color.argb(70, 255, 180, 0)
            Setup.Level.GREEN -> Color.argb(45, 37, 211, 102)
        }
        val dot = when (s.level) { Setup.Level.RED -> "🔴"; Setup.Level.YELLOW -> "🟡"; Setup.Level.GREEN -> "🟢" }
        banner.setBackgroundColor(col)
        bannerText.text = "$dot  ${s.text}"
        val fix = s.fix
        bannerFix.visibility = if (fix != null) View.VISIBLE else View.GONE
        bannerFix.setOnClickListener { fix?.invoke(this) }
    }

    // ---------- Laden ----------
    private fun load(force: Boolean = false) {
        if (busy) return
        invalidateOptionsMenu()
        if (!MediaCopier.hasStorageAccess(this) || Prefs.groups(this).isEmpty()) { setCandidates(emptyList()); return }
        busy = true
        info?.text = "Suche Bilder und Videos…"
        Thread {
            val found = try { find() } catch (e: Exception) { emptyList() }
            if (catchUpSince == 0L && !collecting() && Prefs.autoSave(this) && found.any { !it.saved }) {
                val r = MediaCopier.save(this, found.filter { !it.saved })
                val again = try { find() } catch (e: Exception) { found }
                runOnUiThread { busy = false; setCandidates(again); showUndo(r) }
            } else runOnUiThread { busy = false; setCandidates(found) }
        }.start()
    }

    private fun collecting() = Prefs.collectStart(this) > 0

    private fun find(): List<MediaCopier.Candidate> = when {
        collecting() -> MediaCopier.findCollected(this).let { collectLoading = it.second; it.first }
        catchUpSince > 0 -> MediaCopier.findRecent(this, catchUpSince, catchUpGroup)
        else -> MediaCopier.findCandidates(this)
    }

    // ---------- Sammel-Modus (für Gruppen mit erweitertem Chat-Datenschutz) ----------
    private fun updateCollectBar() {
        collectBar.removeAllViews()
        val groups = Prefs.groups(this)
        if (groups.isEmpty() || !MediaCopier.hasStorageAccess(this)) { collectBar.visibility = View.GONE; return }
        collectBar.visibility = View.VISIBLE
        if (!collecting()) {
            collectBar.setBackgroundColor(Color.TRANSPARENT)
            collectBar.addView(Ui.pillButton(this, "📥  Bilder aus " + (if (groups.size == 1) "„${groups[0]}“" else "einer Gruppe") + " sammeln").apply {
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
                setOnClickListener { askStartCollect() }
            })
            collectBar.addView(TextView(this).apply {
                text = "Für Gruppen mit Chat-Datenschutz: In WhatsApp die Bilder antippen, die App übernimmt sie danach."
                textSize = 12f; setTextColor(Color.GRAY); gravity = Gravity.CENTER; setPadding(0, dp(2), 0, 0)
            })
            return
        }
        val g = Prefs.collectGroup(this)
        val since = SimpleDateFormat("HH:mm", Locale.GERMANY).format(Date(Prefs.collectStart(this)))
        collectBar.setBackgroundColor(Color.argb(70, 37, 211, 102))
        collectBar.addView(TextView(this).apply {
            text = "📥 Sammeln für „$g“ läuft seit $since Uhr.\nIn WhatsApp nur diese Gruppe öffnen und die Bilder/Videos antippen, dann hierher zurück." +
                if (collectLoading > 0) "\n⏳ $collectLoading Datei(en) laden noch – gleich „Aktualisieren“." else ""
            textSize = 14f
        })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun b(t: String, w: Float, f: () -> Unit) = Button(this).apply {
            text = t; isAllCaps = false; textSize = 13f
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, w); setOnClickListener { f() }
        }
        row.addView(b("WhatsApp öffnen", 1.3f) { openWhatsApp() })
        row.addView(b("Aktualisieren", 1f) { load(force = true) })
        row.addView(b("Fertig", 0.8f) { finishCollect() })
        collectBar.addView(row)
    }

    private fun askStartCollect() {
        val groups = Prefs.groups(this)
        fun start(g: String) {
            catchUpSince = 0
            busy = true
            Thread {
                try { MediaCopier.startCollect(this, g) } catch (e: Exception) { Diag.log(this, "Sammeln-Start fehlgeschlagen: $e") }
                runOnUiThread {
                    busy = false; autoSelected.clear(); selected.clear(); collectLoading = 0
                    updateCollectBar(); setCandidates(emptyList())
                    AlertDialog.Builder(this)
                        .setTitle("Sammeln für „$g“")
                        .setMessage("1. Gleich öffnet sich WhatsApp.\n2. Öffne NUR die Gruppe „$g“.\n3. Tippe die Bilder und Videos an, die du haben willst, damit sie herunterladen.\n4. Komm zurück in diese App: die neuen Bilder sind schon ausgewählt, du tippst nur noch auf „Speichern“.\n\nWie beim Speichern von Hand in WhatsApp: bitte respektiere, wenn jemand in der Gruppe nicht möchte, dass Bilder gespeichert werden.")
                        .setPositiveButton("WhatsApp öffnen") { _, _ -> openWhatsApp() }
                        .setNegativeButton("Später", null)
                        .show()
                }
            }.start()
        }
        if (groups.size == 1) start(groups[0])
        else AlertDialog.Builder(this).setTitle("Für welche Gruppe sammeln?")
            .setItems(groups.toTypedArray()) { _, i -> start(groups[i]) }.show()
    }

    private fun openWhatsApp() {
        val i = packageManager.getLaunchIntentForPackage("com.whatsapp")
            ?: packageManager.getLaunchIntentForPackage("com.whatsapp.w4b")
        if (i == null) { android.widget.Toast.makeText(this, "WhatsApp nicht gefunden", android.widget.Toast.LENGTH_LONG).show(); return }
        startActivity(i)
    }

    private fun finishCollect() {
        val unsaved = candidates.count { !it.saved }
        fun end() {
            MediaCopier.endCollect(this); autoSelected.clear(); selected.clear(); collectLoading = 0
            updateCollectBar(); load(force = true)
        }
        if (unsaved == 0) end()
        else AlertDialog.Builder(this)
            .setMessage("$unsaved gesammelte Datei(en) sind noch nicht gespeichert. Trotzdem beenden?")
            .setPositiveButton("Beenden") { _, _ -> end() }
            .setNegativeButton("Zurück", null).show()
    }

    private fun setCandidates(found: List<MediaCopier.Candidate>) {
        candidates = found
        selected.retainAll(found.filter { !it.saved }.map { it.key }.toSet())
        if (collecting()) {
            // Gesammelte neue Dateien gleich auswählen (aber nicht erneut, wenn man sie abgewählt hat)
            found.filter { !it.saved && it.key !in autoSelected }.forEach { autoSelected.add(it.key); selected.add(it.key) }
            updateCollectBar()
        }
        if (groupFilter != null && found.none { it.group == groupFilter }) groupFilter = null
        if (layoutMode == Prefs.LAYOUT_SWIPE) {
            swipeList = found.filter { !it.saved && !Prefs.isSkipped(this, it.key) }.sortedBy { it.time }
            swipeIndex = 0
            renderSwipe()
        } else {
            buildChips(); buildRows()
        }
    }

    private fun buildLayout() {
        content.removeAllViews()
        info = null; selectAllButton = null; saveButton = null; chipsBox = null
        if (layoutMode == Prefs.LAYOUT_SWIPE) return   // wird in renderSwipe gebaut
        val clean = layoutMode == Prefs.LAYOUT_CLEAN
        cols = if (clean) 2 else 3
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        if (!clean) {
            chipsBox = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(8), dp(6), dp(8), 0) }
            col.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chipsBox) })
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), dp(4), dp(8), dp(4))
        }
        info = TextView(this).apply { textSize = if (clean) 16f else 14f; layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f) }
        bar.addView(info)
        selectAllButton = Button(this).apply {
            isAllCaps = false
            setOnClickListener {
                when {
                    visible().isNotEmpty() -> toggleAll()
                    catchUpSince > 0 -> { catchUpSince = 0; load(force = true) }
                    else -> askCatchUp()
                }
            }
        }
        bar.addView(selectAllButton)
        col.addView(bar)

        col.addView(ListView(this).apply {
            adapter = this@MainActivity.adapter; divider = null
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f)
        })
        saveButton = Ui.pillButton(this, "").apply {
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(dp(16), dp(6), dp(16), dp(10)) }
            setOnClickListener { saveSelected() }
        }
        col.addView(saveButton)
        content.addView(col)
        updateBar()
    }

    // ---------- Raster (A und B) ----------
    private fun visible(): List<MediaCopier.Candidate> {
        val hide = Prefs.hideDuplicates(this)
        return candidates.filter { (groupFilter == null || it.group == groupFilter) && !(hide && it.duplicate) }
    }

    private fun hiddenDuplicates() =
        if (Prefs.hideDuplicates(this)) candidates.count { (groupFilter == null || it.group == groupFilter) && it.duplicate } else 0

    private fun buildChips() {
        val box = chipsBox ?: return
        box.removeAllViews()
        val groups = candidates.map { it.group }.distinct()
        if (groups.size < 2) { (box.parent as View).visibility = View.GONE; return }
        (box.parent as View).visibility = View.VISIBLE
        (listOf<String?>(null) + groups).forEach { g ->
            val on = g == groupFilter
            box.addView(TextView(this).apply {
                text = g ?: "Alle"; textSize = 14f
                setPadding(dp(14), dp(6), dp(14), dp(6))
                setTextColor(if (on) Color.WHITE else Ui.DARK_GREEN)
                background = GradientDrawable().apply {
                    cornerRadius = dp(16).toFloat()
                    if (on) setColor(Ui.GREEN) else { setColor(Color.TRANSPARENT); setStroke(dp(1), Ui.GREEN) }
                }
                layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { setMargins(0, 0, dp(8), 0) }
                setOnClickListener { groupFilter = g; buildChips(); buildRows() }
            })
        }
    }

    private fun buildRows() {
        val out = ArrayList<Any>()
        val items = visible()
        if (layoutMode == Prefs.LAYOUT_CLEAN) {
            items.chunked(cols).forEach { out.add(it) }
        } else {
            val dayFmt = SimpleDateFormat("EEEE, d. MMMM", Locale.GERMANY)
            for ((_, day) in items.groupBy { dayKey(it.time) }) {
                out.add(DayHeader(dayLabel(day.first().time, dayFmt), day))
                day.chunked(cols).forEach { out.add(it) }
            }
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
        val now = System.currentTimeMillis()
        return when (dayKey(t)) { dayKey(now) -> "Heute"; dayKey(now - 86_400_000L) -> "Gestern"; else -> f.format(Date(t)) }
    }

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
        val keys = visible().filter { !it.saved }.map { it.key }
        if (keys.isNotEmpty() && keys.all { it in selected }) selected.removeAll(keys.toSet()) else selected.addAll(keys)
        adapter.notifyDataSetChanged(); updateBar()
    }

    private fun updateBar() {
        val vis = visible()
        val open = vis.count { !it.saved }
        val prefix = if (catchUpSince > 0) "⚠️ ALLE CHATS (Nachholen) – nur auswählen, was zur Gruppe gehört. Zeitraum " +
            (if (catchUpSince <= 1L) "(alles)" else "ab ${SimpleDateFormat("dd.MM.yyyy", Locale.GERMANY).format(Date(catchUpSince))}") +
            " → Album „WhatsApp $catchUpGroup“\n" else ""
        info?.text = prefix + when {
            busy -> "Suche Bilder und Videos…"
            vis.isEmpty() && collecting() -> "Noch keine neuen Bilder. Öffne WhatsApp, tippe in der Gruppe Bilder an und komm zurück."
            vis.isEmpty() && catchUpSince > 0 -> "In diesem Zeitraum nichts gefunden."
            vis.isEmpty() -> "Noch nichts gefunden. Neue Bilder aus deinen Gruppen erscheinen hier, sobald eine Nachricht kommt. Bilder von vorher: „Ältere nachholen“."
            else -> "$open neu · ${vis.size - open} schon gespeichert" +
                hiddenDuplicates().let { if (it > 0) " · $it doppelte ausgeblendet" else "" }
        }
        info?.setBackgroundColor(if (catchUpSince > 0) Color.argb(70, 255, 140, 0) else Color.TRANSPARENT)
        val emptyState = vis.isEmpty() && !busy && !collecting()
        selectAllButton?.visibility = if (open > 0 || emptyState) View.VISIBLE else View.GONE
        selectAllButton?.text = when {
            emptyState && catchUpSince > 0 -> "Beenden"
            emptyState -> "Ältere nachholen"
            open > 0 && vis.filter { !it.saved }.all { it.key in selected } -> "Keine auswählen"
            else -> "Alle auswählen"
        }
        saveButton?.isEnabled = selected.isNotEmpty() && !busy
        saveButton?.text = if (selected.isEmpty()) "Bilder antippen zum Auswählen" else "${selected.size} speichern"
    }

    private fun saveSelected() {
        val todo = candidates.filter { it.key in selected }
        if (todo.isEmpty() || busy) return
        busy = true
        saveButton?.isEnabled = false
        Thread {
            val r = MediaCopier.save(this, todo) { n -> runOnUiThread { saveButton?.text = "Speichere $n von ${todo.size}…" } }
            val again = try { find() } catch (e: Exception) { candidates }
            runOnUiThread { busy = false; selected.clear(); setCandidates(again); showUndo(r) }
        }.start()
    }

    // ---------- Rückgängig-Leiste ----------
    private fun showUndo(r: MediaCopier.Result) {
        lastSaved = r.entries.toList()
        val parts = ArrayList<String>()
        parts.add(if (r.total == 0) "Nichts Neues gespeichert" else "✅ ${r.total} gespeichert" +
            if (r.perGroup.size > 1) " (" + r.perGroup.entries.joinToString(", ") { "${it.value} ${it.key}" } + ")" else " in „WhatsApp ${r.perGroup.keys.first()}“")
        if (r.duplicates > 0) parts.add("${r.duplicates} doppelt übersprungen")
        if (r.errors > 0) parts.add("⚠️ ${r.errors} fehlgeschlagen")
        undoText.text = parts.joinToString(" · ")
        (undoBar.getChildAt(1) as Button).apply {
            visibility = if (lastSaved.isEmpty()) View.GONE else View.VISIBLE
            setOnClickListener { undoLast() }
        }
        undoBar.visibility = View.VISIBLE
        handler.removeCallbacksAndMessages("undo")
        handler.postAtTime({ undoBar.visibility = View.GONE }, "undo", android.os.SystemClock.uptimeMillis() + 8_000L)
    }

    private fun undoLast() {
        val list = lastSaved
        lastSaved = emptyList()
        undoBar.visibility = View.GONE
        if (list.isEmpty()) return
        Thread {
            list.forEach { MediaCopier.undo(this, it) }
            val again = try { find() } catch (e: Exception) { candidates }
            runOnUiThread { setCandidates(again) }
        }.start()
    }

    // ---------- Wisch-Ansicht (C) ----------
    private fun renderSwipe() {
        content.removeAllViews()
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(10)) }
        content.addView(col)
        if (busy) { col.addView(centerText("Suche Bilder und Videos…")); return }
        if (swipeIndex >= swipeList.size) {
            col.addView(centerText(if (swipeList.isEmpty()) "Keine neuen Bilder oder Videos. 🎉\nNeue Medien aus deinen Gruppen erscheinen hier.\nÄltere Bilder: Menü ⋮ › „Ältere Bilder nachholen“."
            else "Fertig! Alle ${swipeList.size} angesehen. 🎉"))
            return
        }
        val c = swipeList[swipeIndex]
        val fmt = SimpleDateFormat("EEE dd.MM. HH:mm", Locale.GERMANY)
        col.addView(TextView(this).apply {
            text = "${swipeIndex + 1} / ${swipeList.size}   ·   ${c.group}   ·   ${fmt.format(Date(c.time))}" +
                if (c.similar) "\n⚠️ Sieht einem anderen Bild sehr ähnlich" else ""
            textSize = 15f; gravity = Gravity.CENTER; setPadding(0, 0, 0, dp(8))
        })

        val card = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f)
            setBackgroundColor(Color.argb(30, 128, 128, 128))
        }
        val img = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        card.addView(img, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        val badge = badgeView()
        card.addView(badge, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.START))
        val hint = TextView(this).apply { textSize = 28f; setTypeface(typeface, Typeface.BOLD); alpha = 0f; setPadding(dp(16), dp(16), dp(16), dp(16)) }
        card.addView(hint, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        col.addView(card)
        loadLarge(c, img, badge)

        // Wischen
        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onSingleTapUp(e: MotionEvent): Boolean { preview(c); return true }
            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
                val start = e1 ?: return false
                val tx = e2.rawX - start.rawX
                card.translationX = tx; card.rotation = tx / 40f
                hint.text = if (tx > 0) "SPEICHERN ♥" else "ÜBERSPRINGEN ✕"
                hint.setTextColor(if (tx > 0) Ui.GREEN else Color.rgb(230, 60, 60))
                hint.alpha = (abs(tx) / dp(120)).coerceAtMost(1f)
                return true
            }
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                if (abs(vx) > abs(vy) && abs(vx) > 800) { decide(c, card, vx > 0); return true }
                return false
            }
        })
        card.setOnTouchListener { _, ev ->
            val handled = detector.onTouchEvent(ev)
            if (ev.action == MotionEvent.ACTION_UP || ev.action == MotionEvent.ACTION_CANCEL) {
                when {
                    card.translationX > dp(120) -> decide(c, card, true)
                    card.translationX < -dp(120) -> decide(c, card, false)
                    else -> { card.animate().translationX(0f).rotation(0f).setDuration(150).start(); hint.alpha = 0f }
                }
            }
            handled
        }

        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, 0) }
        buttons.addView(Button(this).apply {
            text = "✕  Überspringen"; isAllCaps = false; textSize = 16f
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { setMargins(0, 0, dp(6), 0) }
            setOnClickListener { decide(c, card, false) }
        })
        buttons.addView(Ui.pillButton(this, "♥  Speichern").apply {
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { setMargins(dp(6), 0, 0, 0) }
            setOnClickListener { decide(c, card, true) }
        })
        col.addView(buttons)
        col.addView(TextView(this).apply {
            text = "Nach rechts wischen = speichern · nach links = überspringen · antippen = groß ansehen"
            textSize = 12f; gravity = Gravity.CENTER; setTextColor(Color.GRAY); setPadding(0, dp(6), 0, 0)
        })
    }

    private fun decide(c: MediaCopier.Candidate, card: View, save: Boolean) {
        val w = content.width.toFloat().coerceAtLeast(1000f)
        card.setOnTouchListener(null)
        card.animate().translationX(if (save) w else -w).rotation(if (save) 20f else -20f).setDuration(180).withEndAction {
            swipeIndex++
            renderSwipe()
        }.start()
        if (save) Thread {
            val r = MediaCopier.save(this, listOf(c))
            runOnUiThread { showUndoSwipe(r, c) }
        }.start()
        else {
            Prefs.skip(this, c.key)
            lastSaved = emptyList()
            undoText.text = "Übersprungen"
            (undoBar.getChildAt(1) as Button).apply {
                visibility = View.VISIBLE
                setOnClickListener {
                    Prefs.unskip(this@MainActivity, c.key); undoBar.visibility = View.GONE
                    swipeIndex = (swipeIndex - 1).coerceAtLeast(0); renderSwipe()
                }
            }
            undoBar.visibility = View.VISIBLE
            handler.removeCallbacksAndMessages("undo")
            handler.postAtTime({ undoBar.visibility = View.GONE }, "undo", android.os.SystemClock.uptimeMillis() + 5_000L)
        }
    }

    private fun showUndoSwipe(r: MediaCopier.Result, c: MediaCopier.Candidate) {
        showUndo(r)
        (undoBar.getChildAt(1) as Button).setOnClickListener {
            val list = lastSaved; lastSaved = emptyList(); undoBar.visibility = View.GONE
            Thread {
                list.forEach { MediaCopier.undo(this, it) }
                runOnUiThread {
                    val idx = swipeList.indexOfFirst { it.key == c.key }
                    if (idx >= 0) { swipeIndex = idx; renderSwipe() }
                }
            }.start()
        }
    }

    private fun centerText(s: String) = TextView(this).apply {
        text = s; textSize = 18f; gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)
    }

    private fun loadLarge(c: MediaCopier.Candidate, img: ImageView, badge: TextView) {
        val key = c.file.path
        img.tag = key
        val target = resources.displayMetrics.widthPixels
        thumbPool.execute {
            val bmp = try {
                if (c.video) ThumbnailUtils.createVideoThumbnail(c.file, Size(target, target), null)
                else decodeSampled(c.file.path, target)
            } catch (e: Exception) { null }
            val dur = if (c.video) duration(c) else 0L
            img.post {
                if (img.tag != key) return@post
                img.setImageBitmap(bmp)
                setBadge(badge, c, dur)
            }
        }
    }

    // ---------- Vorschau (lange drücken / antippen in C) ----------
    private fun preview(c: MediaCopier.Candidate) {
        val view: View = if (c.video) {
            VideoView(this).apply {
                setVideoURI(Uri.fromFile(c.file))
                setMediaController(MediaController(this@MainActivity).also { it.setAnchorView(this) })
                setOnPreparedListener { start() }
            }
        } else {
            ImageView(this).apply { adjustViewBounds = true; setImageBitmap(decodeSampled(c.file.path, resources.displayMetrics.widthPixels)) }
        }
        val frame = FrameLayout(this).apply { addView(view, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER)) }
        val fmt = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.GERMANY)
        val b = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen)
            .setTitle("${c.group} · ${fmt.format(Date(c.time))}" + when {
                c.duplicate -> " · doppelt"
                c.similar -> " · ähnlich wie ein anderes Bild"
                else -> ""
            })
            .setView(frame)
            .setNegativeButton("Schließen", null)
        if (!c.saved && layoutMode != Prefs.LAYOUT_SWIPE)
            b.setPositiveButton(if (c.key in selected) "Abwählen" else "Auswählen") { _, _ -> toggle(c) }
        b.show()
    }

    private fun decodeSampled(path: String, target: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, o)
        var s = 1
        while (o.outWidth / (s * 2) >= target) s *= 2
        return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = s })
    }

    private fun duration(c: MediaCopier.Candidate): Long {
        durations[c.file.path]?.let { return it }
        val d = try {
            MediaMetadataRetriever().run {
                setDataSource(c.file.path)
                val v = extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                release(); v
            }
        } catch (e: Exception) { 0L }
        durations[c.file.path] = d
        return d
    }

    private fun badgeView() = TextView(this).apply {
        textSize = 13f; setTextColor(Color.WHITE); setPadding(dp(6), dp(2), dp(6), dp(2))
        background = GradientDrawable().apply { cornerRadius = dp(8).toFloat(); setColor(Color.argb(150, 0, 0, 0)) }
        layoutParams = FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.START).apply { setMargins(dp(6), 0, 0, dp(6)) }
    }

    private fun setBadge(badge: TextView, c: MediaCopier.Candidate, dur: Long) {
        if (!c.video) { badge.visibility = View.GONE; return }
        badge.visibility = View.VISIBLE
        badge.text = if (dur > 0) "▶ ${Ui.formatDuration(dur)}" else "▶"
    }

    // ---------- Raster-Adapter ----------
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
                (v.getChildAt(0) as TextView).text = item.label
                val btn = v.getChildAt(1) as Button
                val open = item.items.filter { !it.saved }
                btn.visibility = if (open.isEmpty()) View.GONE else View.VISIBLE
                btn.text = if (open.isNotEmpty() && open.all { it.key in selected }) "Keine" else "Alle ✓"
                btn.setOnClickListener { toggleDay(item) }
                return v
            }
            @Suppress("UNCHECKED_CAST") val cells = item as List<MediaCopier.Candidate>
            val row = (convert as? LinearLayout)?.takeIf { it.childCount == cols } ?: rowView()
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
        addView(Button(this@MainActivity).apply { textSize = 13f; isAllCaps = false })
    }

    private fun rowView(): LinearLayout {
        val gap = if (cols == 2) dp(6) else dp(2)
        val size = (resources.displayMetrics.widthPixels - gap * 2 * (cols + 1)) / cols
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(gap, gap, gap, gap)
            repeat(cols) {
                val cell = FrameLayout(this@MainActivity).apply {
                    layoutParams = LinearLayout.LayoutParams(size, size).apply { setMargins(gap, 0, gap, 0) }
                    setBackgroundColor(Color.argb(30, 128, 128, 128))
                }
                cell.addView(ImageView(this@MainActivity).apply { scaleType = ImageView.ScaleType.CENTER_CROP },
                    FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                cell.addView(View(this@MainActivity), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                cell.addView(TextView(this@MainActivity).apply { textSize = 22f; setPadding(dp(4), dp(2), dp(6), dp(2)) },
                    FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.END))
                cell.addView(badgeView())
                // Hinweis oben links: „Doppelt“ / „Ähnlich“
                cell.addView(TextView(this@MainActivity).apply {
                    textSize = 12f; setTextColor(Color.WHITE); setPadding(dp(6), dp(2), dp(6), dp(2))
                }, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.START).apply { setMargins(dp(4), dp(4), 0, 0) })
                addView(cell)
            }
        }
    }

    private fun bindCell(cell: FrameLayout, c: MediaCopier.Candidate) {
        val img = cell.getChildAt(0) as ImageView
        val overlay = cell.getChildAt(1)
        val mark = cell.getChildAt(2) as TextView
        val badge = cell.getChildAt(3) as TextView
        val label = cell.getChildAt(4) as TextView
        when {
            c.duplicate -> { label.visibility = View.VISIBLE; label.text = "Doppelt"
                label.background = GradientDrawable().apply { cornerRadius = dp(8).toFloat(); setColor(Color.argb(200, 90, 90, 90)) } }
            c.similar -> { label.visibility = View.VISIBLE; label.text = "Ähnlich"
                label.background = GradientDrawable().apply { cornerRadius = dp(8).toFloat(); setColor(Color.argb(220, 230, 150, 0)) } }
            else -> label.visibility = View.GONE
        }
        mark.setShadowLayer(4f, 0f, 0f, Color.BLACK)
        when {
            c.duplicate -> {   // doppelt: ausgegraut, nicht auswählbar
                overlay.setBackgroundColor(Color.argb(150, 0, 0, 0)); mark.text = "⧉"; mark.setTextColor(Color.LTGRAY)
            }
            c.saved -> {   // schon gespeichert: ausgegraut mit grünem Haken
                overlay.setBackgroundColor(Color.argb(150, 0, 0, 0)); mark.text = "✔"; mark.setTextColor(Ui.GREEN)
            }
            c.key in selected -> {
                overlay.setBackgroundColor(Color.argb(90, 37, 211, 102)); mark.text = "☑"; mark.setTextColor(Color.WHITE)
            }
            else -> { overlay.setBackgroundColor(Color.TRANSPARENT); mark.text = "☐"; mark.setTextColor(Color.WHITE) }
        }
        cell.setOnClickListener { toggle(c) }
        cell.setOnLongClickListener { preview(c); true }
        cell.contentDescription = (if (c.video) "Video" else "Bild") + " aus ${c.group}" + when {
            c.duplicate -> ", doppelt"; c.saved -> ", schon gespeichert"; c.similar -> ", ähnlich wie ein anderes Bild"; else -> "" }

        val key = c.file.path
        img.tag = key
        setBadge(badge, c, durations[key] ?: 0L)
        val cached = cache.get(key)
        if (cached != null) { img.setImageBitmap(cached); return }
        img.setImageDrawable(null)
        val px = cell.layoutParams.width.coerceAtLeast(96)
        thumbPool.execute {
            val bmp = try {
                if (c.video) ThumbnailUtils.createVideoThumbnail(c.file, Size(px, px), null)
                else ThumbnailUtils.createImageThumbnail(c.file, Size(px, px), null)
            } catch (e: Exception) { null }
            val dur = if (c.video) duration(c) else 0L
            if (bmp != null) cache.put(key, bmp)
            img.post { if (img.tag == key) { if (bmp != null) img.setImageBitmap(bmp); setBadge(badge, c, dur) } }
        }
    }

    private fun dp(v: Int) = Ui.dp(this, v)
}
