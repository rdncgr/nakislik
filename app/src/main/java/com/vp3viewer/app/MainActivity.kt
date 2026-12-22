package com.vp3viewer.app

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.GridView
import android.widget.ImageView
import android.widget.SearchView
import android.widget.TextView
import java.text.Collator
import java.text.Normalizer
import java.util.Locale
import kotlin.concurrent.thread

class MainActivity : Activity() {

    private companion object {
        const val REQ_TREE = 1
        const val MENU_PICK = 1
        const val MENU_REFRESH = 2
        const val MENU_COPY = 3
        const val MENU_ALL = 4
        const val MENU_SEARCH = 5
        const val MENU_SORT = 100
        const val MENU_FILTER = 200
        const val MENU_FABRIC = 300
        val TR = Locale("tr")
    }

    private lateinit var grid: GridView
    private lateinit var empty: View
    private lateinit var status: TextView
    private lateinit var progress: View
    private lateinit var prefs: Prefs
    private val copier = CopyHelper(this)

    private var treeUri: Uri? = null
    /** Açılan klasörlerin yığını: (belge kimliği, görünen ad) */
    private val stack = ArrayList<Pair<String, String>>()
    private var all = emptyList<Entry>()
    private var shown = emptyList<Entry>()
    private var query = ""
    private var indexing = 0
    private var fabric = Fabric.WHITE
    private var loadToken = 0
    private var selection: ActionMode? = null

    private val adapter = object : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(position: Int) = shown[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val v = convertView ?: layoutInflater.inflate(R.layout.item_entry, parent, false)
            val e = shown[position]
            val thumb = v.findViewById<ImageView>(R.id.thumb)
            val format = v.findViewById<TextView>(R.id.format)
            v.findViewById<TextView>(R.id.name).text = e.name
            thumb.setBackgroundColor(if (e.isDir) 0 else fabric.color)
            format.visibility = if (e.isDir) View.GONE else View.VISIBLE
            format.text = Formats.extension(e.name).uppercase(Locale.ROOT)
            when {
                e.isDir -> { thumb.tag = null; thumb.setImageResource(R.drawable.ic_folder) }
                !Formats.isReadable(e.name) -> { thumb.tag = null; thumb.setImageResource(R.drawable.ic_design) }
                else -> Library.loadThumb(this@MainActivity, e, thumb, fabric) { describe(v, e) }
            }
            describe(v, e)
            return v
        }

        private fun describe(v: View, e: Entry) {
            val hoop = v.findViewById<TextView>(R.id.hoop)
            val details = v.findViewById<TextView>(R.id.details)
            val i = e.info
            hoop.visibility = if (i?.ok == true) View.VISIBLE else View.GONE
            details.text = when {
                e.isDir -> "Klasör"
                !Formats.isReadable(e.name) -> "Önizleme yok, makine açabilir"
                i == null -> " "
                !i.ok -> "Okunamadı"
                else -> {
                    hoop.text = i.hoop?.label ?: "Sığmaz"
                    String.format(TR, "%.0f × %.0f mm · %,d", i.w, i.h, i.stitches)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)
        fabric = prefs.fabric
        copier.restore(savedInstanceState)
        grid = findViewById(R.id.grid)
        empty = findViewById(R.id.empty)
        status = findViewById(R.id.status)
        progress = findViewById(R.id.progress)
        findViewById<Button>(R.id.pick_button).setOnClickListener { pickFolder() }

        grid.adapter = adapter
        grid.setOnItemClickListener { _, _, pos, _ -> open(shown[pos]) }
        grid.choiceMode = AbsListView.CHOICE_MODE_MULTIPLE_MODAL
        grid.setMultiChoiceModeListener(selectionListener)

        val saved = prefs.tree?.let(Uri::parse)
        if (saved != null && contentResolver.persistedUriPermissions.any { it.uri == saved && it.isReadPermission }) {
            openTree(saved)
        } else {
            showEmpty(getString(R.string.empty_hint), true)
        }
    }

    override fun onStart() {
        super.onStart()
        if (prefs.fabric != fabric) { // önizleme ekranında değişmiş olabilir
            fabric = prefs.fabric
            adapter.notifyDataSetChanged()
            invalidateOptionsMenu()
        }
    }

    private fun open(e: Entry) {
        when {
            e.isDir -> { stack.add(e.docId to e.name); loadCurrent() }
            !Formats.isReadable(e.name) -> message(
                "${e.name}\n\nBu formatın önizlemesi yok, ama creative expression 750 dosyayı açabilir. " +
                    "Basılı tutarak seçip USB'ye kopyalayabilirsiniz."
            )
            else -> startActivity(
                Intent(this, DetailActivity::class.java)
                    .putExtra(DetailActivity.EXTRA_URI, e.uri.toString())
                    .putExtra(DetailActivity.EXTRA_NAME, e.name)
            )
        }
    }

    private fun message(text: String) {
        android.app.AlertDialog.Builder(this).setMessage(text).setPositiveButton("Tamam", null).show()
    }

    // ---------- Çoklu seçim ----------

    private val selectionListener = object : AbsListView.MultiChoiceModeListener {
        override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
            selection = mode
            menu.add(0, MENU_COPY, 0, R.string.copy_usb).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
            menu.add(0, MENU_ALL, 1, "Tümünü seç").setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
            return true
        }
        override fun onPrepareActionMode(mode: ActionMode, menu: Menu) = false
        override fun onItemCheckedStateChanged(mode: ActionMode, position: Int, id: Long, checked: Boolean) {
            if (checked && shown[position].isDir) { grid.setItemChecked(position, false); return }
            mode.title = "${grid.checkedItemCount} seçili"
        }
        override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
            when (item.itemId) {
                MENU_ALL -> for (i in shown.indices) if (!shown[i].isDir && !grid.isItemChecked(i)) grid.setItemChecked(i, true)
                MENU_COPY -> {
                    val files = shown.indices.filter { grid.isItemChecked(it) }.map { shown[it].uri to shown[it].name }
                    mode.finish()
                    copier.start(files)
                }
            }
            return true
        }
        override fun onDestroyActionMode(mode: ActionMode) {
            selection = null
            grid.post { refresh() } // seçim sırasında ertelenen sıralamayı uygula
        }
    }

    // ---------- Menü ----------

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        val search = SearchView(this)
        search.queryHint = "Bu klasörde ara"
        search.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextSubmit(q: String?) = false.also { search.clearFocus() }
            override fun onQueryTextChange(q: String?): Boolean { query = q.orEmpty().trim(); refresh(); return true }
        })
        val item = menu.add(0, MENU_SEARCH, 0, "Ara").setIcon(R.drawable.ic_search).setActionView(search)
        item.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS or MenuItem.SHOW_AS_ACTION_COLLAPSE_ACTION_VIEW)
        item.setOnActionExpandListener(object : MenuItem.OnActionExpandListener {
            override fun onMenuItemActionExpand(i: MenuItem) = true
            override fun onMenuItemActionCollapse(i: MenuItem): Boolean { query = ""; refresh(); return true }
        })
        menu.add(0, MENU_PICK, 1, R.string.pick_folder)
        val sort = menu.addSubMenu(0, 0, 2, "Sırala")
        for (s in Sort.entries) sort.add(1, MENU_SORT + s.ordinal, 0, s.label).isChecked = s == prefs.sort
        sort.setGroupCheckable(1, true, true)
        val filter = menu.addSubMenu(0, 0, 3, "Kasnağa sığanlar")
        filter.add(2, MENU_FILTER, 0, "Tüm desenler").isChecked = prefs.filter == null
        for (h in Hoop.entries) filter.add(2, MENU_FILTER + 1 + h.ordinal, 0, h.label + " mm").isChecked = h == prefs.filter
        filter.setGroupCheckable(2, true, true)
        val fabrics = menu.addSubMenu(0, 0, 4, "Kumaş rengi")
        for (f in Fabric.entries) fabrics.add(3, MENU_FABRIC + f.ordinal, 0, f.label).isChecked = f == fabric
        fabrics.setGroupCheckable(3, true, true)
        menu.add(0, MENU_REFRESH, 5, "Yenile")
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (val id = item.itemId) {
            MENU_PICK -> pickFolder()
            MENU_REFRESH -> loadCurrent()
            android.R.id.home -> goUp()
            in MENU_SORT until MENU_SORT + Sort.entries.size -> {
                item.isChecked = true; prefs.sort = Sort.entries[id - MENU_SORT]; refresh()
            }
            in MENU_FILTER..MENU_FILTER + Hoop.entries.size -> {
                item.isChecked = true; prefs.filter = Hoop.entries.getOrNull(id - MENU_FILTER - 1); refresh()
            }
            in MENU_FABRIC until MENU_FABRIC + Fabric.entries.size -> {
                item.isChecked = true
                fabric = Fabric.entries[id - MENU_FABRIC]
                prefs.fabric = fabric
                adapter.notifyDataSetChanged()
            }
            else -> return super.onOptionsItemSelected(item)
        }
        return true
    }

    // ---------- Klasörler ----------

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        @Suppress("DEPRECATION")
        if (stack.size > 1) goUp() else super.onBackPressed()
    }

    private fun goUp() {
        if (stack.size > 1) {
            stack.removeAt(stack.size - 1)
            loadCurrent()
        }
    }

    private fun pickFolder() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
        )
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQ_TREE)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        copier.save(outState)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (copier.onResult(requestCode, resultCode, data)) return
        val uri = data?.data
        if (requestCode != REQ_TREE || resultCode != RESULT_OK || uri == null) return
        // Önceki klasör izinlerini bırak, yenisini kalıcı hale getir
        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        for (p in contentResolver.persistedUriPermissions) {
            if (p.uri != uri) contentResolver.releasePersistableUriPermission(p.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        prefs.tree = uri.toString()
        openTree(uri)
    }

    private fun openTree(uri: Uri) {
        treeUri = uri
        stack.clear()
        val rootId = DocumentsContract.getTreeDocumentId(uri)
        stack.add(rootId to rootId.substringAfterLast(':').substringAfterLast('/').ifEmpty { "Klasör" })
        loadCurrent()
    }

    private fun loadCurrent() {
        val tree = treeUri ?: return
        val (docId, name) = stack.last()
        selection?.finish()
        title = name
        actionBar?.setDisplayHomeAsUpEnabled(stack.size > 1)
        progress.visibility = View.VISIBLE
        val token = ++loadToken

        thread {
            val result = try { Result.success(list(tree, docId)) } catch (e: Exception) { Result.failure(e) }
            runOnUiThread {
                if (token != loadToken || isDestroyed) return@runOnUiThread
                progress.visibility = View.GONE
                all = result.getOrDefault(emptyList())
                indexing = 0
                refresh()
                grid.setSelection(0)
                if (result.isFailure) {
                    showEmpty("Klasör açılamadı. USB bellek çıkarılmış ya da klasör silinmiş olabilir.", true)
                    return@runOnUiThread
                }
                Library.index(this, all) { left -> indexing = left; if (!isDestroyed) refresh() }
            }
        }
    }

    private fun list(tree: Uri, docId: String): List<Entry> {
        val out = ArrayList<Entry>()
        val cursor = contentResolver.query(
            DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId),
            arrayOf(
                Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
                Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED
            ), null, null, null
        ) ?: throw java.io.IOException()
        cursor.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0)
                val n = c.getString(1) ?: continue
                val isDir = c.getString(2) == Document.MIME_TYPE_DIR
                if (n.startsWith(".") || !isDir && !Formats.isEmbroidery(n)) continue
                out.add(Entry(n, id, DocumentsContract.buildDocumentUriUsingTree(tree, id), isDir, c.getLong(3), c.getLong(4)))
            }
        }
        return out
    }

    /** "Çiçek" → "cicek": aramada büyük/küçük harf ve Türkçe karakter farkı gözetilmez. */
    private fun plain(s: String) = Normalizer.normalize(s.lowercase(TR), Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "").replace('ı', 'i')

    /** Arama, filtre ve sıralamayı uygular. */
    private fun refresh() {
        if (selection != null) return // seçim sırasında konumlar değişmesin
        val hoop = prefs.filter
        val collator = Collator.getInstance(TR)
        val byName = Comparator<Entry> { a, b -> collator.compare(a.name, b.name) }
        val order: Comparator<Entry> = when (prefs.sort) {
            Sort.NAME -> byName
            Sort.DATE -> compareByDescending<Entry> { it.modified }.then(byName)
            Sort.SIZE -> compareBy<Entry> { e -> e.info?.takeIf { it.ok }?.let { maxOf(it.w, it.h) } ?: Float.MAX_VALUE }.then(byName)
            Sort.STITCHES -> compareBy<Entry> { e -> e.info?.takeIf { it.ok }?.stitches ?: Int.MAX_VALUE }.then(byName)
        }
        val items = all.filter { e ->
            (query.isEmpty() || plain(e.name).contains(plain(query))) &&
                (hoop == null || e.isDir || e.info?.let { it.ok && hoop.fit(it.w, it.h) != Hoop.Fit.NO } == true)
        }
        shown = try {
            items.sortedWith(compareBy<Entry> { !it.isDir }.then(order))
        } catch (_: IllegalArgumentException) {
            // Sıralama sürerken arka plan bir özeti doldurdu; sonraki yenilemede düzelir
            items.sortedWith(compareBy<Entry> { !it.isDir }.then(byName))
        }
        adapter.notifyDataSetChanged()

        val designs = shown.count { !it.isDir }
        val total = all.count { !it.isDir }
        status.visibility = if (all.isEmpty()) View.GONE else View.VISIBLE
        status.text = buildString {
            append(if (designs == total) "$total desen" else "$designs / $total desen")
            if (hoop != null) append("  ·  ${hoop.label} mm kasnağa sığanlar")
            if (indexing > 0) append("  ·  $indexing dosya inceleniyor…")
        }
        when {
            treeUri == null -> {}
            all.isEmpty() -> showEmpty(getString(R.string.no_files), stack.size == 1)
            shown.isEmpty() && indexing == 0 -> showEmpty("Aramaya ya da filtreye uyan desen yok.", false)
            else -> empty.visibility = View.GONE
        }
    }

    private fun showEmpty(text: String, showButton: Boolean) {
        empty.visibility = View.VISIBLE
        findViewById<TextView>(R.id.empty_text).text = text
        findViewById<View>(R.id.pick_button).visibility = if (showButton) View.VISIBLE else View.GONE
    }
}
