package com.rdncgr.nakislik

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min

/**
 * Deseni kumaş ve kasnak üzerinde gösterir. Hareket sırasında eldeki görüntü kaydırılır,
 * hareket bitince görünen alan ekran çözünürlüğünde yeniden çizilir; böylece yakınlaşınca bulanıklaşmaz.
 */
class DesignView(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    var design: Design? = null
        set(v) { field = v; playback = v?.let(::Playback); fit() }
    var fabric = Fabric.WHITE
        set(v) { field = v; invalidate() }
    var hoop: Hoop? = null
        set(v) { field = v; fit() }

    var playback: Playback? = null
        private set
    /** Dikişin ilk kaç noktası gösteriliyor; oynatma dışında hepsi */
    var limit = Int.MAX_VALUE
        set(v) { field = v; invalidate() }
    /** Eldeki görüntüde çizilmiş nokta sayısı */
    private var drawn = 0
    private var rendering = false

    /** Desen birimi → ekran pikseli */
    private val view = Matrix()
    private var fitScale = 1f
    private var bitmap: Bitmap? = null
    private val bitmapMatrix = Matrix()
    private var executor = Executors.newSingleThreadExecutor()
    @Volatile private var job = 0
    private val dp = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val rerender = Runnable { render() }

    private val scaler = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            zoom(d.scaleFactor, d.focusX, d.focusY)
            return true
        }
    })
    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            view.postTranslate(-dx, -dy)
            changed()
            return true
        }
        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (scale() > fitScale * 1.05f) fit() else zoom(3f, e.x, e.y)
            return true
        }
    })

    private fun scale() = view.mapRadius(1f)

    private fun zoom(factor: Float, x: Float, y: Float) {
        val target = (scale() * factor).coerceIn(fitScale * 0.8f, max(fitScale * 2, 6f * dp))
        val f = target / scale()
        view.postScale(f, f, x, y)
        changed()
    }

    private fun changed() {
        clampPan()
        invalidate()
        removeCallbacks(rerender)
        postDelayed(rerender, 120)
    }

    /** İçerik ekranın dışında tamamen kaybolmasın. */
    private fun clampPan() {
        val r = content() ?: return
        view.mapRect(r)
        val m = 60 * dp
        val dx = if (r.right < m) m - r.right else if (r.left > width - m) width - m - r.left else 0f
        val dy = if (r.bottom < m) m - r.bottom else if (r.top > height - m) height - m - r.top else 0f
        view.postTranslate(dx, dy)
    }

    private fun hoopRect(): RectF? {
        val d = design ?: return null
        val h = hoop ?: return null
        val turned = h.fit(d.widthMm, d.heightMm) == Hoop.Fit.ROTATED
        val w = (if (turned) h.h else h.w) * 5f
        val t = (if (turned) h.w else h.h) * 5f
        return RectF(d.centerX - w, d.centerY - t, d.centerX + w, d.centerY + t)
    }

    private fun content(): RectF? {
        val d = design ?: return null
        val r = RectF(d.minX, d.minY, d.maxX, d.maxY)
        hoopRect()?.let { r.union(it) }
        return r
    }

    private fun fit() {
        val r = content() ?: return
        if (width == 0 || height == 0) return
        val pad = 24 * dp
        fitScale = min((width - 2 * pad) / max(r.width(), 1f), (height - 2 * pad) / max(r.height(), 1f))
        view.setTranslate(-r.centerX(), -r.centerY())
        view.postScale(fitScale, fitScale)
        view.postTranslate(width / 2f, height / 2f)
        removeCallbacks(rerender)
        render()
        invalidate()
    }

    private fun render() {
        val d = design ?: return
        if (width == 0 || height == 0 || executor.isShutdown) return
        val id = ++job
        val m = Matrix(view)
        val s = scale()
        val w = width
        val h = height
        val to = limit
        rendering = true
        executor.execute {
            if (id != job) return@execute
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val inv = Matrix()
            m.invert(inv)
            val visible = RectF(0f, 0f, w.toFloat(), h.toFloat())
            inv.mapRect(visible)
            c.concat(m)
            Renderer.draw(c, d, s, visible, to = to) { id != job }
            post {
                if (id != job) return@post
                bitmap = bmp
                bitmapMatrix.set(m)
                drawn = to
                rendering = false
                invalidate()
            }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = fit()

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (executor.isShutdown) executor = Executors.newSingleThreadExecutor()
    }

    override fun onDetachedFromWindow() {
        job++
        removeCallbacks(rerender)
        executor.shutdown()
        super.onDetachedFromWindow()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        parent.requestDisallowInterceptTouchEvent(true)
        scaler.onTouchEvent(e)
        gestures.onTouchEvent(e)
        return true
    }

    override fun onDraw(c: Canvas) {
        c.drawColor(fabric.color)
        val d = design ?: return
        drawHoop(c, d)
        val b = bitmap ?: return
        if (drawn < limit) extend(b, d) else if (drawn > limit && !rendering) render()
        val m = Matrix()
        bitmapMatrix.invert(m)
        m.postConcat(view)
        paint.color = 0xFF000000.toInt()
        c.drawBitmap(b, m, paint)
        val p = playback
        if (p != null && limit < p.total) drawNeedle(c, p)
    }

    /** Oynatırken yalnızca yeni dikişleri eldeki görüntüye ekler. */
    private fun extend(b: Bitmap, d: Design) {
        val inv = Matrix()
        bitmapMatrix.invert(inv)
        val visible = RectF(0f, 0f, b.width.toFloat(), b.height.toFloat())
        inv.mapRect(visible)
        val c = Canvas(b)
        c.concat(bitmapMatrix)
        Renderer.draw(c, d, bitmapMatrix.mapRadius(1f), visible, drawn, limit)
        drawn = limit
    }

    private fun drawNeedle(c: Canvas, p: Playback) {
        val (x, y) = p.point(limit)
        val at = floatArrayOf(x, y)
        view.mapPoints(at)
        val ink = Paint(Paint.ANTI_ALIAS_FLAG)
        ink.color = 0xFFFFFFFF.toInt(); c.drawCircle(at[0], at[1], 6 * dp, ink)
        ink.color = 0xFF5B4BB5.toInt(); c.drawCircle(at[0], at[1], 4 * dp, ink)
    }

    private fun drawHoop(c: Canvas, d: Design) {
        val h = hoop ?: return
        val r = hoopRect() ?: return
        view.mapRect(r)
        val ok = h.fit(d.widthMm, d.heightMm) != Hoop.Fit.NO
        val ink = if (fabric.isDark) 0xFFFFFF else 0x000000
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        // Merkez çizgileri
        line.color = (0x30 shl 24) or ink
        line.strokeWidth = dp
        line.pathEffect = DashPathEffect(floatArrayOf(6 * dp, 6 * dp), 0f)
        c.drawLine(r.centerX(), r.top, r.centerX(), r.bottom, line)
        c.drawLine(r.left, r.centerY(), r.right, r.centerY(), line)
        // Dikiş alanı sınırı
        line.pathEffect = null
        line.strokeWidth = 2.5f * dp
        line.color = if (ok) (0x90 shl 24) or ink else 0xFFE53935.toInt()
        c.drawRoundRect(r, 10 * dp, 10 * dp, line)
    }
}
