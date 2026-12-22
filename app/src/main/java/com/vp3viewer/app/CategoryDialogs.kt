package com.vp3viewer.app

import android.app.Activity
import android.net.Uri
import android.text.InputType
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.text.Collator
import java.util.Locale
import kotlin.concurrent.thread

/** Kategori adı sorma ve desenleri kategoriye ekleme pencereleri. */
class CategoryDialogs(private val activity: Activity) {
    private val store get() = Drive.store(activity)

    fun askName(title: String, current: String?, done: (String) -> Unit) {
        val input = EditText(activity).apply {
            setText(current); setSelection(text.length); isSingleLine = true; hint = "Örneğin: Çiçekler"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        val pad = (20 * activity.resources.displayMetrics.density).toInt()
        val d = MaterialAlertDialogBuilder(activity).setTitle(title)
            .setView(FrameLayout(activity).apply { setPadding(pad, pad / 2, pad, 0); addView(input) })
            .setPositiveButton("Kaydet", null).setNegativeButton("Vazgeç", null).create()
        d.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        d.show()
        input.requestFocus()
        d.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            val name = input.text.toString().trim()
            val problem = store.problemWith(name, current)
            if (problem != null) { input.error = problem; return@setOnClickListener }
            try { done(name); d.dismiss() } catch (e: Exception) { input.error = e.message }
        }
    }

    fun create(done: (String) -> Unit) = askName("Yeni kategori", null) { store.create(it); done(it) }

    /** Kategori seçtirir (ya da yeni oluşturur) ve desenleri ekler. */
    fun choose(files: List<Pair<Uri, String>>, done: () -> Unit) {
        if (files.isNotEmpty()) pick { add(it, files, done) }
    }

    /** Var olan ya da yeni bir kategori seçtirir. */
    fun pick(done: (String) -> Unit) {
        val names = store.list().sortedWith(Collator.getInstance(Locale("tr")))
        if (names.isEmpty()) { create(done); return }
        MaterialAlertDialogBuilder(activity).setTitle("Hangi kategoriye?")
            .setItems((names + "+ Yeni kategori…").toTypedArray()) { _, i ->
                if (i < names.size) done(names[i]) else create(done)
            }.setNegativeButton("Vazgeç", null).show()
    }

    fun add(category: String, files: List<Pair<Uri, String>>, done: () -> Unit) {
        val dialog = MaterialAlertDialogBuilder(activity).setTitle("Ekleniyor").setMessage("0 / ${files.size}").setCancelable(false).show()
        thread {
            var added = 0
            var same = 0
            val failed = ArrayList<String>()
            for ((i, f) in files.withIndex()) {
                activity.runOnUiThread { dialog.setMessage("${i + 1} / ${files.size}\n${f.second}") }
                try {
                    if (!Formats.isEmbroidery(f.second)) throw FormatException("nakış dosyası değil")
                    when (store.add(category, f.second, Library.readBytes(activity, f.first))) {
                        CategoryStore.Added.NEW -> added++
                        CategoryStore.Added.ALREADY_THERE -> same++
                    }
                } catch (e: Exception) {
                    failed.add(f.second + ": " + (e.message ?: "okunamadı"))
                }
            }
            if (added > 0) Drive.schedule(activity.applicationContext)
            activity.runOnUiThread {
                if (activity.isDestroyed) return@runOnUiThread
                dialog.dismiss()
                val text = "\"$category\" kategorisine $added desen eklendi." +
                    if (same > 0) " $same desen zaten vardı." else ""
                if (failed.isEmpty()) Toast.makeText(activity, text, Toast.LENGTH_LONG).show()
                else MaterialAlertDialogBuilder(activity).setMessage(text + "\n\nEklenemeyenler:\n" + failed.joinToString("\n"))
                    .setPositiveButton("Tamam", null).show()
                done()
            }
        }
    }
}
