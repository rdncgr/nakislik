package com.rdncgr.nakislik

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.Executors

/** Klasördeki bir öğe. */
class Entry(
    val name: String, val docId: String, val uri: Uri, val isDir: Boolean,
    val size: Long, val modified: Long
) {
    /** null = henüz okunmadı */
    @Volatile var info: Info? = null
    /** Klasör kartında ad altında görünen yazı */
    @Volatile var note: String? = null
    /** Dosyanın bulunduğu yer, örneğin "İndirilenler" */
    @Volatile var place: String? = null
    /** İçeriğin MD5'i; favori ve notlar buna bağlıdır. null = henüz hesaplanmadı */
    @Volatile var md5: String? = null
    val key: String by lazy {
        MessageDigest.getInstance("SHA-1").digest("$uri|$size|$modified".toByteArray())
            .joinToString("") { "%02x".format(it) }
    }
}

/** Dosyanın özeti; stitches = 0 ise dosya okunamamıştır. */
class Info(val w: Float, val h: Float, val stitches: Int, val colors: Int) {
    val ok get() = stitches > 0
    val hoop get() = Hoop.smallestFor(w, h)
}

/** Desen okuma, küçük resim üretimi ve telefonda kalıcı önbellek. */
object Library {
    private const val THUMB = 400
    private const val VERSION = "v4"          // çizim ya da okuyucu değişince artırılır
    private const val MAX_FILE = 32 * 1024 * 1024
    private const val MAX_CACHE = 200L * 1024 * 1024

    private val thumbs = Executors.newFixedThreadPool(3)
    private val indexer = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var indexToken = 0

    private val memory = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 1024 / 6).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount / 1024
    }

    fun readBytes(context: Context, uri: Uri): ByteArray {
        val bytes = context.contentResolver.openInputStream(uri)?.use { s ->
            if (s.available() > MAX_FILE) throw FormatException(tr(R.string.the_file_is_too_large))
            s.readBytes()
        }
        return bytes ?: throw IOException(tr(R.string.couldnt_open_the_file_2))
    }

    fun readDesign(context: Context, name: String, uri: Uri) = Formats.read(name, readBytes(context, uri))

    private fun dir(c: Context) = File(c.cacheDir, "designs-$VERSION").apply { mkdirs() }
    private fun infoFile(c: Context, e: Entry) = File(dir(c), e.key + ".txt")

    private fun cachedInfo(c: Context, e: Entry): Info? = e.info ?: try {
        val p = infoFile(c, e).readText().split(' ')
        Info(p[0].toFloat(), p[1].toFloat(), p[2].toInt(), p[3].toInt()).also { e.info = it }
    } catch (_: Exception) { null }

    private fun saveInfo(c: Context, e: Entry, i: Info) {
        e.info = i
        try { infoFile(c, e).writeText("${i.w} ${i.h} ${i.stitches} ${i.colors}") } catch (_: IOException) {}
    }

    /** Dosya içeriğinin MD5'i; okunamazsa null. Ad, boyut ve tarih değişmedikçe saklanan değer kullanılır. */
    fun hash(c: Context, e: Entry): String? = e.md5 ?: try {
        val f = File(dir(c), e.key + ".md5")
        (if (f.exists()) f.readText().takeIf { it.length == 32 } else null ?: md5(readBytes(c, e.uri)).also { f.writeText(it) }).also { e.md5 = it }
    } catch (_: Exception) { null }

    /** Dosyayı okuyup özetini saklar; bozuksa null döner. Geçici okuma hataları saklanmaz. */
    private fun open(c: Context, e: Entry): Design? = try {
        val bytes = readBytes(c, e.uri)
        // Dosya zaten okundu; yıldız ve not için ikinci kez okunmasın
        if (e.md5 == null) e.md5 = md5(bytes).also { try { File(dir(c), e.key + ".md5").writeText(it) } catch (_: IOException) {} }
        Formats.read(e.name, bytes).also {
            saveInfo(c, e, Info(it.widthMm, it.heightMm, it.stitchCount, it.blocks.size))
        }
    } catch (x: FormatException) {
        saveInfo(c, e, Info(0f, 0f, 0, 0)); null
    } catch (x: Exception) {
        e.info = Info(0f, 0f, 0, 0); null
    } catch (x: OutOfMemoryError) {
        e.info = Info(0f, 0f, 0, 0); null
    }

    /** Küçük resmi yükler; tamamlanınca [done] ana iş parçacığında çağrılır. */
    fun loadThumb(context: Context, e: Entry, view: ImageView, fabric: Fabric, done: () -> Unit) {
        val key = "${e.key}-${fabric.name}"
        view.tag = key
        memory.get(key)?.let { view.setImageBitmap(it); return }
        view.setImageDrawable(null)
        val app = context.applicationContext
        thumbs.execute {
            if (view.tag != key) return@execute // hızlı kaydırmada artık görünmeyenleri atla
            var bmp = memory.get(key)
            if (bmp == null) {
                val file = File(dir(app), "$key.webp")
                val known = cachedInfo(app, e)
                if (e.md5 == null) try { File(dir(app), e.key + ".md5").takeIf { it.exists() }?.let { e.md5 = it.readText().takeIf { s -> s.length == 32 } } } catch (_: IOException) {}
                if (known != null && file.exists()) bmp = BitmapFactory.decodeFile(file.path)
                if (bmp == null && known?.ok != false) {
                    bmp = open(app, e)?.let { Renderer.thumbnail(it, THUMB, fabric) }
                    if (bmp != null) save(bmp, file)
                }
                if (bmp != null) memory.put(key, bmp)
            }
            main.post {
                if (view.tag != key) return@post
                if (bmp != null) view.setImageBitmap(bmp) else view.setImageResource(R.drawable.ic_broken)
                done()
            }
        }
    }

    private fun save(bmp: Bitmap, file: File) {
        val tmp = File(file.path + ".${Thread.currentThread().id}.tmp")
        try {
            @Suppress("DEPRECATION")
            tmp.outputStream().use { bmp.compress(Bitmap.CompressFormat.WEBP, 88, it) }
            tmp.renameTo(file)
        } catch (_: IOException) {
            tmp.delete()
        }
    }

    /** Sıralama ve kasnak filtresi için tüm dosyaların özetini arka planda çıkarır. */
    fun index(context: Context, entries: List<Entry>, progress: (left: Int) -> Unit) {
        val token = ++indexToken
        val app = context.applicationContext
        indexer.execute {
            var last = System.currentTimeMillis()
            val todo = entries.filter { !it.isDir && Formats.isReadable(it.name) && cachedInfo(app, it) == null }
            for ((i, e) in todo.withIndex()) {
                if (token != indexToken) return@execute
                if (e.info == null) open(app, e)
                val now = System.currentTimeMillis()
                if (now - last > 700) {
                    last = now
                    main.post { if (token == indexToken) progress(todo.size - i - 1) }
                }
            }
            main.post { if (token == indexToken) progress(0) }
            // Yıldız ve notların listede görünmesi için
            if (!Drive.notes(app).isEmpty()) {
                var found = false
                for (e in entries) {
                    if (token != indexToken) return@execute
                    if (!e.isDir && e.md5 == null && Drive.notes(app).get(hash(app, e)) != null) found = true
                }
                if (found) main.post { if (token == indexToken) progress(0) }
            }
            trim(app)
        }
    }

    /** Önbellek büyürse en eski dosyaları siler. */
    private fun trim(c: Context) {
        c.cacheDir.listFiles()?.filter { it.name.startsWith("designs-") && it.name != "designs-$VERSION" }
            ?.forEach { it.deleteRecursively() }
        val files = dir(c).listFiles() ?: return
        var total = files.sumOf { it.length() }
        if (total <= MAX_CACHE) return
        for (f in files.sortedBy { it.lastModified() }) {
            total -= f.length()
            f.delete()
            if (total < MAX_CACHE * 3 / 4) break
        }
    }
}

/** Kullanıcı tercihleri. */
class Prefs(context: Context) {
    private val p = context.getSharedPreferences("prefs", Context.MODE_PRIVATE)
    var tab: Tab
        get() = Tab.entries.firstOrNull { it.name == p.getString("tab", null) } ?: Tab.PHONE
        set(v) = p.edit().putString("tab", v.name).apply()
    /** Telefon sekmesinde desenler klasörlere ayrılmış mı */
    var folders: Boolean
        get() = p.getBoolean("folders", false)
        set(v) = p.edit().putBoolean("folders", v).apply()
    /** Yeni bağlanıldı, yedeğin geri yüklenip yüklenmeyeceği henüz belli değil */
    var restorePending: Boolean
        get() = p.getBoolean("restorePending", false)
        set(v) = p.edit().putBoolean("restorePending", v).apply()
    /** Bağlı Google hesabı; null ise Drive kapalı */
    var driveAccount: String?
        get() = p.getString("driveAccount", null)
        set(v) = p.edit().putString("driveAccount", v).apply()
    /** Yükleme kaydının ait olduğu hesap (bağlantı kesilse de durur) */
    var driveLast: String?
        get() = p.getString("driveLast", null)
        set(v) = p.edit().putString("driveLast", v).apply()
    var driveError: String?
        get() = p.getString("driveError", null)
        set(v) = p.edit().putString("driveError", v).apply()
    var usb: String?
        get() = p.getString("usb", null)
        set(v) = p.edit().putString("usb", v).apply()
    var fabric: Fabric
        get() = Fabric.entries.firstOrNull { it.name == p.getString("fabric", null) } ?: Fabric.WHITE
        set(v) = p.edit().putString("fabric", v.name).apply()
    var sort: Sort
        get() = Sort.entries.firstOrNull { it.name == p.getString("sort", null) } ?: Sort.NAME
        set(v) = p.edit().putString("sort", v.name).apply()
    var filter: Hoop?
        get() = Hoop.entries.firstOrNull { it.name == p.getString("filter", null) }
        set(v) = p.edit().putString("filter", v?.name).apply()

    /** Drive yedeğine giren ayarlar */
    fun settings(): JSONObject = JSONObject().put("kumas", fabric.name).put("sirala", sort.name).put("kasnak", filter?.name ?: "")
    fun apply(j: JSONObject) {
        Fabric.entries.firstOrNull { it.name == j.optString("kumas") }?.let { fabric = it }
        Sort.entries.firstOrNull { it.name == j.optString("sirala") }?.let { sort = it }
        filter = Hoop.entries.firstOrNull { it.name == j.optString("kasnak") }
    }
}

enum class Tab { PHONE, CATEGORIES, BACKUP }

enum class Sort(private val title: Int) {
    NAME(R.string.by_name), DATE(R.string.newest_first), SIZE(R.string.smallest_first), STITCHES(R.string.by_stitch_count);
    val label get() = tr(title)
}
