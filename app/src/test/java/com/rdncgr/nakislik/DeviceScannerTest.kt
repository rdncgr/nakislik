package com.rdncgr.nakislik

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DeviceScannerTest {
    private val root = Files.createTempDirectory("vp3tara").toFile()
    @After fun clean() { root.deleteRecursively() }

    private fun put(path: String) = File(root, path).apply { parentFile!!.mkdirs(); writeText("x") }

    @Test fun findsEveryDesignExceptPrivateAndHidden() {
        put("Download/gül.VP3"); put("Belgeler/a/b/c/kalp.pes"); put("kök.dst"); put("Download/yok.pdf"); put("Download/makine.vp4")
        put("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Documents/wa.jef")
        put("Android/data/baska/files/gizli.vp3"); put("Android/obb/x/gizli.vp3")
        put(".cop/silinen.vp3"); put("Download/.trashed-1-eski.vp3")
        put("set.vp3/ic.pes"); put("Foto.2024/f.vp3"); put("resim.jpg")
        val found = DeviceScanner(listOf(root, root, File(root, "olmayan"))).scan().map { it.name }.sorted()
        assertEquals(listOf("f.vp3", "gül.VP3", "ic.pes", "kalp.pes", "kök.dst", "makine.vp4", "wa.jef"), found)
    }

    @Test fun stops() {
        put("a.vp3")
        assertEquals(0, DeviceScanner(listOf(root)).scan { true }.size)
    }
}
