package com.rdncgr.nakislik

import android.util.TypedValue
import android.view.Gravity
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import com.google.android.material.color.MaterialColors
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.addCallback
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.GridView
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import java.io.File
import java.text.Collator
import java.text.Normalizer
import java.util.Locale
import kotlin.concurrent.thread

/** true ise [MainActivity] dokunulan deseni açmaz; adresini ve adını çağıran ekrana verir. */
const val EXTRA_PICK = "pick"

/** Son desenin seçildiği klasör, kategori ve kaydırma konumları: sonraki desen aynı yerden seçilir */
private var lastPick: Triple<String?, String?, Map<String, Pair<Int, Int>>>? = null

class MainActivity : AppCompatActivity() {

    private companion object {
        const val REQ_FILES = 2
        const val REQ_STORAGE = 3
        const val MENU_REFRESH = 2
        const val MENU_COPY = 3
        const val MENU_ALL = 4
        const val MENU_ADD = 6
        const val MENU_REMOVE = 7
        const val MENU_RENAME = 11
        const val MENU_DELETE = 12
        const val MENU_SHARE = 13
        const val MENU_DELETE_FILES = 14
        const val MENU_DELETE_FOLDER = 15
        const val MENU_DUPLICATES = 16
        const val MENU_MACHINE = 17
        const val MENU_MOVE = 18
        const val MENU_LICENSES = 19
        const val MENU_LANGUAGE = 21
        const val MENU_PRIVACY = 22
        const val MENU_ADS = 23
        const val MENU_SOURCE = 24
        const val SITE = "https://rdncgr.github.io/nakislik/"
        const val SOURCE = "https://github.com/rdncgr/nakislik"
        const val MENU_COMPOSE = 20
        const val MENU_FABRIC = 300
        val TR = Locale("tr")
        val SYSTEM_DIRS = setOf("Download", "Documents", "Pictures", "DCIM", "Movies", "Music", "Android")
        val TABS = mapOf(R.id.tab_phone to Tab.PHONE, R.id.tab_categories to Tab.CATEGORIES, R.id.tab_backup to Tab.BACKUP)
    }

    private lateinit var grid: GridView
    private lateinit var empty: View
    private lateinit var status: TextView
    private lateinit var progress: View
    private lateinit var search: EditText
    private lateinit var fab: ExtendedFloatingActionButton
    private lateinit var prefs: Prefs
    private lateinit var ads: Ads
    private lateinit var back: androidx.activity.OnBackPressedCallback
    private val copier = CopyHelper(this)
    private val sharer = ShareHelper(this)
    private val drive = DriveConnect(this) { settingsChanged(); load() }
    private val dialogs = CategoryDialogs(this)
    private val opener = OpenHelper(this, dialogs, ::extracted)
    private val store get() = Drive.store(this)

    private var tab = Tab.PHONE
    private val inCategories get() = tab == Tab.CATEGORIES
    /** Kategoriler sekmesinde içine girilen kategorinin yolu */
    private var category: String? = null
    /** Telefon sekmesinde içine girilen klasörün yolu */
    private var folder: String? = null
    private var roots: Map<File, String> = emptyMap()
    private var tree = FolderTree(emptyList(), "")
    /** Takılı USB bellek ve SD kartların klasörleri */
    private val drives get() = roots.keys.map { it.path } - tree.main
    /** Bellekte açılmış klasörlerin içi: geri dönünce beklemeden gösterilir */
    private val opened = HashMap<String, List<Entry>>()
    /** Takılı ama okunamayan bellekler */
    private var unreadable: Map<String, String> = emptyMap()
    /** USB bellek takılınca ya da çıkarılınca liste kendiliğinden yenilenir */
    private val plugged = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            Device.forgetDrives()
            opened.clear()
            if (left || tab != Tab.PHONE || !Device.allowed(this@MainActivity)) return
            selection?.finish()
            load(false)
        }
    }
    /** Telefon sekmesinde klasör ağacında mı geziliyor */
    private val inTree get() = tab == Tab.PHONE && prefs.folders && !favorites
    /** Gösterilen yer ve her yerin son kaydırma konumu: geri dönünce liste kaldığı yerden sürer */
    private var place = ""
    private val scrolls = HashMap<String, Pair<Int, Int>>()
    private var scrollTo: Pair<Int, Int>? = null
    /** Yazı ekranı için desen seçiliyor */
    private val picking get() = intent.getBooleanExtra(EXTRA_PICK, false)
    /** Yalnızca yıldızlı desenler mi gösteriliyor */
    private var favorites = false
    private var driveText = ""

    /** Cihazda bulunan bütün desenler */
    private var device = emptyList<Entry>()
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
            val pad = if (e.isDir) (36 * resources.displayMetrics.density).toInt() else 0
            thumb.setPadding(pad, pad, pad, pad)
            thumb.setBackgroundColor(if (e.isDir) 0 else fabric.color)
            format.visibility = if (e.isDir) View.GONE else View.VISIBLE
            format.text = Formats.extension(e.name).uppercase(Locale.ROOT)
            when {
                e.isDir -> { thumb.tag = null; thumb.setImageResource(if (tab == Tab.PHONE && (e.docId in unreadable || e.docId in drives)) R.drawable.ic_usb else R.drawable.ic_folder) }
                !Formats.isReadable(e.name) -> { thumb.tag = null; thumb.setImageResource(R.drawable.ic_design) }
                else -> Library.loadThumb(this@MainActivity, e, thumb, fabric) { describe(v, e) }
            }
            describe(v, e)
            return v
        }

        private fun describe(v: View, e: Entry) {
            val note = Drive.notes(this@MainActivity).get(e.md5)
            v.findViewById<TextView>(R.id.mark).apply {
                text = listOfNotNull("★".takeIf { note?.star == true }, "✎".takeIf { !note?.text.isNullOrEmpty() }).joinToString(" ")
                visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
            }
            val hoop = v.findViewById<TextView>(R.id.hoop)
            val place = v.findViewById<TextView>(R.id.place)
            place.text = e.place
            // Aynı satırdaki kartların boyu eşit kalsın
            place.visibility = if (inCategories || inTree && query.isEmpty()) View.GONE else View.VISIBLE
            val details = v.findViewById<TextView>(R.id.details)
            val i = e.info
            hoop.visibility = if (i?.ok == true) View.VISIBLE else View.GONE
            details.text = when {
                e.isDir -> e.note ?: tr(R.string.folder)
                !Formats.isReadable(e.name) -> tr(R.string.no_preview_your_machine_may_open)
                i == null -> " "
                !i.ok -> tr(R.string.couldnt_be_read_2)
                else -> {
                    hoop.text = i.hoop?.label ?: tr(R.string.too_big)
                    fmt("%.0f × %.0f mm · ", i.w, i.h) + stitches(i.stitches)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        fitScreen(bottom = false)
        setSupportActionBar(findViewById(R.id.toolbar))
        prefs = Prefs(this)
        back = onBackPressedDispatcher.addCallback(this) { back() }
        ads = Ads(this, findViewById(R.id.ad))
        if (savedInstanceState == null || !picking) ads.start()
        fabric = prefs.fabric
        copier.restore(savedInstanceState)
        drive.restore(savedInstanceState)
        opener.restore(savedInstanceState)
        tab = prefs.tab
        if (picking && tab == Tab.BACKUP) tab = Tab.PHONE
        category = savedInstanceState?.getString("category")?.takeIf { it in store.list() }
        folder = savedInstanceState?.getString("folder")
        favorites = savedInstanceState?.getBoolean("favorites") == true
        if (picking && savedInstanceState == null) lastPick?.let { (f, c, at) ->
            if (tab == Tab.PHONE) folder = f else category = c?.takeIf { it in store.list() }
            scrolls.putAll(at)
        }
        ContextCompat.registerReceiver(this, plugged, IntentFilter().apply {
            for (a in listOf(Intent.ACTION_MEDIA_MOUNTED, Intent.ACTION_MEDIA_UNMOUNTED, Intent.ACTION_MEDIA_REMOVED,
                Intent.ACTION_MEDIA_BAD_REMOVAL, Intent.ACTION_MEDIA_UNMOUNTABLE)) addAction(a)
            addDataScheme("file")
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        grid = findViewById(R.id.grid)
        empty = findViewById(R.id.empty)
        status = findViewById(R.id.status)
        progress = findViewById(R.id.progress)
        search = findViewById(R.id.search)
        fab = findViewById(R.id.fab)

        findViewById<BottomNavigationView>(R.id.tabs).apply {
            selectedItemId = TABS.entries.first { it.value == tab }.key
            setOnItemSelectedListener { switchTab(TABS.getValue(it.itemId)); true }
            setOnItemReselectedListener { if (category != null || folder != null) goUp() else grid.smoothScrollToPosition(0) }
        }
        val clear = findViewById<View>(R.id.search_clear)
        search.doAfterTextChanged {
            query = it.toString().trim()
            clear.visibility = if (it.isNullOrEmpty()) View.GONE else View.VISIBLE
            refresh()
        }
        search.setOnEditorActionListener { _, _, _ -> hideKeyboard(); true }
        clear.setOnClickListener { search.setText(""); hideKeyboard() }
        findViewById<Chip>(R.id.chip_all).setOnClickListener { showFolders(false) }
        findViewById<Chip>(R.id.chip_folders).setOnClickListener { showFolders(true) }
        findViewById<Chip>(R.id.chip_favorites).setOnClickListener { showFavorites(!favorites) }
        findViewById<Chip>(R.id.chip_hoop).setOnClickListener { chooseHoop() }
        findViewById<Chip>(R.id.chip_sort).setOnClickListener { chooseSort() }
        fab.setOnClickListener { if (tab == Tab.PHONE) opener.pick() else if (category == null) newCategory() else addHere() }
        findViewById<View>(R.id.backup_restore).setOnClickListener { drive.restoreBackup() }
        findViewById<View>(R.id.backup_disconnect).setOnClickListener {
            confirm(tr(R.string.disconnect_google_drive_the_backup_on), tr(R.string.disconnect)) {
                Drive.disconnect(this)
            }
        }

        grid.adapter = adapter
        grid.setOnItemClickListener { _, _, pos, _ -> open(shown[pos]) }
        grid.choiceMode = AbsListView.CHOICE_MODE_MULTIPLE_MODAL
        grid.setMultiChoiceModeListener(selectionListener)
        // Kaydırırken düğme kartların üstünü kapatmasın
        grid.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(v: AbsListView, state: Int) { if (state != AbsListView.OnScrollListener.SCROLL_STATE_IDLE) hideKeyboard() }
            override fun onScroll(v: AbsListView, first: Int, visible: Int, total: Int) { if (first == 0) fab.extend() else fab.shrink() }
        })

        // WhatsApp gibi bir uygulamadan açılan ya da paylaşılan arşiv
        @Suppress("DEPRECATION")
        val archive = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            else -> null
        }?.takeIf { it.scheme == "content" && savedInstanceState == null }

        if (picking) findViewById<BottomNavigationView>(R.id.tabs).menu.findItem(TABS.entries.first { it.value == Tab.BACKUP }.key).isVisible = false
        changePlace(false)
        archive?.let(opener::open)
        if (prefs.driveAccount != null) {
            drive.resume()
            Drive.scheduleDaily(this)
            thread { if (Drive.pending(this) > 0) Drive.schedule(applicationContext) }
        }
    }

    override fun onStart() {
        super.onStart()
        if (prefs.fabric != fabric) settingsChanged() // önizleme ekranında değişmiş olabilir
        Drive.listener = ::updateDrive
        updateDrive()
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        ads.resized()
    }

    override fun onDestroy() {
        unregisterReceiver(plugged)
        ads.stop()
        super.onDestroy()
    }

    private var left = false
    override fun onResume() {
        super.onResume()
        // İzin verilmiş ya da WhatsApp yeni bir dosya indirmiş olabilir
        if (left && tab != Tab.BACKUP && selection == null) load(false)
        left = false
    }

    override fun onPause() {
        super.onPause()
        left = true // onStop hızlı geçişlerde geç gelebilir
    }

    override fun onStop() {
        super.onStop()
        Drive.listener = null
    }

    private fun settingsChanged() {
        fabric = prefs.fabric
        adapter.notifyDataSetChanged()
        invalidateOptionsMenu()
        updateChips()
    }

    private fun hideKeyboard() {
        if (!search.hasFocus()) return
        search.clearFocus()
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(search.windowToken, 0)
    }

    // ---------- Sekmeler ve yer ----------

    private fun switchTab(t: Tab) {
        if (t == tab) return
        tab = t
        prefs.tab = t
        favorites = false
        category = null
        folder = null
        changePlace()
    }

    /** Sekme, klasör ya da kategori değişti. */
    private fun changePlace(clearSearch: Boolean = true, rescan: Boolean = true) {
        if (scrollTo == null) scrolls[place] = grid.firstVisiblePosition to ((grid.getChildAt(0)?.top ?: 0) - grid.paddingTop)
        selection?.finish()
        if (clearSearch) { query = ""; search.setText("") } // listeyi eski içerikle bir kez yeniler; konum bundan sonra belirlenir
        val before = place
        place = "$tab|$favorites|${prefs.folders}|${category ?: folder ?: ""}"
        // Alt klasöre girince baştan, geri çıkınca kaldığı yerden
        val deeper = place.length > before.length && (before.endsWith("|") && place.startsWith(before) || place.startsWith("$before/"))
        scrollTo = if (deeper) 0 to 0 else scrolls[place] ?: (0 to 0)
        hideKeyboard()
        val backup = tab == Tab.BACKUP
        findViewById<View>(R.id.page_list).visibility = if (backup) View.GONE else View.VISIBLE
        findViewById<View>(R.id.page_backup).visibility = if (backup) View.VISIBLE else View.GONE
        fab.visibility = if (backup || picking) View.GONE else View.VISIBLE
        fab.setIconResource(if (tab == Tab.PHONE) R.drawable.ic_open else R.drawable.ic_add)
        fab.text = if (tab == Tab.PHONE) tr(R.string.open) else if (category == null) tr(R.string.new_category) else tr(R.string.add)
        search.hint = if (inCategories && category == null) tr(R.string.search_categories) else tr(R.string.search_designs)
        title = category?.leaf ?: folder?.let(::folderTitle) ?: when (tab) {
            Tab.PHONE -> if (picking) tr(R.string.choose_a_design) else getString(R.string.app_name)
            Tab.CATEGORIES -> tr(R.string.categories)
            Tab.BACKUP -> tr(R.string.backup)
        }
        supportActionBar?.setDisplayHomeAsUpEnabled(category != null || folder != null || picking)
        supportActionBar?.setHomeAsUpIndicator(R.drawable.ic_back)
        invalidateOptionsMenu()
        updateChips()
        showPath()
        if (tab == Tab.PHONE && roots.isNotEmpty() && Device.allowed(this)) {
            // Eldeki listeyle hemen göster; yalnızca klasör değişince telefon yeniden taranmaz
            all = phoneView()
            refresh()
            openDrive()
            if (rescan) load()
            return
        }
        all = emptyList(); indexing = 0
        if (backup) { loadToken++; updateDrive() } else load()
    }

    /** "Kategoriler › Bebek › Çiçekler" ya da "Telefon › İndirilenler › Nakış": her parçaya dokununca oraya gidilir. */
    private fun showPath() {
        val row = findViewById<LinearLayout>(R.id.path)
        val scroll = findViewById<HorizontalScrollView>(R.id.path_scroll)
        row.removeAllViews()
        val here = if (inCategories) category else folder?.takeIf { inTree }
        scroll.visibility = if (here == null) View.GONE else View.VISIBLE
        if (here == null) return
        val steps = listOf<String?>(null) + if (inCategories) generateSequence(here) { it.parentPath }.toList().reversed() else tree.steps(here)
        val pad = (8 * resources.displayMetrics.density).toInt()
        for (step in steps) {
            if (step != null) row.addView(TextView(this).apply { text = "›"; textSize = 16f; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO })
            row.addView(TextView(this).apply {
                text = if (inCategories) step?.leaf ?: tr(R.string.categories) else if (step != null) folderTitle(step) else tr(R.string.phone)
                textSize = 15f
                gravity = Gravity.CENTER_VERTICAL
                setPadding(pad, 0, pad, 0)
                val last = step == here
                setTextColor(MaterialColors.getColor(this, if (last) com.google.android.material.R.attr.colorOnSurface else androidx.appcompat.R.attr.colorPrimary))
                if (last) setTypeface(typeface, android.graphics.Typeface.BOLD) else {
                    setBackgroundResource(TypedValue().also { theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true) }.resourceId)
                    setOnClickListener {
                        favorites = false
                        if (inCategories) { category = step; changePlace() } else { folder = step; changePlace(rescan = false) }
                    }
                }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT))
        }
        scroll.post { scroll.fullScroll(View.FOCUS_RIGHT) }
    }

    private fun updateChips() {
        val phone = tab == Tab.PHONE
        findViewById<Chip>(R.id.chip_all).apply { visibility = if (phone) View.VISIBLE else View.GONE; isChecked = !prefs.folders && !favorites }
        findViewById<Chip>(R.id.chip_folders).apply { visibility = if (phone) View.VISIBLE else View.GONE; isChecked = prefs.folders && !favorites }
        findViewById<Chip>(R.id.chip_favorites).apply { visibility = if (inCategories && category == null) View.GONE else View.VISIBLE; isChecked = favorites }
        findViewById<Chip>(R.id.chip_hoop).apply {
            visibility = if (inCategories && category == null) View.GONE else View.VISIBLE
            isChecked = prefs.filter != null
            text = (prefs.filter?.label ?: tr(R.string.hoop_2)) + " ▾"
        }
        findViewById<Chip>(R.id.chip_sort).text = prefs.sort.label + " ▾"
    }

    private fun showFolders(on: Boolean) {
        if (prefs.folders != on || folder != null || favorites) { prefs.folders = on; folder = null; favorites = false; changePlace() } else updateChips()
    }

    private fun showFavorites(on: Boolean) {
        favorites = on
        if (tab == Tab.PHONE) folder = null
        changePlace(false)
    }

    private fun chooseHoop() {
        updateChips() // dokunma çipi kendiliğinden işaretler
        MaterialAlertDialogBuilder(this).setTitle(tr(R.string.which_hoop_should_they_fit))
            .setSingleChoiceItems((listOf(tr(R.string.all_designs)) + Hoop.entries.map { it.label + " mm" }).toTypedArray(), 1 + (prefs.filter?.ordinal ?: -1)) { d, i ->
                prefs.filter = Hoop.entries.getOrNull(i - 1); d.dismiss(); optionChanged()
            }.show()
    }

    private fun chooseSort() {
        MaterialAlertDialogBuilder(this).setTitle(tr(R.string.sort))
            .setSingleChoiceItems(Sort.entries.map { it.label }.toTypedArray(), prefs.sort.ordinal) { d, i ->
                prefs.sort = Sort.entries[i]; d.dismiss(); optionChanged()
            }.show()
    }

    private fun optionChanged() { updateChips(); refresh(); index(); Drive.schedule(this) }

    private fun back() {
        when {
            selection != null -> selection?.finish()
            category != null || folder != null -> goUp()
            picking && query.isEmpty() -> finish()
            favorites -> showFavorites(false)
            query.isNotEmpty() -> search.setText("")
            else -> { back.isEnabled = false; onBackPressedDispatcher.onBackPressed(); back.isEnabled = true }
        }
    }

    private fun goUp() {
        val inPhone = folder != null
        favorites = false
        category = category?.parentPath
        folder = folder?.let(tree::up)
        changePlace(rescan = !inPhone)
    }

    private fun folderTitle(path: String) = roots[File(path)] ?: folderName(File(path))

    private fun newCategory(parent: String? = null) = dialogs.create(parent) { category = it; changePlace() }

    private fun browse(url: String) {
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: android.content.ActivityNotFoundException) { message(url) }
    }

    private fun chooseLanguage() {
        val tags = listOf("", "tr", "en")
        val now = AppCompatDelegate.getApplicationLocales().toLanguageTags().substringBefore('-')
        MaterialAlertDialogBuilder(this).setTitle(tr(R.string.language))
            .setSingleChoiceItems(arrayOf(tr(R.string.language_system), "Türkçe", "English"), tags.indexOf(now).coerceAtLeast(0)) { d, i ->
                d.dismiss()
                AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tags[i]))
            }.show()
    }

    /** Uygulamada kullanılan yazı motoru ve fontların lisans metinleri */
    private fun showLicenses() {
        val files = listOf(tr(R.string.zigzag_lettering_engine_apache_2_0) to "zigzag/LICENSE", tr(R.string.zigzag_notices) to "zigzag/NOTICE",
            tr(R.string.zigzag_libraries_it_uses) to "zigzag/THIRD-PARTY-NOTICES.md") +
            Fonts.APP.map { tr(R.string.font_2, it.title) to it.id.replace("uygulama", "fonts") + ".txt" }
        MaterialAlertDialogBuilder(this).setTitle(tr(R.string.licenses)).setItems(files.map { it.first }.toTypedArray()) { _, i ->
            val lines = assets.open(files[i].second).bufferedReader().readLines()
            MaterialAlertDialogBuilder(this).setTitle(files[i].first).setPositiveButton(tr(R.string.ok), null)
                .setAdapter(object : android.widget.ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, lines) {
                    override fun isEnabled(position: Int) = false
                    override fun getView(position: Int, v: View?, parent: android.view.ViewGroup) =
                        (super.getView(position, v, parent) as TextView).apply { textSize = 12f; minHeight = 0; setPadding(paddingLeft, 2, paddingRight, 2) }
                }, null).show()
        }.setPositiveButton(tr(R.string.close), null).show()
    }

    /** Kategorinin içindeki "Ekle" düğmesi */
    private fun addHere() {
        MaterialAlertDialogBuilder(this).setTitle(tr(R.string.what_do_you_want_to_add))
            .setItems(arrayOf(tr(R.string.design), tr(R.string.subfolder))) { _, i -> if (i == 0) pickFiles() else newCategory(category) }.show()
    }

    // ---------- Telefon ----------

    /** Bulunan desenlere "İndirilenler" gibi yer adı verir. */
    private fun namePlaces(entries: List<Entry>, roots: Map<File, String>) {
        for (e in entries) { // dil değişmiş olabilir: her seferinde yeniden
            val dir = File(e.docId).parentFile ?: continue
            val drive = roots.entries.drop(1).firstOrNull { dir != it.key && dir.startsWith(it.key) }?.value
            e.place = roots[dir] ?: when {
                drive != null -> "$drive · ${folderName(dir)}"
                "/com.whatsapp.w4b/" in e.docId -> "WhatsApp Business"
                "/com.whatsapp/" in e.docId || dir.name.startsWith("WhatsApp") -> "WhatsApp"
                else -> folderName(dir)
            }
        }
    }

    private fun folderName(dir: File) = when (dir.name) { "Download" -> tr(R.string.downloads_2); "Documents" -> tr(R.string.documents); else -> dir.name }

    /** Bu klasörün altındaki (alt klasörler dahil) desenler */
    private fun under(dir: String?) = if (dir == null) device else device.filter { it.docId.startsWith("$dir/") }

    private fun folderEntry(dir: String): Entry {
        val inside = tree.folders(tree.enter(dir)).size
        val count = tree.total(dir)
        // Bellek sayılırken de klasörler açılabilir
        val counting = tree.drive(dir)?.let { !Device.isScanned(it) } == true
        return Entry(folderTitle(dir), dir, Uri.EMPTY, true, 0, tree.modified(dir)).also { e ->
            e.note = if (counting) (if (count > 0) tr(R.string.value_3, designs(count)) else tr(R.string.counting))
                else listOfNotNull(subfolders(inside).takeIf { inside > 0 }, if (count == 0) tr(R.string.no_designs) else designs(count)).joinToString(" · ")
        }
    }

    /** Takılı bellekte gezerken yalnızca açılan klasörü okur; bütün belleğin taranması beklenmez. */
    private fun openDrive() {
        val dir = folder ?: return
        if (!inTree || tree.drive(dir) == null) return
        thread {
            val list = Device.list(this, File(dir)) ?: emptyList()
            namePlaces(list.filter { !it.isDir }, roots)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                opened[dir] = list
                if (folder == dir && inTree && selection == null) { all = phoneView(); refresh(); index() }
            }
        }
    }

    /** Boyut ve dikiş bilgisini arka planda çıkarır. Bellekteki desenler ancak sıralama ya da filtre isterse okunur: USB yavaştır. */
    private fun index() {
        if (tab != Tab.PHONE) return
        val needed = favorites || prefs.filter != null || prefs.sort == Sort.SIZE || prefs.sort == Sort.STITCHES
        val list = if (inTree && tree.drive(folder) != null) (if (needed) all.filter { !it.isDir } else emptyList()) + device.filter { tree.drive(it.docId) == null }
            else device.filter { tree.drive(it.docId) == null } + if (needed) device.filter { tree.drive(it.docId) != null } else emptyList()
        startIndex(list)
    }

    private fun startIndex(list: List<Entry>) = Library.index(this, list) { left ->
        indexing = left
        if (!isDestroyed) refresh()
    }

    private fun phoneView(): List<Entry> {
        if (!inTree) return device
        val here = folder ?: tree.main
        val drive = tree.drive(folder)
        if (drive != null) opened[here]?.let { list -> return list.map { if (it.isDir) folderEntry(it.docId) else it } }
        return tree.folders(folder).map(::folderEntry) + (if (folder == null) unreadable.keys.toList() else emptyList()).map { Entry(it, it, Uri.EMPTY, true, 0, 0).apply { note = tr(R.string.cant_be_read) } } + device.filter { it.docId.substringBeforeLast('/') == here }
    }

    // ---------- Kategoriler ve yedek ----------

    private fun categoryNote(name: String): String {
        val tree = store.subtree(name)
        val inside = store.children(name).size
        val left = if (prefs.driveAccount == null) 0 else tree.sumOf { Drive.state(this).pending(store, it).size }
        return listOfNotNull(subfolders(inside).takeIf { inside > 0 }, "${tree.sumOf { store.designs(it).size }} desen",
            tr(R.string.to_upload, left).takeIf { left > 0 }).joinToString(" · ")
    }

    private fun listCategories(): List<Entry> {
        val c = category
        val inside = store.children(c).map { n -> Entry(n.leaf, n, Uri.EMPTY, true, 0, 0).also { it.note = categoryNote(n) } }
        return if (c == null) inside else inside + store.designs(c).filter { Formats.isEmbroidery(it.name) }
            .map { Entry(it.name, it.name, Uri.fromFile(it), false, it.length(), it.lastModified()) }
    }

    /** Drive durum yazısını, Yedek sayfasını ve kategori kartlarındaki sayıları tazeler. */
    private fun updateDrive() {
        if (tab == Tab.PHONE) return
        val entries = all
        thread {
            val left = Drive.pending(this)
            val total = store.list().sumOf { store.designs(it).size }
            if (inCategories) for (e in entries) if (e.isDir) e.note = categoryNote(e.docId)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                val error = prefs.driveError
                driveText = when {
                    prefs.driveAccount == null -> tr(R.string.backup_is_off)
                    left == 0 -> tr(R.string.backed_up)
                    error != null -> tr(R.string.waiting, designs(left), error)
                    else -> tr(R.string.to_upload_2, designs(left))
                }
                if (inCategories) refresh() else if (tab == Tab.BACKUP) showBackup(total, left, error)
            }
        }
    }

    private fun showBackup(total: Int, left: Int, error: String?) {
        val account = prefs.driveAccount
        fun text(id: Int, value: String?) = findViewById<TextView>(id).run { text = value; visibility = if (value == null) View.GONE else View.VISIBLE }
        text(R.id.backup_title, when {
            account == null -> tr(R.string.back_up_your_designs)
            left == 0 -> tr(R.string.all_categories_are_backed_up)
            else -> tr(R.string.waiting_to_be_uploaded, designs(left))
        })
        text(R.id.backup_text, if (account == null)
            tr(R.string.when_you_connect_google_drive_your)
            else tr(R.string.value_4, account, designs(total), categories(store.list().size)))
        text(R.id.backup_error, if (account == null) null else error)
        findViewById<Button>(R.id.backup_main).apply {
            text = if (account == null) tr(R.string.connect_google_drive) else tr(R.string.back_up_now)
            setOnClickListener { if (prefs.driveAccount == null) drive.connect() else drive.uploadNow() }
        }
        for (id in listOf(R.id.backup_restore, R.id.backup_disconnect)) findViewById<View>(id).visibility = if (account == null) View.GONE else View.VISIBLE
        text(R.id.backup_note, tr(R.string.the_designs_you_add_to_categories, DriveSync.ROOT))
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
        if (files.isNotEmpty()) dialogs.add(c, files, ::load)
    }

    private fun renameCategory(c: String) = dialogs.askName(tr(R.string.category_name), c.leaf, c.parentPath) { name ->
        val to = c.parentPath.child(name)
        store.rename(c, to)
        Drive.state(this).renameCategory(c, to)
        Drive.schedule(this)
        if (category == c) { category = to; changePlace() } else load()
    }

    private fun confirm(text: String, button: String, action: () -> Unit) {
        MaterialAlertDialogBuilder(this).setMessage(text)
            .setPositiveButton(button) { _, _ -> action() }.setNegativeButton(tr(R.string.cancel), null).show()
    }

    private fun deleteCategories(names: List<String>) {
        val what = if (names.size == 1) tr(R.string.the_category, names[0].leaf) else categories(names.size)
        val tree = names.flatMap(store::subtree)
        val inside = tree.size - names.size
        val contents = listOfNotNull(subfolders(inside).takeIf { inside > 0 }, designs(tree.sumOf { store.designs(it).size })).joinToString(", ")
        confirm(tr(R.string.delete_from_the_app_what_is, what, contents) +
            keptNote(tree.sumOf { Drive.state(this).pending(store, it).size }), tr(R.string.delete)) {
            try {
                for (c in names) { Drive.state(this).removedCategory(store, c); store.delete(c) }
            } catch (e: Exception) { message(e.message ?: tr(R.string.couldnt_delete)) }
            Drive.schedule(this)
            if (category in names) category = category?.parentPath
            changePlace()
        }
    }

    // ---------- Telefondan silme ve ayıklama ----------

    private fun deleteFiles(files: List<File>) {
        val what = if (files.size == 1) "\"${files[0].name}\"" else designs(files.size)
        confirm(tr(R.string.permanently_delete_from_the_phone_this_2, what), tr(R.string.delete)) {
            inBackground { files.filter { it.exists() && !it.delete() }.map { it.name } }
        }
    }

    private fun deleteFolders(dirs: List<File>) {
        val drive = dirs.firstNotNullOfOrNull { tree.drive(it.path) } ?: return deleteFolders(dirs, tree)
        // Bellek henüz sayılmamış ya da içi değişmiş olabilir: silmeden önce bu klasörlere yeniden bak
        progress.visibility = View.VISIBLE
        thread {
            val now = FolderTree(DeviceScanner(dirs).scan().map { it.path }, tree.main, listOf(drive))
            runOnUiThread { if (!isDestroyed) { progress.visibility = View.INVISIBLE; deleteFolders(dirs, now) } }
        }
    }

    private fun deleteFolders(dirs: List<File>, tree: FolderTree) {
        val inside = tree.below(dirs.map { it.path }).map(::File)
        val count = dirs.sumOf { tree.total(it.path) }
        if (count == 0) { message(tr(R.string.there_are_no_designs_to_delete)); return }
        val subs = inside.size - dirs.size
        val title = folderTitle(dirs[0].path)
        val what = when {
            dirs.size == 1 && subs == 0 -> tr(R.string.in_the_folder, title, designs(count))
            dirs.size == 1 -> tr(R.string.in_the_folder_and_its_subfolders, title, subs, designs(count))
            subs == 0 -> tr(R.string.in_folders, dirs.size, designs(count))
            else -> tr(R.string.in_folders_and_their_subfolders, dirs.size, designs(count))
        }
        confirm(tr(R.string.permanently_delete_from_the_phone_this_3, what), tr(R.string.delete)) {
            val roots = Device.roots(this).keys
            inBackground {
                // Telefonun kendi klasörleri (Download gibi) ve uygulama klasörleri boşalsa da kalsın
                inside.flatMap { d -> FileOps.deleteFolder(d, d in roots || roots.any { d.parentFile == it && d.name in SYSTEM_DIRS || d.startsWith(File(it, "Android")) }) }
            }
            opened.clear()
            if (dirs.any { it.path == folder }) folder = tree.up(folder!!)
        }
    }

    private fun inBackground(delete: () -> List<String>) = thread {
        val failed = delete()
        runOnUiThread {
            if (isDestroyed) return@runOnUiThread
            changePlace(false)
            if (failed.isNotEmpty()) message(tr(R.string.couldnt_be_deleted) + failed.joinToString("\n"))
        }
    }

    /** Ayıklanan desenlerin bulunduğu yeri açar. */
    private fun extracted(dir: File?, c: String?) {
        tab = if (dir != null) Tab.PHONE else Tab.CATEGORIES
        prefs.tab = tab
        category = c
        favorites = false
        folder = dir?.path
        if (dir != null) prefs.folders = true
        // Seçili sekmeyi dinleyiciyi çağırmadan işaretle
        findViewById<BottomNavigationView>(R.id.tabs).menu.findItem(TABS.entries.first { it.value == tab }.key).isChecked = true
        changePlace()
    }

    private fun removeDesigns(c: String, names: List<String>) = confirm(
        tr(R.string.remove_from_the_category_2, designs(names.size), c.leaf) +
            keptNote(Drive.state(this).pending(store, c).count { it.name in names }), tr(R.string.remove)
    ) {
        for (n in names) { Drive.state(this).removed(store, c, n); store.remove(c, n) }
        Drive.schedule(this)
        load()
    }

    private fun keptNote(notUploaded: Int) = tr(R.string.the_original_files_on_the_phone) + when {
        prefs.driveLast == null -> "."
        notUploaded == 0 -> tr(R.string.and_the_copies_uploaded_to_drive)
        else -> tr(R.string.but_some_are_not_on_drive, designs(notUploaded))
    }

    private fun open(e: Entry) {
        hideKeyboard()
        when {
            e.isDir && inCategories -> { favorites = false; category = e.docId; changePlace() }
            e.isDir && e.docId in unreadable -> message(unreadable[e.docId]!!)
            e.isDir -> { folder = tree.enter(e.docId); changePlace(rescan = false) }
            picking -> if (Formats.isReadable(e.name)) {
                scrolls[place] = grid.firstVisiblePosition to ((grid.getChildAt(0)?.top ?: 0) - grid.paddingTop)
                lastPick = Triple(folder, category, HashMap(scrolls))
                setResult(RESULT_OK, Intent().putExtra(DetailActivity.EXTRA_URI, e.uri.toString()).putExtra(DetailActivity.EXTRA_NAME, e.name)); finish()
            } else message(tr(R.string.this_format_has_no_preview_so))
            else -> startActivity(
                Intent(this, DetailActivity::class.java)
                    .putExtra(DetailActivity.EXTRA_URI, e.uri.toString())
                    .putExtra(DetailActivity.EXTRA_NAME, e.name)
                    .putExtra(DetailActivity.EXTRA_CATEGORY, category)
            )
        }
    }

    private fun message(text: String) {
        MaterialAlertDialogBuilder(this).setMessage(text).setPositiveButton(tr(R.string.ok), null).show()
    }

    // ---------- Çoklu seçim ----------

    private val selectionListener = object : AbsListView.MultiChoiceModeListener {
        override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
            if (picking) return false
            selection = mode
            dirs = null
            return true
        }

        /** Klasör mü desen mi seçiliyor; ilk dokunulan belirler, ikisi birlikte seçilmez */
        private var dirs: Boolean? = null

        private fun fill(menu: Menu) {
            if (dirs == true) {
                menu.add(0, MENU_DELETE_FOLDER, 0, tr(R.string.delete)).setIcon(R.drawable.ic_delete).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                if (inCategories) {
                    menu.add(0, MENU_MOVE, 1, tr(R.string.move)).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
                    menu.add(0, MENU_RENAME, 2, tr(R.string.rename)).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
                }
                menu.add(0, MENU_ALL, 4, tr(R.string.select_all)).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
                return
            }
            menu.add(0, MENU_SHARE, 0, R.string.share).setIcon(R.drawable.ic_share).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
            menu.add(0, MENU_COPY, 1, R.string.copy_usb).setIcon(R.drawable.ic_copy).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
            menu.add(0, MENU_MACHINE, 2, tr(R.string.send_to_machine_creativate)).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
            menu.add(0, MENU_ADD, 2, R.string.add_to_category).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
            menu.add(0, MENU_RENAME, 2, tr(R.string.rename)).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
            if (inCategories) menu.add(0, MENU_REMOVE, 3, tr(R.string.remove_from_category)).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
            else menu.add(0, MENU_DELETE_FILES, 3, tr(R.string.delete_from_phone)).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
            menu.add(0, MENU_ALL, 4, tr(R.string.select_all)).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
        }
        override fun onPrepareActionMode(mode: ActionMode, menu: Menu) = false
        override fun onItemCheckedStateChanged(mode: ActionMode, position: Int, id: Long, checked: Boolean) {
            val isDir = shown.getOrNull(position)?.isDir ?: return
            if (dirs == null) { dirs = isDir; fill(mode.menu) }
            else if (checked && isDir != dirs) { grid.setItemChecked(position, false); return }
            mode.title = tr(R.string.selected, grid.checkedItemCount)
            mode.menu.findItem(MENU_RENAME)?.isVisible = grid.checkedItemCount == 1
        }
        override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
            if (item.itemId == MENU_ALL) {
                for (i in shown.indices) if (shown[i].isDir == dirs && !grid.isItemChecked(i)) grid.setItemChecked(i, true)
                return true
            }
            val chosen = shown.indices.filter { grid.isItemChecked(it) }.map { shown[it] }
            val files = chosen.map { it.uri to it.name }
            mode.finish()
            when (item.itemId) {
                MENU_SHARE -> sharer.ask(files)
                MENU_MACHINE -> sharer.toMachine(files)
                MENU_DELETE_FILES -> deleteFiles(chosen.map { File(it.docId) })
                MENU_DELETE_FOLDER -> if (inCategories) deleteCategories(chosen.map { it.docId }) else deleteFolders(chosen.map { File(it.docId) })
                MENU_MOVE -> dialogs.move(chosen.map { it.docId }, ::load)
                MENU_RENAME -> chosen.singleOrNull()?.let { e -> if (e.isDir) renameCategory(e.docId) else dialogs.renameDesign(File(e.uri.path!!), category) { load() } }
                MENU_COPY -> copier.start(files)
                MENU_ADD -> dialogs.choose(files) { if (inCategories) load() }
                MENU_REMOVE -> category?.let { c -> removeDesigns(c, files.map { it.second }) }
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
        if (tab == Tab.BACKUP || picking) return true
        menu.add(0, MENU_COMPOSE, 0, tr(R.string.add_text_combine_designs)).setIcon(R.drawable.ic_text).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        if (category != null) {
            menu.add(0, MENU_RENAME, 1, tr(R.string.rename))
            menu.add(0, MENU_MOVE, 1, tr(R.string.move_category))
            menu.add(0, MENU_DELETE, 1, tr(R.string.delete_category))
        }
        if (folder != null) menu.add(0, MENU_DELETE_FOLDER, 1, tr(R.string.delete_folder))
        val fabrics = menu.addSubMenu(0, 0, 4, tr(R.string.fabric_color))
        for (f in Fabric.entries) fabrics.add(3, MENU_FABRIC + f.ordinal, 0, f.label).isChecked = f == fabric
        fabrics.setGroupCheckable(3, true, true)
        if (tab == Tab.PHONE && Device.allowed(this)) menu.add(0, MENU_DUPLICATES, 3, tr(R.string.find_identical_designs))
        menu.add(0, MENU_REFRESH, 5, tr(R.string.refresh))
        menu.add(0, MENU_LANGUAGE, 5, tr(R.string.language) + if (Text.locale.language == "en") "" else " / Language")
        menu.addSubMenu(0, 0, 6, tr(R.string.about)).apply {
            add(0, MENU_PRIVACY, 0, tr(R.string.privacy_policy))
            if (ads.hasChoices) add(0, MENU_ADS, 1, tr(R.string.ad_choices))
            add(0, MENU_LICENSES, 2, tr(R.string.licenses))
            add(0, MENU_SOURCE, 3, tr(R.string.source_code))
        }
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (val id = item.itemId) {
            MENU_RENAME -> category?.let(::renameCategory)
            MENU_MOVE -> category?.let { c -> dialogs.move(listOf(c)) {
                if (c !in store.list()) category = c.parentPath // yeni yerini göstermek yerine çıktığı yerde kal
                changePlace()
            } }
            MENU_DELETE -> category?.let { deleteCategories(listOf(it)) }
            MENU_DELETE_FOLDER -> folder?.let { deleteFolders(listOf(File(it))) }
            MENU_REFRESH -> load()
            MENU_LICENSES -> showLicenses()
            MENU_LANGUAGE -> chooseLanguage()
            MENU_PRIVACY -> browse(SITE + if (Text.locale.language == "tr") "gizlilik.html" else "privacy.html")
            MENU_ADS -> ads.showChoices()
            MENU_SOURCE -> browse(SOURCE)
            MENU_DUPLICATES -> startActivity(Intent(this, DuplicatesActivity::class.java))
            android.R.id.home -> if (picking && category == null && folder == null) finish() else goUp()
            MENU_COMPOSE -> startActivity(Intent(this, LettersActivity::class.java).putExtra(DetailActivity.EXTRA_CATEGORY, category))
            in MENU_FABRIC until MENU_FABRIC + Fabric.entries.size -> {
                item.isChecked = true
                prefs.fabric = Fabric.entries[id - MENU_FABRIC]
                settingsChanged()
                Drive.schedule(this)
            }
            else -> return super.onOptionsItemSelected(item)
        }
        return true
    }

    // ---------- Listeleme ----------

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        copier.save(outState)
        drive.save(outState)
        opener.save(outState)
        outState.putString("category", category)
        outState.putString("folder", folder)
        outState.putBoolean("favorites", favorites)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (copier.onResult(requestCode, resultCode, data) || drive.onResult(requestCode, resultCode, data) ||
            opener.onResult(requestCode, resultCode, data)) return
        if (requestCode == REQ_FILES && resultCode == RESULT_OK && data != null) addPicked(data)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_STORAGE) return
        // "Bir daha sorma" seçildiyse izin yalnızca uygulama ayarlarından verilebilir
        if (!Device.allowed(this) && permissions.isNotEmpty() && !shouldShowRequestPermissionRationale(permissions[0]))
            startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        load()
    }

    /** @param drives false ise takıldığından beri taranmış belleklere yeniden bakılmaz */
    private fun load(drives: Boolean = true) {
        val token = ++loadToken
        if (tab == Tab.BACKUP) { updateDrive(); return }
        val phone = tab == Tab.PHONE
        if (phone && !Device.allowed(this)) {
            device = emptyList(); all = emptyList()
            progress.visibility = View.INVISIBLE
            refresh()
            return
        }
        progress.visibility = View.VISIBLE
        var blocked = emptyMap<String, String>()
        thread {
            fun show(list: List<Entry>, roots: Map<File, String>, last: Boolean) {
              val shown = device
              val same = phone && list.size == shown.size && list.indices.all { list[it].docId == shown[it].docId && list[it].size == shown[it].size && list[it].modified == shown[it].modified }
              val newTree = if (phone) roots.keys.map { it.path }.let { r -> FolderTree(list.map { it.docId }, r.first(), r.drop(1), list.map { it.modified }) } else null
              runOnUiThread {
                if (token != loadToken || isDestroyed) return@runOnUiThread
                if (last) progress.visibility = View.INVISIBLE
                if (phone) {
                    this.roots = roots
                    if (!same) device = list
                    unreadable = blocked
                    tree = newTree!!
                    // İçinde gezilen bellek çıkarıldı
                    if (folder != null && roots.keys.none { File(folder!!).startsWith(it) }) { folder = null; changePlace(rescan = false) }
                    all = phoneView()
                    showPath()
                } else all = list
                refresh()
                if (phone && last) openDrive()
                if (last || !same) { if (phone) index() else startIndex(list) }
                if (last) updateDrive()
              }
            }
            if (!phone) { show(listCategories(), emptyMap(), true); return@thread }
            val roots = Device.roots(this)
            blocked = Device.unreadable(this)
            val known = Device.present(Device.known(this), roots.keys)
            namePlaces(known, roots)
            // Takılı bellek taranmadan önce de görünsün ve açılabilsin
            if (known.isNotEmpty() || roots.size > 1 || blocked.isNotEmpty()) show(known, roots, false)
            val found = Device.scan(this, drives, { token != loadToken || isDestroyed }) { namePlaces(it, roots); show(it, roots, false) }
            if (token != loadToken) return@thread
            namePlaces(found, roots)
            show(found, roots, true)
        }
    }

    /** "Çiçek" → "cicek": aramada büyük/küçük harf ve Türkçe karakter farkı gözetilmez. */
    private fun plain(s: String) = Normalizer.normalize(s.lowercase(TR), Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "").replace('ı', 'i')

    /** Arama, filtre ve sıralamayı uygular. */
    private fun refresh() {
        if (selection != null) return // seçim sırasında konumlar değişmesin
        val hoop = prefs.filter
        val collator = Collator.getInstance(Text.locale)
        val byName = Comparator<Entry> { a, b -> collator.compare(a.name, b.name) }
        val order: Comparator<Entry> = when (prefs.sort) {
            Sort.NAME -> byName
            Sort.DATE -> compareByDescending<Entry> { it.modified }.then(byName)
            Sort.SIZE -> compareBy<Entry> { e -> e.info?.takeIf { it.ok }?.let { maxOf(it.w, it.h) } ?: Float.MAX_VALUE }.then(byName)
            Sort.STITCHES -> compareBy<Entry> { e -> e.info?.takeIf { it.ok }?.stitches ?: Int.MAX_VALUE }.then(byName)
        }
        // Önce takılı bellekler, sonra klasörler
        val usb = if (inTree) drives.toSet() + unreadable.keys else emptySet()
        // Sayılmış bellekte deseni olmayan klasörler sona kalır
        val counted = inTree && tree.drive(folder)?.let(Device::isScanned) == true
        val first = compareBy<Entry>({ !it.isDir }, { it.docId !in usb }, { counted && it.isDir && tree.total(it.docId) == 0 })
        val notes = Drive.notes(this)
        // Klasörde arama alt klasörlere de bakar
        val source = if (inTree && query.isNotEmpty()) all.filter { it.isDir } + under(folder) else all
        val items = source.filter { e ->
            (!favorites || notes.get(e.md5)?.star == true) &&
                (query.isEmpty() || plain(e.name).contains(plain(query)) ||
                notes.get(e.md5)?.let { plain(it.text).contains(plain(query)) } == true ||
                e.isDir && e.place?.let { plain(it).contains(plain(query)) } == true) &&
                (hoop == null || e.isDir || e.info?.let { it.ok && hoop.fit(it.w, it.h) != Hoop.Fit.NO } == true)
        }
        shown = try {
            items.sortedWith(first.then(order))
        } catch (_: IllegalArgumentException) {
            // Sıralama sürerken arka plan bir özeti doldurdu; sonraki yenilemede düzelir
            items.sortedWith(first.then(byName))
        }
        adapter.notifyDataSetChanged()
        scrollTo?.takeIf { shown.isNotEmpty() }?.let { (at, top) -> grid.setSelectionFromTop(at.coerceAtMost(shown.lastIndex), top); scrollTo = null }

        val designs = shown.count { !it.isDir }
        val total = source.count { !it.isDir }
        val scanning = progress.visibility == View.VISIBLE
        val opening = inTree && tree.drive(folder) != null && folder !in opened
        val denied = tab == Tab.PHONE && !Device.allowed(this)
        val inFolders = tab == Tab.PHONE && prefs.folders && folder == null && !favorites
        for (id in listOf(R.id.search_bar, R.id.chips)) findViewById<View>(id).visibility = if (denied) View.GONE else View.VISIBLE
        status.text = if (denied) "" else buildString {
            if (inCategories && category == null) append(categories(all.size))
            else if (inFolders) append(tr(R.string.value_5, folders(all.size), designs(device.size)))
            else {
                val inside = all.size - total
                // Bellek sayılırken toplam henüz belli değildir
                val counting = inTree && tree.drive(folder)?.let { !Device.isScanned(it) } == true
                if (opening) append(tr(R.string.opening))
                else if (counting && query.isEmpty() && prefs.filter == null) append(listOfNotNull(subfolders(inside).takeIf { inside > 0 }, designs(total).takeIf { total > 0 }).joinToString(", "))
                else {
                if (inside > 0) append(tr(R.string.value_6, subfolders(inside)))
                if (inside > 0 && inTree && query.isEmpty() && prefs.filter == null) append("${tree.total(folder!!)} desen")
                else append(if (designs == total) designs(total) else tr(R.string.value_7, designs, designs(total)))
                }
            }
            if (inCategories && driveText.isNotEmpty()) append("  ·  $driveText")
            if (scanning && tab == Tab.PHONE) append(tr(R.string.searching))
            else if (indexing > 0) append(tr(R.string.checking_files, indexing))
        }
        when {
            denied -> showEmpty(tr(R.string.to_find_and_manage_all_the, getString(R.string.app_name)), tr(R.string.allow)) {
                Device.askPermission(this, REQ_STORAGE)
            }
            all.isEmpty() && (scanning && tree.drive(folder) == null || opening) -> empty.visibility = View.GONE
            all.isEmpty() && inCategories && category == null -> showEmpty(
                tr(R.string.no_categories_yet_create_a_category))
            all.isEmpty() && inCategories -> showEmpty(tr(R.string.this_category_is_empty_use_add))
            all.isEmpty() && folder != null -> showEmpty(tr(R.string.there_are_no_designs_in_this))
            all.isEmpty() -> showEmpty(tr(R.string.no_embroidery_designs_were_found_on), tr(R.string.search_again)) { load() }
            shown.isEmpty() && favorites && query.isEmpty() && prefs.filter == null ->
                showEmpty(tr(R.string.no_favorite_designs_here_open_a))
            shown.isEmpty() && indexing == 0 -> showEmpty(tr(R.string.no_designs_match_the_search_or))
            else -> empty.visibility = View.GONE
        }
        ads.want(tab != Tab.BACKUP && !denied && shown.any { !it.isDir })
    }

    private fun showEmpty(text: String, button: String? = null, action: () -> Unit = {}) {
        empty.visibility = View.VISIBLE
        findViewById<TextView>(R.id.empty_text).text = text
        findViewById<Button>(R.id.empty_button).apply {
            visibility = if (button == null) View.GONE else View.VISIBLE
            this.text = button
            setOnClickListener { action() }
        }
    }
}
