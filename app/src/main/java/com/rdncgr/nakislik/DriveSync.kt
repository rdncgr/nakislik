package com.rdncgr.nakislik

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
    /** @param parent Drive'daki üst klasörün kimliği */
    fun setFolder(category: String, id: String, parent: String) = synchronized(lock) {
        obj("folders").put(category, JSONObject().put("id", id).put("name", category.leaf).put("parent", parent)); save()
    }
    /** Klasörün Drive'da en son konduğu yer. 3.5'ten önce bütün kategoriler ana klasördeydi. */
    fun folderParent(category: String): String? = synchronized(lock) {
        obj("folders").optJSONObject(category)?.optString("parent")?.ifEmpty { null } ?: rootId
    }
    /** Drive'da oluşturulacak, adı ya da yeri değişecek klasör mü */
    fun isStale(category: String): Boolean {
        val f = folder(category) ?: return true
        val parent = category.parentPath
        return f.second != category.leaf || folderParent(category) != if (parent == null) rootId else folder(parent)?.first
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

    /** Alt kategorilerin kayıtları da taşınır. */
    fun renameCategory(from: String, to: String) = synchronized(lock) {
        for (k in listOf("folders", "files")) obj(k).let { o ->
            for (key in o.keys().asSequence().filter { it == from || it.startsWith("$from/") }.toList())
                o.put(to + key.removePrefix(from), o.remove(key))
        }
        save()
    }

    // Silinenler Drive'da durur; geri yüklemede atlanmaları için yedek.json'a işlenir.
    // Anahtar: "<klasör id>" ya da "<klasör id>/<md5>"; değer: silindi mi

    /** Desen kategoriden çıkarılmadan önce çağrılır. */
    fun removed(store: CategoryStore, category: String, name: String) = synchronized(lock) {
        val f = store.file(category, name)
        folder(category)?.let { (id, _) -> if (f.exists()) obj("changes").put("$id/${md5(f.readBytes())}", true) }
        obj("files").optJSONObject(category)?.remove(name)
        save()
    }
    /** Kategori, alt kategorileriyle birlikte silinmeden önce çağrılır. */
    fun removedCategory(store: CategoryStore, category: String) = synchronized(lock) {
        for (c in store.subtree(category)) {
            for (f in store.designs(c)) removed(store, c, f.name)
            folder(c)?.let { (id, _) -> obj("changes").put(id, true) }
            obj("folders").remove(c); obj("files").remove(c)
        }
        save()
    }
    /** Desenin adı telefonda değiştikten sonra çağrılır; Drive'daki kopyanın adı sonraki yüklemede değişir. */
    fun renamed(category: String, from: String, to: File) = synchronized(lock) {
        obj("files").optJSONObject(category)?.let { o -> o.remove(from)?.let { o.put(to.name, it) } }
        folder(category)?.let { (id, _) -> obj("renames").put("$id/${md5(to.readBytes())}", to.name) }
        save()
    }
    /** "<klasör id>/<md5>" → yeni ad */
    fun renames(): Map<String, String> = synchronized(lock) {
        obj("renames").let { o -> o.keys().asSequence().associateWith { o.getString(it) } }
    }
    fun renameDone(key: String, name: String) = synchronized(lock) {
        obj("renames").let { if (it.optString(key) == name) it.remove(key) }; save()
    }
    fun mark(key: String, deleted: Boolean) = synchronized(lock) { obj("changes").put(key, deleted); save() }
    fun changes(): Map<String, Boolean> = synchronized(lock) {
        obj("changes").let { o -> o.keys().asSequence().associateWith { o.getBoolean(it) } }
    }
    fun changesSaved(done: Map<String, Boolean>) = synchronized(lock) {
        val o = obj("changes")
        for ((k, v) in done) if (o.has(k) && o.getBoolean(k) == v) o.remove(k)
        save()
    }
    /** Yedeğe son yazılan ayarlar */
    var settings: String?
        get() = synchronized(lock) { json.optString("settings").ifEmpty { null } }
        set(v) = synchronized(lock) { json.put("settings", v); save() }
    /** Yedeğe son yazılan notların özeti */
    var notes: String
        get() = synchronized(lock) { json.optString("notes") }
        set(v) = synchronized(lock) { json.put("notes", v); save() }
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

    fun download(id: String): ByteArray = callBytes("GET", "/drive/v3/files/$id?alt=media", null, null)

    /** Dosyanın içeriğini değiştirir; yalnızca yedek kaydı için kullanılır. */
    fun update(id: String, bytes: ByteArray) {
        call("PATCH", "/upload/drive/v3/files/$id?uploadType=media&fields=id", bytes, "application/octet-stream")
    }

    fun findRoot(): String? = list("mimeType = '$FOLDER' and (name = '${DriveSync.ROOT}' or name = '${DriveSync.OLD_ROOT}') and trashed = false")
        .let { l -> (l.firstOrNull { it.name == DriveSync.ROOT } ?: l.firstOrNull())?.id }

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

    fun move(id: String, from: String?, to: String) {
        call("PATCH", "/drive/v3/files/$id?fields=id&addParents=$to" + if (from == null) "" else "&removeParents=$from",
            "{}".toByteArray(), "application/json; charset=UTF-8")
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

    private fun call(method: String, path: String, body: ByteArray? = null, type: String? = null) =
        callBytes(method, path, body, type).toString(Charsets.UTF_8)

    private fun callBytes(method: String, path: String, body: ByteArray?, type: String?): ByteArray {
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
            if (code in 200..299) return c.inputStream.use { it.readBytes() }
            val text = c.errorStream?.use { it.readBytes() }?.toString(Charsets.UTF_8).orEmpty()
            throw error(code, text)
        } catch (e: DriveException) {
            throw e
        } catch (e: IOException) {
            throw DriveException(tr(R.string.no_internet_connection), 0, true)
        } finally {
            c.disconnect()
        }
    }

    private fun error(code: Int, text: String): DriveException {
        fun has(s: String) = text.contains(s, ignoreCase = true)
        return when {
            code == 401 -> DriveException(tr(R.string.the_google_permission_has_expired), code, true)
            has("accessNotConfigured") || has("SERVICE_DISABLED") ->
                DriveException(tr(R.string.the_google_drive_api_isnt_enabled), code, false)
            has("storageQuotaExceeded") -> DriveException(tr(R.string.google_drive_is_full), code, false)
            code == 429 || code >= 500 || has("rateLimitExceeded") -> DriveException(tr(R.string.google_drive_cant_respond_right_now), code, true)
            code == 403 -> DriveException(tr(R.string.google_drive_denied_access), code, false)
            else -> DriveException(tr(R.string.google_drive_error, code), code, false)
        }
    }
}

fun md5(b: ByteArray) = MessageDigest.getInstance("MD5").digest(b).joinToString("") { "%02x".format(it) }

/**
 * Yüklenmemiş desenleri "Nakışlık / kategori / alt kategori" klasörlerine yükler.
 * Drive'daki hiçbir deseni silmez ya da üzerine yazmaz; silinenleri ve ayarları [BACKUP] dosyasına işler.
 * @param settings yedeklenecek ayarlar; geri yükleme kararı verilmediyse null (eski yedeğin üzerine yazılmasın)
 */
class DriveSync(
    private val store: CategoryStore, private val state: DriveState, private val api: DriveApi,
    private val settings: JSONObject? = null, private val notes: NoteStore? = null
) {
    companion object {
        const val ROOT = "Nakışlık"
        /** Uygulamanın eski adı: önceki yedekler bulunup sürdürülsün */
        const val OLD_ROOT = "VP3 Görüntüleyici"
        const val BACKUP = "yedek.json"
    }

    /** @return yüklenen dosya sayısı */
    fun run(stopped: () -> Boolean = { false }, progress: () -> Unit = {}): Int {
        val work = store.list().filter { c ->
            state.pending(store, c).isNotEmpty() || state.isStale(c)
        }
        if (work.isEmpty() && !backupNeeded() && state.renames().isEmpty()) return 0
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
                    if (api.upload(name, folder, bytes) != sum) throw DriveException(tr(R.string.the_upload_couldnt_be_verified), 0, true)
                    names.add(name.lowercase())
                    sums.add(sum)
                    uploaded++
                } else state.mark("$folder/$sum", false) // daha önce silinip yeniden eklenmiş olabilir
                state.markUploaded(category, f)
                progress()
            }
        }
        renameDesigns()
        if (backupNeeded()) saveBackup(root)
        return uploaded
    }

    private fun renameDesigns() {
        for ((folder, renames) in state.renames().entries.groupBy { it.key.substringBefore('/') }) {
            val remote = try { api.children(folder) } catch (e: DriveException) { if (e.status == 404) emptyList() else throw e }
            val items = renames.associate { (key, _) -> key to remote.firstOrNull { !it.isFolder && it.md5 == key.substringAfter('/') } }
            // Adı değişecek olanların eski adları boşalacağı için dolu sayılmaz
            val names = (remote - items.values.filterNotNull().toSet()).mapTo(HashSet()) { it.name.lowercase() }
            for ((key, name) in renames) {
                items[key]?.let { item ->
                    val free = freeName(name, names)
                    if (item.name != free) api.rename(item.id, free)
                    names.add(free.lowercase())
                }
                state.renameDone(key, name)
            }
        }
    }

    private fun backupNeeded() = state.changes().isNotEmpty() || settings != null && settings.toString() != state.settings ||
        notes != null && notes.stamp() != state.notes

    private fun saveBackup(root: String) {
        val file = api.children(root).firstOrNull { it.name == BACKUP && !it.isFolder }
        val old = file?.let { api.download(it.id).toString(Charsets.UTF_8) }
        val json = try { JSONObject(old ?: "{}") } catch (_: org.json.JSONException) { JSONObject() }
        val deleted = json.optJSONObject("silinen") ?: JSONObject().also { json.put("silinen", it) }
        val changes = state.changes()
        for ((k, v) in changes) if (v) deleted.put(k, true) else deleted.remove(k)
        if (settings != null) json.put("ayarlar", settings)
        val stamp = notes?.stamp()
        val hasNotes = notes != null && !notes.isEmpty()
        if (hasNotes) json.put("notlar", notes!!.mergedInto(json.optJSONObject("notlar") ?: JSONObject()))
        val text = json.toString()
        if (file == null && deleted.length() == 0 && settings == null && !hasNotes) Unit // yazılacak bir şey yok
        else if (file == null) api.upload(BACKUP, root, text.toByteArray())
        else if (text != old) api.update(file.id, text.toByteArray())
        state.changesSaved(changes)
        if (stamp != null) state.notes = stamp
        if (settings != null) state.settings = settings.toString()
    }

    private fun rootFolder(): String {
        state.rootId?.let { if (api.folderName(it) != null) return it }
        return (api.findRoot() ?: api.createFolder(ROOT, null)).also { state.rootId = it }
    }

    private val checked = HashMap<String, String>()

    private fun categoryFolder(category: String, root: String): String = checked[category] ?: findFolder(category,
        category.parentPath?.let { categoryFolder(it, root) } ?: root).also { checked[category] = it }

    private fun findFolder(category: String, parent: String): String {
        val known = state.folder(category)
        if (known != null) {
            val name = api.folderName(known.first)
            if (name != null) {
                // Yalnızca uygulamada değişeni taşı; Drive'da elle verilen ada ve yere dokunma
                val at = state.folderParent(category)
                if (known.second != category.leaf) api.rename(known.first, category.leaf)
                if (at != parent) api.move(known.first, at, parent)
                state.setFolder(category, known.first, parent)
                return known.first
            }
            state.forgetFiles(category) // klasör Drive'dan silinmiş: baştan yükle
        }
        val id = api.children(parent).firstOrNull { it.isFolder && it.name == category.leaf }?.id
        if (id != null) state.mark(id, false) // aynı adlı kategori daha önce silinmiş olabilir
        return (id ?: api.createFolder(category.leaf, parent)).also { state.setFolder(category, it, parent) }
    }
}

/** Drive'daki yedekten telefonda eksik olanları indirir. Telefondaki hiçbir şeyi silmez. */
class DriveRestore(private val store: CategoryStore, private val state: DriveState, private val api: DriveApi) {

    /** @param name kategorinin yolu  @param above üst klasör; ana kategorilerde null */
    class Folder(val id: String, val name: String, val isNew: Boolean, val missing: List<DriveApi.Item>, val parent: String, val above: Folder?)
    class Found(val folders: List<Folder>, val settings: JSONObject?, val notes: JSONObject? = null) {
        val categories get() = folders.count { it.isNew || it.missing.isNotEmpty() }
        val designs get() = folders.sumOf { it.missing.size }
        val isEmpty get() = categories == 0
    }

    fun find(): Found {
        val root = api.findRoot() ?: return Found(emptyList(), null)
        val items = api.children(root)
        val backup = items.firstOrNull { it.name == DriveSync.BACKUP && !it.isFolder }?.let {
            try { JSONObject(api.download(it.id).toString(Charsets.UTF_8)) } catch (_: org.json.JSONException) { null }
        }
        val deleted = (backup?.optJSONObject("silinen")?.keys()?.asSequence()?.toHashSet() ?: HashSet())
        for ((k, v) in state.changes()) if (v) deleted.add(k) else deleted.remove(k)
        val local = store.list()
        val folders = ArrayList<Folder>()
        fun visit(items: List<DriveApi.Item>, parent: String, above: Folder?) {
            for (f in items) if (f.isFolder && f.id !in deleted) {
                val path = above?.name.child(clean(f.name))
                val here = local.firstOrNull { state.folder(it)?.first == f.id } ?: local.firstOrNull { it.equals(path, true) }
                val have = here?.let { c -> store.designs(c).mapTo(HashSet()) { md5(it.readBytes()) } } ?: HashSet()
                val inside = api.children(f.id)
                val folder = Folder(f.id, here ?: path, here == null, inside
                    .filter { !it.isFolder && Formats.isEmbroidery(it.name) && "${f.id}/${it.md5}" !in deleted && have.add(it.md5) }, parent, above)
                folders.add(folder)
                visit(inside, f.id, folder)
            }
        }
        visit(items, root, null)
        return Found(folders, backup?.optJSONObject("ayarlar"), backup?.optJSONObject("notlar"))
    }

    fun run(found: Found, progress: (done: Int) -> Unit = {}) {
        var done = 0
        val placed = HashMap<Folder, String>()
        for (f in found.folders) {
            // Drive'da yalnızca büyük/küçük harfi farklı iki klasör olabilir
            val path = if (f.isNew) f.above?.let(placed::getValue).child(f.name.leaf) else f.name
            val category = store.list().firstOrNull { it.equals(path, true) } ?: path.also { store.create(it) }
            placed[f] = category
            if (state.folder(category) == null) state.setFolder(category, f.id, f.parent)
            for (item in f.missing) {
                val bytes = api.download(item.id)
                if (md5(bytes) != item.md5) throw DriveException(tr(R.string.was_only_partly_downloaded, item.name), 0, true)
                store.addFile(category, item.name, bytes)?.let { state.markUploaded(category, it) }
                progress(++done)
            }
        }
    }

    /** Drive'da elle verilmiş ad telefonda klasör adı olamayabilir. */
    private fun clean(name: String) =
        name.replace(Regex("[/\\\\:*?\"<>|\\x00-\\x1f]"), "_").trim { it == ' ' || it == '.' }.take(60).ifBlank { tr(R.string.category) }
}
