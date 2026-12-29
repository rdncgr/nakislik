package com.rdncgr.nakislik

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

/** Okuyucuları pyembroidery'nin sonuçlarıyla karşılaştırır (bkz. tools/make_fixtures.py). */
class FormatsTest {
    private fun bytes(name: String) = javaClass.classLoader!!.getResourceAsStream(name)!!.readBytes()

    private val files = listOf(
        "sample.vp3", "sample.dst", "sample.exp", "sample.jef", "sample.pec", "sample.xxx",
        "v1.pes", "v6.pes", "synthetic.hus", "synthetic.sew", "synthetic.pcs", "synthetic.10o", "synthetic.shv"
    )

    @Test
    fun matchesReference() {
        for (name in files) {
            val d = Formats.read(name, bytes(name))
            val expected = String(bytes("$name.txt")).lines()
            val vp3 = name.endsWith("vp3")
            var n = 0
            // Referans VP3 okuyucusu, ekseni 0 olan blok başlangıçlarını atladığı için 0.1 mm oynayabilir
            val tol = if (vp3) 1.02f else 0.02f
            var ox = 0f; var oy = 0f // VP3'te desen merkeze göre okunur; sabit kayma önemsizdir
            for (b in d.blocks) for (i in 1 until b.size) {
                if (b.jumps[i]) continue
                if (vp3 && (abs(b.xs[i] - b.xs[i - 1]) > 127 || abs(b.ys[i] - b.ys[i - 1]) > 127)) continue
                assertTrue("$name: fazla dikiş", n < expected.size)
                val (x, y, c) = expected[n].split(' ')
                if (vp3 && n == 0) { ox = x.toFloat() - b.xs[i]; oy = y.toFloat() - b.ys[i] }
                assertEquals("$name #$n x", x.toFloat(), b.xs[i] + ox, tol)
                assertEquals("$name #$n y", y.toFloat(), b.ys[i] + oy, tol)
                if (c != "-1") assertEquals("$name #$n renk", c, Integer.toHexString(b.thread.rgb))
                n++
            }
            assertEquals("$name dikiş sayısı", expected.size, n)
            assertEquals("$name blok", 3, d.blocks.size)
            assertEquals("$name renk bilgisi", name.substringAfter('.') !in setOf("dst", "exp", "10o"), d.hasColors)
            println("$name tamam: $n dikiş, %.1f x %.1f mm, ${d.blocks[0].thread.label}".format(d.widthMm, d.heightMm))
        }
    }

    @Test
    fun husDecompression() {
        val lines = String(bytes("hus_streams.txt")).lines()
        assertTrue(lines.size >= 50)
        fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        for (l in lines) {
            val (data, out) = l.split(' ')
            assertArrayEquals(hex(out), HusDecoder(hex(data)).decode(out.length / 2))
        }
    }

    /** Bozuk dosya uygulamayı çökertmemeli ya da kilitlememeli: yalnızca FormatException beklenir. */
    @Test(timeout = 60000)
    fun corruptFilesFailCleanly() {
        val rnd = java.util.Random(1)
        for (name in files) {
            val good = bytes(name)
            for (k in 0 until 300) {
                val bad = if (k % 3 == 0) good.copyOf(rnd.nextInt(good.size)) else good.clone()
                if (bad.isNotEmpty()) repeat(1 + k % 8) { bad[rnd.nextInt(if (k % 2 == 0) bad.size else minOf(bad.size, 64))] = rnd.nextInt().toByte() }
                try { Formats.read(name, bad) } catch (_: FormatException) {}
            }
        }
    }

    @Test
    fun longStitchesAreJoined() {
        fun lines(f: DesignBuilder.() -> Unit): List<Float> {
            val b = DesignBuilder()
            b.stitch(10, 0)
            b.f()
            val d = b.build().blocks[0]
            return (1 until d.size).filter { !d.jumps[it] }.map { d.xs[it] - d.xs[it - 1] }
        }
        assertEquals(listOf(10f, 200f), lines { move(100, 0); stitch(100, 1) })
        assertEquals(listOf(10f, 100f), lines { trim(); move(100, 0); stitch(100, 0) }) // kesme varsa atlamadır
        assertEquals(listOf(10f, 5f), lines { move(100, 0); stitch(5, 0) })
        assertEquals(listOf(10f, 0f), lines { move(100, 0); stitch(0, 60) })
    }

    @Test
    fun hoops() {
        assertEquals(Hoop.H120, Hoop.smallestFor(120f, 120f))
        assertEquals(Hoop.H260, Hoop.smallestFor(121f, 100f))
        assertEquals(Hoop.Fit.ROTATED, Hoop.H360.fit(350f, 190f))
        assertEquals(Hoop.DREAM, Hoop.smallestFor(210f, 210f))
        assertNull(Hoop.smallestFor(361f, 10f))
    }

    @Test fun formatsAreDetectedWithoutExtension() {
        fun d(f: String) = Formats.detect(javaClass.getResourceAsStream("/$f")!!.readBytes())
        for (f in listOf("sample.vp3", "v1.pes", "v6.pes", "sample.pec", "sample.dst"))
            org.junit.Assert.assertEquals(f, f.substringAfter('.'), d(f))
        org.junit.Assert.assertNull(d("sample.jef"))
        org.junit.Assert.assertNull(Formats.detect("%PDF-1.7".toByteArray()))
        org.junit.Assert.assertNull(Formats.detect(ByteArray(0)))
    }
}
