package com.vp3viewer.app

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.IOException
import kotlin.concurrent.thread

/** @param notes motorun uyarıları (İngilizce, bkz. [Composer.advice]) */
class Stitched(val design: Design, val notes: String)

/**
 * Yazıyı saten dikişe çevirir. İşi ZigZag'in motoru (WebAssembly) görünmeyen bir WebView içinde yapar;
 * sayfa ve motor uygulamanın içindedir, internete çıkılmaz. Bütün çağrılar ana iş parçacığındandır.
 */
class Letters(private val context: Context) {
    private class Job(val layer: Layer, val done: (Result<Stitched>) -> Unit)

    private val main = Handler(Looper.getMainLooper())
    private val cache = HashMap<String, Stitched>()
    private val queue = ArrayDeque<Job>()
    private var current: Job? = null
    private var id = 0
    private var web: WebView? = null
    private var ready = false
    private val late = Runnable { fail(if (ready) "Yazı hazırlanamadı: işlem çok uzun sürdü." else OLD) }

    fun cached(l: Layer) = cache[l.key]

    /** Aynı katman için bekleyen eski istek düşer. */
    fun sew(layer: Layer, done: (Result<Stitched>) -> Unit) {
        cache[layer.key]?.let { cancel(layer.id); done(Result.success(it)); return }
        cancel(layer.id)
        queue.add(Job(layer, done))
        next()
    }

    fun cancel(layerId: Int) { queue.removeAll { it.layer.id == layerId } }

    fun close() { queue.clear(); current = null; stop() }

    private fun next() {
        if (current != null) return
        val job = queue.firstOrNull() ?: return
        if (web == null) start()
        if (!ready) return
        queue.removeFirst()
        current = job
        id++
        val l = job.layer
        val q = JSONObject().put("text", l.text).put("font", l.font).put("size", l.size.toDouble())
        main.postDelayed(late, SEW_MS)
        web!!.evaluateJavascript("sew($id, $q)", null)
    }

    private fun finish(result: Result<Stitched>) {
        main.removeCallbacks(late)
        val job = current ?: return
        current = null
        result.onSuccess { if (cache.size > 60) cache.clear(); cache[job.layer.key] = it }
        job.done(result)
        next()
    }

    private fun fail(message: String) {
        // Motor çöktüyse sonraki yazı yeni sayfada denenir
        val waiting = if (ready) emptyList() else queue.toList()
        stop()
        if (current != null) finish(Result.failure(IOException(message)))
        queue.removeAll(waiting)
        for (j in waiting) j.done(Result.failure(IOException(message)))
    }

    private fun stop() {
        main.removeCallbacks(late)
        web?.destroy()
        web = null
        ready = false
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun start() {
        val w = try { WebView(context) } catch (e: Exception) { main.post { fail(OLD) }; return }
        web = w
        w.settings.apply { javaScriptEnabled = true; allowFileAccess = false; allowContentAccess = false }
        w.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest) = asset(r.url.toString())
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = true
            override fun onRenderProcessGone(v: WebView, d: RenderProcessGoneDetail): Boolean {
                if (web === v) fail("Yazı hazırlanamadı: telefonun belleği yetmedi. Daha kısa ya da küçük bir yazı deneyin.")
                return true
            }
        }
        w.addJavascriptInterface(Bridge(w), "Out")
        main.postDelayed(late, LOAD_MS)
        w.loadUrl(ORIGIN + "zigzag/engine.html")
    }

    /** Yalnızca uygulamanın içindeki dosyalar verilir; başka her adres boş döner. */
    private fun asset(url: String): WebResourceResponse {
        val path = url.removePrefix(ORIGIN)
        if (path.startsWith("font?")) try {
            Fonts.find(context, Uri.decode(path.removePrefix("font?")))?.let { return WebResourceResponse("font/ttf", null, it.open(context)) }
        } catch (_: IOException) {}
        val type = when (path.substringAfterLast('.')) {
            "html" -> "text/html"; "js" -> "text/javascript"; "wasm" -> "application/wasm"; else -> null
        }
        if (path != url && type != null) try {
            return WebResourceResponse(type, if (type.startsWith("text")) "utf-8" else null, context.assets.open(path))
        } catch (_: IOException) {}
        return WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
    }

    /** Sayfadan gelen yanıtlar; WebView'in kendi iş parçacığında çağrılır. */
    private inner class Bridge(private val owner: WebView) {
        private fun onMain(f: () -> Unit) { main.post { if (web === owner) f() } }

        @JavascriptInterface fun ready() = onMain { main.removeCallbacks(late); ready = true; next() }

        @JavascriptInterface fun done(job: Int, data: String, notes: String) {
            thread {
                val r = runCatching { Stitched(Formats.read("yazi.vp3", Base64.decode(data, Base64.DEFAULT)), notes) }
                onMain { if (job == id) finish(r) }
            }
        }

        @JavascriptInterface fun failed(job: Int, message: String) = onMain {
            if (job < 0) fail(OLD) else if (job == id) fail("Yazı hazırlanamadı: $message")
        }
    }

    private companion object {
        const val ORIGIN = "https://appassets.androidplatform.net/"
        const val LOAD_MS = 30_000L
        const val SEW_MS = 90_000L
        const val OLD = "Yazı motoru bu telefonda başlatılamadı. Play Store'dan \"Android System WebView\" ve Chrome'u güncelleyip yeniden deneyin."
    }
}
