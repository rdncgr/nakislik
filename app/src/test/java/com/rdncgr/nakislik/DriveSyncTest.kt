package com.rdncgr.nakislik

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.file.Files

/** Yükleme mantığını bellekte çalışan sahte bir Drive sunucusuyla dener. */
class DriveSyncTest {
    private class Node(val id: String, var name: String, var parent: String?, var data: ByteArray?, var trashed: Boolean = false)

    private val nodes = LinkedHashMap<String, Node>()
    private var uploads = 0
    private var corrupt = false
    private var failWith: Pair<Int, String>? = null
    private lateinit var server: ServerSocket
    private lateinit var dir: File
    private lateinit var store: CategoryStore
    private lateinit var state: DriveState
    private var clock = 100L
    private lateinit var notes: NoteStore

    @Before fun start() {
        dir = Files.createTempDirectory("vp3test").toFile()
        store = CategoryStore(File(dir, "kategoriler"))
        state = DriveState(File(dir, "drive.json"))
        notes = NoteStore(File(dir, "notlar.json")) { clock++ }
        server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        Thread {
            while (true) { val c = try { server.accept() } catch (_: java.io.IOException) { break }; c.use { serve(it) } }
        }.apply { isDaemon = true }.start()
    }

    /** Tek istekli, en yalın HTTP sunucusu. */
    private fun serve(c: Socket) {
        val input = c.getInputStream().buffered()
        fun line(): String {
            val b = java.io.ByteArrayOutputStream()
            while (true) { val x = input.read(); if (x < 0 || x == 10) break; if (x != 13) b.write(x) }
            return b.toString("ISO-8859-1")
        }
        val (method, target) = line().split(' ').also { if (it.size < 2) return }
        val headers = generateSequence { line().ifEmpty { null } }
            .associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
        val body = ByteArray(headers["content-length"]?.toInt() ?: 0)
        java.io.DataInputStream(input).readFully(body)
        val (code, out) = try { handle(method, target.substringBefore('?'), target.substringAfter('?', ""), headers, body) }
        catch (e: Throwable) { e.printStackTrace(); 500 to "{}" }
        val b = if ("alt=media" in target) out.toByteArray(Charsets.ISO_8859_1) else out.toByteArray()
        c.getOutputStream().apply {
            write("HTTP/1.1 $code X\r\nContent-Length: ${b.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(b); flush()
        }
    }
    @After fun stop() { server.close(); dir.deleteRecursively() }

    private fun add(name: String, parent: String?, data: ByteArray?) = Node("id${nodes.size + 1}", name, parent, data).also { nodes[it.id] = it }

    private fun handle(method: String, path: String, query: String, h: Map<String, String>, body: ByteArray): Pair<Int, String> {
        assertEquals("Bearer jeton", h["authorization"])
        failWith?.let { return it }
        val q = query.split('&').filter { '=' in it }.associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        if (path == "/upload/drive/v3/files") {
            val boundary = "--" + h.getValue("content-type").substringAfter("boundary=")
            val parts = String(body, Charsets.ISO_8859_1).split(boundary)
            val meta = JSONObject(String(parts[1].substringAfter("\r\n\r\n").removeSuffix("\r\n").toByteArray(Charsets.ISO_8859_1), Charsets.UTF_8))
            val data = parts[2].substringAfter("\r\n\r\n").removeSuffix("\r\n").toByteArray(Charsets.ISO_8859_1)
            uploads++
            val n = add(meta.getString("name"), meta.getJSONArray("parents").getString(0), data)
            return 200 to JSONObject().put("id", n.id).put("md5Checksum", md5(data)).toString()
        }
        if (path == "/drive/v3/files" && method == "GET") {
            val s = q.getValue("q")
            val found = nodes.values.filter { n ->
                !n.trashed && if ("in parents" in s) n.parent == s.substringAfter("'").substringBefore("'")
                else n.data == null && s.contains("name = '${n.name}'")
            }
            // Sayfalama: her seferinde tek sonuç
            val i = q["pageToken"]?.toInt() ?: 0
            val r = JSONObject().put("files", JSONArray(found.drop(i).take(1).map {
                JSONObject().put("id", it.id).put("name", it.name).apply {
                    if (it.data != null) put("md5Checksum", md5(it.data!!)) else put("mimeType", DriveApi.FOLDER)
                }
            }))
            if (i + 1 < found.size) r.put("nextPageToken", "${i + 1}")
            return 200 to r.toString()
        }
        if (path == "/drive/v3/files") {
            val m = JSONObject(String(body, Charsets.UTF_8))
            return 200 to JSONObject().put("id", add(m.getString("name"), m.optJSONArray("parents")?.getString(0), null).id).toString()
        }
        val n = nodes[path.substringAfterLast('/')] ?: return 404 to "{}"
        if (path.startsWith("/upload/")) { n.data = body; return 200 to "{}" }
        if (q["alt"] == "media") return 200 to String(if (corrupt) byteArrayOf(9) else n.data!!, Charsets.ISO_8859_1)
        if (h["x-http-method-override"] == "PATCH") {
            JSONObject(String(body, Charsets.UTF_8)).optString("name").ifEmpty { null }?.let { n.name = it }
            q["addParents"]?.let { assertEquals(n.parent, q["removeParents"]); assertTrue(it in nodes); n.parent = it }
        }
        return 200 to JSONObject().put("id", n.id).put("name", n.name).put("trashed", n.trashed).toString()
    }

    private val api get() = DriveApi("jeton", "http://127.0.0.1:${server.localPort}")
    private fun sync(settings: String? = null) = DriveSync(store, state, api, settings?.let(::JSONObject), notes).run()
    private fun tree() = nodes.values.filter { it.data != null && !it.trashed && it.name != DriveSync.BACKUP }.map { nodes[it.parent]!!.name + "/" + it.name }.sorted()

    @Test fun uploadsIntoCategoryFoldersOnce() {
        store.create("Çiçekler"); store.create("Boş")
        store.add("Çiçekler", "gül.vp3", byteArrayOf(1, 13, 10, -1, 0))
        store.add("Çiçekler", "lale's \"x\".pes", byteArrayOf(2))
        assertEquals(2, sync())
        assertEquals(listOf("Çiçekler/gül.vp3", "Çiçekler/lale's _x_.pes"), tree())
        assertArrayEquals(byteArrayOf(1, 13, 10, -1, 0), nodes.values.first { it.name == "gül.vp3" }.data)
        assertEquals("Nakışlık", nodes[nodes.values.first { it.name == "Çiçekler" }.parent]!!.name)
        assertEquals(0, sync())
        // Uygulama yeniden kurulup kayıt kaybolsa da aynı dosyalar ikinci kez yüklenmez
        state.clear()
        assertEquals(0, sync())
        assertEquals(2, uploads)
        assertEquals(1, nodes.values.count { it.name == "Çiçekler" })
        assertEquals(0, state.pending(store, "Çiçekler").size)
    }

    @Test fun neverOverwritesOrDeletes() {
        store.create("A")
        store.add("A", "x.vp3", byteArrayOf(1)); sync()
        store.remove("A", "x.vp3")
        store.add("A", "x.vp3", byteArrayOf(2)); File(dir, "kategoriler/A/x.vp3").setLastModified(1000)
        sync()
        assertEquals(listOf("A/x (2).vp3", "A/x.vp3"), tree())
        state.removedCategory(store, "A"); store.delete("A"); sync()
        assertEquals(2, tree().size)
    }

    @Test fun renameMovesFolderName() {
        store.create("Eski"); store.add("Eski", "x.vp3", byteArrayOf(1)); sync()
        store.rename("Eski", "Yeni"); state.renameCategory("Eski", "Yeni")
        assertEquals(0, sync())
        assertEquals(listOf("Yeni/x.vp3"), tree())
        assertEquals("Yeni", DriveState(File(dir, "drive.json")).folder("Yeni")!!.second)
    }

    private fun rename(c: String, from: String, to: String) = state.renamed(c, from, FileOps.rename(store.file(c, from), to))

    @Test fun renamedDesignIsRenamedInDrive() {
        store.create("A"); store.add("A", "x.vp3", byteArrayOf(1)); store.add("A", "y.vp3", byteArrayOf(2)); sync()
        rename("A", "x.vp3", "gül"); store.add("A", "z.vp3", byteArrayOf(3)); rename("A", "z.vp3", "lale")
        assertEquals(1, sync()); assertEquals(3, uploads)
        assertEquals(listOf("A/gül.vp3", "A/lale.vp3", "A/y.vp3"), tree())
        assertTrue(state.renames().isEmpty()); assertEquals(0, sync())
        // Adları karşılıklı değiştirme
        rename("A", "gül.vp3", "ara"); rename("A", "y.vp3", "gül"); sync()
        assertEquals(listOf("A/ara.vp3", "A/gül.vp3", "A/lale.vp3"), tree())
        newPhone(); restore()
        assertEquals(listOf("A/ara.vp3", "A/gül.vp3", "A/lale.vp3"), local())
    }

    @Test fun renameWaitsForConnectionAndSurvivesDeletedFolder() {
        store.create("A"); store.add("A", "x.vp3", byteArrayOf(1)); sync()
        rename("A", "x.vp3", "b"); failWith = 503 to ""
        try { sync(); fail() } catch (_: DriveException) {}
        failWith = null; rename("A", "b.vp3", "c"); sync()
        assertEquals(listOf("A/c.vp3"), tree())
        rename("A", "c.vp3", "d"); state.removedCategory(store, "A"); store.delete("A"); sync()
        assertTrue(state.renames().isEmpty())
    }

    @Test fun notesAreBackedUpMergedAndRestored() {
        store.create("A"); store.add("A", "x.vp3", byteArrayOf(1)); sync()
        assertEquals(0, nodes.values.count { it.name == DriveSync.BACKUP })
        notes.set("a", true, "havlu"); notes.set("b", false, "eski"); sync()
        assertEquals("havlu", NoteStore(File(dir, "notlar.json")).get("a")!!.text)
        // İkinci telefon: kendi notunu ekler, birinin notunu siler, ötekine dokunmaz
        newPhone(); notes.set("c", true, "")
        restore().notes!!.let(notes::merge)
        assertTrue(notes.get("a")!!.star); assertTrue(notes.get("c")!!.star)
        notes.set("b", false, ""); sync("""{"kumas":"RED"}""")
        assertNull(notes.get("b"))
        newPhone(); val found = restore(); found.notes!!.let(notes::merge)
        assertEquals("havlu", notes.get("a")!!.text); assertNull(notes.get("b")); assertTrue(notes.get("c")!!.star)
        assertEquals("RED", found.settings!!.getString("kumas"))
        // Yedekteki eski kayıt telefondaki yeniyi ezmez
        notes.set("a", false, "yeni"); found.notes!!.let(notes::merge)
        assertEquals("yeni", notes.get("a")!!.text)
        assertEquals(1, nodes.values.count { it.name == DriveSync.BACKUP })
    }

    @Test fun trashedFolderIsRecreated() {
        store.create("A"); store.add("A", "x.vp3", byteArrayOf(1)); sync()
        nodes.values.first { it.name == "A" }.trashed = true
        nodes.values.first { it.name == "x.vp3" }.trashed = true
        store.add("A", "y.vp3", byteArrayOf(2)); sync()
        assertEquals(listOf("A/x.vp3", "A/y.vp3"), tree())
    }

    @Test fun errorsAreExplained() {
        store.create("A"); store.add("A", "x.vp3", byteArrayOf(1))
        fun fail(code: Int, body: String): DriveException {
            failWith = code to body
            return try { sync(); throw AssertionError() } catch (e: DriveException) { e }
        }
        assertTrue(fail(401, "").retry)
        assertTrue(fail(503, "").retry)
        fail(403, "{\"reason\":\"accessNotConfigured\"}").let { assertFalse(it.retry); assertEquals(tr(R.string.the_google_drive_api_isnt_enabled), it.message) }
        fail(403, "{\"reason\":\"storageQuotaExceeded\"}").let { assertFalse(it.retry); assertEquals(tr(R.string.google_drive_is_full), it.message) }
        failWith = null
        assertEquals(1, sync())
    }

    /** Telefon sıfırlandı: uygulamanın bütün verisi gitti. */
    private fun newPhone() {
        store = CategoryStore(File(dir, "yeni${System.nanoTime()}/kategoriler"))
        state = DriveState(File(dir, "yeni-${System.nanoTime()}.json"))
        notes = NoteStore(File(dir, "not-${System.nanoTime()}.json")) { clock++ }
    }
    private fun restore() = DriveRestore(store, state, api).let { r -> r.find().also { r.run(it) } }
    private fun local() = store.list().flatMap { c -> store.designs(c).map { "$c/${it.name}" } }.sorted()

    @Test fun restoresEverythingOnNewPhone() {
        store.create("Çiçekler"); store.create("Boş"); store.create("Eski")
        store.add("Çiçekler", "gül.vp3", byteArrayOf(1, 13, 10, -1, 0)); store.add("Eski", "a.pes", byteArrayOf(2))
        sync("""{"kumas":"NAVY"}""")
        store.rename("Eski", "Yeni"); state.renameCategory("Eski", "Yeni"); sync()
        newPhone()
        val found = restore()
        assertEquals(3, found.categories); assertEquals(2, found.designs)
        assertEquals("NAVY", found.settings!!.getString("kumas"))
        assertEquals(setOf("Boş", "Yeni", "Çiçekler"), store.list().toSet())
        assertEquals(listOf("Yeni/a.pes", "Çiçekler/gül.vp3"), local())
        assertArrayEquals(byteArrayOf(1, 13, 10, -1, 0), store.file("Çiçekler", "gül.vp3").readBytes())
        assertEquals(0, sync()); assertEquals(3, uploads) // iki desen + yedek.json
        assertTrue(restore().isEmpty)
    }

    /** Uygulamanın adı değişti: eski adlı klasördeki yedek geri gelir ve aynı klasörde sürer. */
    @Test fun backupUnderOldNameIsFound() {
        store.create("A"); store.add("A", "x.vp3", byteArrayOf(1)); sync()
        nodes.values.first { it.parent == null }.name = DriveSync.OLD_ROOT
        newPhone()
        assertEquals(1, restore().designs); assertEquals(listOf("A/x.vp3"), local())
        store.add("A", "y.vp3", byteArrayOf(2)); sync()
        assertEquals(1, nodes.values.count { it.parent == null })
    }

    @Test fun deletedDesignsStayDeleted() {
        store.create("A"); store.create("B")
        store.add("A", "x.vp3", byteArrayOf(1)); store.add("A", "y.vp3", byteArrayOf(2)); store.add("B", "z.vp3", byteArrayOf(3)); sync()
        state.removed(store, "A", "x.vp3"); store.remove("A", "x.vp3")
        state.removed(store, "A", "y.vp3"); store.remove("A", "y.vp3")
        state.removedCategory(store, "B"); store.delete("B")
        sync()
        // y yeniden eklendi: artık silinmiş sayılmaz
        store.add("A", "y.vp3", byteArrayOf(2)); sync()
        assertEquals(3, tree().size)
        newPhone(); restore()
        assertEquals(listOf("A"), store.list()); assertEquals(listOf("A/y.vp3"), local())
    }

    @Test fun recreatedCategoryKeepsOldDesignsDeleted() {
        store.create("B"); store.add("B", "z.vp3", byteArrayOf(3)); sync()
        state.removedCategory(store, "B"); store.delete("B"); sync()
        store.create("B"); store.add("B", "w.vp3", byteArrayOf(4)); sync()
        newPhone(); restore()
        assertEquals(listOf("B/w.vp3"), local())
    }

    @Test fun restoresBackupOfVersion22AndMergesWithLocal() {
        store.create("A"); store.add("A", "x.vp3", byteArrayOf(1)); store.add("A", "y.vp3", byteArrayOf(2)); sync()
        nodes.values.filter { it.name == DriveSync.BACKUP }.forEach { it.trashed = true }
        newPhone()
        store.create("a"); store.add("a", "x.vp3", byteArrayOf(7)); store.add("a", "ayni.vp3", byteArrayOf(2))
        assertEquals(1, restore().designs)
        assertEquals(listOf("a/ayni.vp3", "a/x (2).vp3", "a/x.vp3"), local())
    }

    @Test fun corruptDownloadIsNotSavedAndRetryGetsOnlyMissing() {
        store.create("A"); store.add("A", "x.vp3", byteArrayOf(1)); store.add("A", "y.vp3", byteArrayOf(2)); sync()
        newPhone()
        corrupt = true
        try { restore(); fail() } catch (e: DriveException) { assertTrue(e.retry) }
        assertEquals(emptyList<String>(), local())
        corrupt = false
        store.add("A", "x.vp3", byteArrayOf(1))
        assertEquals(1, restore().designs)
        assertEquals(2, local().size)
    }

    @Test fun settingsAreUploadedOnlyWhenGivenAndChanged() {
        store.create("A"); sync("""{"kumas":"RED"}""")
        newPhone(); store.create("A"); sync(null) // geri yükleme kararı verilmedi
        assertEquals("RED", DriveRestore(store, state, api).find().settings!!.getString("kumas"))
        sync("""{"kumas":"GRAY"}""")
        assertEquals("GRAY", DriveRestore(store, state, api).find().settings!!.getString("kumas"))
        assertEquals(1, nodes.values.count { it.name == DriveSync.BACKUP })
    }

    @Test fun nothingToRestoreWithoutBackup() {
        assertTrue(DriveRestore(store, state, api).find().isEmpty)
        assertEquals(0, nodes.size)
    }

    private fun path(n: Node): String = generateSequence(n) { nodes[it.parent] }.toList().dropLast(1).reversed().joinToString("/") { it.name }
    private fun paths() = nodes.values.filter { it.data != null && it.name != DriveSync.BACKUP }.map(::path).sorted()
    private fun move(from: String, to: String) { store.rename(from, to); state.renameCategory(from, to) }

    @Test fun subcategoriesKeepTheirTreeInDriveAndOnNewPhone() {
        store.create("Bebek"); store.create("Bebek/Çiçek"); store.create("Bebek/Çiçek/Boş"); store.create("Çiçek")
        store.add("Bebek/Çiçek", "gül.vp3", byteArrayOf(1)); store.add("Çiçek", "lale.vp3", byteArrayOf(2)); store.add("Bebek", "ay.vp3", byteArrayOf(3))
        assertEquals(3, sync()); assertEquals(0, sync())
        assertEquals(listOf("Bebek/ay.vp3", "Bebek/Çiçek/gül.vp3", "Çiçek/lale.vp3"), paths())
        newPhone(); val found = restore()
        assertEquals(4, found.categories)
        assertEquals(setOf("Bebek", "Bebek/Çiçek", "Bebek/Çiçek/Boş", "Çiçek"), store.list().toSet())
        assertEquals(listOf("Bebek/ay.vp3", "Bebek/Çiçek/gül.vp3", "Çiçek/lale.vp3"), local())
        assertEquals(0, sync()); assertEquals(3, uploads); assertTrue(restore().isEmpty)
    }

    @Test fun renamingAndMovingParentsTakesChildrenAlong() {
        store.create("A"); store.create("A/B"); store.create("AB"); store.create("C"); store.add("A/B", "x.vp3", byteArrayOf(1)); store.add("AB", "y.vp3", byteArrayOf(2)); sync()
        move("A", "Yeni"); assertEquals(0, sync())
        assertEquals(listOf("AB/y.vp3", "Yeni/B/x.vp3"), paths())
        move("Yeni", "C/Yeni"); assertEquals(0, sync())
        assertEquals(listOf("AB/y.vp3", "C/Yeni/B/x.vp3"), paths())
        move("C/Yeni/B", "Üst"); assertEquals(0, sync()); assertEquals(2, uploads)
        assertEquals(listOf("AB/y.vp3", "Üst/x.vp3"), paths())
        newPhone(); restore(); assertEquals(listOf("AB/y.vp3", "Üst/x.vp3"), local())
        try { store.create("C/D"); store.rename("C", "C/D/C"); fail() } catch (_: java.io.IOException) {}
        store.create("Üst/AB"); try { store.rename("AB", "Üst/AB"); fail() } catch (_: java.io.IOException) {}
    }

    @Test fun deletedParentTakesSubtreeAndNewSiblingSurvives() {
        store.create("A"); store.create("A/B"); store.create("A/C"); store.add("A/B", "x.vp3", byteArrayOf(1)); store.add("A/C", "y.vp3", byteArrayOf(2)); sync()
        state.removedCategory(store, "A/B"); store.delete("A/B"); sync()
        newPhone(); restore(); assertEquals(setOf("A", "A/C"), store.list().toSet()); assertEquals(listOf("A/C/y.vp3"), local())
        state.removedCategory(store, "A"); store.delete("A"); sync()
        store.create("A"); store.add("A", "z.vp3", byteArrayOf(5)); sync()
        newPhone(); restore(); assertEquals(listOf("A/z.vp3"), local()); assertEquals(3, paths().size)
    }

    /** 3.4'ün kaydında klasörün yeri yazmaz: ana klasörde sayılır, yeniden yüklenmez. */
    @Test fun oldStateFileKeepsWorking() {
        store.create("A"); store.create("B"); store.add("A", "x.vp3", byteArrayOf(1)); sync()
        val f = File(dir, "drive.json"); val j = JSONObject(f.readText())
        for (k in j.getJSONObject("folders").keys()) j.getJSONObject("folders").getJSONObject(k).remove("parent")
        f.writeText(j.toString()); state = DriveState(f)
        assertFalse(state.isStale("A")); assertEquals(0, sync())
        move("A", "B/A"); sync(); assertEquals(listOf("B/A/x.vp3"), paths()); assertEquals(1, uploads)
    }

    @Test fun categoryRules() {
        store.create("Bebek")
        assertNotNull(store.problemWith("bebek")); assertNotNull(store.problemWith("a/b"))
        assertNotNull(store.problemWith("..")); assertNotNull(store.problemWith("  "))
        assertNull(store.problemWith("bebek", "Bebek")); assertNull(store.problemWith("Bebek", null, "Bebek"))
        assertEquals(CategoryStore.Added.NEW, store.add("Bebek", "a.vp3", byteArrayOf(1)))
        assertEquals(CategoryStore.Added.ALREADY_THERE, store.add("Bebek", "b.vp3", byteArrayOf(1)))
        store.add("Bebek", "A.vp3", byteArrayOf(3))
        store.add("Bebek", "../../kaçak.vp3", byteArrayOf(4))
        assertEquals(setOf("a.vp3", "A (2).vp3", "_.._kaçak.vp3"), store.designs("Bebek").map { it.name }.toSet())
    }
}
