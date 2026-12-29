package com.rdncgr.nakislik

import java.io.ByteArrayOutputStream
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Deseni VP3 olarak yazar. Dosya düzeni pyembroidery (MIT) ve ZigZag'in (Apache 2.0) VP3 yazıcısıyla aynıdır. */
object Vp3Writer {
    /** Bundan kısa atlamalarda iplik kesilmez (0.1 mm) */
    private const val CARRY = 20f
    private const val MAX_COLORS = 255

    private class Out {
        val b = ByteArrayOutputStream()
        fun raw(vararg v: Int) = v.forEach { b.write(it) }
        fun i16(v: Int) = raw(v shr 8 and 255, v and 255)
        fun i32(v: Int) { i16(v shr 16 and 0xFFFF); i16(v and 0xFFFF) }
        fun utf16(s: String) { val x = s.toByteArray(Charsets.UTF_16BE); i16(x.size); b.write(x) }
        fun utf8(s: String) { val x = s.toByteArray(); i16(x.size); b.write(x) }
        /** Önüne uzunluğu yazılan bölüm */
        fun section(tag: Int, body: Out.() -> Unit) {
            raw(0, tag, 0)
            val inner = Out().apply(body).b.toByteArray()
            i32(inner.size); b.write(inner)
        }
    }

    fun write(d: Design): ByteArray {
        if (d.blocks.size > MAX_COLORS) throw FormatException(tr(R.string.up_to_colors_can_be_saved, MAX_COLORS))
        // Dosyada konumlar 0.001 mm, dikişler 0.1 mm birimindedir; merkez yarım birim olabilir
        val x0 = d.minX.roundToInt(); val x1 = d.maxX.roundToInt()
        val y0 = d.minY.roundToInt(); val y1 = d.maxY.roundToInt()
        val cx = (x0 + x1) * 50; val cy = (y0 + y1) * 50
        val w = (x1 - x0) * 100; val h = (y1 - y0) * 100
        val out = Out()
        out.b.write("%vsm%".toByteArray()); out.raw(0)
        out.utf16("Produced by     Software Ltd")
        out.section(2) {
            utf16("")
            i32(x1 * 100); i32(-y0 * 100); i32(x0 * 100); i32(-y1 * 100)
            i32(d.stitchCount + d.blocks.count(::needsAnchor))
            raw(0, d.blocks.size, 12, 0, 1)
            section(3) {
                i32(cx); i32(-cy)
                raw(0, 0, 0)
                i32(-w / 2); i32(w / 2); i32(-h / 2); i32(h / 2); i32(w); i32(h)
                utf16("")
                raw(0x64, 0x64)
                i32(4096); i32(0); i32(0); i32(4096)
                b.write("xxPP".toByteArray()); raw(1, 0)
                utf16("Produced by     Software Ltd")
                i16(d.blocks.size)
                for (block in d.blocks) section(5) { color(block, cx, cy) }
            }
        }
        return out.b.toByteArray()
    }

    private fun needsAnchor(b: ColorBlock) = b.size > 1 &&
        (b.xs[0].roundToInt() != b.xs[1].roundToInt() || b.ys[0].roundToInt() != b.ys[1].roundToInt())

    private fun Out.color(block: ColorBlock, cx: Int, cy: Int) {
        val n = block.size
        fun x(i: Int) = block.xs[i].roundToInt()
        fun y(i: Int) = block.ys[i].roundToInt()
        i32(x(0) * 100 - cx); i32(cy - y(0) * 100)
        val t = block.thread
        raw(1, 0, t.rgb shr 16 and 255, t.rgb shr 8 and 255, t.rgb and 255, 0, 0, 0, 5, 0x28)
        val names = t.vp3
        utf8(names?.catalog ?: ""); utf8(names?.description ?: t.label.ifEmpty { "#%06x".format(t.rgb and 0xFFFFFF) }); utf8(names?.brand ?: "")
        i32((x(n - 1) - x(0)) * 100); i32((y(0) - y(n - 1)) * 100)
        section(1) {
            raw(0x0A, 0xF6, 0)
            // İğne rengin ilk noktasına da batsın; yoksa ilk dikişin ucu boşta kalır
            if (needsAnchor(block)) raw(0, 0)
            for (i in 1 until n) {
                val dx = x(i) - x(i - 1); val dy = y(i) - y(i - 1)
                if (block.jumps[i]) {
                    if (i == n - 1) break // ardından dikiş gelmeyen hareket
                    if (hypot(dx.toFloat(), dy.toFloat()) > CARRY) raw(0x80, 3)
                }
                if (dx in -127..127 && dy in -127..127) raw(dx and 255, dy and 255)
                else { raw(0x80, 1); i16(dx and 0xFFFF); i16(dy and 0xFFFF); raw(0x80, 2) }
            }
            raw(0x80, 3)
        }
        raw(0)
    }
}
