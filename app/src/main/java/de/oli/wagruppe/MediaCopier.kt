package de.oli.wagruppe

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.security.MessageDigest

/**
 * Sucht Bilder/Videos, die WhatsApp bereits auf dem Gerät gespeichert hat, und kopiert sie
 * Byte für Byte (also ohne jede Neukomprimierung) in ein Galerie-Album pro Gruppe.
 * Es wird nichts entschlüsselt oder umgangen: kopiert wird nur, was WhatsApp selbst schon als
 * normale Datei abgelegt hat.
 */
object MediaCopier {

    private const val DOCS = "WhatsApp Documents"
    private val MEDIA_DIRS = listOf("WhatsApp Images", "WhatsApp Video", "WhatsApp Animated Gifs", DOCS)

    private enum class Kind { IMAGE, VIDEO, GIF }

    class Result {
        val perGroup = LinkedHashMap<String, Int>()
        var duplicates = 0
        var errors = 0
        val entries = ArrayList<HistoryEntry>()
        val total get() = perGroup.values.sum()
    }

    fun albumFolder(group: String): String {
        val safe = group.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifEmpty { "Gruppe" }
        return Environment.DIRECTORY_PICTURES + "/WhatsApp " + safe
    }

    /** Alle möglichen WhatsApp-Medienordner (normal + Business, neuer + alter Speicherort). */
    fun mediaRoots(): List<File> {
        val ext = Environment.getExternalStorageDirectory()
        val bases = listOf(
            File(ext, "Android/media/com.whatsapp/WhatsApp/Media") to "WhatsApp",
            File(ext, "Android/media/com.whatsapp.w4b/WhatsApp Business/Media") to "WhatsApp Business",
            File(ext, "WhatsApp/Media") to "WhatsApp",
            File(ext, "WhatsApp Business/Media") to "WhatsApp Business",
        )
        val result = ArrayList<File>()
        for ((base, prefix) in bases) for (dir in MEDIA_DIRS) {
            val f = File(base, dir.replace("WhatsApp", prefix))
            if (f.isDirectory && f !in result) result.add(f)
        }
        return result
    }

    /** Für die Diagnose: wie viele Bilder/Videos liegen in den WhatsApp-Ordnern (seit [since])? */
    fun countFiles(since: Long): Int {
        val files = ArrayList<Found>()
        mediaRoots().forEach { walk(it, false, files, since) }
        return files.count { it.file.lastModified() >= since }
    }

    fun whatsAppFolderFound(): Boolean = mediaRoots().isNotEmpty()

    private fun kindOf(name: String): Kind? {
        val n = name.lowercase()
        if (n.startsWith(".")) return null
        return when {
            n.endsWith(".gif") -> Kind.GIF
            n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") || n.endsWith(".webp") ||
                n.endsWith(".heic") || n.endsWith(".heif") -> Kind.IMAGE
            n.endsWith(".mp4") || n.endsWith(".3gp") || n.endsWith(".mov") || n.endsWith(".mkv") ||
                n.endsWith(".webm") -> Kind.VIDEO
            else -> null
        }
    }

    private class Found(val file: File, val kind: Kind, val inPrivate: Boolean)

    private fun walk(dir: File, inPrivate: Boolean, out: MutableList<Found>, minTime: Long) {
        val children = dir.listFiles() ?: return
        for (f in children) {
            if (f.isDirectory) {
                if (f.name.equals("Sent", true)) continue   // eigene gesendete Medien
                walk(f, inPrivate || f.name.equals("Private", true), out, minTime)
            } else {
                val k = kindOf(f.name) ?: continue
                // WhatsApp-GIFs werden als .mp4 im Ordner "Animated Gifs" gespeichert
                val kind = if (dir.path.contains("Animated Gifs")) Kind.GIF else k
                if (inPrivate || f.lastModified() >= minTime) out.add(Found(f, kind, inPrivate))
            }
        }
    }

    private fun wanted(c: Context, f: Found): Boolean {
        if (f.file.length() < Prefs.minSizeKb(c) * 1024L) return false
        if (!Prefs.copyDocuments(c) && f.file.path.contains("Documents")) return false
        return when (f.kind) {
            Kind.IMAGE -> Prefs.copyImages(c)
            Kind.VIDEO -> Prefs.copyVideos(c)
            Kind.GIF -> Prefs.copyGifs(c)
        }
    }

    /** Ein gefundenes Bild/Video einer Gruppe, das in der App zur Auswahl angezeigt wird. */
    class Candidate(val file: File, val group: String, val video: Boolean, alreadySaved: Boolean) {
        val time = file.lastModified()
        val key = file.absolutePath + "|" + file.length()
        /** NEW = auswählbar; SAVED = schon gespeichert; DUP_* = doppelt (nicht nochmal speichern) */
        var state = if (alreadySaved) Dedup.State.SAVED else Dedup.State.NEW
        /** sieht einem anderen Bild sehr ähnlich (z. B. neu komprimiert) – nur Hinweis */
        var similar = false
        val saved get() = state != Dedup.State.NEW
        val duplicate get() = state == Dedup.State.DUP_LIST || state == Dedup.State.DUP_SAVED
    }

    /**
     * Ordnet die Dateien im WhatsApp-Ordner den erkannten Gruppen-Nachrichten zu.
     * Läuft nur, wenn die App geöffnet ist. Neueste zuerst.
     */
    fun findCandidates(c: Context): List<Candidate> {
        val groups = Prefs.groups(c)
        val known = groups.associateBy { it.lowercase() }
        // Nachrichten aller Chats: eine Datei gehört nur dann zur Gruppe, wenn die passendste Nachricht von ihr kam
        val allEvents = Prefs.events(c).sortedBy { it.time }
        val events = allEvents.filter { it.group.lowercase() in known }
        val window = Prefs.windowSeconds(c) * 1000L
        val minTime = (events.firstOrNull()?.time ?: Long.MAX_VALUE) - 20_000L

        val files = ArrayList<Found>()
        val doPrivate = Prefs.copyPrivate(c) && groups.isNotEmpty()
        if (events.isNotEmpty() || doPrivate) mediaRoots().forEach { walk(it, false, files, minTime) }

        val out = ArrayList<Candidate>()
        for (f in files) {
            val m = f.file.lastModified()
            // letzte Gruppen-Nachricht vor (oder kurz nach) dem Speicherzeitpunkt der Datei
            val ev = Matching.eventFor(m, allEvents, window)?.takeIf { it.group.lowercase() in known }
            val group = when {
                ev != null -> known[ev.group.lowercase()]!!
                f.inPrivate && doPrivate -> groups.first()
                else -> continue
            }
            if (!wanted(c, f)) continue
            val video = f.kind == Kind.VIDEO || f.file.name.endsWith(".mp4", true)
            out.add(Candidate(f.file, group, video, Prefs.isSeenFile(c, f.file.absolutePath + "|" + f.file.length())))
        }
        Prefs.setLastRun(c, System.currentTimeMillis())
        Diag.log(c, if (events.isEmpty() && !doPrivate) "Suche: noch keine Nachricht aus den Gruppen erkannt, daher nichts zuzuordnen"
            else "Suche: ${events.size} Gruppen-Nachrichten, ${allEvents.size} Nachrichten insgesamt, ${files.size} Dateien geprüft, ${out.size} zugeordnet")
        markDuplicates(c, out)
        return out.sortedByDescending { it.time }
    }

    // ---------- Sammel-Modus ----------
    private fun snapshotFile(c: Context) = c.getFileStreamPath("collect.snapshot")

    /** Startet das Sammeln: merkt sich alle jetzt vorhandenen Mediendateien. */
    fun startCollect(c: Context, group: String) {
        val files = ArrayList<Found>()
        mediaRoots().forEach { walk(it, false, files, 0L) }
        snapshotFile(c).writeText(files.joinToString("\n") { it.file.absolutePath })
        Prefs.setCollect(c, group, System.currentTimeMillis())
        Diag.log(c, "Sammeln gestartet für „$group“ (${files.size} vorhandene Dateien gemerkt)")
    }

    fun endCollect(c: Context) {
        Prefs.setCollect(c, "", 0L)
        snapshotFile(c).delete()
    }

    /** Alle seit dem Start neu heruntergeladenen Dateien, der Sammel-Gruppe zugeordnet. */
    fun findCollected(c: Context): Pair<List<Candidate>, Int> {
        val group = Prefs.collectGroup(c)
        val before = try { snapshotFile(c).readLines().toHashSet() } catch (e: Exception) { HashSet() }
        val files = ArrayList<Found>()
        mediaRoots().forEach { walk(it, false, files, 0L) }
        val byPath = files.associateBy { it.file.absolutePath }
        val d = Collect.diff(before, files.map { Collect.FileInfo(it.file.absolutePath, it.file.lastModified()) }, System.currentTimeMillis())
        val out = d.ready.mapNotNull { byPath[it.path] }.filter { wanted(c, it) }.map {
            val video = it.kind == Kind.VIDEO || it.file.name.endsWith(".mp4", true)
            Candidate(it.file, group, video, Prefs.isSeenFile(c, it.file.absolutePath + "|" + it.file.length()))
        }
        markDuplicates(c, out)
        Diag.log(c, "Sammeln „$group“: ${d.ready.size} neue Dateien, ${out.size} passend, ${d.stillLoading} laden noch")
        return Pair(out.sortedByDescending { it.time }, d.stillLoading)
    }

    /**
     * „Nachholen“: alle Bilder/Videos aus allen Chats seit [sinceMs], ohne Gruppen-Zuordnung.
     * Gespeichert wird ins Album von [targetGroup]; man wählt selbst aus, was dazugehört.
     */
    fun findRecent(c: Context, sinceMs: Long, targetGroup: String): List<Candidate> {
        val files = ArrayList<Found>()
        mediaRoots().forEach { walk(it, false, files, sinceMs) }
        val out = files.filter { it.file.lastModified() >= sinceMs && wanted(c, it) }.map {
            val video = it.kind == Kind.VIDEO || it.file.name.endsWith(".mp4", true)
            Candidate(it.file, targetGroup, video, Prefs.isSeenFile(c, it.file.absolutePath + "|" + it.file.length()))
        }
        markDuplicates(c, out)
        return out.sortedByDescending { it.time }
    }

    /** Speichert die ausgewählten Dateien, jeweils ins Album ihrer Gruppe. */
    fun save(c: Context, list: List<Candidate>, progress: (Int) -> Unit = {}): Result {
        val res = Result()
        list.forEachIndexed { i, cand ->
            when (copyIfNew(c, cand.file, cand.video, cand.group, res)) {
                CopyResult.COPIED -> res.perGroup[cand.group] = (res.perGroup[cand.group] ?: 0) + 1
                CopyResult.DUPLICATE -> res.duplicates++
                CopyResult.ERROR -> res.errors++
                CopyResult.SKIPPED -> {}
            }
            progress(i + 1)
        }
        return res
    }

    enum class CopyResult { COPIED, DUPLICATE, SKIPPED, ERROR }

    @Synchronized
    private fun copyIfNew(c: Context, f: File, video: Boolean, group: String, res: Result? = null): CopyResult {
        if (!f.isFile || f.length() == 0L) return CopyResult.SKIPPED
        val key = f.absolutePath + "|" + f.length()
        if (Prefs.isSeenFile(c, key)) return CopyResult.SKIPPED
        return try {
            val hash = fingerprint(f)
            if (Prefs.hasHash(c, hash)) {
                Prefs.markFile(c, key, null)
                return CopyResult.DUPLICATE
            }
            val uri = copyToGallery(c, f, video, group)
            Prefs.markFile(c, key, hash)
            val entry = HistoryEntry(System.currentTimeMillis(), group, f.name, uri.toString(), video, false, key, hash)
            Prefs.addHistory(c, entry)
            res?.entries?.add(entry)
            CopyResult.COPIED
        } catch (e: Exception) {
            Diag.log(c, "Kopieren fehlgeschlagen: ${f.name}: $e")
            CopyResult.ERROR
        }
    }

    /**
     * Inhalts-Fingerabdruck aus Größe + ersten und letzten 256 KB (schnell auch bei großen Videos).
     * Gleiche Datei unter anderem Namen (weitergeleitet, „-1“, Gesendet-Ordner) ergibt denselben Wert.
     */
    fun fingerprint(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        val len = f.length()
        md.update(len.toString().toByteArray())
        RandomAccessFile(f, "r").use { raf ->
            val chunk = 256 * 1024
            val buf = ByteArray(chunk)
            fun readAt(pos: Long, n: Int) {
                raf.seek(pos)
                var off = 0
                while (off < n) { val r = raf.read(buf, off, n - off); if (r <= 0) break; off += r }
                md.update(buf, 0, off)
            }
            if (len <= 2L * chunk) {
                readAt(0, minOf(len, chunk.toLong()).toInt())
                if (len > chunk) readAt(chunk.toLong(), (len - chunk).toInt())
            } else {
                readAt(0, chunk); readAt(len - chunk, chunk)
            }
        }
        return "2:" + md.digest().joinToString("") { "%02x".format(it) }
    }

    // ---------- Doppelte erkennen ----------

    /** Fingerabdrücke und Bild-Hashes zwischenspeichern, damit sie nur einmal berechnet werden. */
    private object FpCache {
        private var map: HashMap<String, Pair<String?, Long?>>? = null
        private var dirty = false
        private fun file(c: Context) = c.getFileStreamPath("fp.cache")

        @Synchronized fun load(c: Context): HashMap<String, Pair<String?, Long?>> {
            map?.let { return it }
            val m = HashMap<String, Pair<String?, Long?>>()
            try {
                val f = file(c)
                if (f.exists()) f.forEachLine { line ->
                    val p = line.split('\t')
                    if (p.size == 3) m[p[0]] = Pair(p[1].ifEmpty { null }, p[2].toLongOrNull())
                }
            } catch (_: Exception) { }
            map = m
            return m
        }

        @Synchronized fun put(c: Context, key: String, fp: String?, dh: Long?) { load(c)[key] = Pair(fp, dh); dirty = true }

        @Synchronized fun save(c: Context) {
            if (!dirty) return
            try {
                val m = load(c)
                // Größe begrenzen
                val entries = m.entries.toList().takeLast(30_000)
                file(c).writeText(entries.joinToString("\n") { "${it.key}\t${it.value.first ?: ""}\t${it.value.second ?: ""}" })
                dirty = false
            } catch (_: Exception) { }
        }
    }

    private fun cacheKey(f: File) = f.absolutePath + "|" + f.length() + "|" + f.lastModified()

    private fun cachedFp(c: Context, f: File): String? {
        val k = cacheKey(f)
        val hit = FpCache.load(c)[k]
        if (hit?.first != null) return hit.first
        val fp = try { fingerprint(f) } catch (e: Exception) { null }
        FpCache.put(c, k, fp, hit?.second)
        return fp
    }

    private fun cachedDhash(c: Context, f: File): Long? {
        val k = cacheKey(f)
        val hit = FpCache.load(c)[k]
        if (hit?.second != null) return hit.second
        val dh = imageDhash(f) ?: return null
        FpCache.put(c, k, hit?.first, dh)
        return dh
    }

    /** dHash eines Bildes: auf 9×8 Graustufen verkleinern und Helligkeitsverlauf vergleichen. */
    private fun imageDhash(f: File): Long? = try {
        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(f.path, o)
        var s = 1
        while (o.outWidth / (s * 2) >= 32 && o.outHeight / (s * 2) >= 32) s *= 2
        val bmp = android.graphics.BitmapFactory.decodeFile(f.path, android.graphics.BitmapFactory.Options().apply { inSampleSize = s })
        if (bmp == null) null else {
            val small = android.graphics.Bitmap.createScaledBitmap(bmp, 9, 8, true)
            val gray = IntArray(72) { i ->
                val p = small.getPixel(i % 9, i / 9)
                (android.graphics.Color.red(p) * 299 + android.graphics.Color.green(p) * 587 + android.graphics.Color.blue(p) * 114) / 1000
            }
            if (small !== bmp) small.recycle()
            bmp.recycle()
            Dedup.dhash(gray)
        }
    } catch (e: Throwable) { null }

    /**
     * Fingerabdrücke der Galerie-Dateien (außerhalb von WhatsApp) mit gleicher Größe wie ein Kandidat.
     * So wird auch erkannt, wenn ein Bild schon anders in der Galerie liegt (z. B. früher von Hand gespeichert).
     */
    private fun galleryFingerprints(c: Context, sizes: Set<Long>): Set<String> {
        if (sizes.isEmpty()) return emptySet()
        val out = HashSet<String>()
        val uris = listOf(
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL),
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL),
        )
        @Suppress("DEPRECATION") val dataCol = MediaStore.MediaColumns.DATA
        for (u in uris) try {
            c.contentResolver.query(u, arrayOf(dataCol, MediaStore.MediaColumns.SIZE), null, null, null)?.use { cur ->
                while (cur.moveToNext()) {
                    val size = cur.getLong(1)
                    if (size !in sizes) continue
                    val path = cur.getString(0) ?: continue
                    if (path.contains("/com.whatsapp") || path.contains("/WhatsApp/Media") || path.contains("/WhatsApp Business/Media")) continue
                    val f = File(path)
                    if (f.isFile) cachedFp(c, f)?.let { out.add(it) }
                }
            }
        } catch (e: Exception) { Diag.log(c, "Galerie-Abgleich: $e") }
        return out
    }

    /** Markiert doppelte (gleicher Inhalt) und ähnliche Bilder in der Liste. */
    private fun markDuplicates(c: Context, list: List<Candidate>) {
        if (list.isEmpty()) return
        val t0 = System.currentTimeMillis()
        try {
            val fps = HashMap<String, String?>()
            for (cand in list) fps[cand.key] = cachedFp(c, cand.file)
            val open = list.filter { it.state == Dedup.State.NEW }
            val gallery = galleryFingerprints(c, open.map { it.file.length() }.toSet())
            val savedFps = HashSet<String>(gallery)
            savedFps.addAll(Prefs.hashes(c))
            var budget = 1500   // Ähnlichkeits-Hash: höchstens so viele neu berechnen pro Suche
            val items = list.map { cand ->
                val dh = if (cand.video || !Prefs.markSimilar(c)) null else {
                    val k = cacheKey(cand.file)
                    FpCache.load(c)[k]?.second ?: if (budget-- > 0) cachedDhash(c, cand.file) else null
                }
                Dedup.Item(cand.key, cand.time, fps[cand.key], dh, cand.state == Dedup.State.SAVED)
            }
            Dedup.classify(items, savedFps)
            val byKey = items.associateBy { it.id }
            for (cand in list) byKey[cand.key]?.let { cand.state = it.state; cand.similar = it.similar }
            Diag.log(c, "Doppelte: ${list.count { it.duplicate }} doppelt, ${list.count { it.similar }} ähnlich " +
                "(Galerie-Treffer ${gallery.size}, ${System.currentTimeMillis() - t0} ms)")
        } catch (e: Exception) {
            Diag.log(c, "Doppelte-Erkennung fehlgeschlagen: $e")
        } finally {
            FpCache.save(c)
        }
    }

    private fun mimeOf(name: String): String {
        val n = name.lowercase()
        return when {
            n.endsWith(".png") -> "image/png"
            n.endsWith(".webp") -> "image/webp"
            n.endsWith(".gif") -> "image/gif"
            n.endsWith(".heic") -> "image/heic"
            n.endsWith(".heif") -> "image/heif"
            n.endsWith(".mp4") -> "video/mp4"
            n.endsWith(".3gp") -> "video/3gpp"
            n.endsWith(".mov") -> "video/quicktime"
            n.endsWith(".mkv") -> "video/x-matroska"
            n.endsWith(".webm") -> "video/webm"
            else -> "image/jpeg"
        }
    }

    private fun copyToGallery(c: Context, f: File, video: Boolean, group: String): Uri {
        val collection = if (video) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        else MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, f.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeOf(f.name))
            put(MediaStore.MediaColumns.RELATIVE_PATH, albumFolder(group))
            put(MediaStore.MediaColumns.DATE_TAKEN, f.lastModified())
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = c.contentResolver
        val uri = resolver.insert(collection, values) ?: throw IllegalStateException("Galerie-Eintrag fehlgeschlagen")
        try {
            resolver.openOutputStream(uri)!!.use { out -> FileInputStream(f).use { it.copyTo(out, 1 shl 16) } }
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        return uri
    }

    /** Entfernt eine von der App angelegte Kopie wieder aus der Galerie (Original in WhatsApp bleibt). */
    fun undo(c: Context, e: HistoryEntry): Boolean = try {
        c.contentResolver.delete(Uri.parse(e.uri), null, null)
        Prefs.markUndone(c, e.uri)
        Prefs.unmarkFile(c, e.fileKey, e.hash)
        true
    } catch (ex: Exception) {
        false
    }

    fun hasStorageAccess(c: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else c.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
}
