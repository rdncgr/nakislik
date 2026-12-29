package com.rdncgr.nakislik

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
        ask(title, current, tr(R.string.for_example_flowers), "", { store.problemWith(it, current, parent) }, done = done)

    /** Desenin adını sorup değiştirir; uzantı aynı kalır. @param category desen bir kategorideyse kategorinin adı */
    fun renameDesign(file: File, category: String?, done: (File) -> Unit) {
        val dot = file.name.lastIndexOf('.').takeIf { it > 0 } ?: file.name.length
        ask(tr(R.string.design_name), file.name.substring(0, dot), "", file.name.substring(dot), { null }) { base ->
            val to = FileOps.rename(file, base)
            if (category != null && to.name != file.name) {
                Drive.state(activity).renamed(category, file.name, to)
                Drive.schedule(activity)
            }
            done(to)
        }
    }

    /** Yeni VP3 dosyasının adını sorar; [done] uzantılı adı alır. */
    fun askFileName(start: String, done: (String) -> Unit) = ask(tr(R.string.name_of_the_new_design), start, "", ".vp3", { n ->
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
            .setPositiveButton(tr(R.string.save), null).setNegativeButton(tr(R.string.cancel), null).create()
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
        // İçinde bulunulan kategori en başta; uzun listede seçili satır gözden kaçmasın
        val places = (listOf(parent, null) + tree()).distinct()
        var place = parent
        val list = if (places.size == 1) null else LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(activity).apply { text = tr(R.string.where_should_it_be_created); textSize = 14f; setPadding(0, paddingTop + 16, 0, 0) })
            val group = RadioGroup(activity)
            for (p in places) group.addView(RadioButton(activity).apply {
                id = View.generateViewId()
                text = p?.shownPath ?: tr(R.string.main_categories_top_level)
                textSize = 16f
                setOnClickListener { place = p }
            }, RadioGroup.LayoutParams.MATCH_PARENT, RadioGroup.LayoutParams.WRAP_CONTENT)
            group.check(group.getChildAt(0).id)
            addView(ScrollView(activity).apply {
                addView(group)
                isScrollbarFadingEnabled = false
            })
        }
        ask(tr(R.string.new_category), null, tr(R.string.for_example_flowers), "", { store.problemWith(it, null, place) }, list) {
            val path = place.child(it)
            store.create(path); done(path)
        }
    }

    /** Kategorileri ağaç sırasıyla verir: her kategori üst kategorisinin hemen altında. */
    private fun tree(parent: String? = null): List<String> {
        val collator = Collator.getInstance(Text.locale)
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
        MaterialAlertDialogBuilder(activity).setTitle(tr(R.string.which_category))
            .setItems((names.map { it.shownPath } + tr(R.string.new_category_2)).toTypedArray()) { _, i ->
                if (i < names.size) done(names[i]) else create(null, done)
            }.setNegativeButton(tr(R.string.cancel), null).show()
    }

    /** Kategorileri başka bir kategorinin içine ya da en üste taşır. */
    fun move(categories: List<String>, done: () -> Unit) {
        val targets = listOf<String?>(null) + tree().filter { t -> categories.none { t == it || t.startsWith("$it/") } }
        MaterialAlertDialogBuilder(activity).setTitle(tr(R.string.move_to_where))
            .setItems(targets.map { it?.shownPath ?: tr(R.string.main_categories_top_level) }.toTypedArray()) { _, i ->
                val failed = categories.mapNotNull { from ->
                    val to = targets[i].child(from.leaf)
                    if (from == to) null else try {
                        store.rename(from, to); Drive.state(activity).renameCategory(from, to); null
                    } catch (e: Exception) { "${from.leaf}: ${e.message}" }
                }
                Drive.schedule(activity)
                if (failed.isNotEmpty()) MaterialAlertDialogBuilder(activity)
                    .setMessage(tr(R.string.couldnt_be_moved) + failed.joinToString("\n")).setPositiveButton(tr(R.string.ok), null).show()
                done()
            }.setNegativeButton(tr(R.string.cancel), null).show()
    }

    fun add(category: String, files: List<Pair<Uri, String>>, done: () -> Unit) {
        val dialog = MaterialAlertDialogBuilder(activity).setTitle(tr(R.string.adding)).setMessage("0 / ${files.size}").setCancelable(false).show()
        thread {
            var added = 0
            var same = 0
            val failed = ArrayList<String>()
            for ((i, f) in files.withIndex()) {
                activity.runOnUiThread { dialog.setMessage("${i + 1} / ${files.size}\n${f.second}") }
                try {
                    if (!Formats.isEmbroidery(f.second)) throw FormatException(tr(R.string.not_an_embroidery_file))
                    when (store.add(category, f.second, Library.readBytes(activity, f.first))) {
                        CategoryStore.Added.NEW -> added++
                        CategoryStore.Added.ALREADY_THERE -> same++
                    }
                } catch (e: Exception) {
                    failed.add(f.second + ": " + (e.message ?: tr(R.string.couldnt_be_read)))
                }
            }
            if (added > 0) Drive.schedule(activity.applicationContext)
            activity.runOnUiThread {
                if (activity.isDestroyed) return@runOnUiThread
                dialog.dismiss()
                val text = tr(R.string.added_to_the_category, category.leaf, designs(added)) +
                    if (same > 0) tr(R.string.already_there, designs(same)) else ""
                if (failed.isEmpty()) Toast.makeText(activity, text, Toast.LENGTH_LONG).show()
                else MaterialAlertDialogBuilder(activity).setMessage(text + tr(R.string.couldnt_be_added) + failed.joinToString("\n"))
                    .setPositiveButton(tr(R.string.ok), null).show()
                done()
            }
        }
    }
}
