package com.vp3viewer.app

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
    private class Node(val id: String, var name: String, val parent: String?, val data: ByteArray?, var trashed: Boolean = false)

    private val nodes = LinkedHashMap<String, Node>()
    private var uploads = 0
    private var failWith: Pair<Int, String>? = null
    private lateinit var server: ServerSocket
    private lateinit var dir: File
    private lateinit var store: CategoryStore
    private lateinit var state: DriveState

    @Before fun start() {
        dir = Files.createTempDirectory("vp3test").toFile()
        store = CategoryStore(File(dir, "kategoriler"))
        state = DriveState(File(dir, "drive.json"))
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
        val b = out.toByteArray()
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
                    if (it.data != null) put("md5Checksum", md5(it.data)) else put("mimeType", DriveApi.FOLDER)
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
        if (h["x-http-method-override"] == "PATCH") n.name = JSONObject(String(body, Charsets.UTF_8)).getString("name")
        return 200 to JSONObject().put("id", n.id).put("name", n.name).put("trashed", n.trashed).toString()
    }

    private fun sync() = DriveSync(store, state, DriveApi("jeton", "http://127.0.0.1:${server.localPort}")).run()
    private fun tree() = nodes.values.filter { it.data != null && !it.trashed }.map { nodes[it.parent]!!.name + "/" + it.name }.sorted()

    @Test fun uploadsIntoCategoryFoldersOnce() {
        store.create("Çiçekler"); store.create("Boş")
        store.add("Çiçekler", "gül.vp3", byteArrayOf(1, 13, 10, -1, 0))
        store.add("Çiçekler", "lale's \"x\".pes", byteArrayOf(2))
        assertEquals(2, sync())
        assertEquals(listOf("Çiçekler/gül.vp3", "Çiçekler/lale's _x_.pes"), tree())
        assertArrayEquals(byteArrayOf(1, 13, 10, -1, 0), nodes.values.first { it.name == "gül.vp3" }.data)
        assertEquals("VP3 Görüntüleyici", nodes[nodes.values.first { it.name == "Çiçekler" }.parent]!!.name)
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
        store.delete("A"); state.forgetCategory("A"); sync()
        assertEquals(2, tree().size)
    }

    @Test fun renameMovesFolderName() {
        store.create("Eski"); store.add("Eski", "x.vp3", byteArrayOf(1)); sync()
        store.rename("Eski", "Yeni"); state.renameCategory("Eski", "Yeni")
        assertEquals(0, sync())
        assertEquals(listOf("Yeni/x.vp3"), tree())
        assertEquals("Yeni", DriveState(File(dir, "drive.json")).folder("Yeni")!!.second)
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
        fail(403, "{\"reason\":\"accessNotConfigured\"}").let { assertFalse(it.retry); assertTrue("API" in it.message!!) }
        fail(403, "{\"reason\":\"storageQuotaExceeded\"}").let { assertFalse(it.retry); assertTrue("yer" in it.message!!) }
        failWith = null
        assertEquals(1, sync())
    }

    @Test fun categoryRules() {
        store.create("Bebek")
        assertNotNull(store.problemWith("bebek")); assertNotNull(store.problemWith("a/b"))
        assertNotNull(store.problemWith("..")); assertNotNull(store.problemWith("  "))
        assertNull(store.problemWith("bebek", "Bebek"))
        assertEquals(CategoryStore.Added.NEW, store.add("Bebek", "a.vp3", byteArrayOf(1)))
        assertEquals(CategoryStore.Added.ALREADY_THERE, store.add("Bebek", "b.vp3", byteArrayOf(1)))
        store.add("Bebek", "A.vp3", byteArrayOf(3))
        store.add("Bebek", "../../kaçak.vp3", byteArrayOf(4))
        assertEquals(setOf("a.vp3", "A (2).vp3", "_.._kaçak.vp3"), store.designs("Bebek").map { it.name }.toSet())
    }
}
