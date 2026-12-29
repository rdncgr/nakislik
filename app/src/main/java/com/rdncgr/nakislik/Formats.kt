package com.rdncgr.nakislik

import java.io.EOFException
import kotlin.math.abs

/**
 * PFAFF creative expression 750'nin açtığı nakış dosyalarının okuyucuları.
 * Biçim bilgisi pyembroidery projesinden (MIT lisansı) uyarlanmıştır.
 */
object Formats {
    /** Önizlemesi çizilebilenler. */
    val READABLE = setOf(
        "vp3", "shv", "hus", "pes", "pec", "pcs", "xxx", "sew", "jef", "exp", "10o", "dst"
    )
    /** Makinenin açabildiği ama uygulamanın çizemediği formatlar. */
    val LISTED_ONLY = setOf("vp4", "vip", "dhv")

    fun extension(name: String) = name.substringAfterLast('.', "").lowercase()
    fun isEmbroidery(name: String) = extension(name).let { it in READABLE || it in LISTED_ONLY }
    fun isReadable(name: String) = extension(name) in READABLE

    /** Uzantısı olmayan ya da değişmiş dosyayı, başındaki imzadan tanır; tanınmazsa null. */
    fun detect(data: ByteArray): String? {
        val head = String(data, 0, minOf(16, data.size), Charsets.ISO_8859_1)
        return when {
            head.startsWith("%vsm%") -> "vp3"
            head.startsWith("#PES") -> "pes"
            head.startsWith("#PEC") -> "pec"
            head.startsWith("LA:") -> "dst"
            else -> null
        }
    }

    fun read(name: String, data: ByteArray): Design {
        val r = Bytes(data)
        val b = DesignBuilder()
        try {
            when (extension(name)) {
                "vp3" -> readVp3(data, b)
                "shv" -> readShv(r, b)
                "hus" -> readHus(r, b)
                "pes", "pec" -> readPes(r, b)
                "pcs" -> readPcs(r, b)
                "xxx" -> readXxx(r, b)
                "sew" -> readSew(r, b)
                "jef" -> readJef(r, b)
                "exp" -> readExp(r, b)
                "10o" -> read10o(r, b)
                "dst" -> readDst(r, b)
                else -> throw FormatException(tr(R.string.this_format_cant_be_previewed))
            }
        } catch (e: EOFException) {
            // Sonu eksik dosya: okunabilen kısmı göster (hiç dikiş yoksa build() hata verir)
        } catch (e: IndexOutOfBoundsException) {
            throw FormatException(tr(R.string.the_file_is_damaged))
        }
        return b.build()
    }

    private fun palette(p: IntArray, index: Int) = p[index.mod(p.size)].let { if (it < 0) null else ThreadInfo(it) }

    // ---------- DST ----------
    private fun readDst(r: Bytes, b: DesignBuilder) {
        // Bazı programlar başlığa TC:#RRGGBB,ad,kod satırları ekler
        for (line in String(r.data, 0, minOf(512, r.data.size), Charsets.ISO_8859_1).split('\r', '\n')) {
            if (!line.startsWith("TC:")) continue
            val p = line.substring(3).split(',').map { it.trim() }
            val rgb = p[0].removePrefix("#").toIntOrNull(16) ?: continue
            b.threads.add(ThreadInfo(rgb and 0xFFFFFF, p.drop(1).filter { it.isNotEmpty() }.joinToString(" ")))
        }
        r.pos = 512
        while (true) {
            val b0 = r.u8(); val b1 = r.u8(); val b2 = r.u8()
            fun bit(v: Int, p: Int) = (v shr p) and 1
            val dx = 81 * (bit(b2, 2) - bit(b2, 3)) + 27 * (bit(b1, 2) - bit(b1, 3)) +
                9 * (bit(b0, 2) - bit(b0, 3)) + 3 * (bit(b1, 0) - bit(b1, 1)) + bit(b0, 0) - bit(b0, 1)
            val dy = -(81 * (bit(b2, 5) - bit(b2, 4)) + 27 * (bit(b1, 5) - bit(b1, 4)) +
                9 * (bit(b0, 5) - bit(b0, 4)) + 3 * (bit(b1, 7) - bit(b1, 6)) + bit(b0, 7) - bit(b0, 6))
            when {
                b2 and 0xF3 == 0xF3 -> return
                b2 and 0xC3 == 0xC3 -> { b.colorChange(); if (dx != 0 || dy != 0) b.move(dx, dy) }
                b2 and 0x43 == 0x43 || b2 and 0x83 == 0x83 -> b.move(dx, dy) // pul modu / atlama
                else -> b.stitch(dx, dy)
            }
        }
    }

    // ---------- EXP (Melco) ----------
    private fun readExp(r: Bytes, b: DesignBuilder) {
        while (true) {
            val b0 = r.u8(); val b1 = r.u8()
            if (b0 != 0x80) { b.stitch(b0.toByte().toInt(), -b1.toByte().toInt()); continue }
            val x = r.s8(); val y = -r.s8()
            when (b1) {
                0x80 -> b.trim()
                0x02 -> b.stitch(x, y)
                0x04 -> b.move(x, y)
                0x01 -> { b.colorChange(); if (x != 0 || y != 0) b.move(x, y) }
                else -> return
            }
        }
    }

    // ---------- JEF (Janome) ----------
    private fun readJef(r: Bytes, b: DesignBuilder) {
        val offset = r.i32le()
        r.skip(20)
        val colors = r.i32le()
        r.skip(88)
        for (i in 0 until colors) b.threads.add(palette(Palettes.JEF, abs(r.i32le())))
        r.pos = offset
        while (true) {
            val b0 = r.u8(); val b1 = r.u8()
            if (b0 != 0x80) { b.stitch(b0.toByte().toInt(), -b1.toByte().toInt()); continue }
            val x = r.s8(); val y = -r.s8()
            when (b1) {
                0x02 -> b.move(x, y)
                0x01 -> b.colorChange()
                else -> return
            }
        }
    }

    // ---------- SEW (Janome) ----------
    private fun readSew(r: Bytes, b: DesignBuilder) {
        val colors = r.u16le()
        for (i in 0 until colors) b.threads.add(palette(Palettes.SEW, r.u16le()))
        r.pos = 0x1D78
        while (true) {
            val b0 = r.u8(); val b1 = r.u8()
            if (b0 != 0x80) { b.stitch(b0.toByte().toInt(), -b1.toByte().toInt()); continue }
            val x = r.s8(); val y = -r.s8()
            when {
                b1 and 1 != 0 -> b.colorChange()
                b1 == 0x04 || b1 == 0x02 -> b.move(x, y)
                b1 == 0x10 -> b.stitch(x, y)
                else -> return
            }
        }
    }

    // ---------- XXX (Singer) ----------
    private fun readXxx(r: Bytes, b: DesignBuilder) {
        r.pos = 0x27
        val colors = r.u16le()
        r.pos = 0x100
        while (true) {
            val b1 = r.u8()
            if (b1 == 0x7D || b1 == 0x7E) { b.move(r.s16le(), -r.s16le()); continue }
            val b2 = r.u8()
            if (b1 != 0x7F) { b.stitch(b1.toByte().toInt(), -b2.toByte().toInt()); continue }
            val x = r.s8(); val y = -r.s8()
            when (b2) {
                0x01 -> b.move(x, y)
                0x03 -> { b.trim(); if (x != 0 || y != 0) b.move(x, y) }
                0x08, in 0x0A..0x17 -> b.colorChange()
                0x7F, 0x18 -> break
            }
        }
        r.skip(2)
        for (i in 0 until colors) b.threads.add(ThreadInfo(r.i32be() and 0xFFFFFF))
    }

    // ---------- 10o (Toyota) ----------
    private fun read10o(r: Bytes, b: DesignBuilder) {
        while (true) {
            val c = r.u8()
            var y = -r.u8()
            var x = r.u8()
            if (c and 0x20 != 0) x = -x
            if (c and 0x40 != 0) y = -y
            when {
                c and 0x1F == 0 -> b.stitch(x, y)
                c and 0x1F == 0x10 -> b.move(x, y)
                c == 0x81 -> b.trim()
                c == 0x8A || c == 0x82 -> {} // başlangıç / durma
                c == 0x85 -> b.colorChange()
                else -> return
            }
        }
    }

    // ---------- PCS (Pfaff) ----------
    private fun readPcs(r: Bytes, b: DesignBuilder) {
        r.skip(2)
        val colors = r.u16le()
        for (i in 0 until colors) { b.threads.add(ThreadInfo(r.u24be())); r.skip(1) }
        r.skip(2)
        while (true) {
            r.skip(1)
            val x = r.s24le() * 5f / 3f
            r.skip(1)
            val y = -r.s24le() * 5f / 3f
            val c = r.u8()
            when {
                c == 0 -> b.stitchAbs(x, y)
                c and 1 != 0 -> b.colorChange()
                c and 4 != 0 -> b.moveAbs(x, y)
                else -> return
            }
        }
    }

    // ---------- PES / PEC (Brother) ----------
    private fun readPes(r: Bytes, b: DesignBuilder) {
        val magic = r.ascii(8)
        val chart = ArrayList<ThreadInfo>()
        if (magic != "#PEC0001") {
            if (!magic.startsWith("#PES")) throw FormatException(tr(R.string.not_a_valid_pes_file))
            val pec = r.i32le()
            try {
                readPesThreads(r, magic.substring(4), chart)
            } catch (e: EOFException) {
                chart.clear()
            }
            r.pos = pec
        }
        readPec(r, b, chart)
    }

    private fun readPesThreads(r: Bytes, version: String, chart: MutableList<ThreadInfo>) {
        fun str(): String = r.utf8(r.u8())
        // Sürüme göre görüntü adı öncesi/sonrası atlanan baytlar
        val (before, after) = when (version) {
            "0050", "0055", "0056" -> 24 to 24
            "0060", "0070" -> 36 to 24
            "0080" -> 38 to 26
            "0090" -> 30 to 34
            "0100" -> 38 to 34
            else -> return
        }
        r.skip(4)
        repeat(5) { str() } // ad, kategori, yazar, anahtar sözcükler, açıklama
        if (version == "0090" || version == "0100") { r.skip(14); str() } // kasnak adı
        r.skip(before)
        str()
        r.skip(after)
        repeat(3) { if (r.u16le() != 0) return } // karmaşık öğeler: PEC paletine dön
        val count = r.u16le()
        for (i in 0 until count) {
            val catalog = str()
            val rgb = r.u24be()
            r.skip(5)
            val description = str()
            val brand = str()
            str()
            chart.add(ThreadInfo(rgb, threadLabel(brand, catalog, description)))
        }
    }

    private fun readPec(r: Bytes, b: DesignBuilder, chart: List<ThreadInfo>) {
        r.skip(3 + 16 + 0xF + 2 + 0xC)
        val changes = r.u8()
        val count = (changes + 1) and 0xFF
        val colors = IntArray(count) { r.u8() }
        when {
            chart.isEmpty() -> colors.forEach { b.threads.add(palette(Palettes.PEC, it)) }
            chart.size >= count -> b.threads.addAll(chart)
            else -> {
                val rest = ArrayDeque(chart)
                val map = HashMap<Int, ThreadInfo?>()
                for (c in colors) {
                    val i = c % Palettes.PEC.size
                    b.threads.add(map.getOrPut(i) { rest.removeFirstOrNull() ?: palette(Palettes.PEC, i) })
                }
            }
        }
        r.skip(0x1D0 - changes + 3 + 0x0B)
        fun s12(v: Int) = (v and 0xFFF).let { if (it > 0x7FF) it - 0x1000 else it }
        fun s7(v: Int) = if (v > 63) v - 128 else v
        while (true) {
            val v1 = r.u8()
            var v2 = r.u8()
            if (v1 == 0xFF && v2 == 0) return
            if (v1 == 0xFE && v2 == 0xB0) { r.skip(1); b.colorChange(); continue }
            var jump = false
            val x: Int
            if (v1 and 0x80 != 0) {
                jump = v1 and 0x30 != 0
                x = s12((v1 shl 8) or v2)
                v2 = r.u8()
            } else x = s7(v1)
            val y: Int
            if (v2 and 0x80 != 0) {
                jump = jump || v2 and 0x30 != 0
                y = s12((v2 shl 8) or r.u8())
            } else y = s7(v2)
            if (v1 and 0xA0 == 0xA0 || v2 and 0xA0 == 0xA0) b.trim()
            if (jump) b.move(x, y) else b.stitch(x, y)
        }
    }

    // ---------- HUS (Husqvarna Viking) ----------
    private fun readHus(r: Bytes, b: DesignBuilder) {
        r.skip(4)
        val stitches = r.i32le()
        val colors = r.i32le()
        r.skip(8)
        val cmdAt = r.i32le(); val xAt = r.i32le(); val yAt = r.i32le()
        r.skip(10)
        for (i in 0 until colors) b.threads.add(palette(Palettes.HUS, r.u16le()))
        if (stitches !in 1..5_000_000 || cmdAt < 0 || xAt < cmdAt || yAt < xAt || yAt > r.data.size)
            throw FormatException(tr(R.string.the_file_is_damaged))
        val cmd = HusDecoder(r.data.copyOfRange(cmdAt, xAt)).decode(stitches)
        val xs = HusDecoder(r.data.copyOfRange(xAt, yAt)).decode(stitches)
        val ys = HusDecoder(r.data.copyOfRange(yAt, r.data.size)).decode(stitches)
        for (i in 0 until minOf(cmd.size, xs.size, ys.size)) {
            val x = xs[i].toInt(); val y = -ys[i].toInt()
            when (cmd[i].toInt() and 0xFF) {
                0x80 -> b.stitch(x, y)
                0x81 -> b.move(x, y)
                0x84 -> { b.colorChange(); if (x != 0 || y != 0) b.move(x, y) }
                0x88 -> { b.trim(); if (x != 0 || y != 0) b.move(x, y) }
                else -> return
            }
        }
    }

    // ---------- SHV (Husqvarna Viking) ----------
    private fun readShv(r: Bytes, b: DesignBuilder) {
        r.skip(0x56)
        r.skip(r.u8())
        val w = r.u8(); val h = r.u8()
        r.skip(4 + (h + 1) / 2 * w)
        val colors = r.u8()
        r.skip(18)
        val counts = IntArray(colors)
        for (i in 0 until colors) {
            counts[i] = r.i32be()
            b.threads.add(palette(Palettes.SHV, r.u8()))
            r.skip(9)
        }
        r.skip(-2)
        var inJump = false
        var since = 0
        var color = 0
        var max = counts.getOrElse(0) { 0 }
        while (true) {
            val b0 = r.u8(); val b1 = r.u8()
            if (since >= max) {
                b.colorChange()
                since = 0
                max = counts.getOrElse(++color) { Int.MAX_VALUE }
            }
            if (b0 == 0x80) {
                since++
                if (b1 == 3) continue
                if (b1 == 2) { inJump = false; continue }
                if (b1 == 1) {
                    since += 2
                    b.move(r.s16be(), r.s16be())
                    inJump = true
                    continue
                }
            }
            since++
            val x = b0.toByte().toInt(); val y = b1.toByte().toInt()
            if (inJump) b.move(x, y) else b.stitch(x, y)
        }
    }

    // ---------- VP3 (Husqvarna Viking / Pfaff) ----------
    /**
     * Renk blokları "00 05 00 | uzunluk | başlangıç x,y | iplik | ... | 0A F6 00 | dikişler" düzenindedir.
     * Dikişlerde 80 01 = int16 uzun hareket, 80 02 = uzun hareket sonu, 80 03 = kesme.
     */
    private fun readVp3(d: ByteArray, b: DesignBuilder) {
        var pos = 0
        var found = false
        while (pos + 10 < d.size) {
            val end = if (d[pos].toInt() == 0 && d[pos + 1].toInt() == 5 && d[pos + 2].toInt() == 0)
                readVp3Block(d, pos, b, found) else -1
            if (end > 0) { found = true; pos = end } else pos++
        }
        if (!found) throw FormatException(tr(R.string.not_a_valid_vp3_file))
    }

    private fun readVp3Block(d: ByteArray, at: Int, b: DesignBuilder, notFirst: Boolean): Int {
        val r = Bytes(d)
        r.pos = at + 3
        val end = r.i32be().let { if (it <= 0 || it > d.size - at - 7) return -1 else at + 7 + it }
        val thread: ThreadInfo
        val sx: Float
        val sy: Float
        try {
            sx = r.i32be() / 100f
            sy = -r.i32be() / 100f
            val colors = r.u8()
            r.skip(1)
            if (colors !in 1..64) return -1
            val rgb = r.u24be()
            r.skip(3 + (colors - 1) * 6 + 2)
            val catalog = r.utf8(r.u16be())
            val description = r.utf8(r.u16be())
            val brand = r.utf8(r.u16be())
            thread = ThreadInfo(rgb, threadLabel(brand, catalog, description), Vp3Names(catalog, description, brand))
            r.skip(15)
            if (r.u24be() != 0x0AF600) return -1
        } catch (e: EOFException) {
            return -1
        }
        if (notFirst) b.colorChange()
        b.threads.add(thread)
        b.moveAbs(sx, sy)
        // Renk değişimi ya da kesmeden sonraki ilk uzun hareket atlamadır; diğerleri gerçek uzun dikiştir
        var cut = true
        var trimmed = false // kesmeden sonra kısa hareket de atlamadır: iplik kesik
        while (r.pos < end - 1) {
            val b0 = r.u8(); val b1 = r.u8()
            if (b0 != 0x80) {
                val x = b0.toByte().toInt(); val y = b1.toByte().toInt()
                if (trimmed) { b.trim(); b.move(x, y) } else b.stitch(x, y)
                cut = false; trimmed = false
            } else if (b1 == 1) {
                if (r.pos + 4 > end) break
                val x = r.s16be(); val y = r.s16be()
                if (cut) { b.trim(); b.move(x, y) } else b.stitch(x, y)
                cut = false; trimmed = false
                r.pos += 2 // 80 02
            } else if (b1 == 3) { cut = true; trimmed = true }
        }
        return end
    }

    private fun threadLabel(brand: String, catalog: String, description: String) =
        listOf(brand, catalog, description).map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }.distinct().joinToString(" ")
}

/** Sınır denetimli bayt okuyucu; veri biterse EOFException atar. */
class Bytes(val data: ByteArray) {
    var pos = 0

    fun u8(): Int {
        if (pos < 0 || pos >= data.size) throw EOFException()
        return data[pos++].toInt() and 0xFF
    }
    fun s8() = u8().toByte().toInt()
    fun u16le() = u8() or (u8() shl 8)
    fun u16be() = (u8() shl 8) or u8()
    fun s16le() = u16le().toShort().toInt()
    fun s16be() = u16be().toShort().toInt()
    fun u24be() = (u8() shl 16) or (u8() shl 8) or u8()
    fun s24le(): Int = ((u8() or (u8() shl 8) or (u8() shl 16)) shl 8) shr 8
    fun i32le() = u16le() or (u16le() shl 16)
    fun i32be() = (u16be() shl 16) or u16be()
    fun skip(n: Int) { pos += n }

    private fun take(n: Int): Int {
        if (n < 0 || pos < 0 || n > data.size - pos) throw EOFException()
        return pos.also { pos += n }
    }
    fun ascii(n: Int) = String(data, take(n), n, Charsets.ISO_8859_1)
    fun utf8(n: Int) = String(data, take(n), n, Charsets.UTF_8)
}

/** HUS dosyalarındaki sıkıştırma (Huffman + geri başvuru). */
class HusDecoder(private val input: ByteArray) {
    private class Huffman(lengths: IntArray?, private val default: Int) {
        private val width = lengths?.maxOrNull() ?: 0
        private val lens = lengths ?: IntArray(0)
        private val table: IntArray?

        init {
            if (lengths == null) table = null
            else {
                if (width !in 1..16) throw FormatException(tr(R.string.the_file_is_damaged))
                val t = IntArray(1 shl width)
                var n = 0
                for (bits in 1..width) for (i in lens.indices) if (lens[i] == bits) {
                    val size = 1 shl (width - bits)
                    if (n + size > t.size) throw FormatException(tr(R.string.the_file_is_damaged))
                    t.fill(i, n, n + size)
                    n += size
                }
                table = if (n == t.size) t else t.copyOf(n)
            }
        }

        fun next(d: HusDecoder): Int {
            val t = table ?: return default
            val v = t.getOrElse(d.peek(16) shr (16 - width)) { throw FormatException(tr(R.string.the_file_is_damaged)) }
            d.bit += lens[v]
            return v
        }
    }

    private var bit = 0
    private var left = 0
    private lateinit var chars: Huffman
    private lateinit var distances: Huffman

    private fun peek(n: Int): Int {
        var v = 0
        val first = bit shr 3
        for (i in 0..2) v = (v shl 8) or (input.getOrElse(first + i) { 0 }.toInt() and 0xFF)
        return (v shr (24 - (bit and 7) - n)) and ((1 shl n) - 1)
    }

    private fun pop(n: Int) = peek(n).also { bit += n }

    private fun varLength(): Int {
        var m = pop(3)
        if (m == 7) for (q in 0 until 13) if (pop(1) == 1) m++ else break
        return m
    }

    private fun loadBlock() {
        left = pop(16)
        var count = pop(5)
        val lengths = if (count == 0) Huffman(null, pop(5)) else {
            val l = IntArray(count)
            var i = 0
            while (i < count) {
                if (i == 3) i += pop(2)
                if (i >= count) break
                l[i++] = varLength()
            }
            Huffman(l, 8)
        }
        count = pop(9)
        chars = if (count == 0) Huffman(null, pop(9)) else {
            val l = IntArray(count)
            var i = 0
            while (i < count) {
                when (val c = lengths.next(this)) {
                    0 -> i++
                    1 -> i += 3 + pop(4)
                    2 -> i += 20 + pop(9)
                    else -> l[i++] = c - 2
                }
            }
            Huffman(l, 0)
        }
        count = pop(5)
        distances = if (count == 0) Huffman(null, pop(5)) else Huffman(IntArray(count) { varLength() }, 0)
    }

    fun decode(size: Int): ByteArray {
        val out = ByteArray(size + 1024)
        var n = 0
        val total = input.size * 8
        while (bit < total && n < size) {
            if (left <= 0) loadBlock()
            left--
            val c = chars.next(this)
            if (c <= 255) out[n++] = c.toByte()
            else if (c == 510) break
            else {
                val h = distances.next(this)
                val back = 1 + if (h == 0) 0 else (1 shl (h - 1)) + pop(h - 1)
                var from = n - back
                if (from < 0) throw FormatException(tr(R.string.the_file_is_damaged))
                repeat(c - 253) { out[n++] = out[from++] }
            }
        }
        return out.copyOf(minOf(n, size))
    }
}
