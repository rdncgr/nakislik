package com.vp3viewer.app

import org.junit.Assert.*
import org.junit.Test

class FolderTreeTest {
    private val s = "/storage/emulated/0"
    private val files = listOf("$s/Download/a.vp3", "$s/Download/Nakış/Bebek/b.vp3", "$s/Download/Nakış/Bebek/c.vp3", "$s/Download/Nakış/Çiçek/d.vp3",
        "$s/Android/media/com.whatsapp/WhatsApp/Media/Belgeler/w.vp3", "$s/kok.vp3")
    private val t = FolderTree(files, listOf(s, "/storage/ABCD"))

    @Test fun showsFoldersInsideFolders() {
        assertEquals(setOf("$s/Download", "$s/Android"), t.folders(null).toSet()); assertEquals(s, t.single)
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

    @Test fun severalStoragesAreListedFirst() {
        val u = "/storage/ABCD"
        val two = FolderTree(files + "$u/Pfaff/x.vp3", listOf(s, u))
        assertNull(two.single); assertEquals(setOf(s, u), two.folders(null).toSet())
        assertEquals("$u/Pfaff", two.enter(u)); assertNull(two.up("$u/Pfaff")); assertEquals(s, two.up("$s/Download")); assertNull(two.up(s))
    }

    @Test fun deletedFolderStillKnowsItsWayUp() {
        val after = FolderTree(files.filter { "Bebek" !in it }, listOf(s))
        assertEquals("$s/Download", after.up("$s/Download/Nakış/Bebek")) // Nakış artık tek dallı ara klasör
        assertTrue(FolderTree(emptyList(), listOf(s)).folders(null).isEmpty()); assertNull(FolderTree(emptyList(), listOf(s)).up("$s/Download"))
    }

    @Test fun belowListsDeepestFirst() {
        assertEquals(listOf("$s/Download/Nakış/Bebek", "$s/Download/Nakış/Çiçek", "$s/Download/Nakış"),
            t.below(listOf("$s/Download/Nakış")).sortedWith(compareBy({ -it.count { c -> c == '/' } }, { it })))
    }
}
