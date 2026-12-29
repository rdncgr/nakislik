package com.rdncgr.nakislik

import kotlin.math.abs
import kotlin.math.hypot

/** İplik bilgisi. rgb = 0xRRGGBB, label = dosyada yazan marka/kod/ad (yoksa boş). */
class ThreadInfo(val rgb: Int, val label: String = "", val vp3: Vp3Names? = null)

/** VP3'te üç ayrı alanda yazan iplik bilgisi; yeniden kaydederken olduğu gibi korunur. */
class Vp3Names(val catalog: String, val description: String, val brand: String)

/**
 * Tek renkli dikiş bloğu. Noktalar 0.1 mm biriminde mutlak konumlardır (y aşağı doğru artar).
 * jumps[i] = true ise iğne o noktaya dikmeden gider. İlk nokta her zaman atlamadır.
 */
class ColorBlock(val thread: ThreadInfo, val xs: FloatArray, val ys: FloatArray, val jumps: BooleanArray) {
    val size get() = xs.size
    val stitchCount: Int = jumps.count { !it }
}

class Design(
    val blocks: List<ColorBlock>,
    /** false ise dosyada renk yoktur; gösterilen renkler temsilîdir. */
    val hasColors: Boolean
) {
    val minX: Float
    val minY: Float
    val maxX: Float
    val maxY: Float
    val stitchCount = blocks.sumOf { it.stitchCount }

    init {
        // Sınırlar yalnızca dikilen parçaların uçlarından hesaplanır
        var x0 = Float.MAX_VALUE; var y0 = Float.MAX_VALUE
        var x1 = -Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
        for (b in blocks) for (i in 0 until b.size) {
            if (b.jumps[i] && (i + 1 >= b.size || b.jumps[i + 1])) continue
            x0 = minOf(x0, b.xs[i]); x1 = maxOf(x1, b.xs[i])
            y0 = minOf(y0, b.ys[i]); y1 = maxOf(y1, b.ys[i])
        }
        if (x0 > x1) { x0 = 0f; x1 = 0f; y0 = 0f; y1 = 0f }
        minX = x0; minY = y0; maxX = x1; maxY = y1
    }

    val widthMm get() = (maxX - minX) / 10f
    val heightMm get() = (maxY - minY) / 10f
    val centerX get() = (minX + maxX) / 2f
    val centerY get() = (minY + maxY) / 2f
}

/** Okuyucuların komutlarını renk bloklarına çevirir. */
class DesignBuilder {
    val threads = ArrayList<ThreadInfo?>()
    var x = 0f; private set
    var y = 0f; private set

    private class Raw(val thread: Int, val xs: FloatArray, val ys: FloatArray, val jumps: BooleanArray)

    private val raw = ArrayList<Raw>()
    private var xs = FloatArray(1024)
    private var ys = FloatArray(1024)
    private var js = BooleanArray(1024)
    private var n = 0
    private var stitches = 0
    private var threadIndex = 0

    // Kesilmeden yapılan son atlama dizisi
    private var cut = false
    private var jumps = 0
    private var jumpX = 0
    private var jumpY = 0

    fun stitch(dx: Int, dy: Int) {
        if (isLongStitch(dx, dy)) n-- // atlama noktasını at: parçalar tek uzun dikiş olur
        cut = false; jumps = 0; jumpX = 0; jumpY = 0
        stitchAbs(x + dx, y + dy)
    }

    fun move(dx: Int, dy: Int) {
        jumps++; jumpX += dx; jumpY += dy
        moveAbs(x + dx, y + dy)
    }

    fun trim() { cut = true }

    /**
     * Çoğu formatta tek dikiş ~12 mm ile sınırlıdır; daha uzunu, aynı doğrultuda eşit parçalara
     * bölünüp "atlama(lar) + dikiş" olarak yazılır.
     */
    private fun isLongStitch(dx: Int, dy: Int): Boolean {
        if (cut || jumps !in 1..4 || n < 2 || !js[n - 1]) return false
        val j = hypot(jumpX.toFloat(), jumpY.toFloat())
        val s = hypot(dx.toFloat(), dy.toFloat())
        if (j < 1f || s < j / jumps * 0.5f) return false
        val dot = jumpX.toFloat() * dx + jumpY.toFloat() * dy
        val cross = jumpX.toFloat() * dy - jumpY.toFloat() * dx
        return dot > 0 && abs(cross) < 0.06f * j * s
    }

    fun stitchAbs(nx: Float, ny: Float) {
        if (n == 0) put(x, y, true)
        put(nx, ny, false)
        stitches++
        x = nx; y = ny
    }

    fun moveAbs(nx: Float, ny: Float) {
        if (n > 0 && js[n - 1]) n-- // art arda atlamaları birleştir
        put(nx, ny, true)
        x = nx; y = ny
    }

    fun colorChange() {
        flush()
        jumps = 0; jumpX = 0; jumpY = 0; cut = false
        threadIndex++
    }

    private fun put(px: Float, py: Float, jump: Boolean) {
        if (n == xs.size) {
            xs = xs.copyOf(n * 2); ys = ys.copyOf(n * 2); js = js.copyOf(n * 2)
        }
        xs[n] = px; ys[n] = py; js[n] = jump
        n++
    }

    private fun flush() {
        if (stitches > 0) raw.add(Raw(threadIndex, xs.copyOf(n), ys.copyOf(n), js.copyOf(n)))
        n = 0
        stitches = 0
    }

    fun build(): Design {
        flush()
        if (raw.isEmpty()) throw FormatException(tr(R.string.no_stitches_found_in_the_file))
        val hasColors = threads.any { it != null }
        val blocks = raw.map { r ->
            // null iplik: "aynı renkle devam et" durağı
            var i = r.thread
            while (i in 1..threads.lastIndex && threads[i] == null) i--
            val t = threads.getOrNull(i) ?: ThreadInfo(FALLBACK[r.thread % FALLBACK.size])
            ColorBlock(t, r.xs, r.ys, r.jumps)
        }
        return Design(blocks, hasColors)
    }

    private companion object {
        val FALLBACK = intArrayOf(
            0x1E88E5, 0xE53935, 0x43A047, 0xFDD835, 0x8E24AA,
            0xFB8C00, 0x00897B, 0x6D4C41, 0xD81B60, 0x546E7A
        )
    }
}

class FormatException(message: String) : Exception(message)

/** creative expression 750 kasnakları (mm). */
enum class Hoop(val label: String, val w: Int, val h: Int, val optional: Boolean = false) {
    H120("120 × 120", 120, 120),
    H260("260 × 200", 200, 260),
    H360("360 × 200", 200, 360),
    DREAM("360 × 350", 350, 360, true);

    enum class Fit { YES, ROTATED, NO }

    fun fit(wMm: Float, hMm: Float): Fit = when {
        wMm <= w && hMm <= h -> Fit.YES
        hMm <= w && wMm <= h -> Fit.ROTATED
        else -> Fit.NO
    }

    companion object {
        fun smallestFor(wMm: Float, hMm: Float) = entries.firstOrNull { it.fit(wMm, hMm) != Fit.NO }
    }
}

/** Kılavuzdaki yaklaşık üst sınır. */
const val MACHINE_MAX_STITCHES = 500_000
