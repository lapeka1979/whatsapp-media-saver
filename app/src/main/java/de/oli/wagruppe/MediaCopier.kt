package de.oli.wagruppe

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileInputStream

/**
 * Sucht Bilder/Videos, die WhatsApp bereits auf dem Gerät gespeichert hat, und kopiert sie
 * in einen sichtbaren Galerie-Ordner. Es wird nichts entschlüsselt oder umgangen: kopiert wird
 * nur, was WhatsApp selbst schon als normale Datei abgelegt hat.
 */
object MediaCopier {

    const val ALBUM = "WhatsApp Gruppe"

    private val MEDIA_DIRS = listOf("WhatsApp Images", "WhatsApp Video", "WhatsApp Animated Gifs")
    private val PREFIXES = listOf("WhatsApp", "WhatsApp Business")

    /** Alle möglichen WhatsApp-Medienordner (normal + Business, neuer + alter Speicherort). */
    fun mediaRoots(): List<File> {
        val ext = Environment.getExternalStorageDirectory()
        val bases = listOf(
            File(ext, "Android/media/com.whatsapp/WhatsApp/Media"),
            File(ext, "Android/media/com.whatsapp.w4b/WhatsApp Business/Media"),
            File(ext, "WhatsApp/Media"),
            File(ext, "WhatsApp Business/Media"),
        )
        val result = ArrayList<File>()
        for (base in bases) for (dir in MEDIA_DIRS) {
            for (p in PREFIXES) {
                val name = if (p == "WhatsApp") dir else dir.replace("WhatsApp", p)
                val f = File(base, name)
                if (f.isDirectory && f !in result) result.add(f)
            }
        }
        return result
    }

    /** "Private"-Unterordner: dorthin legt WhatsApp Medien von Chats mit ausgeschalteter Medien-Sichtbarkeit. */
    fun privateDirs(): List<File> = mediaRoots().map { File(it, "Private") }.filter { it.isDirectory }

    fun whatsAppFolderFound(): Boolean = mediaRoots().isNotEmpty()

    private fun isMedia(f: File): Boolean {
        val n = f.name.lowercase()
        if (n.startsWith(".")) return false
        return n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") || n.endsWith(".webp") ||
            n.endsWith(".mp4") || n.endsWith(".3gp") || n.endsWith(".mov") || n.endsWith(".gif")
    }

    /** Alle Mediendateien unter [dir], ohne den Ordner "Sent" (eigene gesendete Medien). */
    private fun walk(dir: File, out: MutableList<File>) {
        val children = dir.listFiles() ?: return
        for (f in children) {
            if (f.isDirectory) {
                if (f.name.equals("Sent", true)) continue
                walk(f, out)
            } else if (isMedia(f)) out.add(f)
        }
    }

    /** Kopiert alle Dateien, die im Zeitfenster [fromMs, toMs] fertig geschrieben wurden. */
    fun copyInWindow(c: Context, fromMs: Long, toMs: Long, reason: String): Int {
        val files = ArrayList<File>()
        mediaRoots().forEach { walk(it, files) }
        var n = 0
        for (f in files) {
            val m = f.lastModified()
            if (m in fromMs..toMs && copyIfNew(c, f, reason)) n++
        }
        return n
    }

    /** Kopiert alles aus den Private-Ordnern, was noch nicht kopiert wurde. */
    fun copyAllPrivate(c: Context, reason: String): Int {
        val files = ArrayList<File>()
        privateDirs().forEach { walk(it, files) }
        var n = 0
        for (f in files) if (copyIfNew(c, f, reason)) n++
        return n
    }

    @Synchronized
    fun copyIfNew(c: Context, f: File, reason: String): Boolean {
        if (!f.isFile || f.length() == 0L) return false
        val key = f.absolutePath + "|" + f.length()
        if (Prefs.isCopied(c, key)) return false
        return try {
            copyToGallery(c, f)
            Prefs.markCopied(c, key)
            Prefs.log(c, "Gespeichert: ${f.name} ($reason)")
            true
        } catch (e: Exception) {
            Prefs.log(c, "Fehler bei ${f.name}: ${e.message}")
            false
        }
    }

    private fun mimeOf(name: String): String {
        val n = name.lowercase()
        return when {
            n.endsWith(".png") -> "image/png"
            n.endsWith(".webp") -> "image/webp"
            n.endsWith(".gif") -> "image/gif"
            n.endsWith(".mp4") -> "video/mp4"
            n.endsWith(".3gp") -> "video/3gpp"
            n.endsWith(".mov") -> "video/quicktime"
            else -> "image/jpeg"
        }
    }

    private fun copyToGallery(c: Context, f: File) {
        val mime = mimeOf(f.name)
        val isVideo = mime.startsWith("video")
        val collection = if (isVideo) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        else MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val relPath = (if (isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES) + "/" + ALBUM

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, f.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
            put(MediaStore.MediaColumns.DATE_TAKEN, f.lastModified())
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = c.contentResolver
        val uri = resolver.insert(collection, values) ?: throw IllegalStateException("Galerie-Eintrag fehlgeschlagen")
        try {
            resolver.openOutputStream(uri)!!.use { out -> FileInputStream(f).use { it.copyTo(out) } }
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    fun hasStorageAccess(c: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else c.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
}
