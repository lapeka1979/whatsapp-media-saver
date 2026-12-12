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
    class Candidate(val file: File, val group: String, val video: Boolean, val saved: Boolean) {
        val time get() = file.lastModified()
        val key get() = file.absolutePath + "|" + file.length()
    }

    /**
     * Ordnet die Dateien im WhatsApp-Ordner den erkannten Gruppen-Nachrichten zu.
     * Läuft nur, wenn die App geöffnet ist. Neueste zuerst.
     */
    fun findCandidates(c: Context): List<Candidate> {
        val groups = Prefs.groups(c)
        val known = groups.associateBy { it.lowercase() }
        val events = Prefs.events(c).filter { it.group.lowercase() in known }.sortedBy { it.time }
        val window = Prefs.windowSeconds(c) * 1000L
        val minTime = (events.firstOrNull()?.time ?: Long.MAX_VALUE) - 20_000L

        val files = ArrayList<Found>()
        val doPrivate = Prefs.copyPrivate(c) && groups.isNotEmpty()
        if (events.isNotEmpty() || doPrivate) mediaRoots().forEach { walk(it, false, files, minTime) }

        val out = ArrayList<Candidate>()
        for (f in files) {
            val m = f.file.lastModified()
            // letzte Gruppen-Nachricht vor (oder kurz nach) dem Speicherzeitpunkt der Datei
            val ev = Matching.eventFor(m, events, window)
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
        Diag.log(c, "Suche: ${events.size} Gruppen-Nachrichten, ${files.size} Dateien geprüft, ${out.size} zugeordnet, Ordner: ${mediaRoots().size}")
        return out.sortedByDescending { it.time }
    }

    /**
     * „Nachholen“: alle Bilder/Videos aus allen Chats seit [sinceMs], ohne Gruppen-Zuordnung.
     * Gespeichert wird ins Album von [targetGroup]; man wählt selbst aus, was dazugehört.
     */
    fun findRecent(c: Context, sinceMs: Long, targetGroup: String): List<Candidate> {
        val files = ArrayList<Found>()
        mediaRoots().forEach { walk(it, false, files, sinceMs) }
        return files.filter { it.file.lastModified() >= sinceMs && wanted(c, it) }.map {
            val video = it.kind == Kind.VIDEO || it.file.name.endsWith(".mp4", true)
            Candidate(it.file, targetGroup, video, Prefs.isSeenFile(c, it.file.absolutePath + "|" + it.file.length()))
        }.sortedByDescending { it.time }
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

    /** Inhalts-Fingerabdruck: gleiche Datei (z. B. weitergeleitet) wird nicht doppelt gespeichert. */
    private fun fingerprint(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        val len = f.length()
        md.update(len.toString().toByteArray())
        RandomAccessFile(f, "r").use { raf ->
            val buf = ByteArray(1 shl 20)
            val head = raf.read(buf, 0, minOf(buf.size.toLong(), len).toInt())
            if (head > 0) md.update(buf, 0, head)
            if (len > buf.size * 2L) {
                raf.seek(len - buf.size)
                val tail = raf.read(buf)
                if (tail > 0) md.update(buf, 0, tail)
            } else if (len > buf.size) {
                val rest = raf.read(buf)
                if (rest > 0) md.update(buf, 0, rest)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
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
