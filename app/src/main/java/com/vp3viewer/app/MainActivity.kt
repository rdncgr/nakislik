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
        const val MENU_ADD = 6
        const val MENU_REMOVE = 7
        const val MENU_DRIVE = 8
        const val MENU_NEW_CATEGORY = 9
        const val MENU_ADD_FILES = 10
        const val MENU_RENAME = 11
        const val MENU_DELETE = 12
        const val REQ_FILES = 2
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

    private val drive = DriveConnect(this)
    private val dialogs = CategoryDialogs(this)
    private val store get() = Drive.store(this)

    /** Kategoriler sekmesi açık mı; açıksa [category] içine girilen kategoridir */
    private var inCategories = false
    private var category: String? = null
    private var driveText = ""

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
                e.isDir -> e.note ?: "Klasör"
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
        drive.restore(savedInstanceState)
        inCategories = prefs.categories
        category = savedInstanceState?.getString("category")?.takeIf { it in store.list() }
        grid = findViewById(R.id.grid)
        empty = findViewById(R.id.empty)
        status = findViewById(R.id.status)
        progress = findViewById(R.id.progress)
        findViewById<View>(R.id.tab_folder).setOnClickListener { switchTab(false) }
        findViewById<View>(R.id.tab_categories).setOnClickListener { switchTab(true) }
        markTab()

        grid.adapter = adapter
        grid.setOnItemClickListener { _, _, pos, _ -> open(shown[pos]) }
        grid.choiceMode = AbsListView.CHOICE_MODE_MULTIPLE_MODAL
        grid.setMultiChoiceModeListener(selectionListener)

        val saved = prefs.tree?.let(Uri::parse)
        if (saved != null && contentResolver.persistedUriPermissions.any { it.uri == saved && it.isReadPermission }) {
            setTree(saved)
        }
        loadCurrent()
        if (prefs.driveAccount != null) thread { if (Drive.pending(this) > 0) Drive.schedule(applicationContext) }
    }

    override fun onStart() {
        super.onStart()
        if (prefs.fabric != fabric) { // önizleme ekranında değişmiş olabilir
            fabric = prefs.fabric
            adapter.notifyDataSetChanged()
            invalidateOptionsMenu()
        }
        Drive.listener = ::updateDrive
        updateDrive()
    }

    override fun onStop() {
        super.onStop()
        Drive.listener = null
    }

    // ---------- Kategoriler ----------

    private fun switchTab(categories: Boolean) {
        if (inCategories == categories && category == null) return
        inCategories = categories
        prefs.categories = categories
        category = null
        markTab()
        changePlace()
    }

    private fun markTab() {
        for ((id, on) in listOf(R.id.tab_folder to !inCategories, R.id.tab_categories to inCategories))
            findViewById<Button>(id).apply {
                alpha = if (on) 1f else 0.55f
                setTypeface(null, if (on) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
                paintFlags = if (on) paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG
                    else paintFlags and android.graphics.Paint.UNDERLINE_TEXT_FLAG.inv()
                isSelected = on
            }
    }

    private fun changePlace() {
        query = ""
        invalidateOptionsMenu()
        loadCurrent()
    }

    private fun categoryNote(name: String): String {
        val total = store.designs(name).size
        val left = if (prefs.driveAccount == null) 0 else Drive.state(this).pending(store, name).size
        return "$total desen" + if (left > 0) " · $left yüklenecek" else ""
    }

    private fun listCategories(): List<Entry> {
        val c = category ?: return store.list().map { n ->
            Entry(n, n, Uri.EMPTY, true, 0, 0).also { it.note = categoryNote(n) }
        }
        return store.designs(c).filter { Formats.isEmbroidery(it.name) }
            .map { Entry(it.name, it.name, Uri.fromFile(it), false, it.length(), it.lastModified()) }
    }

    /** Drive durum yazısını ve kategori kartlarındaki sayıları tazeler. */
    private fun updateDrive() {
        if (!inCategories) return
        val entries = all
        thread {
            val left = Drive.pending(this)
            if (category == null) for (e in entries) if (e.isDir) e.note = categoryNote(e.name)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                val error = prefs.driveError
                driveText = when {
                    prefs.driveAccount == null -> "Drive bağlı değil"
                    left == 0 -> "Drive ✓"
                    error != null -> "Drive: $left desen bekliyor. $error"
                    else -> "Drive: $left desen yüklenecek"
                }
                refresh()
            }
        }
    }

    private fun pickFiles() {
        @Suppress("DEPRECATION")
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), REQ_FILES)
    }

    private fun addPicked(data: Intent) {
        val c = category ?: return
        val clip = data.clipData
        val uris = if (clip != null) (0 until clip.itemCount).map { clip.getItemAt(it).uri } else listOfNotNull(data.data)
        val files = uris.map { u ->
            u to (contentResolver.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: u.lastPathSegment ?: "desen")
        }
        if (files.isNotEmpty()) dialogs.add(c, files, ::loadCurrent)
    }

    private fun renameCategory(c: String) = dialogs.askName("Kategorinin adı", c) { name ->
        store.rename(c, name)
        Drive.state(this).renameCategory(c, name)
        Drive.schedule(this)
        category = name
        loadCurrent()
    }

    private fun confirm(text: String, button: String, action: () -> Unit) {
        android.app.AlertDialog.Builder(this).setMessage(text)
            .setPositiveButton(button) { _, _ -> action() }.setNegativeButton("Vazgeç", null).show()
    }

    private fun deleteCategory(c: String) = confirm(
        "\"$c\" kategorisi ve içindeki ${store.designs(c).size} desen uygulamadan silinsin mi?\n\n" + keptNote(Drive.state(this).pending(store, c).size),
        "Sil"
    ) {
        try { store.delete(c); Drive.state(this).forgetCategory(c) } catch (e: Exception) { message(e.message ?: "Silinemedi") }
        category = null
        changePlace()
    }

    private fun removeDesigns(c: String, names: List<String>) = confirm(
        "${names.size} desen \"$c\" kategorisinden çıkarılsın mı?\n\n" +
            keptNote(Drive.state(this).pending(store, c).count { it.name in names }), "Çıkar"
    ) {
        for (n in names) store.remove(c, n)
        loadCurrent()
    }

    private fun keptNote(notUploaded: Int) = "Telefondaki asıl dosyalar silinmez" + when {
        prefs.driveLast == null -> "."
        notUploaded == 0 -> ", Drive'a yüklenen kopyalar da durur."
        else -> ", ama $notUploaded desen henüz Drive'a yüklenmedi."
    }

    private fun open(e: Entry) {
        when {
            e.isDir && inCategories -> { category = e.name; changePlace() }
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
            menu.add(0, MENU_ADD, 1, R.string.add_to_category).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
            if (inCategories) menu.add(0, MENU_REMOVE, 2, "Kategoriden çıkar").setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
            menu.add(0, MENU_ALL, 3, "Tümünü seç").setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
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
                MENU_COPY, MENU_ADD, MENU_REMOVE -> {
                    val files = shown.indices.filter { grid.isItemChecked(it) }.map { shown[it].uri to shown[it].name }
                    mode.finish()
                    when (item.itemId) {
                        MENU_COPY -> copier.start(files)
                        MENU_ADD -> dialogs.choose(files) { if (inCategories) loadCurrent() }
                        else -> category?.let { c -> removeDesigns(c, files.map { it.second }) }
                    }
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
        when {
            !inCategories -> menu.add(0, MENU_PICK, 1, R.string.pick_folder)
            category == null -> menu.add(0, MENU_NEW_CATEGORY, 1, "Yeni kategori")
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM or MenuItem.SHOW_AS_ACTION_WITH_TEXT)
            else -> {
                menu.add(0, MENU_ADD_FILES, 1, "Desen ekle")
                    .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM or MenuItem.SHOW_AS_ACTION_WITH_TEXT)
                menu.add(0, MENU_RENAME, 1, "Adını değiştir")
                menu.add(0, MENU_DELETE, 1, "Kategoriyi sil")
            }
        }
        menu.add(0, MENU_DRIVE, 1, "Google Drive")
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
            MENU_DRIVE -> drive.showDialog()
            MENU_NEW_CATEGORY -> newCategory()
            MENU_ADD_FILES -> pickFiles()
            MENU_RENAME -> category?.let(::renameCategory)
            MENU_DELETE -> category?.let(::deleteCategory)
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
        if (if (inCategories) category != null else stack.size > 1) goUp() else super.onBackPressed()
    }

    private fun newCategory() = dialogs.create { category = it; changePlace() }

    private fun goUp() {
        if (inCategories) {
            category = null
            changePlace()
        } else if (stack.size > 1) {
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
        drive.save(outState)
        outState.putString("category", category)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (copier.onResult(requestCode, resultCode, data)) return
        if (drive.onResult(requestCode, resultCode, data)) return
        if (requestCode == REQ_FILES) { if (resultCode == RESULT_OK && data != null) addPicked(data); return }
        val uri = data?.data
        if (requestCode != REQ_TREE || resultCode != RESULT_OK || uri == null) return
        // Önceki klasör izinlerini bırak, yenisini kalıcı hale getir
        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        for (p in contentResolver.persistedUriPermissions) {
            if (p.uri != uri) contentResolver.releasePersistableUriPermission(p.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        prefs.tree = uri.toString()
        setTree(uri)
        loadCurrent()
    }

    private fun setTree(uri: Uri) {
        treeUri = uri
        stack.clear()
        val rootId = DocumentsContract.getTreeDocumentId(uri)
        stack.add(rootId to rootId.substringAfterLast(':').substringAfterLast('/').ifEmpty { "Klasör" })
    }

    private fun loadCurrent() {
        selection?.finish()
        val tree = treeUri
        val categories = inCategories
        if (!categories && tree == null) {
            loadToken++
            all = emptyList(); shown = emptyList()
            adapter.notifyDataSetChanged()
            title = getString(R.string.app_name)
            actionBar?.setDisplayHomeAsUpEnabled(false)
            status.visibility = View.GONE
            progress.visibility = View.GONE
            showEmpty(getString(R.string.empty_hint), true)
            return
        }
        val (docId, name) = if (categories) "" to (category ?: "Kategoriler") else stack.last()
        title = name
        actionBar?.setDisplayHomeAsUpEnabled(if (categories) category != null else stack.size > 1)
        progress.visibility = View.VISIBLE
        val token = ++loadToken

        thread {
            val result = try { Result.success(if (categories) listCategories() else list(tree!!, docId)) } catch (e: Exception) { Result.failure(e) }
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
                updateDrive()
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
        status.visibility = if (all.isEmpty() && !inCategories) View.GONE else View.VISIBLE
        status.text = buildString {
            if (inCategories && category == null) append("${all.size} kategori")
            else append(if (designs == total) "$total desen" else "$designs / $total desen")
            if (hoop != null) append("  ·  ${hoop.label} mm kasnağa sığanlar")
            if (inCategories && driveText.isNotEmpty()) append("  ·  $driveText")
            if (indexing > 0) append("  ·  $indexing dosya inceleniyor…")
        }
        when {
            !inCategories && treeUri == null -> {}
            all.isEmpty() && inCategories -> showEmpty(
                if (category == null) "Henüz kategori yok.\n\nBir kategori oluşturun, sonra Klasör sekmesinde desenlere basılı tutup \"Kategoriye ekle\" deyin."
                else "Bu kategoride desen yok.", true)
            all.isEmpty() -> showEmpty(getString(R.string.no_files), stack.size == 1)
            shown.isEmpty() && indexing == 0 -> showEmpty("Aramaya ya da filtreye uyan desen yok.", false)
            else -> empty.visibility = View.GONE
        }
    }

    private fun showEmpty(text: String, showButton: Boolean) {
        empty.visibility = View.VISIBLE
        findViewById<TextView>(R.id.empty_text).text = text
        findViewById<Button>(R.id.pick_button).apply {
            visibility = if (showButton) View.VISIBLE else View.GONE
            when {
                !inCategories -> { setText(R.string.pick_folder); setOnClickListener { pickFolder() } }
                category == null -> { this.text = "Kategori oluştur"; setOnClickListener { newCategory() } }
                else -> { this.text = "Desen ekle"; setOnClickListener { pickFiles() } }
            }
        }
    }
}
