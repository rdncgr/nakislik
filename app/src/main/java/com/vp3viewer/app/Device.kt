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
    fun scan(stopped: () -> Boolean = { false }): List<File> {
        val out = LinkedHashMap<String, File>()
        for (root in roots.distinctBy { it.path }) walk(root, root, 0, out, stopped)
        return out.values.toList()
    }

    private fun walk(root: File, dir: File, depth: Int, out: MutableMap<String, File>, stopped: () -> Boolean) {
        if (depth > 25 || stopped()) return
        for (f in dir.listFiles() ?: return) {
            if (f.name.startsWith(".")) continue
            // Önce ada bak: her dosya için diske sormamak taramayı hızlandırır
            if (Formats.isEmbroidery(f.name) && f.isFile) out[f.path] = f
            else if (f.isDirectory && !(depth == 1 && dir.name == "Android" && f.name in PRIVATE)) walk(root, f, depth + 1, out, stopped)
        }
    }

    private companion object { val PRIVATE = setOf("data", "obb") }
}

/** Cihazdaki desenlerin son bilinen listesi ve depolama izni. */
object Device {
    private var last: List<Entry>? = null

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

    fun scan(c: Context): List<Entry> {
        val old = known(c).associateBy { it.key } // okunmuş özetler yeniden kullanılsın
        val list = DeviceScanner(roots(c).keys.toList()).scan().map { f -> entry(f, f.length(), f.lastModified()).let { old[it.key] ?: it } }
        synchronized(this) { last = list }
        try { cache(c).writeText(list.filter { '\n' !in it.docId }.joinToString("\n") { "${it.size}\t${it.modified}\t${it.docId}" }) } catch (_: IOException) {}
        return list
    }

    private fun entry(f: File, size: Long, modified: Long) = Entry(f.name, f.path, Uri.fromFile(f), false, size, modified)
}
