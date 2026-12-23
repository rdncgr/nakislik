package com.vp3viewer.app

import android.app.Activity
import android.net.Uri
import android.text.InputType
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File
import java.text.Collator
import java.util.Locale
import kotlin.concurrent.thread

/** Kategori adı sorma ve desenleri kategoriye ekleme pencereleri. */
class CategoryDialogs(private val activity: Activity) {
    private val store get() = Drive.store(activity)

    fun askName(title: String, current: String?, done: (String) -> Unit) =
        ask(title, current, "Örneğin: Çiçekler", "", { store.problemWith(it, current) }, done)

    /** Desenin adını sorup değiştirir; uzantı aynı kalır. @param category desen bir kategorideyse kategorinin adı */
    fun renameDesign(file: File, category: String?, done: (File) -> Unit) {
        val dot = file.name.lastIndexOf('.').takeIf { it > 0 } ?: file.name.length
        ask("Desenin adı", file.name.substring(0, dot), "", file.name.substring(dot), { null }) { base ->
            val to = FileOps.rename(file, base)
            if (category != null && to.name != file.name) {
                Drive.state(activity).renamed(category, file.name, to)
                Drive.schedule(activity)
            }
            done(to)
        }
    }

    private fun ask(title: String, current: String?, example: String, suffix: String, check: (String) -> String?, done: (String) -> Unit) {
        val input = EditText(activity).apply {
            setText(current); setSelection(text.length); isSingleLine = true; hint = example
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        val pad = (20 * activity.resources.displayMetrics.density).toInt()
        val d = MaterialAlertDialogBuilder(activity).setTitle(title)
            .setView(LinearLayout(activity).apply {
                setPadding(pad, pad / 2, pad, 0)
                addView(input, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                if (suffix.isNotEmpty()) addView(TextView(activity).apply { text = suffix; textSize = 16f })
            })
            .setPositiveButton("Kaydet", null).setNegativeButton("Vazgeç", null).create()
        d.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        d.show()
        input.requestFocus()
        d.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            val name = input.text.toString().trim()
            val problem = check(name)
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
