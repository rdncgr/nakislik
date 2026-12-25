package com.vp3viewer.app

import android.app.Activity
import android.net.Uri
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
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

    /** @param parent kategorinin içinde duracağı üst kategori */
    fun askName(title: String, current: String?, parent: String?, done: (String) -> Unit) =
        ask(title, current, "Örneğin: Çiçekler", "", { store.problemWith(it, current, parent) }, done = done)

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

    /** Yeni VP3 dosyasının adını sorar; [done] uzantılı adı alır. */
    fun askFileName(start: String, done: (String) -> Unit) = ask("Yeni desenin adı", start, "", ".vp3", { n ->
        try { FileOps.renamed(File(activity.cacheDir, "x.vp3"), n); null } catch (e: Exception) { e.message }
    }) { name ->
        // Sıradaki pencere, bu pencere ve klavye kapandıktan sonra açılsın; klavye listeyi sıkıştırmasın
        activity.window.decorView.post { if (!activity.isDestroyed) done("$name.vp3") }
    }

    private fun ask(title: String, current: String?, example: String, suffix: String, check: (String) -> String?, below: View? = null, done: (String) -> Unit) {
        val input = EditText(activity).apply {
            setText(current); setSelection(text.length); isSingleLine = true; hint = example
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        val pad = (20 * activity.resources.displayMetrics.density).toInt()
        val d = MaterialAlertDialogBuilder(activity).setTitle(title)
            .setView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(pad, pad / 2, pad, 0)
                addView(LinearLayout(activity).apply {
                    addView(input, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                    if (suffix.isNotEmpty()) addView(TextView(activity).apply { text = suffix; textSize = 16f })
                })
                // Yer daralınca (klavye) bu bölüm küçülür ve kaydırılır
                if (below != null) addView(below, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            })
            .setPositiveButton("Kaydet", null).setNegativeButton("Vazgeç", null).create()
        d.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        d.show()
        input.requestFocus()
        d.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            val name = input.text.toString().trim()
            val problem = check(name)
            if (problem != null) { input.error = problem; return@setOnClickListener }
            try {
                done(name)
                activity.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(input.windowToken, 0)
                d.dismiss()
            } catch (e: Exception) { input.error = e.message }
        }
    }

    /** Mevcut kategorileri de gösterir; yenisi en üste ya da seçilenin içine açılır. [done] yeni kategorinin yolunu alır. */
    fun create(parent: String? = null, done: (String) -> Unit) {
        val places = listOf<String?>(null) + tree()
        var place = parent
        val list = if (places.size == 1) null else LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(activity).apply { text = "Nerede oluşturulsun?"; textSize = 14f; setPadding(0, paddingTop + 16, 0, 0) })
            val group = RadioGroup(activity)
            for (p in places) group.addView(RadioButton(activity).apply {
                id = View.generateViewId()
                text = p?.shownPath ?: "Ana kategoriler (en üst)"
                textSize = 16f
                setOnClickListener { place = p }
            }, RadioGroup.LayoutParams.MATCH_PARENT, RadioGroup.LayoutParams.WRAP_CONTENT)
            val at = places.indexOf(parent).coerceAtLeast(0)
            group.check(group.getChildAt(at).id)
            addView(ScrollView(activity).apply {
                addView(group)
                isScrollbarFadingEnabled = false
                post { scrollTo(0, group.getChildAt(at).top) }
            })
        }
        ask("Yeni kategori", null, "Örneğin: Çiçekler", "", { store.problemWith(it, null, place) }, list) {
            val path = place.child(it)
            store.create(path); done(path)
        }
    }

    /** Kategorileri ağaç sırasıyla verir: her kategori üst kategorisinin hemen altında. */
    private fun tree(parent: String? = null): List<String> {
        val collator = Collator.getInstance(Locale("tr"))
        return store.children(parent).sortedWith { a, b -> collator.compare(a.leaf, b.leaf) }.flatMap { listOf(it) + tree(it) }
    }

    /** Kategori seçtirir (ya da yeni oluşturur) ve desenleri ekler. */
    fun choose(files: List<Pair<Uri, String>>, done: () -> Unit) {
        if (files.isNotEmpty()) pick { add(it, files, done) }
    }

    /** Var olan ya da yeni bir kategori seçtirir. */
    fun pick(done: (String) -> Unit) {
        val names = tree()
        if (names.isEmpty()) { create(null, done); return }
        MaterialAlertDialogBuilder(activity).setTitle("Hangi kategoriye?")
            .setItems((names.map { it.shownPath } + "+ Yeni kategori…").toTypedArray()) { _, i ->
                if (i < names.size) done(names[i]) else create(null, done)
            }.setNegativeButton("Vazgeç", null).show()
    }

    /** Kategorileri başka bir kategorinin içine ya da en üste taşır. */
    fun move(categories: List<String>, done: () -> Unit) {
        val targets = listOf<String?>(null) + tree().filter { t -> categories.none { t == it || t.startsWith("$it/") } }
        MaterialAlertDialogBuilder(activity).setTitle("Nereye taşınsın?")
            .setItems(targets.map { it?.shownPath ?: "Ana kategoriler (en üst)" }.toTypedArray()) { _, i ->
                val failed = categories.mapNotNull { from ->
                    val to = targets[i].child(from.leaf)
                    if (from == to) null else try {
                        store.rename(from, to); Drive.state(activity).renameCategory(from, to); null
                    } catch (e: Exception) { "${from.leaf}: ${e.message}" }
                }
                Drive.schedule(activity)
                if (failed.isNotEmpty()) MaterialAlertDialogBuilder(activity)
                    .setMessage("Taşınamayanlar:\n" + failed.joinToString("\n")).setPositiveButton("Tamam", null).show()
                done()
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
                val text = "\"${category.leaf}\" kategorisine $added desen eklendi." +
                    if (same > 0) " $same desen zaten vardı." else ""
                if (failed.isEmpty()) Toast.makeText(activity, text, Toast.LENGTH_LONG).show()
                else MaterialAlertDialogBuilder(activity).setMessage(text + "\n\nEklenemeyenler:\n" + failed.joinToString("\n"))
                    .setPositiveButton("Tamam", null).show()
                done()
            }
        }
    }
}
