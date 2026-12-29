package com.rdncgr.nakislik

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

enum class Fabric(private val title: Int, val color: Int) {
    WHITE(R.string.white, 0xFFFAFAFA.toInt()),
    CREAM(R.string.cream, 0xFFF1E6CF.toInt()),
    GRAY(R.string.gray, 0xFF9E9E9E.toInt()),
    BLACK(R.string.black, 0xFF1C1C1E.toInt()),
    NAVY(R.string.navy, 0xFF1D2B4F.toInt()),
    DENIM(R.string.denim, 0xFF4F6D8F.toInt()),
    RED(R.string.red, 0xFFA3202B.toInt()),
    GREEN(R.string.green, 0xFF2F5D43.toInt());

    val label get() = tr(title)
    val isDark get() = luminance(color) < 110
}

fun luminance(c: Int) = ((c shr 16 and 255) * 299 + (c shr 8 and 255) * 587 + (c and 255) * 114) / 1000

/** Dikişleri iplik görünümünde çizer: yöne göre parlaklık, koyu kenar ve orta parlama. */
object Renderer {
    /** 40 numara nakış ipliği ~0.4 mm */
    private const val THREAD = 4f
    private const val SHADES = 9

    fun thumbnail(design: Design, size: Int, fabric: Fabric): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(fabric.color)
        val span = max(max(design.maxX - design.minX, design.maxY - design.minY), 1f)
        val scale = size * 0.9f / span
        c.translate(size / 2f, size / 2f)
        c.scale(scale, scale)
        c.translate(-design.centerX, -design.centerY)
        draw(c, design, scale)
        return bmp
    }

    /**
     * @param scale birim (0.1 mm) başına piksel
     * @param visible yalnızca bu alana değen dikişler çizilir (desen biriminde)
     * @param from, to yalnızca bu sıradaki noktalara giden dikişler çizilir (bkz. [Playback])
     * @param cancelled true dönerse çizim yarıda bırakılır
     */
    fun draw(c: Canvas, design: Design, scale: Float, visible: RectF? = null, from: Int = 0, to: Int = Int.MAX_VALUE, cancelled: () -> Boolean = { false }) {
        val width = max(THREAD, 1.2f / scale)
        val detailed = width * scale >= 2.5f
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        var counter = 0
        var start = 0
        for (b in design.blocks) {
            val first = max(1, from - start)
            val end = minOf(b.size, to - start)
            start += b.size
            if (first >= end) continue
            val rgb = b.thread.rgb
            val body = IntArray(SHADES) { tone(rgb, 0.78f + 0.34f * it / (SHADES - 1)) }
            val shine = IntArray(SHADES) { mix(body[it], 0.18f + 0.30f * it / (SHADES - 1)) }
            val edge = tone(rgb, 0.52f)
            for (i in first until end) {
                if (++counter and 0xFFF == 0 && cancelled()) return
                if (b.jumps[i]) continue
                val x0 = b.xs[i - 1]; val y0 = b.ys[i - 1]
                val x1 = b.xs[i]; val y1 = b.ys[i]
                if (visible != null && (max(x0, x1) + width < visible.left || minOf(x0, x1) - width > visible.right ||
                        max(y0, y1) + width < visible.top || minOf(y0, y1) - width > visible.bottom)) continue
                val dx = x1 - x0; val dy = y1 - y0
                val len = hypot(dx, dy)
                // Işık sol üstten: ipliğe dik geldikçe parlaklık artar
                val lit = if (len < 0.01f) 0.5f else abs(dx - dy) / (len * 1.4143f)
                val s = (lit * (SHADES - 1)).toInt().coerceIn(0, SHADES - 1)
                if (detailed) {
                    p.color = edge; p.strokeWidth = width
                    c.drawLine(x0, y0, x1, y1, p)
                    p.color = body[s]; p.strokeWidth = width * 0.74f
                    c.drawLine(x0, y0, x1, y1, p)
                    p.color = shine[s]; p.strokeWidth = width * 0.24f
                    c.drawLine(x0 + dx * .22f, y0 + dy * .22f, x0 + dx * .78f, y0 + dy * .78f, p)
                } else {
                    p.color = body[s]; p.strokeWidth = width
                    c.drawLine(x0, y0, x1, y1, p)
                }
            }
        }
    }

    private fun tone(rgb: Int, f: Float): Int {
        // Siyaha yakın ipliklerde de doku görünsün diye küçük bir taban eklenir
        fun ch(shift: Int) = (((rgb shr shift and 255) + 10) * f).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    private fun mix(c: Int, white: Float): Int {
        fun ch(shift: Int) = (c shr shift and 255).let { (it + (255 - it) * white).toInt() }
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
}
