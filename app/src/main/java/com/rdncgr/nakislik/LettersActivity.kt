package com.rdncgr.nakislik

import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.activity.addCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.chip.Chip
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.slider.Slider
import java.io.File
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.roundToInt

/**
 * Kasnağa saten yazılar ve desenler yerleştirir; sonucu yeni bir VP3 olarak kaydeder. Asıl desenler değişmez.
 * Desenle ([DetailActivity.EXTRA_URI]) ya da boş kasnakla açılır.
 */
class LettersActivity : AppCompatActivity() {
    private companion object {
        const val STATE = "composition"
        const val STATE_SELECTED = "selected"
        const val REQ_DESIGN = 1
        const val REQ_FONT = 2
        const val KEEP_MS = 7 * 24 * 3600 * 1000L
        const val MAX_TEXT = 80
        const val MENU_UNDO = 1
        val COLORS = intArrayOf(0x000000, 0xFFFFFF, 0x7F7F7F, 0xC62828, 0xE91E63, 0xF8BBD0, 0xEF6C00, 0xF9C80E, 0xB8860B, 0x6D4C41,
            0x2E7D32, 0x8BC34A, 0x00897B, 0x4FC3F7, 0x1565C0, 0x1A237E, 0x6A1B9A, 0xB39DDB)
    }

    private lateinit var canvas: ComposeView
    private lateinit var letters: Letters
    private val fonts = HashMap<String, LetterFont>()
    /** Desen katmanlarının dikişleri; anahtar [Layer.source] */
    private val designs = HashMap<String, Design>()
    private var colors = emptyList<Int>()
    /** Katmanların son hazırlanan dikişleri; yenisi hazırlanırken ekranda bunlar durur */
    private val ready = HashMap<Int, Pair<String, Stitched>>()
    private val sizes = HashMap<Int, Float>()
    private val failed = HashMap<Int, String>()
    private var comp: Composition? = null
    /** Boyuna henüz karışılmamış yeni yazılar */
    private val fresh = HashSet<Int>()
    private val history = ArrayDeque<Composition>()
    private var selected = -1
    private var saved = true
    /** Parmak ya da kaydırıcı hareketi başlamadan önceki durum */
    private var before: Composition? = null
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_letters)
        fitScreen()
        setSupportActionBar(findViewById(R.id.toolbar))
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        title = tr(R.string.text_and_design)
        letters = Letters(applicationContext)
        canvas = findViewById(R.id.canvas)
        canvas.fabric = Prefs(this).fabric
        canvas.stitches = { l -> if (l.text == null) designs[l.source]?.let { it to 100f } else ready[l.id]?.let { it.second.design to sizes[l.id]!! } }
        canvas.onSelect = ::select
        canvas.onEdit = ::editText
        canvas.onChange = { l, done -> change(l, done) }
        buildPanel()
        onBackPressedDispatcher.addCallback(this) { leave() }

        val old = savedInstanceState?.getString(STATE)?.let(Composition::fromJson)
        val uri = intent.getStringExtra(DetailActivity.EXTRA_URI)?.let(Uri::parse)
        thread {
            File(cacheDir, "katman").listFiles()?.filter { it.lastModified() < System.currentTimeMillis() - KEEP_MS }?.forEach { it.delete() }
            for (f in Fonts.APP) f.info(this)
            val first = if (old == null && uri != null) runCatching { read(uri, intent.getStringExtra(DetailActivity.EXTRA_NAME) ?: "desen.vp3") } else null
            // Uygulama kapanıp açıldıysa katmanların desenlerini ve fontlarını yeniden oku
            val again = old?.layers.orEmpty().filter { it.text == null }.map { it.source }.distinct()
                .mapNotNull { p -> runCatching { p to Formats.read(p, File(p).readBytes()) }.getOrNull() }
            val used = old?.layers.orEmpty().filter { it.text != null }.mapNotNull { Fonts.find(this, it.font) }
            used.forEach { it.info(this) }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                designs.putAll(again)
                used.forEach { fonts[it.id] = it }
                comp = old?.let { c -> c.copy(layers = c.layers.filter { if (it.text == null) it.source in designs else it.font in fonts }) }
                    ?: Composition(Hoop.H260, false, emptyList())
                if (old != null) { saved = false; selected = savedInstanceState.getInt(STATE_SELECTED, -1) }
                show()
                first?.onSuccess { (source, name, d) -> addDesign(source, name, d); history.clear(); saved = true; selected = -1; show() }
                    ?.onFailure { message(getString(R.string.load_error) + ": " + (it.message ?: "")) }
                if (old != null && comp!!.layers.size < old.layers.size) message(tr(R.string.some_layers_couldnt_be_reopened))
                if (old == null && first?.isFailure != true) addText()
            }
        }
    }

    /** Deseni okur ve uygulamaya kopyalar: gönderen uygulamanın izni sonradan kalkabilir. @return kopyanın yolu, ad, desen */
    private fun read(uri: Uri, name: String): Triple<String, String, Design> {
        val bytes = Library.readBytes(this, uri)
        val d = Formats.read(name, bytes)
        val f = File(File(cacheDir, "katman").apply { mkdirs() }, md5(bytes) + "." + Formats.extension(name))
        f.writeBytes(bytes)
        return Triple(f.path, name, d)
    }

    private fun addDesign(source: String, name: String, d: Design) {
        val c = comp ?: return
        designs[source] = d
        // İlk katman bir desense kasnak ona göre seçilir
        val hoop = Hoop.smallestFor(d.widthMm, d.heightMm) ?: Hoop.DREAM
        val start = if (c.layers.isNotEmpty()) c else Composition(hoop, hoop.fit(d.widthMm, d.heightMm) == Hoop.Fit.ROTATED, emptyList())
        val l = Layer(nextId(c), source = source, name = name)
        selected = l.id
        // Desen yazılardan önce dikilir, yoksa yazının üstünü kapatır
        val at = start.layers.indexOfFirst { it.text != null }.let { if (it < 0) start.layers.size else it }
        apply(start.copy(layers = start.layers.take(at) + l + start.layers.drop(at)))
    }

    private fun nextId(c: Composition) = (c.layers.maxOfOrNull { it.id } ?: 0).coerceAtLeast(history.maxOfOrNull { h -> h.layers.maxOfOrNull { it.id } ?: 0 } ?: 0) + 1

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data == null) return
        if (requestCode == REQ_DESIGN) {
            val uri = data.getStringExtra(DetailActivity.EXTRA_URI)?.let(Uri::parse) ?: return
            val name = data.getStringExtra(DetailActivity.EXTRA_NAME) ?: "desen.vp3"
            thread {
                val result = runCatching { read(uri, name) }
                whenReady { result.onSuccess { (s, n, d) -> addDesign(s, n, d) }.onFailure { message(tr(R.string.couldnt_read_the_design, it.message)) } }
            }
        } else if (requestCode == REQ_FONT) thread {
            val result = runCatching { Fonts.add(this, data.data!!) }
            whenReady { result.onSuccess(::useFont).onFailure { message(it.message ?: tr(R.string.couldnt_add_the_font)) } }
        }
    }

    /** Seçim ekranı açıkken uygulama kapanmışsa önce katmanların geri yüklenmesi beklenir. */
    private fun whenReady(action: () -> Unit) {
        runOnUiThread { if (!isDestroyed) { if (comp != null) action() else canvas.postDelayed({ whenReady(action) }, 100) } }
    }

    // ---------- Durum ----------

    /** Yeni durumu geri alınabilir biçimde uygular. */
    private fun apply(c: Composition) {
        val now = before ?: comp
        before = null
        if (c == now) { show(); return }
        now?.let { history.addLast(it); if (history.size > 50) history.removeFirst() }
        comp = c
        saved = false
        show()
    }

    private fun change(l: Layer, done: Boolean) {
        val c = comp ?: return
        if (before == null) before = c
        if (done) apply(c.with(l)) else {
            comp = c.with(l)
            canvas.composition = comp
            showSize(l)
        }
    }

    private fun select(id: Int) {
        selected = id
        show()
    }

    private fun selectedLayer() = comp?.layers?.firstOrNull { it.id == selected }
    private fun selectedText() = comp?.layers?.firstOrNull { it.id == selected && it.text != null }

    private fun undo() {
        val c = history.removeLastOrNull() ?: return
        before = null
        comp = c
        if (c.layers.none { it.id == selected }) selected = -1
        saved = false
        show()
    }

    /** Ekranı duruma uydurur ve eksik dikişleri hazırlatır. */
    private fun show() {
        val c = comp ?: return
        for (id in ready.keys.toList()) if (c.layers.none { it.id == id }) { ready.remove(id); failed.remove(id); letters.cancel(id) }
        for (l in c.layers) if (l.text != null && ready[l.id]?.first != l.key && failed[l.id] != l.key) prepare(l)
        canvas.selected = selected
        canvas.composition = c
        invalidateOptionsMenu()
        val chip = findViewById<Chip>(R.id.hoop)
        chip.text = tr(R.string.hoop_3, hoopName(c.hoop, c.turned))
        findViewById<Chip>(R.id.layers).text = tr(R.string.layers, c.layers.size)
        val l = selectedLayer()
        findViewById<View>(R.id.panel).visibility = if (l == null) View.GONE else View.VISIBLE
        for (id in listOf(R.id.font, R.id.edit, R.id.colors_scroll)) findViewById<View>(id).visibility = if (l?.text == null) View.GONE else View.VISIBLE
        if (l != null) showSize(l)
        if (l?.text != null) {
            findViewById<Chip>(R.id.font).apply { val f = fonts.getValue(l.font); text = "${f.title} ▾"; typeface = f.typeface(context) }
            buildColors()
            val row = findViewById<LinearLayout>(R.id.colors)
            for (i in 0 until row.childCount) row.getChildAt(i).let { it.isSelected = it.tag == l.rgb; mark(it) }
        }
        showStatus()
    }

    private fun prepare(l: Layer) = letters.sew(l) { result ->
        if (isDestroyed) return@sew
        val now = comp?.layers?.firstOrNull { it.id == l.id }
        if (now == null || now.key != l.key) return@sew
        val s = result.getOrNull()
        if (s != null && fresh.remove(l.id)) {
            // Yeni yazı kasnağa sığmıyorsa sığacak boya iner; kullanıcı sonradan büyütebilir
            val c = comp!!
            val room = (if (c.turned) c.hoop.h else c.hoop.w) - 8f
            if (s.design.widthMm > room) {
                val size = (now.size * room / s.design.widthMm * 2).toInt() / 2f
                if (size >= ComposeView.range(now).start) {
                    comp = c.with(now.copy(size = size))
                    show()
                    return@sew
                }
            }
        }
        result.onSuccess { ready[l.id] = l.key to it; sizes[l.id] = l.size; failed.remove(l.id); canvas.refresh() }
            .onFailure { failed[l.id] = l.key; message(it.message ?: tr(R.string.couldnt_prepare_the_text_2)) }
        showStatus()
    }

    private fun waiting() = comp?.layers.orEmpty().any { it.visible && it.text != null && ready[it.id]?.first != it.key }

    private fun merged(): Design? {
        val c = comp ?: return null
        val parts = c.layers.filter { it.visible }.mapNotNull { l ->
            (if (l.text == null) designs[l.source] else ready[l.id]?.second?.design)?.let { Composer.place(it, l) }
        }
        return if (parts.isEmpty()) null else Composer.merge(parts)
    }

    private fun showStatus() {
        val c = comp ?: return
        val wait = waiting()
        val stuck = c.layers.any { it.visible && it.text != null && failed[it.id] == it.key }
        findViewById<View>(R.id.progress).visibility = if (wait && !stuck) View.VISIBLE else View.GONE
        val d = merged()
        for (b in listOf(R.id.save, R.id.send)) findViewById<Button>(b).isEnabled = d != null && !wait && !busy
        val info = findViewById<TextView>(R.id.info)
        var serious = c.layers.isNotEmpty()
        val warning = when {
            stuck -> tr(R.string.couldnt_prepare_the_text_change_the)
            d == null -> if (c.layers.isEmpty()) tr(R.string.the_hoop_is_empty_add_text) else tr(R.string.all_layers_are_hidden)
            !Composer.fits(d, c.hoop, c.turned) -> tr(R.string.it_goes_outside_the_hoop_make)
            else -> c.layers.filter { it.visible }.sortedByDescending { it.id == selected }.firstNotNullOfOrNull { l ->
                if (l.text == null) Composer.scaleAdvice(l.size) else ready[l.id]?.takeIf { it.first == l.key }?.let { Composer.advice(it.second.notes) }
            }
                ?.also { serious = false }
                ?: if (d.stitchCount > MACHINE_MAX_STITCHES) tr(R.string.more_than_500_000_stitches_many_2) else null
        }
        info.text = if (warning != null) "⚠ $warning" else fmt("%.0f × %.0f mm", d!!.widthMm, d.heightMm) + "  ·  ${stitches(d.stitchCount)}  ·  ${colors(d.blocks.size)}  ·  ${sewingTime(d)}"
        info.setTextColor(MaterialColors.getColor(info, if (warning != null && serious) androidx.appcompat.R.attr.colorError
            else com.google.android.material.R.attr.colorOnSurfaceVariant))
    }

    // ---------- Yazı paneli ----------

    private fun buildPanel() {
        findViewById<View>(R.id.font).setOnClickListener { chooseFont() }
        findViewById<Slider>(R.id.size).apply {
            addOnChangeListener { _, value, user ->
                if (user) selectedLayer()?.let { change(it.copy(size = value.roundToInt().toFloat()), false) }
            }
            addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
                override fun onStartTrackingTouch(s: Slider) {}
                override fun onStopTrackingTouch(s: Slider) { selectedLayer()?.let { change(it, true) } }
            })
        }
        findViewById<View>(R.id.edit).setOnClickListener { selectedText()?.let { editText(it.id) } }
        findViewById<View>(R.id.add).setOnClickListener { if (comp != null) addText() }
        findViewById<View>(R.id.add_design).setOnClickListener {
            @Suppress("DEPRECATION")
            if (comp != null) startActivityForResult(Intent(this, MainActivity::class.java).putExtra(EXTRA_PICK, true), REQ_DESIGN)
        }
        findViewById<View>(R.id.layers).setOnClickListener { if (comp != null) showLayers() }
        findViewById<View>(R.id.hoop).setOnClickListener { chooseHoop() }
        findViewById<View>(R.id.save).setOnClickListener { save(false) }
        findViewById<View>(R.id.send).setOnClickListener { save(true) }
    }

    private fun showSize(l: Layer) {
        findViewById<TextView>(R.id.size_text).text = if (l.text != null) tr(R.string.text_height, fmt(if (l.size % 1 == 0f) "%.0f" else "%.1f", l.size))
            else designs[l.source]!!.let { tr(R.string.percent, fmt("%.0f", l.size)) + fmt("\n%.0f × %.0f mm", it.widthMm * l.size / 100, it.heightMm * l.size / 100) }
        val range = ComposeView.range(l)
        findViewById<Slider>(R.id.size).apply {
            // Değer hiçbir an aralığın dışında kalmasın
            if (valueFrom != range.start || valueTo != range.endInclusive) { valueFrom = minOf(range.start, value); valueTo = maxOf(range.endInclusive, value) }
            value = l.size.coerceIn(range)
            valueFrom = range.start; valueTo = range.endInclusive
        }
    }

    /** Fontları seçili yazıyla gösteren liste */
    private fun chooseFont() {
        val l = selectedText() ?: return
        val sheet = BottomSheetDialog(this)
        val list = ListView(this).apply { divider = null; isNestedScrollingEnabled = true }
        val dp = resources.displayMetrics.density
        val pad = (16 * dp).toInt()
        val sample = l.text!!.lines().first().take(28)
        list.addHeaderView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, 0)
            addView(TextView(context).apply { text = tr(R.string.font); textSize = 20f })
            addView(Button(context, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
                text = tr(R.string.add_a_font_file_ttf_otf)
                setTextColor(MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary))
                setOnClickListener {
                    sheet.dismiss()
                    @Suppress("DEPRECATION")
                    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), REQ_FONT)
                }
            }, LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }, null, false)
        var rows = emptyList<Any>() // grup başlığı ya da font
        val adapter = object : BaseAdapter() {
            override fun getCount() = rows.size
            override fun getItem(i: Int) = rows[i]
            override fun getItemId(i: Int) = i.toLong()
            override fun getViewTypeCount() = 2
            override fun getItemViewType(i: Int) = if (rows[i] is LetterFont) 1 else 0
            override fun isEnabled(i: Int) = rows[i] is LetterFont
            override fun getView(i: Int, old: View?, parent: ViewGroup): View {
                val f = rows[i] as? LetterFont ?: return ((old as? TextView) ?: TextView(this@LettersActivity).apply {
                    textSize = 13f; setPadding(pad, pad, pad, pad / 4)
                    setTextColor(MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary))
                }).apply { text = (rows[i] as LetterFont.Group).label }
                val row = (old as? LinearLayout) ?: LinearLayout(this@LettersActivity).apply {
                    orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, pad / 2)
                    addView(TextView(context).apply { textSize = 24f; maxLines = 1; setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface)) })
                    addView(TextView(context).apply { textSize = 12f })
                }
                val missing = f.info(this@LettersActivity).missing(sample)
                (row.getChildAt(0) as TextView).apply { text = sample; typeface = f.typeface(context); alpha = if (missing.isEmpty()) 1f else .35f }
                (row.getChildAt(1) as TextView).text = (if (f.id == selectedText()?.font) "✓ " else "") + f.title + if (missing.isEmpty()) "" else tr(R.string.missing, missing)
                return row
            }
        }
        list.adapter = adapter
        fun fill(all: List<LetterFont>, last: Boolean) {
            rows = LetterFont.Group.entries.flatMap { g -> all.filter { it.group == g }.let { if (it.isEmpty()) emptyList() else listOf<Any>(g) + it } }
            adapter.notifyDataSetChanged()
            if (last) list.setSelection((rows.indexOfFirst { (it as? LetterFont)?.id == l.font } - 1).coerceAtLeast(0))
        }
        fill(Fonts.APP, false)
        thread { val all = Fonts.all(this); runOnUiThread { if (!isDestroyed) fill(all, true) } }
        list.setOnItemClickListener { _, _, i, _ -> (list.getItemAtPosition(i) as? LetterFont)?.let { sheet.dismiss(); useFont(it) } }
        list.setOnItemLongClickListener { _, _, i, _ ->
            val f = list.getItemAtPosition(i) as? LetterFont
            if (f?.group != LetterFont.Group.OWN) return@setOnItemLongClickListener false
            if (comp!!.layers.any { it.font == f.id }) message(tr(R.string.this_font_is_used_by_text))
            else MaterialAlertDialogBuilder(this).setMessage(tr(R.string.delete_the_font_from_the_app, f.title)).setPositiveButton(tr(R.string.delete)) { _, _ ->
                Fonts.remove(f); fill(rows.filterIsInstance<LetterFont>() - f, false)
            }.setNegativeButton(tr(R.string.cancel), null).show()
            true
        }
        sheet.setContentView(list)
        sheet.behavior.peekHeight = resources.displayMetrics.heightPixels * 2 / 3
        sheet.show()
    }

    private fun useFont(f: LetterFont) {
        val l = selectedText() ?: return
        val missing = f.info(this).missing(l.text!!)
        if (missing.isNotEmpty()) { message(tr(R.string.the_font_doesnt_have_these_characters, f.title, missing)); return }
        fonts[f.id] = f
        apply(comp!!.with(l.copy(font = f.id)))
    }

    /** Önce kasnaktaki desenlerin iplikleri: aynı renk seçilirse yeni iplik gerekmez. */
    private fun buildColors() {
        val own = comp!!.layers.filter { it.text == null }.flatMap { designs[it.source]!!.blocks }.map { it.thread.rgb and 0xFFFFFF }.distinct()
        val row = findViewById<LinearLayout>(R.id.colors)
        if (own == colors && row.childCount > 0) return
        colors = own
        row.removeAllViews()
        val side = (48 * resources.displayMetrics.density).toInt()
        for (rgb in (own + COLORS.toList()).distinct()) row.addView(View(this).apply {
            tag = rgb
            contentDescription = (if (rgb in own) tr(R.string.color_in_the_design) else tr(R.string.color_2)) + "#%06X".format(rgb)
            setOnClickListener { selectedText()?.let { apply(comp!!.with(it.copy(rgb = rgb))) } }
            mark(this)
        }, LinearLayout.LayoutParams(side, side))
    }

    private fun mark(v: View) {
        val dp = resources.displayMetrics.density
        val dot = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor((v.tag as Int) or (0xFF shl 24))
            if (v.isSelected) setStroke((4 * dp).toInt(), MaterialColors.getColor(v, androidx.appcompat.R.attr.colorPrimary)) else setStroke(dp.toInt(), 0x60808080)
        }
        v.background = android.graphics.drawable.InsetDrawable(dot, ((if (v.isSelected) 4 else 8) * dp).toInt())
    }

    private fun addText() = askText(null, Fonts.APP[0]) { text ->
        val c = comp ?: return@askText
        val used = c.layers.lastOrNull { it.text != null }
        val font = used?.font?.let(fonts::get)?.takeIf { it.info(this).missing(text).isEmpty() }
            ?: Fonts.APP.first { it.info(this).missing(text).isEmpty() }
        fonts[font.id] = font
        val h = (if (c.turned) c.hoop.w else c.hoop.h) / 2f
        val size = used?.size ?: 25f
        // Desenin altı, üstü ya da ortası: başka bir yazının üstüne gelmeyen ilk yer
        val d = merged()
        val edge = (h - size / 2 - 4).coerceAtLeast(0f)
        val y = if (d == null) 0f else listOf(d.maxY / 10 + size / 2 + 4, d.minY / 10 - size / 2 - 4, 0f, h / 2, -h / 2)
            .map { it.coerceIn(-edge, edge) }
            .let { all -> all.firstOrNull { y -> c.layers.none { it.text != null && kotlin.math.abs(it.y - y) < (it.size + size) / 2 } } ?: all[0] }
        val l = Layer(nextId(c), text, font.id, size, used?.rgb ?: 0, 0f, y)
        selected = l.id
        fresh.add(l.id)
        apply(c.copy(layers = c.layers + l))
    }

    private fun editText(id: Int) {
        val l = comp?.layers?.firstOrNull { it.id == id && it.text != null } ?: return
        askText(l.text, fonts.getValue(l.font)) { text -> comp?.layers?.firstOrNull { it.id == id }?.let { apply(comp!!.with(it.copy(text = text))) } }
    }

    private fun askText(current: String?, font: LetterFont, done: (String) -> Unit) {
        val input = EditText(this).apply {
            setText(current); setSelection(text.length)
            hint = tr(R.string.for_example_happy_birthday)
            textSize = 24f
            typeface = font.typeface(context)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            filters = arrayOf(InputFilter.LengthFilter(MAX_TEXT))
            maxLines = 4
        }
        val pad = (20 * resources.displayMetrics.density).toInt()
        val d = MaterialAlertDialogBuilder(this).setTitle(if (current == null) tr(R.string.add_text) else tr(R.string.edit_text))
            .setView(FrameLayout(this).apply { setPadding(pad, pad / 2, pad, 0); addView(input) })
            .setPositiveButton(tr(R.string.ok), null).setNegativeButton(tr(R.string.cancel), null).create()
        d.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        d.show()
        input.requestFocus()
        val ok = d.getButton(android.content.DialogInterface.BUTTON_POSITIVE)
        fun check() { ok.isEnabled = input.text.isNotBlank() }
        input.doAfterTextChanged { check() }
        check()
        ok.setOnClickListener {
            // Klavyeler düz kesme yerine kıvrık olanını, boşluk yerine bölünmez boşluk yazabilir
            val text = input.text.toString().replace('\u00A0', ' ').replace("\r", "").lines().joinToString("\n") { it.trim() }.trim()
            // Yeni yazıda uygun font seçilir; düzenlemede seçili font aranır
            val missing = if (current != null) font.info(this).missing(text) else Fonts.APP.map { it.info(this).missing(text) }.minBy { it.length }
            if (missing.isNotEmpty()) input.error = tr(R.string.these_characters_cant_be_sewn, missing) else { d.dismiss(); done(text) }
        }
    }

    // ---------- Katmanlar ve kasnak ----------

    private fun showLayers() {
        val sheet = BottomSheetDialog(this)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val dp = resources.displayMetrics.density
        val pad = (16 * dp).toInt()
        fun fill() {
            list.removeAllViews()
            val c = comp ?: return
            list.addView(TextView(this).apply { text = tr(R.string.layers_2); textSize = 20f; setPadding(pad, pad, pad, 0) })
            list.addView(TextView(this).apply { text = tr(R.string.the_bottom_one_is_sewn_first); setPadding(pad, 0, pad, pad / 2) })
            for ((i, l) in c.layers.withIndex().reversed()) {
                val title = l.text?.replace('\n', ' ') ?: l.name
                fun button(icon: Int, label: String, on: Boolean = true, act: () -> Unit) = ImageButton(this).apply {
                    setImageResource(icon)
                    contentDescription = "$label: $title"
                    isEnabled = on
                    alpha = if (on) 1f else .3f
                    setBackgroundResource(android.util.TypedValue().also { theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, it, true) }.resourceId)
                    setOnClickListener { act(); fill() }
                }
                fun swap(j: Int) = apply(c.copy(layers = c.layers.toMutableList().also { it[i] = it[j]; it[j] = l }))
                val side = (44 * dp).toInt()
                list.addView(LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(pad / 2, 0, pad / 2, 0)
                    addView(button(if (l.visible) R.drawable.ic_eye else R.drawable.ic_eye_off, if (l.visible) tr(R.string.hide) else tr(R.string.show)) {
                        apply(c.with(l.copy(visible = !l.visible)))
                    }, side, side)
                    addView(TextView(context).apply {
                        text = title
                        textSize = 16f
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        gravity = Gravity.CENTER_VERTICAL
                        if (l.text != null) typeface = fonts[l.font]?.typeface(context)
                        if (l.id == selected) setTextColor(MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary))
                        setPadding(pad / 2, 0, pad / 2, 0)
                        setOnClickListener { select(l.id); sheet.dismiss() }
                    }, LinearLayout.LayoutParams(0, (56 * dp).toInt(), 1f))
                    addView(button(R.drawable.ic_up, tr(R.string.move_up), i < c.layers.lastIndex) { swap(i + 1) }, side, side)
                    addView(button(R.drawable.ic_down, tr(R.string.move_down), i > 0) { swap(i - 1) }, side, side)
                    addView(button(R.drawable.ic_delete, tr(R.string.delete)) {
                        if (selected == l.id) selected = -1
                        apply(c.copy(layers = c.layers - l))
                    }, side, side)
                })
            }
            list.addView(View(this), 1, pad)
        }
        fill()
        sheet.setContentView(androidx.core.widget.NestedScrollView(this).apply { addView(list) })
        sheet.show()
    }

    private fun hoopName(h: Hoop, turned: Boolean) = h.label + if (turned) tr(R.string.turned) else ""

    private fun chooseHoop() {
        val c = comp ?: return
        val d = merged()
        val all = Hoop.entries.flatMap { h -> if (h == Hoop.H120 || h == Hoop.DREAM) listOf(h to false) else listOf(h to false, h to true) }
        val labels = all.map { (h, t) ->
            hoopName(h, t) + (if (h.optional) tr(R.string.optional) else "") + if (d == null) "" else if (Composer.fits(d, h, t)) tr(R.string.fits) else tr(R.string.doesnt_fit)
        }
        MaterialAlertDialogBuilder(this).setTitle(tr(R.string.hoop_2))
            .setSingleChoiceItems(labels.toTypedArray(), all.indexOf(c.hoop to c.turned)) { w, i ->
                apply(c.copy(hoop = all[i].first, turned = all[i].second)); w.dismiss()
            }.show()
    }

    // ---------- Kaydetme ----------

    private fun save(send: Boolean) {
        val c = comp ?: return
        val d = merged() ?: return
        if (Composer.fits(d, c.hoop, c.turned)) askName(d, send)
        else MaterialAlertDialogBuilder(this).setMessage(tr(R.string.the_design_goes_outside_the_hoop))
            .setPositiveButton(tr(R.string.save_anyway)) { _, _ -> askName(d, send) }.setNegativeButton(tr(R.string.cancel), null).show()
    }

    private fun askName(d: Design, send: Boolean) {
        val words = comp!!.layers.firstOrNull { it.visible && it.text != null }?.text?.replace('\n', ' ')?.take(30)?.trim()
        val first = comp!!.layers.firstOrNull { it.visible && it.text == null }?.name?.substringBeforeLast('.')
        val start = listOfNotNull(first, words).joinToString(" - ")
        val dialogs = CategoryDialogs(this)
        dialogs.askFileName(start.replace(Regex("[/\\\\:*?\"<>|]"), " ").trim()) { file ->
            val own = intent.getStringExtra(DetailActivity.EXTRA_CATEGORY)
            if (own != null && own in Drive.store(this).list()) write(d, file, own, send) else dialogs.pick { write(d, file, it, send) }
        }
    }

    private fun write(d: Design, file: String, category: String, send: Boolean) {
        busy = true
        showStatus()
        thread {
            val result = runCatching {
                val bytes = Vp3Writer.write(d)
                // Makineye bozuk dosya gitmesin: yazılanı geri oku
                val back = Formats.read(file, bytes)
                if (back.blocks.size != d.blocks.size || back.stitchCount < d.stitchCount ||
                    kotlin.math.abs(back.widthMm - d.widthMm) > .5f || kotlin.math.abs(back.heightMm - d.heightMm) > .5f) throw FormatException(tr(R.string.the_file_couldnt_be_verified))
                Drive.store(this).addFile(category, file, bytes)
                    ?: Drive.store(this).designs(category).first { it.length() == bytes.size.toLong() && it.readBytes().contentEquals(bytes) }
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                busy = false
                showStatus()
                result.onSuccess { f: File ->
                    saved = true
                    Drive.schedule(this)
                    if (send) ShareHelper(this).toMachine(listOf(Uri.fromFile(f) to f.name))
                    else MaterialAlertDialogBuilder(this).setMessage(tr(R.string.was_saved_to_the_category, f.name, category.shownPath))
                        .setPositiveButton(tr(R.string.ok), null).setNeutralButton(tr(R.string.open_design_text)) { _, _ ->
                            startActivity(Intent(this, DetailActivity::class.java).putExtra(DetailActivity.EXTRA_URI, Uri.fromFile(f).toString())
                                .putExtra(DetailActivity.EXTRA_NAME, f.name).putExtra(DetailActivity.EXTRA_CATEGORY, category))
                            finish()
                        }.show()
                }.onFailure { message(tr(R.string.couldnt_save_2, it.message)) }
            }
        }
    }

    // ---------- Ekran ----------

    private fun leave() {
        if (saved || comp?.layers.isNullOrEmpty()) { finish(); return }
        MaterialAlertDialogBuilder(this).setMessage(tr(R.string.discard_unsaved_changes))
            .setPositiveButton(tr(R.string.discard_and_leave)) { _, _ -> finish() }.setNegativeButton(tr(R.string.cancel), null).show()
    }

    private fun message(text: String) {
        MaterialAlertDialogBuilder(this).setMessage(text).setPositiveButton(tr(R.string.ok), null).show()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(0, MENU_UNDO, 0, tr(R.string.undo)).setIcon(R.drawable.ic_undo).setEnabled(history.isNotEmpty())
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        menu.findItem(MENU_UNDO).icon?.mutate()?.alpha = if (history.isEmpty()) 80 else 255
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            android.R.id.home -> leave()
            MENU_UNDO -> undo()
            else -> return super.onOptionsItemSelected(item)
        }
        return true
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        comp?.let { outState.putString(STATE, it.toJson()) }
        outState.putInt(STATE_SELECTED, selected)
    }

    override fun onDestroy() {
        if (::letters.isInitialized) letters.close()
        super.onDestroy()
    }
}
