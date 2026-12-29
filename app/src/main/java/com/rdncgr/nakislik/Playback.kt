package com.rdncgr.nakislik

import kotlin.math.ceil
import kotlin.math.roundToInt

/** Dikiş sırasını oynatmak için desendeki noktaların tek sıraya dizilmiş hali. */
class Playback(private val d: Design) {
    /** Her bloğun ilk noktasının sırası */
    private val starts = IntArray(d.blocks.size)
    val total: Int
    private val stitches: IntArray

    init {
        var n = 0
        for ((i, b) in d.blocks.withIndex()) { starts[i] = n; n += b.size }
        total = n
        stitches = IntArray(n + 1)
        var k = 0
        for (b in d.blocks) for (j in b.jumps) { stitches[k + 1] = stitches[k] + if (j) 0 else 1; k++ }
    }

    /** İlk [points] nokta içindeki dikiş sayısı */
    fun stitches(points: Int) = stitches[points.coerceIn(0, total)]

    /** [points] noktaya gelindiğinde dikilen rengin sırası */
    fun block(points: Int): Int {
        val i = starts.binarySearch((points - 1).coerceIn(0, total - 1))
        return if (i >= 0) i else -i - 2
    }

    fun point(points: Int): Pair<Float, Float> {
        val b = block(points)
        val i = (points - 1).coerceIn(0, total - 1) - starts[b]
        return d.blocks[b].xs[i] to d.blocks[b].ys[i]
    }

    /** Kısa desen çabuk bitmesin, uzun desen bıktırmasın */
    val millis get() = (total / 400f * 1000).toLong().coerceIn(6_000, 40_000)
}

/** creative expression 750 dakikada en çok 850 dikiş yapar; kısa dikiş ve dönüşlerde yavaşladığı için ortalama daha düşüktür. */
private const val STITCHES_PER_MINUTE = 650f
private const val MINUTES_PER_COLOR_CHANGE = 1.5f

/** Dikim süresinin kaba tahmini (dakika) */
fun sewingMinutes(d: Design): Int {
    val raw = d.stitchCount / STITCHES_PER_MINUTE + (d.blocks.size - 1) * MINUTES_PER_COLOR_CHANGE
    return if (raw < 20) ceil(raw).toInt().coerceAtLeast(1) else (raw / 5).roundToInt() * 5
}

/** Ör. "yaklaşık 1 sa 20 dk" */
fun sewingTime(d: Design): String {
    val m = sewingMinutes(d)
    return tr(R.string.about_text) + listOf(if (m >= 60) tr(R.string.h, m / 60) else "", if (m % 60 > 0) tr(R.string.min, m % 60) else "").filter { it.isNotEmpty() }.joinToString(" ")
}
