package com.rdncgr.nakislik

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlin.concurrent.thread

/** İçeriği birebir aynı dosyalar. */
object Duplicates {
    /** @param hash okunamayan dosyada null. Her grupta kalması önerilen dosya başta gelir. */
    fun find(files: List<File>, hash: (File) -> String?): List<List<File>> =
        files.groupBy { it.length() }.filter { it.key > 0 && it.value.size > 1 }.values
            .flatMap { same -> same.groupBy { hash(it) }.filter { it.key != null && it.value.size > 1 }.values }
            // Kullanıcının kendi klasörüne koyduğu, mesajlaşma uygulamasının indirdiğine yeğlenir
            .map { g -> g.sortedWith(compareBy<File>({ "/Android/" in it.path || "WhatsApp" in it.path }, { it.lastModified() }, { it.path })) }
            .sortedBy { it[0].name.lowercase() }

    /** [copy] dosyasını yalnızca [kept] hâlâ duruyor ve içeriği aynıysa siler. */
    fun delete(copy: File, kept: File): Boolean = try {
        copy.canonicalPath != kept.canonicalPath && kept.isFile && copy.readBytes().contentEquals(kept.readBytes()) && copy.delete()
    } catch (_: IOException) { false }
}

/** Telefondaki aynı desenleri gösterir, seçilen fazla kopyaları siler. */
class DuplicatesActivity : AppCompatActivity() {
    private class Row(val entry: Entry, val group: Int, val first: Boolean, var checked: Boolean)

    private var rows = emptyList<Row>()
    private var roots = emptyMap<File, String>()
    private lateinit var button: Button
    private lateinit var status: TextView

    private val adapter = object : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(i: Int) = rows[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, old: View?, parent: ViewGroup): View {
            val v = old ?: layoutInflater.inflate(R.layout.item_duplicate, parent, false)
            val r = rows[i]
            v.findViewById<View>(R.id.divider).visibility = if (r.first && i > 0) View.VISIBLE else View.GONE
            v.findViewById<TextView>(R.id.name).text = r.entry.name
            v.findViewById<TextView>(R.id.place).text = place(File(r.entry.docId))
            v.findViewById<TextView>(R.id.keep).visibility = if (r.checked) View.INVISIBLE else View.VISIBLE
            v.findViewById<CheckBox>(R.id.check).isChecked = r.checked
            val thumb = v.findViewById<ImageView>(R.id.thumb)
            val fabric = Prefs(this@DuplicatesActivity).fabric
            thumb.setBackgroundColor(fabric.color)
            if (Formats.isReadable(r.entry.name)) Library.loadThumb(this@DuplicatesActivity, r.entry, thumb, fabric) {}
            else { thumb.tag = null; thumb.setImageResource(R.drawable.ic_design) }
            return v
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_duplicates)
        fitScreen()
        setSupportActionBar(findViewById(R.id.toolbar))
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        title = tr(R.string.identical_designs)
        status = findViewById(R.id.status)
        button = findViewById(R.id.delete)
        button.setOnClickListener { confirm() }
        findViewById<ListView>(R.id.list).apply {
            adapter = this@DuplicatesActivity.adapter
            setOnItemClickListener { _, _, i, _ -> toggle(rows[i]) }
        }
        load()
    }

    override fun onSupportNavigateUp(): Boolean { finish(); return true }

    private fun toggle(r: Row) {
        if (!r.checked && rows.count { it.group == r.group && !it.checked } == 1) {
            Toast.makeText(this, tr(R.string.at_least_one_copy_of_each), Toast.LENGTH_SHORT).show()
            return
        }
        r.checked = !r.checked
        update()
    }

    private fun load() {
        rows = emptyList()
        adapter.notifyDataSetChanged()
        button.visibility = View.GONE
        status.text = tr(R.string.looking_for_identical_designs)
        thread {
            roots = Device.roots(this)
            val entries = Device.scan(this).associateBy { it.docId }
            val groups = Duplicates.find(entries.keys.map(::File)) { Library.hash(this, entries.getValue(it.path)) }
            val found = groups.flatMapIndexed { g, files -> files.mapIndexed { i, f -> Row(entries.getValue(f.path), g, i == 0, i > 0) } }
            runOnUiThread { if (!isDestroyed) { rows = found; update() } }
        }
    }

    private fun update() {
        adapter.notifyDataSetChanged()
        val groups = rows.count { it.first }
        val n = rows.count { it.checked }
        status.text = if (groups == 0) tr(R.string.no_design_on_the_phone_has)
            else tr(R.string.designs_with_more_than_one_copy, groups)
        button.visibility = if (groups == 0) View.GONE else View.VISIBLE
        button.isEnabled = n > 0
        button.text = tr(R.string.delete_copies, n)
    }

    private fun confirm() {
        val n = rows.count { it.checked }
        MaterialAlertDialogBuilder(this)
            .setMessage(tr(R.string.permanently_delete_the_selected_extra_copies, n))
            .setPositiveButton(tr(R.string.delete)) { _, _ -> delete() }.setNegativeButton(tr(R.string.cancel), null).show()
    }

    private fun delete() {
        val work = rows.groupBy { it.group }.values.flatMap { g ->
            val kept = File(g.first { !it.checked }.entry.docId)
            g.filter { it.checked }.map { File(it.entry.docId) to kept }
        }
        button.isEnabled = false
        status.text = tr(R.string.deleting)
        thread {
            val failed = work.filter { (copy, kept) -> !Duplicates.delete(copy, kept) }.map { place(it.first) + "/" + it.first.name }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                Toast.makeText(this, tr(R.string.copies_deleted, work.size - failed.size), Toast.LENGTH_LONG).show()
                if (failed.isNotEmpty()) MaterialAlertDialogBuilder(this).setMessage(tr(R.string.couldnt_be_deleted) + failed.joinToString("\n"))
                    .setPositiveButton(tr(R.string.ok), null).show()
                load()
            }
        }
    }

    private fun place(f: File): String {
        val dir = f.parentFile!!
        val root = roots.entries.firstOrNull { dir.startsWith(it.key) } ?: return dir.path
        return listOf(root.value, dir.relativeTo(root.key).path).filter { it.isNotEmpty() }.joinToString("/")
    }
}
