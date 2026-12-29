package com.rdncgr.nakislik

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Sürüklenen katmanı öbür katmanlara ve kasnağın ortasına hizalar. Birim her yerde aynıdır (0.1 mm). */
object Guides {
    data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        fun moved(dx: Float, dy: Float) = Box(left + dx, top + dy, right + dx, bottom + dy)
        /** Yatay ve dikey hizalama aynı kodla yapılsın diye eksenleri değiştirir */
        internal fun flipped() = Box(top, left, bottom, right)
        internal val mid get() = (left + right) / 2
    }

    /** Kılavuz çizgisi. [gap] sıfırdan büyükse iki katman arasındaki eşit boşluktur, değilse hizalanan kenar ya da ortadır. */
    data class Line(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val gap: Float = 0f)

    /** Katman [dx], [dy] kadar kaydırılınca hizalanır; [lines] o konumda çizilecek kılavuzlardır. */
    class Snap(val dx: Float, val dy: Float, val lines: List<Line>)

    /** @param near bu uzaklıktan yakın hizalar yakalanır */
    fun snap(box: Box, others: List<Box>, hoop: Box, near: Float): Snap {
        val flat = others.map { it.flipped() }
        val dx = offset(box, others, hoop, near)
        val dy = offset(box.flipped(), flat, hoop.flipped(), near)
        val at = box.moved(dx ?: 0f, dy ?: 0f)
        return Snap(dx ?: 0f, dy ?: 0f,
            (if (dx == null) emptyList() else lines(at, others, hoop)) +
            (if (dy == null) emptyList() else lines(at.flipped(), flat, hoop.flipped()).map { Line(it.y1, it.x1, it.y2, it.x2, it.gap) }))
    }

    /** Soldan sağa eksende en yakın hizaya uzaklık; yakında hiza yoksa null */
    private fun offset(b: Box, others: List<Box>, hoop: Box, near: Float): Float? {
        val all = ArrayList<Float>()
        all.add(hoop.mid - b.mid)
        for (o in others) {
            all.add(o.mid - b.mid)
            all.add(o.left - b.left); all.add(o.right - b.right)
            all.add(o.left - b.right); all.add(o.right - b.left)
        }
        between(b, others)?.let { (l, r) -> all.add((l.right + r.left) / 2 - b.mid) }
        return all.filter { abs(it) <= near }.minByOrNull { abs(it) }
    }

    /** Katmanın iki yanındaki, aynı hizada duran en yakın katmanlar */
    private fun between(b: Box, others: List<Box>): Pair<Box, Box>? {
        val row = others.filter { it.top < b.bottom && it.bottom > b.top }
        val l = row.filter { it.mid < b.mid }.maxByOrNull { it.right } ?: return null
        val r = row.filter { it.mid > b.mid }.minByOrNull { it.left } ?: return null
        return if (r.left - l.right > b.right - b.left) l to r else null
    }

    private fun lines(b: Box, others: List<Box>, hoop: Box): List<Line> {
        fun same(p: Float, q: Float) = abs(p - q) < 0.5f
        val out = ArrayList<Line>()
        if (same(b.mid, hoop.mid)) out.add(Line(hoop.mid, hoop.top, hoop.mid, hoop.bottom))
        for (x in listOf(b.left, b.mid, b.right)) {
            val on = others.filter { o -> if (x == b.mid) same(o.mid, x) else same(o.left, x) || same(o.right, x) }
            // Çizgi, hizalanan bütün katmanları boydan boya geçer
            if (on.isNotEmpty()) out.add(Line(x, min(b.top, on.minOf { it.top }), x, max(b.bottom, on.maxOf { it.bottom })))
        }
        between(b, others)?.let { (l, r) ->
            val gap = b.left - l.right
            if (gap > 0.5f && same(gap, r.left - b.right)) {
                // Boşluk ölçüsü iki katmanın ortak yüksekliğinin ortasından geçer
                val y1 = (max(b.top, l.top) + min(b.bottom, l.bottom)) / 2
                val y2 = (max(b.top, r.top) + min(b.bottom, r.bottom)) / 2
                out.add(Line(l.right, y1, b.left, y1, gap)); out.add(Line(b.right, y2, r.left, y2, gap))
            }
        }
        return out
    }
}
