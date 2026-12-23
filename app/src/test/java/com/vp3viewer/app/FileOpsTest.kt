package com.vp3viewer.app

import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class FileOpsTest {
    private val root = Files.createTempDirectory("vp3dosya").toFile()
    @After fun clean() { root.deleteRecursively() }
    private fun put(path: String, data: Int = 1) = File(root, path).apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(data.toByte())) }

    @Test fun archivePathsCannotEscape() {
        assertEquals("gül.vp3", FileOps.safePath("gül.vp3"))
        assertEquals("5x7/a.PES", FileOps.safePath("5x7/a.PES"))
        assertEquals("5x7/a.pes", FileOps.safePath("5x7\\a.pes"))
        assertEquals("etc/x.vp3", FileOps.safePath("/../../etc/./x.vp3"))
        assertEquals("C_/x.vp3", FileOps.safePath("C:\\x.vp3"))
        assertNull(FileOps.safePath("oku.pdf")); assertNull(FileOps.safePath("klasör/")); assertNull(FileOps.safePath("__MACOSX/._a.vp3"))
    }

    @Test fun savingNeverOverwrites() {
        assertTrue(FileOps.save(root, "k/a.vp3", byteArrayOf(1)))
        assertFalse(FileOps.save(root, "k/a.vp3", byteArrayOf(1)))
        assertTrue(FileOps.save(root, "k/a.vp3", byteArrayOf(2)))
        assertArrayEquals(byteArrayOf(1), File(root, "k/a.vp3").readBytes())
        assertArrayEquals(byteArrayOf(2), File(root, "k/a (2).vp3").readBytes())
        assertEquals(2, File(root, "k").list()!!.size)
    }

    @Test fun renamingKeepsExtensionAndOtherFiles() {
        val f = put("gül.v2.VP3"); put("Lale.vp3", 2)
        assertEquals("kırmızı gül.VP3", FileOps.rename(f, "kırmızı gül").name)
        assertFalse(f.exists())
        val g = File(root, "kırmızı gül.VP3")
        for (bad in listOf("", " ", ".x", "a/b", "a:b", "lale", "ş".repeat(130)))
            try { FileOps.rename(g, bad); fail(bad) } catch (_: java.io.IOException) {}
        assertArrayEquals(byteArrayOf(1), g.readBytes()); assertArrayEquals(byteArrayOf(2), File(root, "Lale.vp3").readBytes())
        assertEquals("Kırmızı Gül.VP3", FileOps.rename(g, "Kırmızı Gül").name)
        assertEquals(setOf("Kırmızı Gül.VP3", "Lale.vp3"), root.list()!!.toSet())
    }

    @Test fun duplicatesAreFoundAndOneAlwaysStays() {
        val wa = put("WhatsApp/Media/x.vp3", 1).apply { setLastModified(1000) }
        val a = put("Desen/a.vp3", 1).apply { setLastModified(9000) }; val b = put("Desen/b.vp3", 1).apply { setLastModified(5000) }
        val c = put("Desen/c.vp3", 2); val empty = put("bos.vp3").apply { writeBytes(ByteArray(0)) }; val empty2 = put("bos2.vp3").apply { writeBytes(ByteArray(0)) }
        val all = listOf(wa, a, b, c, empty, empty2)
        assertEquals(listOf(listOf(b, a, wa)), Duplicates.find(all) { md5(it.readBytes()) })
        assertEquals(emptyList<Any>(), Duplicates.find(all) { null })
        assertFalse(Duplicates.delete(b, b)); assertFalse(Duplicates.delete(c, b))
        assertFalse(Duplicates.delete(b, File(root, "yok.vp3"))); assertTrue(b.exists())
        assertTrue(Duplicates.delete(wa, b)); assertFalse(wa.exists())
    }

    @Test fun playbackFollowsStitchOrder() {
        fun block(vararg jumps: Boolean) = ColorBlock(ThreadInfo(0), FloatArray(jumps.size) { it * 10f }, FloatArray(jumps.size), jumps)
        val d = Design(listOf(block(true, false, false), block(true, false)), true)
        val p = Playback(d)
        assertEquals(5, p.total)
        assertEquals(listOf(0, 0, 1, 2, 2, 3), (0..5).map(p::stitches))
        assertEquals(listOf(0, 0, 0, 0, 1, 1), (0..5).map(p::block))
        assertEquals(20f, p.point(3).first, 0f); assertEquals(10f, p.point(99).first, 0f)
        assertEquals("yaklaşık 2 dk", sewingTime(d))
        fun long(n: Int) = Design(listOf(ColorBlock(ThreadInfo(0), FloatArray(n), FloatArray(n), BooleanArray(n))), true)
        assertEquals("yaklaşık 1 sa", sewingTime(long(39_000))); assertEquals("yaklaşık 1 sa 15 dk", sewingTime(long(48_750)))
    }

    @Test fun deletingFolderKeepsOtherFiles() {
        put("A/x.vp3"); put("A/y.PES"); put("A/foto.jpg"); put("A/alt/z.vp3"); put("B/x.vp3")
        assertEquals(2, FileOps.others(File(root, "A")))
        assertEquals(emptyList<String>(), FileOps.deleteFolder(File(root, "A"), false))
        assertEquals(setOf("foto.jpg", "alt"), File(root, "A").list()!!.toSet())
        assertTrue(File(root, "A/alt/z.vp3").exists())
        FileOps.deleteFolder(File(root, "B"), false); assertFalse(File(root, "B").exists())
        put("Download/x.vp3"); FileOps.deleteFolder(File(root, "Download"), true); assertTrue(File(root, "Download").isDirectory)
    }
}
