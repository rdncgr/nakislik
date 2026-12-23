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
