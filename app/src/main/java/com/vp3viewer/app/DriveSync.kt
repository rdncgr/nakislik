package com.vp3viewer.app

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

/** Hangi desenin Drive'a yüklendiğini hatırlar (küçük bir JSON dosyası). */
class DriveState(private val file: File) {
    private val lock = Any()
    private var json = try { JSONObject(file.readText()) } catch (_: Exception) { JSONObject() }

    private fun obj(key: String) = json.optJSONObject(key) ?: JSONObject().also { json.put(key, it) }
    private fun stamp(f: File) = "${f.length()}|${f.lastModified()}"
    private fun save() {
        val tmp = File(file.path + ".tmp")
        tmp.writeText(json.toString())
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }

    var rootId: String?
        get() = synchronized(lock) { json.optString("root").ifEmpty { null } }
        set(v) = synchronized(lock) { json.put("root", v); save() }

    fun folder(category: String): Pair<String, String>? = synchronized(lock) {
        obj("folders").optJSONObject(category)?.let { it.getString("id") to it.getString("name") }
    }
    fun setFolder(category: String, id: String) = synchronized(lock) {
        obj("folders").put(category, JSONObject().put("id", id).put("name", category)); save()
    }

    fun isUploaded(category: String, f: File) = synchronized(lock) {
        obj("files").optJSONObject(category)?.optString(f.name) == stamp(f)
    }
    fun markUploaded(category: String, f: File) = synchronized(lock) {
        val files = obj("files")
        (files.optJSONObject(category) ?: JSONObject().also { files.put(category, it) }).put(f.name, stamp(f))
        save()
    }
    fun forgetFiles(category: String) = synchronized(lock) { obj("files").remove(category); save() }

    fun renameCategory(from: String, to: String) = synchronized(lock) {
        for (k in listOf("folders", "files")) obj(k).let { o -> o.remove(from)?.let { o.put(to, it) } }
        save()
    }
    /** Kategori silindi: Drive'daki klasör durur, yalnızca kayıt unutulur. */
    fun forgetCategory(category: String) = synchronized(lock) {
        obj("folders").remove(category); obj("files").remove(category); save()
    }
    fun clear() = synchronized(lock) { json = JSONObject(); save() }

    fun pending(store: CategoryStore, category: String) = store.designs(category).filter { !isUploaded(category, it) }
}

/** @param retry sorun geçiciyse (bağlantı, sunucu, süresi dolan izin) true */
class DriveException(message: String, val status: Int, val retry: Boolean) : IOException(message)

/** Google Drive REST v3'ün gereken kısmı. */
class DriveApi(private val token: String, private val base: String = "https://www.googleapis.com") {
    class Item(val id: String, val name: String, val md5: String, val isFolder: Boolean)

    companion object { const val FOLDER = "application/vnd.google-apps.folder" }

    fun email(): String = JSONObject(call("GET", "/drive/v3/about?fields=user(emailAddress)"))
        .getJSONObject("user").getString("emailAddress")

    fun list(query: String): List<Item> {
        val out = ArrayList<Item>()
        var page = ""
        do {
            val r = JSONObject(call("GET", "/drive/v3/files?pageSize=1000&spaces=drive&fields=" +
                enc("nextPageToken,files(id,name,md5Checksum,mimeType)") + "&q=" + enc(query) +
                if (page.isEmpty()) "" else "&pageToken=" + enc(page)))
            val files = r.getJSONArray("files")
            for (i in 0 until files.length()) files.getJSONObject(i).let {
                out.add(Item(it.getString("id"), it.getString("name"), it.optString("md5Checksum"), it.optString("mimeType") == FOLDER))
            }
            page = r.optString("nextPageToken")
        } while (page.isNotEmpty())
        return out
    }

    fun children(folder: String) = list("'$folder' in parents and trashed = false")

    /** Klasör yoksa ya da çöpteyse null; varsa adı. */
    fun folderName(id: String): String? = try {
        val r = JSONObject(call("GET", "/drive/v3/files/$id?fields=name,trashed"))
        if (r.optBoolean("trashed")) null else r.getString("name")
    } catch (e: DriveException) {
        if (e.status == 404) null else throw e
    }

    fun createFolder(name: String, parent: String?): String {
        val meta = JSONObject().put("name", name).put("mimeType", FOLDER)
        if (parent != null) meta.put("parents", org.json.JSONArray().put(parent))
        return JSONObject(call("POST", "/drive/v3/files?fields=id", meta.toString().toByteArray(), "application/json; charset=UTF-8")).getString("id")
    }

    fun rename(id: String, name: String) {
        call("PATCH", "/drive/v3/files/$id?fields=id", JSONObject().put("name", name).toString().toByteArray(), "application/json; charset=UTF-8")
    }

    /** Yükler ve Drive'ın hesapladığı MD5'i döner. */
    fun upload(name: String, parent: String, bytes: ByteArray): String {
        val boundary = "vp3-" + System.nanoTime().toString(36) + "-" + md5(bytes)
        val meta = JSONObject().put("name", name).put("parents", org.json.JSONArray().put(parent))
        val body = ByteArrayOutputStream()
        body.write("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$meta\r\n--$boundary\r\nContent-Type: application/octet-stream\r\n\r\n".toByteArray())
        body.write(bytes)
        body.write("\r\n--$boundary--\r\n".toByteArray())
        return JSONObject(call("POST", "/upload/drive/v3/files?uploadType=multipart&fields=id,md5Checksum",
            body.toByteArray(), "multipart/related; boundary=$boundary")).getString("md5Checksum")
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun call(method: String, path: String, body: ByteArray? = null, type: String? = null): String {
        val c = URL(base + path).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 20_000
            c.readTimeout = 60_000
            // Masaüstü Java HttpURLConnection PATCH bilmez; Drive bu başlığı destekler
            c.requestMethod = if (method == "PATCH") "POST" else method
            if (method == "PATCH") c.setRequestProperty("X-HTTP-Method-Override", "PATCH")
            c.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", type)
                c.setFixedLengthStreamingMode(body.size)
                c.outputStream.use { it.write(body) }
            }
            val code = c.responseCode
            if (code in 200..299) return c.inputStream.use { it.readBytes() }.toString(Charsets.UTF_8)
            val text = c.errorStream?.use { it.readBytes() }?.toString(Charsets.UTF_8).orEmpty()
            throw error(code, text)
        } catch (e: DriveException) {
            throw e
        } catch (e: IOException) {
            throw DriveException("İnternet bağlantısı kurulamadı.", 0, true)
        } finally {
            c.disconnect()
        }
    }

    private fun error(code: Int, text: String): DriveException {
        fun has(s: String) = text.contains(s, ignoreCase = true)
        return when {
            code == 401 -> DriveException("Google izninin süresi doldu.", code, true)
            has("accessNotConfigured") || has("SERVICE_DISABLED") ->
                DriveException("Google Cloud projesinde Google Drive API etkin değil.", code, false)
            has("storageQuotaExceeded") -> DriveException("Google Drive'da yer kalmadı.", code, false)
            code == 429 || code >= 500 || has("rateLimitExceeded") -> DriveException("Google Drive şu an yanıt veremiyor.", code, true)
            code == 403 -> DriveException("Google Drive izin vermedi.", code, false)
            else -> DriveException("Google Drive hatası ($code).", code, false)
        }
    }
}

fun md5(b: ByteArray) = MessageDigest.getInstance("MD5").digest(b).joinToString("") { "%02x".format(it) }

/**
 * Yüklenmemiş desenleri "VP3 Görüntüleyici / kategori" klasörlerine yükler.
 * Drive'daki hiçbir dosyayı silmez ya da üzerine yazmaz.
 */
class DriveSync(private val store: CategoryStore, private val state: DriveState, private val api: DriveApi) {
    companion object { const val ROOT = "VP3 Görüntüleyici" }

    /** @return yüklenen dosya sayısı */
    fun run(stopped: () -> Boolean = { false }, progress: () -> Unit = {}): Int {
        val work = store.list().filter { c ->
            state.pending(store, c).isNotEmpty() || state.folder(c).let { it != null && it.second != c }
        }
        if (work.isEmpty()) return 0
        val root = rootFolder()
        var uploaded = 0
        for (category in work) {
            if (stopped()) return uploaded
            val folder = categoryFolder(category, root)
            val pending = state.pending(store, category)
            if (pending.isEmpty()) continue
            val remote = api.children(folder).filter { !it.isFolder }
            val names = remote.mapTo(HashSet()) { it.name.lowercase() }
            val sums = remote.mapTo(HashSet()) { it.md5 }
            for (f in pending) {
                if (stopped()) return uploaded
                if (!f.exists()) continue // bu sırada kategoriden çıkarıldı
                val bytes = f.readBytes()
                val sum = md5(bytes)
                if (sum !in sums) {
                    val name = freeName(f.name, names)
                    if (api.upload(name, folder, bytes) != sum) throw DriveException("Yükleme doğrulanamadı.", 0, true)
                    names.add(name.lowercase())
                    sums.add(sum)
                    uploaded++
                }
                state.markUploaded(category, f)
                progress()
            }
        }
        return uploaded
    }

    private fun rootFolder(): String {
        state.rootId?.let { if (api.folderName(it) != null) return it }
        val q = "mimeType = '${DriveApi.FOLDER}' and name = '$ROOT' and trashed = false"
        return (api.list(q).firstOrNull()?.id ?: api.createFolder(ROOT, null)).also { state.rootId = it }
    }

    private fun categoryFolder(category: String, root: String): String {
        val known = state.folder(category)
        if (known != null) {
            val name = api.folderName(known.first)
            if (name != null) {
                // Yalnızca uygulamada değişen adı taşı; Drive'da elle verilen ada dokunma
                if (known.second != category) { api.rename(known.first, category); state.setFolder(category, known.first) }
                return known.first
            }
            state.forgetFiles(category) // klasör Drive'dan silinmiş: baştan yükle
        }
        val id = api.children(root).firstOrNull { it.isFolder && it.name == category }?.id ?: api.createFolder(category, root)
        state.setFolder(category, id)
        return id
    }
}
