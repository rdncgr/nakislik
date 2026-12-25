package com.vp3viewer.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Kasnak ve üstündeki katmanlar. Seçili katman parmakla taşınır; köşesindeki tutamakla ya da iki parmakla
 * döndürülür ve boyutlandırılır. Taşınırken öbür katmanlarla hizalanınca kılavuz çizgileri çıkar. Boş yer sürüklenince görünüm kayar, iki parmakla yakınlaşır, çift dokununca
 * eski yerine döner.
 */
class ComposeView(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    var fabric = Fabric.WHITE
        set(v) { field = v; invalidate() }
    var composition: Composition? = null
        set(v) {
            val fresh = field == null || v == null || field!!.hoop != v.hoop || field!!.turned != v.turned
            field = v
            if (fresh) fit()
            refresh()
        }
    var selected = -1
        set(v) { field = v; invalidate() }
    /** Katmanın dikişleri ve hangi boyda hazırlandıkları (desende 100) */
    var stitches: (Layer) -> Pair<Design, Float>? = { null }
    var onSelect: (Int) -> Unit = {}
    /** Parmak sürerken sürekli çağrılır; [Boolean] hareket bitti mi */
    var onChange: (Layer, Boolean) -> Unit = { _, _ -> }
    var onEdit: (Int) -> Unit = {}

    /** Bir katmanın çizilmiş hali; hareket ederken yeniden çizilmeden taşınır. */
    private class Drawn(val design: Design, val rgb: Int, val angle: Float, val scale: Float, val size: Float, val bitmap: Bitmap, val left: Float, val top: Float)

    private val drawn = HashMap<Int, Drawn>()
    private var executor = Executors.newSingleThreadExecutor()
    private var job = 0
    private val dp = resources.displayMetrics.density
    /** Desen birimi (0.1 mm) → ekran */
    private val view = Matrix()
    private var fitScale = 1f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val render = Runnable { renderLayers() }

    private fun scale() = view.mapRadius(1f)
    private fun layer(id: Int) = composition?.layers?.firstOrNull { it.id == id }

    private fun hoopRect(): RectF {
        val c = composition ?: return RectF()
        val w = (if (c.turned) c.hoop.h else c.hoop.w) * 5f
        val h = (if (c.turned) c.hoop.w else c.hoop.h) * 5f
        return RectF(-w, -h, w, h)
    }

    private fun fit() {
        if (width == 0 || height == 0 || composition == null) return
        val r = hoopRect()
        val pad = 20 * dp
        fitScale = min((width - 2 * pad) / r.width(), (height - 2 * pad) / r.height())
        view.setScale(fitScale, fitScale)
        view.postTranslate(width / 2f, height / 2f)
        refresh()
    }

    fun refresh() {
        invalidate()
        removeCallbacks(render)
        post(render)
    }

    // ---------- Çizim ----------

    private fun renderLayers() {
        val c = composition ?: return
        if (width == 0 || executor.isShutdown) return
        drawn.keys.retainAll(c.layers.mapTo(HashSet()) { it.id })
        val id = ++job
        val s = scale()
        for (l in c.layers) {
            if (!l.visible) continue
            val (d, size) = stitches(l) ?: continue
            val old = drawn[l.id]
            if (old != null && old.design === d && old.rgb == l.rgb && old.angle == l.angle && old.scale == s && (l.text != null || old.size == l.size)) continue
            executor.execute {
                if (id != job) return@execute
                val placed = Composer.place(d, l.copy(x = 0f, y = 0f))
                val margin = 4f
                val w = placed.maxX - placed.minX + 2 * margin; val h = placed.maxY - placed.minY + 2 * margin
                val k = min(s, MAX_BITMAP / max(w, h))
                val bmp = try { Bitmap.createBitmap(max(1, (w * k).toInt() + 1), max(1, (h * k).toInt() + 1), Bitmap.Config.ARGB_8888) }
                    catch (_: OutOfMemoryError) { return@execute }
                val canvas = Canvas(bmp)
                canvas.scale(k, k)
                canvas.translate(margin - placed.minX, margin - placed.minY)
                Renderer.draw(canvas, placed, k) { id != job }
                if (id != job) return@execute
                val done = Drawn(d, l.rgb, l.angle, s, if (l.text == null) l.size else size, bmp, placed.minX - margin, placed.minY - margin)
                val zoom = 1 / k
                post { drawn[l.id] = done; zooms[l.id] = zoom; invalidate() }
            }
        }
    }

    /** Çizilmiş görüntünün pikseli kaç desen birimi */
    private val zooms = HashMap<Int, Float>()

    override fun onDraw(c: Canvas) {
        c.drawColor(fabric.color)
        val comp = composition ?: return
        drawHoop(c, comp)
        for (l in comp.layers) {
            val b = drawn[l.id] ?: continue
            if (!l.visible) continue
            val m = Matrix()
            m.setScale(zooms[l.id]!!, zooms[l.id]!!)
            m.postTranslate(b.left, b.top)
            val grow = l.size / b.size
            m.postScale(grow, grow)
            m.postRotate(l.angle - b.angle)
            m.postTranslate(l.x * 10, l.y * 10)
            m.postConcat(view)
            c.drawBitmap(b.bitmap, m, paint)
        }
        layer(selected)?.takeIf { it.visible }?.let { drawFrame(c, it) }
        if (mode == Mode.MOVE) drawGuides(c)
    }

    /** Hizalanan kenarların ve ortaların çizgileri; eşit boşluklarda ölçü de yazar */
    private fun drawGuides(c: Canvas) {
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * dp; color = GUIDE }
        for (g in guides) {
            val p = floatArrayOf(g.x1, g.y1, g.x2, g.y2)
            view.mapPoints(p)
            c.drawLine(p[0], p[1], p[2], p[3], line)
            if (g.gap <= 0) continue
            // Uçlardaki kısa çizgiler ve ortadaki ölçü
            val tick = 5 * dp
            val upright = g.x1 == g.x2
            for (i in 0..2 step 2) if (upright) c.drawLine(p[i] - tick, p[i + 1], p[i] + tick, p[i + 1], line) else c.drawLine(p[i], p[i + 1] - tick, p[i], p[i + 1] + tick, line)
            val text = String.format(Locale("tr"), "%.1f mm", g.gap / 10)
            val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 12 * dp; color = 0xFFFFFFFF.toInt(); textAlign = Paint.Align.CENTER }
            val w = ink.measureText(text) / 2 + 6 * dp
            val x = (p[0] + p[2]) / 2 + if (upright) w + 6 * dp else 0f
            val y = (p[1] + p[3]) / 2 - if (upright) 0f else 16 * dp
            c.drawRoundRect(x - w, y - 9 * dp, x + w, y + 9 * dp, 9 * dp, 9 * dp, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = GUIDE })
            c.drawText(text, x, y + 4 * dp, ink)
        }
    }

    private fun drawHoop(c: Canvas, comp: Composition) {
        val r = hoopRect()
        view.mapRect(r)
        val inside = comp.layers.all { l -> !l.visible || bounds(l)?.let { b -> hoopRect().apply { inset(-1f, -1f) }.contains(b) } != false }
        val ink = if (fabric.isDark) 0xFFFFFF else 0x000000
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp }
        line.color = (0x30 shl 24) or ink
        line.pathEffect = DashPathEffect(floatArrayOf(6 * dp, 6 * dp), 0f)
        c.drawLine(r.centerX(), r.top, r.centerX(), r.bottom, line)
        c.drawLine(r.left, r.centerY(), r.right, r.centerY(), line)
        line.pathEffect = null
        line.strokeWidth = 2.5f * dp
        line.color = if (inside) (0x90 shl 24) or ink else 0xFFE53935.toInt()
        c.drawRoundRect(r, 10 * dp, 10 * dp, line)
    }

    /** Katmanın dönmemiş yarı genişliği ve yüksekliği (desen birimi) */
    private fun half(l: Layer): Pair<Float, Float>? {
        val (d, size) = stitches(l) ?: return null
        val grow = l.size / size
        return (d.maxX - d.minX) / 2 * grow to (d.maxY - d.minY) / 2 * grow
    }

    /** Katmanın ekrandaki çerçevesi: sol üst, sağ üst, sağ alt, sol alt */
    private fun corners(l: Layer): FloatArray? {
        val (w, h) = half(l) ?: return null
        val gap = 6 * dp / scale()
        val x = w + gap; val y = h + gap
        val p = floatArrayOf(-x, -y, x, -y, x, y, -x, y)
        Matrix().apply { setRotate(l.angle); postTranslate(l.x * 10, l.y * 10); postConcat(view) }.mapPoints(p)
        return p
    }

    /** Katmanın kapladığı alan; dönmüş yazıda dikişlerin gerçek sınırından biraz büyük olabilir. */
    private fun bounds(l: Layer): RectF? {
        val (w, h) = half(l) ?: return null
        val r = RectF(-w, -h, w, h)
        if (mode != Mode.HANDLE && mode != Mode.PINCH_LAYER && l.angle.mod(90f) != 0f) stitches(l)?.let { (d, _) ->
            val p = exact[l.id]?.takeIf { it.first === d && it.second == l.angle to l.size } ?: Composer.place(d, l.copy(x = 0f, y = 0f))
                .let { Triple(d, l.angle to l.size, RectF(it.minX, it.minY, it.maxX, it.maxY)) }.also { exact[l.id] = it }
            return RectF(p.third).apply { offset(l.x * 10, l.y * 10) }
        }
        Matrix().apply { setRotate(l.angle); postTranslate(l.x * 10, l.y * 10) }.mapRect(r)
        return r
    }
    private val exact = HashMap<Int, Triple<Design, Pair<Float, Float>, RectF>>()

    private fun drawFrame(c: Canvas, l: Layer) {
        val p = corners(l) ?: return
        val color = 0xFF5B4BB5.toInt()
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * dp; this.color = color }
        for (i in 0 until 4) c.drawLine(p[2 * i], p[2 * i + 1], p[(2 * i + 2) % 8], p[(2 * i + 3) % 8], line)
        val (hx, hy) = p[4] to p[5]
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = 0xFFFFFFFF.toInt() }
        c.drawCircle(hx, hy, 13 * dp, fill)
        fill.color = color
        c.drawCircle(hx, hy, 11 * dp, fill)
        // Dönme oku
        val arrow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2 * dp; strokeCap = Paint.Cap.ROUND; this.color = 0xFFFFFFFF.toInt() }
        val r = 5 * dp
        c.drawArc(hx - r, hy - r, hx + r, hy + r, -60f, 280f, false, arrow)
        c.drawLine(hx + r * .5f, hy - r * .87f, hx + r * .5f + 3 * dp, hy - r * .87f - 1.5f * dp, arrow)
        c.drawLine(hx + r * .5f, hy - r * .87f, hx + r * .5f, hy - r * .87f + 3.4f * dp, arrow)
    }

    // ---------- Dokunma ----------

    private enum class Mode { NONE, PAN, MOVE, HANDLE, PINCH_LAYER, PINCH_VIEW }
    private var mode = Mode.NONE
    private val moving get() = mode == Mode.MOVE || mode == Mode.HANDLE || mode == Mode.PINCH_LAYER
    private var start: Layer? = null
    private var hit = -1
    private var downX = 0f; private var downY = 0f
    private var lastX = 0f; private var lastY = 0f
    private var lastSpan = 0f
    private var startSpan = 1f; private var startTurn = 0f
    private var dragged = false
    private var snapped = false
    private var guides = emptyList<Guides.Line>()
    private var lastTap = 0L
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    private fun inside(l: Layer, x: Float, y: Float): Boolean {
        val (w, h) = half(l) ?: return false
        val p = floatArrayOf(x, y)
        val m = Matrix().apply { setRotate(l.angle); postTranslate(l.x * 10, l.y * 10); postConcat(view) }
        Matrix().also { m.invert(it) }.mapPoints(p)
        val gap = 10 * dp / scale()
        return abs(p[0]) <= w + gap && abs(p[1]) <= h + gap
    }

    /** Dokunulan katman: yazılar desenlerden, küçük desen büyükten önce gelir. */
    private fun at(x: Float, y: Float): Layer? {
        val here = composition?.layers.orEmpty().filter { it.visible && inside(it, x, y) }
        return here.firstOrNull { it.id == selected && it.text != null } ?: here.lastOrNull { it.text != null }
            ?: here.minByOrNull { half(it)!!.let { (w, h) -> w * h } }
    }

    private fun onHandle(x: Float, y: Float): Boolean {
        val p = corners(layer(selected)?.takeIf { it.visible } ?: return false) ?: return false
        return hypot(x - p[4], y - p[5]) < 24 * dp
    }

    private fun center(l: Layer) = floatArrayOf(l.x * 10, l.y * 10).also { view.mapPoints(it) }

    override fun performClick(): Boolean { super.performClick(); return true }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        parent.requestDisallowInterceptTouchEvent(true)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; lastX = e.x; lastY = e.y; dragged = false; guides = emptyList(); snapped = false
                val handle = onHandle(e.x, e.y)
                val top = if (handle) layer(selected) else at(e.x, e.y)
                hit = top?.id ?: -1
                // Seçili desen, üstünde yazı yoksa altındaki küçük desenden önce sürüklenir
                val l = if (top?.text == null) layer(selected)?.takeIf { it.visible && inside(it, e.x, e.y) } ?: top else top
                start = l
                mode = when {
                    handle -> Mode.HANDLE.also { begin(e.x - center(l!!)[0], e.y - center(l)[1]) }
                    // Desen ekranı kaplayabildiği için ancak seçiliyken sürüklenir
                    l != null && (l.text != null || l.id == selected) -> Mode.MOVE
                    else -> Mode.PAN
                }
            }
            MotionEvent.ACTION_POINTER_DOWN -> if (e.pointerCount == 2) {
                settle()
                dragged = true
                val s = layer(selected)
                val mx = (e.getX(0) + e.getX(1)) / 2; val my = (e.getY(0) + e.getY(1)) / 2
                mode = if (s != null && s.visible && (inside(s, mx, my) || inside(s, e.getX(0), e.getY(0)) || inside(s, e.getX(1), e.getY(1))))
                    Mode.PINCH_LAYER else Mode.PINCH_VIEW
                start = s
                begin(e.getX(1) - e.getX(0), e.getY(1) - e.getY(0))
                lastSpan = startSpan; lastX = mx; lastY = my
            }
            MotionEvent.ACTION_MOVE -> move(e)
            MotionEvent.ACTION_POINTER_UP -> if (e.pointerCount == 2) { settle(); mode = Mode.NONE }
            MotionEvent.ACTION_UP -> {
                if (!dragged) {
                    mode = Mode.NONE
                    performClick()
                    // Boş yere çift dokununca kasnak yeniden ortalanır
                    if (hit == -1) { if (e.eventTime - lastTap < ViewConfiguration.getDoubleTapTimeout()) fit(); lastTap = e.eventTime }
                    if (hit != -1 && hit == selected && layer(hit)?.text != null) onEdit(hit) else if (hit != selected) onSelect(hit)
                } else settle()
                mode = Mode.NONE
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> { settle(); mode = Mode.NONE; invalidate() }
        }
        return true
    }

    private fun box(r: RectF) = Guides.Box(r.left, r.top, r.right, r.bottom)

    private fun begin(dx: Float, dy: Float) {
        startSpan = max(hypot(dx, dy), 1f)
        startTurn = Math.toDegrees(atan2(dy, dx).toDouble()).toFloat()
    }

    private fun move(e: MotionEvent) {
        if (!dragged) {
            if (hypot(e.x - downX, e.y - downY) < slop) return
            dragged = true
            if (mode == Mode.MOVE && start!!.id != selected) onSelect(start!!.id)
        }
        val s = start
        when (mode) {
            Mode.PAN -> pan(e.x, e.y)
            Mode.MOVE -> if (s != null) {
                val k = 10 * scale()
                val x = s.x + (e.x - downX) / k; val y = s.y + (e.y - downY) / k
                val to = s.copy(x = x, y = y)
                val snap = bounds(to)?.let { b ->
                    Guides.snap(box(b), composition!!.layers.filter { it.visible && it.id != s.id }.mapNotNull(::bounds).map(::box), box(hoopRect()), 6 * dp / scale())
                }
                // Yeni bir hizaya oturunca titreşir
                if (snap != null && snap.lines.isNotEmpty() && snap.lines.size != guides.size) snapped = false
                guides = snap?.lines.orEmpty()
                change(if (snap == null) to else to.copy(x = x + snap.dx / 10, y = y + snap.dy / 10), guides.isNotEmpty())
            }
            Mode.HANDLE -> if (s != null) center(s).let { turn(s, e.x - it[0], e.y - it[1]) }
            Mode.PINCH_LAYER -> if (s != null && e.pointerCount > 1) turn(s, e.getX(1) - e.getX(0), e.getY(1) - e.getY(0))
            Mode.PINCH_VIEW -> if (e.pointerCount > 1) {
                val span = max(hypot(e.getX(1) - e.getX(0), e.getY(1) - e.getY(0)), 1f)
                val x = (e.getX(0) + e.getX(1)) / 2; val y = (e.getY(0) + e.getY(1)) / 2
                val f = (scale() * span / lastSpan).coerceIn(fitScale * 0.8f, fitScale * 12) / scale()
                view.postScale(f, f, x, y)
                lastSpan = span
                pan(x, y)
            }
            Mode.NONE -> {}
        }
    }

    private fun pan(x: Float, y: Float) {
        view.postTranslate(x - lastX, y - lastY)
        lastX = x; lastY = y
        // Kasnak ekrandan bütünüyle çıkmasın
        val r = hoopRect(); view.mapRect(r)
        val m = 60 * dp
        view.postTranslate(if (r.right < m) m - r.right else if (r.left > width - m) width - m - r.left else 0f,
            if (r.bottom < m) m - r.bottom else if (r.top > height - m) height - m - r.top else 0f)
        invalidate()
    }

    private fun turn(s: Layer, dx: Float, dy: Float) {
        val angle = (s.angle + Math.toDegrees(atan2(dy, dx).toDouble()).toFloat() - startTurn).mod(360f)
        val near = ((angle / 45).roundToInt() * 45f)
        val snap = abs(angle - near) < 3
        val size = (s.size * hypot(dx, dy) / startSpan).coerceIn(range(s))
        change(s.copy(angle = if (snap) near.mod(360f) else angle, size = size), snap)
    }

    private fun change(l: Layer, snap: Boolean) {
        if (snap && !snapped) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        snapped = snap
        onChange(l, false)
        invalidate()
    }

    /** Hareket bitti: boy ve açı yuvarlanır, dikişler yeniden hazırlanır. */
    private fun settle() {
        if (!dragged) return
        if (moving) layer(selected)?.let { l ->
            mode = Mode.NONE
            onChange(l.copy(size = if (l.text == null) l.size.roundToInt().toFloat() else (l.size * 2).roundToInt() / 2f, angle = l.angle.roundToInt().toFloat().mod(360f)), true)
        } else refresh()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = fit()

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (executor.isShutdown) executor = Executors.newSingleThreadExecutor()
    }

    override fun onDetachedFromWindow() {
        job++
        removeCallbacks(render)
        executor.shutdown()
        super.onDetachedFromWindow()
    }

    companion object {
        /** Yazıda mm, desende yüzde */
        fun range(l: Layer) = if (l.text == null) 25f..300f else 6f..120f
        private const val GUIDE = 0xFFE91E63.toInt()
        private const val MAX_BITMAP = 2400f
    }
}
