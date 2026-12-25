package com.vp3viewer.app

import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.addCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.slider.Slider
import java.io.File
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.roundToInt

/** Bir desenin üstüne saten yazı katmanları ekler; sonucu yeni bir VP3 olarak kaydeder. Asıl desen değişmez. */
class LettersActivity : AppCompatActivity() {
    private companion object {
        const val STATE = "composition"
        const val STATE_SELECTED = "selected"
        const val BASE = 0
        const val MAX_TEXT = 80
        const val MENU_UNDO = 1
        val COLORS = intArrayOf(0x000000, 0xFFFFFF, 0x7F7F7F, 0xC62828, 0xE91E63, 0xF8BBD0, 0xEF6C00, 0xF9C80E, 0xB8860B, 0x6D4C41,
            0x2E7D32, 0x8BC34A, 0x00897B, 0x4FC3F7, 0x1565C0, 0x1A237E, 0x6A1B9A, 0xB39DDB)
    }

    private lateinit var name: String
    private lateinit var canvas: ComposeView
    private lateinit var letters: Letters
    private val chars = HashMap<LetterFont, FontChars>()
    private var base: Design? = null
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
        setSupportActionBar(findViewById(R.id.toolbar))
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        title = intent.getStringExtra(DetailActivity.EXTRA_NAME) ?: "Yazı ekle"
        name = intent.getStringExtra(DetailActivity.EXTRA_NAME) ?: "desen.vp3"
        val uri = intent.getStringExtra(DetailActivity.EXTRA_URI)?.let(Uri::parse) ?: run { finish(); return }
        letters = Letters(applicationContext)
        canvas = findViewById(R.id.canvas)
        canvas.fabric = Prefs(this).fabric
        canvas.stitches = { l -> if (l.text == null) base?.let { it to 0f } else ready[l.id]?.let { it.second.design to sizes[l.id]!! } }
        canvas.onSelect = ::select
        canvas.onEdit = ::editText
        canvas.onChange = { l, done -> change(l, done) }
        buildPanel()
        onBackPressedDispatcher.addCallback(this) { leave() }

        val old = savedInstanceState?.getString(STATE)?.let(Composition::fromJson)
        thread {
            val result = runCatching { Library.readDesign(this, name, uri) }
            val fonts = runCatching { LetterFont.entries.associateWith { FontChars(assets.open("fonts/${it.file}").use { s -> s.readBytes() }) } }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                val d = result.getOrNull()
                if (d == null || fonts.isFailure) {
                    MaterialAlertDialogBuilder(this).setMessage(getString(R.string.load_error) + ": " + (result.exceptionOrNull()?.message ?: ""))
                        .setPositiveButton("Tamam", null).setOnDismissListener { finish() }.show()
                    return@runOnUiThread
                }
                chars.putAll(fonts.getOrThrow())
                base = d
                buildColors(d)
                val hoop = Hoop.smallestFor(d.widthMm, d.heightMm) ?: Hoop.DREAM
                comp = old ?: Composition(hoop, hoop.fit(d.widthMm, d.heightMm) == Hoop.Fit.ROTATED, listOf(Layer(BASE)))
                if (old != null) { saved = false; selected = savedInstanceState.getInt(STATE_SELECTED, -1) }
                show()
                if (old == null) addText()
            }
        }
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
            if (l.text != null) showSize(l.size)
        }
    }

    private fun select(id: Int) {
        selected = id
        show()
    }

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
        chip.text = "Kasnak ${hoopName(c.hoop, c.turned)} ▾"
        findViewById<Chip>(R.id.layers).text = "Katmanlar (${c.layers.size})"
        val t = selectedText()
        findViewById<View>(R.id.panel).visibility = if (t == null) View.GONE else View.VISIBLE
        if (t != null) {
            val fonts = findViewById<ChipGroup>(R.id.fonts)
            fonts.check(fonts.getChildAt(LetterFont.of(t.font).ordinal).id)
            showSize(t.size)
            val row = findViewById<LinearLayout>(R.id.colors)
            for (i in 0 until row.childCount) row.getChildAt(i).let { it.isSelected = it.tag == t.rgb; mark(it) }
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
                if (size >= ComposeView.MIN_SIZE) {
                    comp = c.with(now.copy(size = size))
                    show()
                    return@sew
                }
            }
        }
        result.onSuccess { ready[l.id] = l.key to it; sizes[l.id] = l.size; failed.remove(l.id); canvas.refresh() }
            .onFailure { failed[l.id] = l.key; message(it.message ?: "Yazı hazırlanamadı") }
        showStatus()
    }

    private fun waiting() = comp?.layers.orEmpty().any { it.visible && it.text != null && ready[it.id]?.first != it.key }

    private fun merged(): Design? {
        val c = comp ?: return null
        val parts = c.layers.filter { it.visible }.mapNotNull { l ->
            (if (l.text == null) base else ready[l.id]?.second?.design)?.let { Composer.place(it, l) }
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
        val tr = Locale("tr")
        var serious = true
        val warning = when {
            stuck -> "Yazı hazırlanamadı; yazıyı, boyu ya da fontu değiştirip yeniden deneyin."
            d == null -> "Bütün katmanlar gizli."
            !Composer.fits(d, c.hoop, c.turned) -> "Kasnağın dışına taşıyor. Küçültün, kaydırın ya da daha büyük kasnak seçin."
            else -> c.layers.filter { it.visible && it.text != null }.sortedByDescending { it.id == selected }
                .firstNotNullOfOrNull { l -> ready[l.id]?.takeIf { it.first == l.key }?.let { Composer.advice(it.second.notes) } }
                ?.also { serious = false }
                ?: if (d.stitchCount > MACHINE_MAX_STITCHES) "Makinenin sınırı olan yaklaşık 500.000 dikişi aşıyor." else null
        }
        info.text = if (warning != null) "⚠ $warning" else String.format(tr, "%.0f × %.0f mm  ·  %,d dikiş  ·  %d renk  ·  %s",
            d!!.widthMm, d.heightMm, d.stitchCount, d.blocks.size, sewingTime(d))
        info.setTextColor(MaterialColors.getColor(info, if (warning != null && serious) androidx.appcompat.R.attr.colorError
            else com.google.android.material.R.attr.colorOnSurfaceVariant))
    }

    // ---------- Yazı paneli ----------

    private fun buildPanel() {
        val fonts = findViewById<ChipGroup>(R.id.fonts)
        for (f in LetterFont.entries) fonts.addView(Chip(this, null, com.google.android.material.R.attr.chipStyle).apply {
            id = View.generateViewId()
            text = f.family
            textSize = 18f
            isCheckable = true
            typeface = Typeface.createFromAsset(assets, "fonts/${f.file}")
            setOnClickListener {
                val l = selectedText() ?: return@setOnClickListener
                val missing = chars[f]!!.missing(l.text!!)
                if (missing.isEmpty()) apply(comp!!.with(l.copy(font = f.family)))
                else { show(); message("${f.family} fontunda şu karakterler yok: $missing") }
            }
        })
        findViewById<Slider>(R.id.size).apply {
            addOnChangeListener { _, value, user ->
                if (user) selectedText()?.let { change(it.copy(size = value.roundToInt().toFloat()), false) }
            }
            addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
                override fun onStartTrackingTouch(s: Slider) {}
                override fun onStopTrackingTouch(s: Slider) { selectedText()?.let { change(it, true) } }
            })
        }
        findViewById<View>(R.id.edit).setOnClickListener { selectedText()?.let { editText(it.id) } }
        findViewById<View>(R.id.add).setOnClickListener { if (base != null) addText() }
        findViewById<View>(R.id.layers).setOnClickListener { if (comp != null) showLayers() }
        findViewById<View>(R.id.hoop).setOnClickListener { chooseHoop() }
        findViewById<View>(R.id.save).setOnClickListener { save(false) }
        findViewById<View>(R.id.send).setOnClickListener { save(true) }
    }

    private fun showSize(size: Float) {
        findViewById<TextView>(R.id.size_text).text = String.format(Locale("tr"), if (size % 1 == 0f) "Boy %.0f mm" else "Boy %.1f mm", size)
        findViewById<Slider>(R.id.size).value = size.coerceIn(ComposeView.MIN_SIZE, ComposeView.MAX_SIZE)
    }

    /** Önce desenin kendi iplikleri: aynı renk seçilirse yeni iplik gerekmez. */
    private fun buildColors(d: Design) {
        val row = findViewById<LinearLayout>(R.id.colors)
        val own = d.blocks.map { it.thread.rgb and 0xFFFFFF }.distinct()
        val side = (48 * resources.displayMetrics.density).toInt()
        for (rgb in (own + COLORS.toList()).distinct()) row.addView(View(this).apply {
            tag = rgb
            contentDescription = (if (rgb in own) "Desendeki renk " else "Renk ") + "#%06X".format(rgb)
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

    private fun addText() = askText(null, LetterFont.OSWALD) { text ->
        val c = comp ?: return@askText
        val used = c.layers.lastOrNull { it.text != null }
        val font = used?.font?.let(LetterFont::of)?.takeIf { chars[it]!!.missing(text).isEmpty() }
            ?: LetterFont.entries.first { chars[it]!!.missing(text).isEmpty() }
        val h = (if (c.turned) c.hoop.w else c.hoop.h) / 2f
        val size = used?.size ?: 25f
        // Desenin altı, üstü ya da ortası: başka bir yazının üstüne gelmeyen ilk yer
        val d = merged()
        val edge = (h - size / 2 - 4).coerceAtLeast(0f)
        val y = listOf((d?.maxY ?: 0f) / 10 + size / 2 + 4, (d?.minY ?: 0f) / 10 - size / 2 - 4, 0f, h / 2, -h / 2)
            .map { it.coerceIn(-edge, edge) }
            .let { all -> all.firstOrNull { y -> c.layers.none { it.text != null && kotlin.math.abs(it.y - y) < (it.size + size) / 2 } } ?: all[0] }
        val l = Layer((c.layers.maxOf { it.id }) + 1, text, font.family, size, used?.rgb ?: 0, 0f, y)
        selected = l.id
        fresh.add(l.id)
        apply(c.copy(layers = c.layers + l))
    }

    private fun editText(id: Int) {
        val l = comp?.layers?.firstOrNull { it.id == id && it.text != null } ?: return
        askText(l.text, LetterFont.of(l.font)) { text -> comp?.layers?.firstOrNull { it.id == id }?.let { apply(comp!!.with(it.copy(text = text))) } }
    }

    private fun askText(current: String?, font: LetterFont, done: (String) -> Unit) {
        val input = EditText(this).apply {
            setText(current); setSelection(text.length)
            hint = "Örneğin: İyi ki doğdun"
            textSize = 24f
            typeface = Typeface.createFromAsset(assets, "fonts/${font.file}")
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            filters = arrayOf(InputFilter.LengthFilter(MAX_TEXT))
            maxLines = 4
        }
        val pad = (20 * resources.displayMetrics.density).toInt()
        val d = MaterialAlertDialogBuilder(this).setTitle(if (current == null) "Yazı ekle" else "Yazıyı düzenle")
            .setView(FrameLayout(this).apply { setPadding(pad, pad / 2, pad, 0); addView(input) })
            .setPositiveButton("Tamam", null).setNegativeButton("Vazgeç", null).create()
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
            val missing = if (current != null) chars[font]!!.missing(text) else chars.values.map { it.missing(text) }.minBy { it.length }
            if (missing.isNotEmpty()) input.error = "Bu karakterler dikilemiyor: $missing" else { d.dismiss(); done(text) }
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
            list.addView(TextView(this).apply { text = "Katmanlar"; textSize = 20f; setPadding(pad, pad, pad, 0) })
            list.addView(TextView(this).apply { text = "En alttaki önce dikilir."; setPadding(pad, 0, pad, pad / 2) })
            for ((i, l) in c.layers.withIndex().reversed()) {
                val title = l.text?.replace('\n', ' ') ?: name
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
                    addView(button(if (l.visible) R.drawable.ic_eye else R.drawable.ic_eye_off, if (l.visible) "Gizle" else "Göster") {
                        apply(c.with(l.copy(visible = !l.visible)))
                    }, side, side)
                    addView(TextView(context).apply {
                        text = title
                        textSize = 16f
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        gravity = Gravity.CENTER_VERTICAL
                        if (l.text != null) typeface = Typeface.createFromAsset(assets, "fonts/${LetterFont.of(l.font).file}")
                        if (l.id == selected) setTextColor(MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary))
                        setPadding(pad / 2, 0, pad / 2, 0)
                        setOnClickListener { select(l.id); sheet.dismiss() }
                    }, LinearLayout.LayoutParams(0, (56 * dp).toInt(), 1f))
                    addView(button(R.drawable.ic_up, "Üste al", i < c.layers.lastIndex) { swap(i + 1) }, side, side)
                    addView(button(R.drawable.ic_down, "Alta al", i > 0) { swap(i - 1) }, side, side)
                    // Asıl desen silinmez, gizlenebilir
                    if (l.text != null) addView(button(R.drawable.ic_delete, "Sil") {
                        if (selected == l.id) selected = -1
                        apply(c.copy(layers = c.layers - l))
                    }, side, side) else addView(View(context), side, side)
                })
            }
            list.addView(View(this), 1, pad)
        }
        fill()
        sheet.setContentView(androidx.core.widget.NestedScrollView(this).apply { addView(list) })
        sheet.show()
    }

    private fun hoopName(h: Hoop, turned: Boolean) = h.label + if (turned) " yan" else ""

    private fun chooseHoop() {
        val c = comp ?: return
        val d = merged()
        val all = Hoop.entries.flatMap { h -> if (h == Hoop.H120 || h == Hoop.DREAM) listOf(h to false) else listOf(h to false, h to true) }
        val labels = all.map { (h, t) ->
            hoopName(h, t) + (if (h.optional) " (isteğe bağlı)" else "") + if (d == null) "" else if (Composer.fits(d, h, t)) "  ✓ sığar" else "  ✗ sığmaz"
        }
        MaterialAlertDialogBuilder(this).setTitle("Kasnak")
            .setSingleChoiceItems(labels.toTypedArray(), all.indexOf(c.hoop to c.turned)) { w, i ->
                apply(c.copy(hoop = all[i].first, turned = all[i].second)); w.dismiss()
            }.show()
    }

    // ---------- Kaydetme ----------

    private fun save(send: Boolean) {
        val c = comp ?: return
        val d = merged() ?: return
        if (Composer.fits(d, c.hoop, c.turned)) askName(d, send)
        else MaterialAlertDialogBuilder(this).setMessage("Desen kasnağın dışına taşıyor; makine bu haliyle dikemeyebilir. Yine de kaydedilsin mi?")
            .setPositiveButton("Yine de kaydet") { _, _ -> askName(d, send) }.setNegativeButton("Vazgeç", null).show()
    }

    private fun askName(d: Design, send: Boolean) {
        val words = comp!!.layers.firstOrNull { it.visible && it.text != null }?.text?.replace('\n', ' ')?.take(30)?.trim()
        val start = name.substringBeforeLast('.') + (words?.let { " - $it" } ?: "")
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
                    kotlin.math.abs(back.widthMm - d.widthMm) > .5f || kotlin.math.abs(back.heightMm - d.heightMm) > .5f) throw FormatException("dosya doğrulanamadı")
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
                    else MaterialAlertDialogBuilder(this).setMessage("\"${f.name}\", \"${category.shownPath}\" kategorisine kaydedildi.")
                        .setPositiveButton("Tamam", null).setNeutralButton("Deseni aç") { _, _ ->
                            startActivity(android.content.Intent(this, DetailActivity::class.java).putExtra(DetailActivity.EXTRA_URI, Uri.fromFile(f).toString())
                                .putExtra(DetailActivity.EXTRA_NAME, f.name).putExtra(DetailActivity.EXTRA_CATEGORY, category))
                            finish()
                        }.show()
                }.onFailure { message("Kaydedilemedi: ${it.message}") }
            }
        }
    }

    // ---------- Ekran ----------

    private fun leave() {
        if (saved || comp?.layers?.any { it.text != null } != true) { finish(); return }
        MaterialAlertDialogBuilder(this).setMessage("Kaydedilmemiş değişiklikler silinsin mi?")
            .setPositiveButton("Sil ve çık") { _, _ -> finish() }.setNegativeButton("Vazgeç", null).show()
    }

    private fun message(text: String) {
        MaterialAlertDialogBuilder(this).setMessage(text).setPositiveButton("Tamam", null).show()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(0, MENU_UNDO, 0, "Geri al").setIcon(R.drawable.ic_undo).setEnabled(history.isNotEmpty())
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
