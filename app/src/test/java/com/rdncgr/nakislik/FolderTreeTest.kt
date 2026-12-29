package com.rdncgr.nakislik

import org.junit.Assert.*
import org.junit.Test

class FolderTreeTest {
    private val s = "/storage/emulated/0"
    private val files = listOf("$s/Download/a.vp3", "$s/Download/Nakış/Bebek/b.vp3", "$s/Download/Nakış/Bebek/c.vp3", "$s/Download/Nakış/Çiçek/d.vp3",
        "$s/Android/media/com.whatsapp/WhatsApp/Media/Belgeler/w.vp3", "$s/kok.vp3")
    private val t = FolderTree(files, s)

    @Test fun showsFoldersInsideFolders() {
        assertEquals(setOf("$s/Download", "$s/Android"), t.folders(null).toSet())
        assertEquals(listOf("$s/Download/Nakış"), t.folders("$s/Download"))
        assertEquals(setOf("$s/Download/Nakış/Bebek", "$s/Download/Nakış/Çiçek"), t.folders("$s/Download/Nakış").toSet())
        assertEquals(4, t.total("$s/Download")); assertEquals(3, t.total("$s/Download/Nakış")); assertEquals(6, t.total(s))
        assertEquals("$s/Download/Nakış", t.up("$s/Download/Nakış/Bebek")); assertEquals("$s/Download", t.up("$s/Download/Nakış")); assertNull(t.up("$s/Download"))
        assertEquals(listOf("$s/Download", "$s/Download/Nakış", "$s/Download/Nakış/Bebek"), t.steps("$s/Download/Nakış/Bebek"))
    }

    @Test fun emptyMiddleFoldersArePassedBothWays() {
        val w = "$s/Android/media/com.whatsapp/WhatsApp/Media/Belgeler"
        assertEquals(w, t.enter("$s/Android")); assertNull(t.up(w)); assertEquals(6, t.steps(w).size)
        assertEquals("$s/Download", t.enter("$s/Download")) // içinde desen var, atlanmaz
    }

    @Test fun drivesStandBesideMainFolders() {
        val u = "/storage/ABCD"
        val two = FolderTree(files + "$u/Pfaff/x.vp3" + "/storage/CIKMIS/y.vp3", s, listOf(u, "/storage/BOS"))
        // Boş bellek de görünür, çıkarılmış olan görünmez
        assertEquals(setOf(u, "/storage/BOS", "$s/Download", "$s/Android"), two.folders(null).toSet()); assertEquals(1, two.total(u)); assertEquals(0, two.total("/storage/CIKMIS"))
        assertEquals(u, two.enter(u)); assertEquals(u, two.up("$u/Pfaff")); assertEquals(u, two.drive("$u/Pfaff")); assertNull(two.drive("$s/Download")); assertNull(two.drive(null)); assertNull(two.up("$s/Download")); assertNull(two.up(u)); assertEquals(listOf(u, "$u/Pfaff"), two.steps("$u/Pfaff"))
        assertEquals("/storage/BOS", two.enter("/storage/BOS")); assertTrue(two.folders("/storage/BOS").isEmpty())
    }

    @Test fun deletedFolderStillKnowsItsWayUp() {
        val after = FolderTree(files.filter { "Bebek" !in it }, s)
        assertEquals("$s/Download", after.up("$s/Download/Nakış/Bebek")) // Nakış artık tek dallı ara klasör
        assertTrue(FolderTree(emptyList(), s).folders(null).isEmpty()); assertNull(FolderTree(emptyList(), s).up("$s/Download"))
    }

    @Test fun belowListsDeepestFirst() {
        assertEquals(listOf("$s/Download/Nakış/Bebek", "$s/Download/Nakış/Çiçek", "$s/Download/Nakış"),
            t.below(listOf("$s/Download/Nakış")).sortedWith(compareBy({ -it.count { c -> c == '/' } }, { it })))
    }
}
