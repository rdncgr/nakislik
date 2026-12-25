package com.vp3viewer.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.Settings
import java.io.File
import java.io.IOException

/** Verilen klasörlerin altındaki bütün nakış dosyalarını bulur. */
class DeviceScanner(private val roots: List<File>) {
    class Found(val path: String, val size: Long, val modified: Long) { val name get() = File(path).name }

    fun scan(stopped: () -> Boolean = { false }): List<Found> {
        val out = LinkedHashMap<String, Found>()
        for (root in roots.distinctBy { it.path }) walk(root, root, 0, out, stopped)
        return out.values.toList()
    }

    private fun walk(root: File, dir: File, depth: Int, out: MutableMap<String, Found>, stopped: () -> Boolean) {
        if (depth > 25 || stopped()) return
        for (f in dir.listFiles() ?: return) {
            if (stopped()) return
            if (f.name.startsWith(".")) continue
            // Önce ada bak: her dosya için diske sormamak taramayı hızlandırır (USB'de her soru yavaştır)
            val design = if (Formats.isEmbroidery(f.name)) found(f) else null
            if (design != null) out[design.path] = design
            else if (!plainFile(f.name) && f.isDirectory && !(depth == 1 && dir.name == "Android" && f.name in PRIVATE)) walk(root, f, depth + 1, out, stopped)
        }
    }

    companion object {
        private val PRIVATE = setOf("data", "obb")
        /** Klasör olamayacak kadar yaygın dosya türleri */
        private val COMMON = setOf("jpg", "jpeg", "png", "gif", "webp", "heic", "bmp", "svg", "mp4", "mkv", "avi", "mov", "3gp", "mp3", "m4a", "wav", "opus",
            "ogg", "flac", "aac", "pdf", "txt", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "zip", "rar", "7z", "apk", "exe", "dll", "html", "css", "js", "json", "xml", "db", "log")

        fun plainFile(name: String) = name.substringAfterLast('.', "").lowercase() in COMMON

        /** Dosyanın boyu ve tarihi tek sorguda; dosya değilse null */
        fun found(f: File): Found? = try {
            java.nio.file.Files.readAttributes(f.toPath(), java.nio.file.attribute.BasicFileAttributes::class.java)
                .takeIf { it.isRegularFile }?.let { Found(f.path, it.size(), it.lastModifiedTime().toMillis()) }
        } catch (_: IOException) { null } catch (_: java.nio.file.InvalidPathException) { null }
    }
}

/** Cihazdaki desenlerin son bilinen listesi ve depolama izni. */
object Device {
    private var last: List<Entry>? = null
    /** Takıldığından beri baştan sona taranmış bellekler; yeniden takılana kadar bir daha taranmaz */
    private val scanned = java.util.Collections.synchronizedSet(HashSet<String>())
    /** Bellekteki dosyalar değişti ya da bellek değişti: sıradaki taramada yeniden bakılır */
    fun forgetDrives() = scanned.clear()
    fun isScanned(drive: String) = drive in scanned

    fun allowed(c: Context) =
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else c.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    fun askPermission(a: Activity, request: Int) {
        if (Build.VERSION.SDK_INT < 30) {
            a.requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE, Manifest.permission.READ_EXTERNAL_STORAGE), request)
            return
        }
        try {
            a.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + a.packageName)))
        } catch (_: android.content.ActivityNotFoundException) {
            a.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
        }
    }

    /** Depolama birimleri: klasör → kullanıcıya gösterilen ad */
    fun roots(c: Context): Map<File, String> {
        val out = LinkedHashMap<File, String>()
        @Suppress("DEPRECATION")
        val main = Environment.getExternalStorageDirectory()
        out[main] = "Telefon"
        for (v in c.getSystemService(StorageManager::class.java).storageVolumes) {
            if (v.isPrimary) continue
            val id = v.uuid ?: continue
            // USB bellekler bazı telefonlarda yalnızca ikinci adreste görünür
            listOfNotNull(if (Build.VERSION.SDK_INT >= 30) v.directory else null, File("/storage/$id"), File("/mnt/media_rw/$id"))
                .firstOrNull { it.listFiles() != null }?.let { out[it] = v.getDescription(c) ?: "Harici bellek" }
        }
        return out
    }

    /** Takılı olduğu halde içi okunamayan bellekler: ad → açıklama */
    fun unreadable(c: Context): Map<String, String> {
        val open = roots(c).values
        return c.getSystemService(StorageManager::class.java).storageVolumes.filter { !it.isPrimary }.mapNotNull { v ->
            val label = v.getDescription(c) ?: "Harici bellek"
            val why = when (v.state) {
                Environment.MEDIA_UNMOUNTABLE, Environment.MEDIA_NOFS ->
                    "Telefon bu belleğin biçimini desteklemiyor. Bellek FAT32 ya da exFAT olmalı; biçimlendirmek içindekileri siler."
                Environment.MEDIA_MOUNTED, Environment.MEDIA_MOUNTED_READ_ONLY ->
                    "Telefon bu belleğin içini uygulamalara doğrudan açmıyor. \"Aç\" düğmesiyle bellekteki dosyayı tek tek seçebilirsiniz."
                else -> return@mapNotNull null
            }
            if (label in open) null else label to why
        }.toMap()
    }

    /** Ana bellek ve takılı bellekler dışında kalan (çıkarılmış) dosyaları ayıklar. */
    fun present(list: List<Entry>, roots: Collection<File>) = list.filter { e -> roots.any { e.docId.startsWith(it.path + "/") } }

    private fun cache(c: Context) = File(c.cacheDir, "cihaz.txt")

    /** Tarama bitene kadar gösterilecek son liste */
    @Synchronized fun known(c: Context): List<Entry> = last ?: try {
        cache(c).readLines().mapNotNull { l ->
            l.split('\t', limit = 3).takeIf { it.size == 3 }?.let { entry(File(it[2]), it[0].toLong(), it[1].toLong()) }
        }
    } catch (_: IOException) { emptyList() } catch (_: NumberFormatException) { emptyList() }

    /**
     * Önce telefonu, sonra takılı bellekleri tarar; her birinin ardından [part] o anki tam listeyi alır.
     * @param drives false ise takıldığından beri bir kez taranmış belleklere yeniden bakılmaz
     */
    fun scan(c: Context, drives: Boolean = true, stopped: () -> Boolean = { false }, part: (List<Entry>) -> Unit = {}): List<Entry> {
        val roots = roots(c).keys.toList()
        if (drives) forgetDrives() else scanned.retainAll(roots.map { it.path }.toSet())
        for ((i, root) in roots.withIndex()) {
            if (i > 0 && isScanned(root.path)) continue
            val old = known(c)
            val byPath = old.associateBy { it.docId } // okunmuş özetler yeniden kullanılsın
            val found = DeviceScanner(listOf(root)).scan(stopped).map { reuse(it, byPath) }
            // Yarıda kesilen tarama eksiktir; tarama sırasında çıkarılan belleğin eski listesi de silinmesin
            if (stopped()) return present(known(c), roots)
            if (i > 0 && root.list() == null) continue
            // Takılı olmayan belleklerin listesi saklanır: yeniden takılınca hemen gösterilir
            val list = old.filter { !it.docId.startsWith(root.path + "/") } + found
            synchronized(this) { last = list }
            if (i > 0) scanned.add(root.path)
            part(present(list, roots))
        }
        val list = known(c)
        try { cache(c).writeText(list.filter { '\n' !in it.docId }.joinToString("\n") { "${it.size}\t${it.modified}\t${it.docId}" }) } catch (_: IOException) {}
        return present(list, roots)
    }

    /** Dosya yöneticisi gibi yalnızca bu klasörün içini okur: alt klasörler ve desenler. Okunamazsa null. */
    fun list(c: Context, dir: File): List<Entry>? {
        val byPath = known(c).associateBy { it.docId }
        return dir.listFiles()?.filter { !it.name.startsWith(".") }?.mapNotNull { f ->
            (if (Formats.isEmbroidery(f.name)) DeviceScanner.found(f)?.let { reuse(it, byPath) } else null)
                ?: if (!DeviceScanner.plainFile(f.name) && f.isDirectory) Entry(f.name, f.path, Uri.EMPTY, true, 0, 0) else null
        }
    }

    private fun reuse(f: DeviceScanner.Found, old: Map<String, Entry>) =
        old[f.path]?.takeIf { it.size == f.size && it.modified == f.modified } ?: entry(File(f.path), f.size, f.modified)

    private fun entry(f: File, size: Long, modified: Long) = Entry(f.name, f.path, Uri.fromFile(f), false, size, modified)
}
