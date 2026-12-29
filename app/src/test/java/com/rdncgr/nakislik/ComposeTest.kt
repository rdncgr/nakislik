package com.rdncgr.nakislik

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot

class ComposeTest {
    private fun bytes(name: String) = javaClass.classLoader!!.getResourceAsStream(name)!!.readBytes()
    private val sample = Formats.read("sample.vp3", bytes("sample.vp3"))
    private val letters = Formats.read("yazi.vp3", bytes("yazi.vp3"))

    /** Dikilen parçalar: her atlamada yeni parça */
    private fun runs(d: Design) = d.blocks.flatMap { b ->
        val out = ArrayList<ArrayList<Pair<Float, Float>>>()
        for (i in 0 until b.size) { if (b.jumps[i]) out.add(ArrayList()); out.last().add(b.xs[i] to b.ys[i]) }
        out.filter { it.size > 1 }
    }

    /** Boyut, renk ve parçalar aynı kalmalı. Kısa atlamalar dikişe dönüştüğü için parça sayısı azalabilir. */
    private fun assertSame(a: Design, b: Design, sameRuns: Boolean = true) {
        assertEquals(a.widthMm, b.widthMm, 0.21f); assertEquals(a.heightMm, b.heightMm, 0.21f)
        assertEquals(a.blocks.map { it.thread.rgb }, b.blocks.map { it.thread.rgb })
        assertEquals(a.blocks.map { it.thread.label }, b.blocks.map { it.thread.label })
        if (!sameRuns) return
        // Yazıcı her rengin başına (yoksa) bir tutturma dikişi koyar
        val ra = runs(Design(a.blocks.map { b -> if (b.xs[1] == b.xs[0] && b.ys[1] == b.ys[0]) b else
            ColorBlock(b.thread, floatArrayOf(b.xs[0]) + b.xs, floatArrayOf(b.ys[0]) + b.ys, booleanArrayOf(true, false) + b.jumps.drop(1)) }, true)); val rb = runs(b)
        assertEquals(ra.map { it.size }, rb.map { it.size })
        val ox = b.centerX - a.centerX; val oy = b.centerY - a.centerY
        for ((p, q) in ra.flatten().zip(rb.flatten())) { assertEquals(p.first + ox, q.first, 1.02f); assertEquals(p.second + oy, q.second, 1.02f) }
    }

    @Test fun engineFileIsReadExactly() {
        // Motorun kendi nokta listesi: "kesme x,y x,y …"
        val expected = String(bytes("yazi.vp3.txt")).lines().map { l -> l.split(' ').drop(1).map { p -> p.split(',').let { it[0].toFloat() to it[1].toFloat() } } }
        val got = runs(letters)
        assertEquals(expected.size, got.size)
        val ox = got[0][0].first - expected[0][0].first; val oy = got[0][0].second - expected[0][0].second
        for ((e, g) in expected.zip(got)) {
            assertEquals(e.size + 8, g.size) // başta ve sonda dörder pekiştirme dikişi
            assertEquals(g[0].first, g[4].first, .1f); assertEquals(g[0].second, g[4].second, .1f)
            for (k in e.indices) { assertEquals(e[k].first + ox, g[k + 4].first, 1.1f); assertEquals(e[k].second + oy, g[k + 4].second, 1.1f) }
        }
        assertEquals(expected.flatten().maxOf { it.first } - expected.flatten().minOf { it.first }, letters.maxX - letters.minX, 1f)
    }

    /** i'nin noktası ortaya yakın: dosya başından oraya iplik çekilmemeli. */
    @Test fun noThreadFromTheOrigin() {
        for (g in runs(Formats.read("elif.vp3", bytes("elif.vp3")))) {
            assertEquals(g[0].first, g[4].first, .1f); assertEquals(g[0].second, g[4].second, .1f)
            assertTrue(g.zipWithNext { a, b -> hypot(a.first - b.first, a.second - b.second) }.max() < 60f)
        }
    }

    @Test fun writtenFilesReadBackTheSame() {
        assertSame(sample, Formats.read("a.vp3", Vp3Writer.write(sample)))
        assertSame(letters, Formats.read("a.vp3", Vp3Writer.write(letters)))
        for (f in listOf("v6.pes", "sample.jef", "synthetic.hus")) {
            val d = Formats.read(f, bytes(f)); assertSame(d, Formats.read("a.vp3", Vp3Writer.write(d)), false)
        }
        assertArrayEquals(Vp3Writer.write(sample), Vp3Writer.write(Formats.read("a.vp3", Vp3Writer.write(sample))))
    }

    @Test fun longStitchAndJumpsSurvive() {
        fun f(vararg v: Float) = v
        val d = Design(listOf(ColorBlock(ThreadInfo(0x123456), f(0f, 300f, 310f, 410f, 420f, 425f, 430f), f(0f, 0f, 0f, 0f, 0f, 0f, 0f),
            booleanArrayOf(true, false, false, true, false, true, false))), true)
        val r = runs(Formats.read("a.vp3", Vp3Writer.write(d)))
        assertEquals(2, r.size) // 10 cm atlamada kesilir, 0,5 mm'de kesilmez
        assertEquals(300f, r[0].zipWithNext { a, b -> b.first - a.first }.max(), .1f)
        assertEquals(listOf(0f, 300f, 10f), r[0].zipWithNext { a, b -> b.first - a.first })
        assertEquals(listOf(10f, 5f, 5f), r[1].zipWithNext { a, b -> b.first - a.first })
    }

    @Test fun layersArePlacedAndMerged() {
        val base = Layer(0); val text = Layer(1, "Işığım", "Oswald", 20f, 0x00AA00, x = 10f, y = -30f, angle = 90f)
        val t = Composer.place(letters, text)
        assertEquals(100f, t.centerX, .6f); assertEquals(-300f, t.centerY, .6f)
        assertEquals(letters.widthMm, t.heightMm, .01f); assertEquals(letters.heightMm, t.widthMm, .01f)
        assertEquals(0x00AA00, t.blocks[0].thread.rgb)
        // Saat yönünde 90°: soldaki harf yukarı gelir
        val i = letters.blocks[0].xs.indices.minBy { letters.blocks[0].xs[it] }
        assertEquals(t.minY, t.blocks[0].ys[i], .1f)
        val b = Composer.place(sample, base)
        val m = Composer.merge(listOf(b, t))
        assertEquals(sample.blocks.size + 1, m.blocks.size); assertEquals(sample.stitchCount + letters.stitchCount, m.stitchCount)
        assertSame(m, Formats.read("a.vp3", Vp3Writer.write(m)))
        // Aynı renkte art arda iki yazı tek blok olur
        val two = Composer.merge(listOf(b, t, Composer.place(letters, text.copy(id = 2, y = 30f))))
        assertEquals(m.blocks.size, two.blocks.size); assertSame(two, Formats.read("a.vp3", Vp3Writer.write(two)))
        // Serbest açı uzunlukları bozmaz
        val r = Composer.place(letters, text.copy(angle = 37f)); val p = letters.blocks[0]; val q = r.blocks[0]
        for (k in 1 until p.size) assertEquals(hypot(p.xs[k] - p.xs[k - 1], p.ys[k] - p.ys[k - 1]), hypot(q.xs[k] - q.xs[k - 1], q.ys[k] - q.ys[k - 1]), .02f)
    }

    @Test fun hoopLimit() {
        fun box(w: Float, h: Float, x: Float) = Design(listOf(ColorBlock(ThreadInfo(0), floatArrayOf(x, x + w), floatArrayOf(-h / 2, h / 2), booleanArrayOf(true, false))), true)
        val h = Hoop.H120
        assertTrue(Composer.fits(box(h.w * 10f, h.h * 10f, -h.w * 5f), h, false)); assertFalse(Composer.fits(box(h.w * 10f, 10f, -h.w * 5f + 2), h, false))
        val wide = box(3000f, 500f, -1500f); assertFalse(Composer.fits(wide, Hoop.H360, false)); assertTrue(Composer.fits(wide, Hoop.H360, true))
    }

    @Test fun compositionSurvivesRotation() {
        val c = Composition(Hoop.H260, true, listOf(Layer(0, x = 1.5f), Layer(3, "İyi ki\n\"doğdun\"", "Sacramento", 24.5f, 0xFF8800, -3f, 7f, 45f, false)))
        assertEquals(c, Composition.fromJson(c.toJson()))
    }

    @Test fun fontsHaveTurkishLetters() {
        val dir = File("app/src/main/assets/fonts")
        assertEquals(dir.list()!!.filter { it.endsWith(".ttf") }.toSet(), Fonts.APP.map { it.id.removePrefix("uygulama/") + ".ttf" }.toSet())
        for (f in Fonts.APP) {
            val file = FontFile(File(dir, f.id.removePrefix("uygulama/") + ".ttf").readBytes())
            assertEquals(f.title, "", file.missing(Fonts.TURKISH + "qxwQXW .,!?&-'\n"))
            assertEquals(f.title, "😀 中", file.missing("a😀b中😀")); assertEquals(f.title, file.title); assertTrue(file.upright)
            assertTrue(File(dir, f.id.removePrefix("uygulama/") + ".txt").length() > 1000)
        }
    }

    @Test fun badFontFilesFailCleanly() {
        val good = File("app/src/main/assets/fonts/anton.ttf").readBytes(); val rnd = java.util.Random(2)
        for (k in 0 until 300) {
            val bad = if (k % 3 == 0) good.copyOf(rnd.nextInt(good.size)) else good.clone().also { b -> repeat(20) { b[rnd.nextInt(600)] = rnd.nextInt().toByte() } }
            try { FontFile(bad) } catch (_: FormatException) {} catch (_: IndexOutOfBoundsException) {} catch (_: IllegalArgumentException) {} catch (_: NegativeArraySizeException) {}
        }
    }

    @Test fun designsAreResized() {
        val big = Composer.place(sample, Layer(1, size = 150f, x = 5f, angle = 90f))
        assertEquals(sample.widthMm * 1.5f, big.heightMm, .01f); assertEquals(50f, big.centerX, .1f); assertEquals(sample.stitchCount, big.stitchCount)
        assertEquals(sample.blocks.map { it.thread.label }, big.blocks.map { it.thread.label })
        val back = Formats.read("a.vp3", Vp3Writer.write(big)); assertEquals(big.widthMm, back.widthMm, .21f); assertEquals(big.heightMm, back.heightMm, .21f)
        assertNull(Composer.scaleAdvice(80f)); assertNull(Composer.scaleAdvice(120f)); assertNotNull(Composer.scaleAdvice(121f)); assertNotNull(Composer.scaleAdvice(79f))
    }
}
