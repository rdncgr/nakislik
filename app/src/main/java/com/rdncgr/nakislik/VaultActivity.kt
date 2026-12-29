package com.rdncgr.nakislik

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.addCallback
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Pfaff'ın CREATIVATE Vault sitesini açar; makine deseni oradan WiFi ile alır.
 * Hizmetin koşulları otomatik erişimi yasakladığı için sayfada hiçbir şeye kendisi basmaz ve sayfaya kod
 * eklemez: girişi ve göndermeyi kullanıcı yapar. Uygulama yalnızca sayfa dosya istediğinde seçili desenleri verir.
 */
class VaultActivity : AppCompatActivity() {
    companion object {
        const val EXTRA_FILES = "files"
        private const val HOME = "https://vault.mysewnet.com/"
        private const val REQ_FILE = 1
        private const val MENU_RELOAD = 1
        private const val MENU_BROWSER = 2
        private const val MENU_FORGET = 3
    }

    private lateinit var web: WebView
    private var pending: ValueCallback<Array<Uri>>? = null

    @Suppress("DEPRECATION")
    private val files: List<Uri> get() = intent.getParcelableArrayListExtra<Uri>(EXTRA_FILES).orEmpty()

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_vault)
        fitScreen()
        setSupportActionBar(findViewById(R.id.toolbar))
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        title = tr(R.string.send_to_machine)
        val what = files.singleOrNull()?.lastPathSegment?.substringAfterLast('/')?.let { "\"$it\"" } ?: designs(files.size)
        findViewById<TextView>(R.id.help).text =
            tr(R.string.ready_this_page_is_pfaffs_and, what)
        val progress = findViewById<ProgressBar>(R.id.progress)
        web = findViewById(R.id.web)
        onBackPressedDispatcher.addCallback(this) { if (web.canGoBack()) web.goBack() else finish() }
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            builtInZoomControls = true
            displayZoomControls = false
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                if (r.url.scheme == "https") return false
                if (r.url.scheme == "http" || r.url.scheme == "mailto") outside(r.url)
                return true
            }
            override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) {
                if (r.isForMainFrame) message(tr(R.string.couldnt_open_the_page_check_your))
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(v: WebView, value: Int) {
                progress.progress = value
                progress.visibility = if (value < 100) View.VISIBLE else View.INVISIBLE
            }
            override fun onShowFileChooser(v: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                pending?.onReceiveValue(null)
                pending = callback
                give(params)
                return true
            }
        }
        if (savedInstanceState == null) web.loadUrl(HOME) else web.restoreState(savedInstanceState)
    }

    /** Sayfa dosya istedi: seçili desenleri ver. */
    private fun give(params: WebChromeClient.FileChooserParams) {
        val many = params.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE
        when {
            files.size == 1 || many && files.isNotEmpty() -> {
                answer(files.toTypedArray())
                Toast.makeText(this, if (files.size == 1) tr(R.string.design_selected) else tr(R.string.selected_2, designs(files.size)), Toast.LENGTH_SHORT).show()
            }
            files.isNotEmpty() -> MaterialAlertDialogBuilder(this).setTitle(tr(R.string.which_design))
                .setItems(files.map { it.lastPathSegment?.substringAfterLast('/') ?: "desen" }.toTypedArray()) { _, i -> answer(arrayOf(files[i])) }
                .setOnCancelListener { answer(null) }.show()
            else -> try { // uygulama kapanıp açıldıysa liste boş olabilir
                @Suppress("DEPRECATION") startActivityForResult(params.createIntent(), REQ_FILE)
            } catch (_: ActivityNotFoundException) { answer(null) }
        }
    }

    private fun answer(uris: Array<Uri>?) { pending?.onReceiveValue(uris); pending = null }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_FILE) answer(WebChromeClient.FileChooserParams.parseResult(resultCode, data))
    }

    private fun outside(uri: Uri) {
        try { startActivity(Intent(Intent.ACTION_VIEW, uri)) } catch (_: ActivityNotFoundException) {}
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(0, MENU_RELOAD, 0, tr(R.string.refresh))
        menu.add(0, MENU_BROWSER, 0, tr(R.string.open_in_browser))
        menu.add(0, MENU_FORGET, 0, tr(R.string.forget_the_sign_in_on_this))
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            android.R.id.home -> finish()
            MENU_RELOAD -> if (web.url?.startsWith("https") == true) web.reload() else web.loadUrl(HOME)
            MENU_BROWSER -> outside(Uri.parse(HOME))
            MENU_FORGET -> CookieManager.getInstance().removeAllCookies {
                WebStorage.getInstance().deleteAllData()
                web.clearCache(true)
                web.clearHistory()
                web.loadUrl(HOME)
            }
            else -> return super.onOptionsItemSelected(item)
        }
        return true
    }

    override fun onPause() { super.onPause(); CookieManager.getInstance().flush() }

    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); web.saveState(outState) }

    override fun onDestroy() {
        answer(null)
        web.destroy()
        super.onDestroy()
    }

    private fun message(text: String) {
        if (!isFinishing) MaterialAlertDialogBuilder(this).setMessage(text).setPositiveButton(tr(R.string.ok), null).show()
    }
}
