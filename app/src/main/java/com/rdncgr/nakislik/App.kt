package com.rdncgr.nakislik

import android.app.Application
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Text.init(this)
    }
}

/**
 * Android 15 ve sonrası uygulamayı durum ve gezinme çubuklarının altına kadar çizer; içerik onların altında kalmasın.
 * @param bottom false ise alt boşluğu ekrandaki alt menü kendisi bırakır
 */
fun AppCompatActivity.fitScreen(bottom: Boolean = true) {
    val root = findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
    ViewCompat.setOnApplyWindowInsetsListener(root) { v, all ->
        val bars = all.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        val keyboard = all.getInsets(WindowInsetsCompat.Type.ime()).bottom
        v.setPadding(bars.left, bars.top, bars.right, if (bottom) maxOf(bars.bottom, keyboard) else 0)
        if (bottom) WindowInsetsCompat.CONSUMED
        else WindowInsetsCompat.Builder(all).setInsets(WindowInsetsCompat.Type.systemBars(), Insets.of(0, 0, 0, bars.bottom)).build()
    }
}
