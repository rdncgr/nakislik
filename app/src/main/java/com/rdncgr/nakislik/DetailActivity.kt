package com.rdncgr.nakislik

import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.OpenableColumns
import android.text.InputFilter
import android.text.InputType
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File
import java.util.Locale
import kotlin.concurrent.thread

class DetailActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_URI = "uri"
        const val EXTRA_NAME = "name"
        /** Desen bir kategorideyse kategorinin adı */
        const val EXTRA_CATEGORY = "category"
        private const val MENU_COPY = 1
        private const val MENU_ADD = 2
        private const val MENU_DELETE = 3
        private const val MENU_RENAME = 4
        private const val MENU_STAR = 5
        private const val MENU_NOTE = 6
        private const val MENU_MACHINE = 7
        private const val MENU_FABRIC = 100
    }

    private lateinit var uri: Uri
    private lateinit var name: String
    private lateinit var view: DesignView
    /** Favori ve not dosyanın içeriğine bağlıdır; dosya okununca bilinir */
    private var hash: String? = null
    private val note get() = Drive.notes(this).get(hash)
    private val copier = CopyHelper(this)
    /** WhatsApp gibi başka bir uygulamadan mı açıldı */
    private val incoming get() = intent.action == Intent.ACTION_VIEW || intent.action == Intent.ACTION_SEND

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_detail)
        fitScreen()
        setSupportActionBar(findViewById(R.id.toolbar))
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        copier.restore(savedInstanceState)
        @Suppress("DEPRECATION")
        val source = if (incoming) (if (intent.action == Intent.ACTION_SEND) intent.getParcelableExtra(Intent.EXTRA_STREAM) else intent.data)
            ?.takeIf { it.scheme == "content" } else intent.getStringExtra(EXTRA_URI)?.let(Uri::parse)
        if (source == null) { finish(); return }
        uri = source
        name = intent.getStringExtra(EXTRA_NAME) ?: ""
        // Ekran yeniden kurulurken adı değişmiş deseni bul
        if (!incoming) savedInstanceState?.getString(EXTRA_NAME)?.let { renamed(File(File(uri.path!!).parentFile, it)) }
        title = name
        view = findViewById(R.id.design)
        view.fabric = Prefs(this).fabric

        thread {
            val result = try {
                if (incoming && identify()) return@thread openArchive()
                val bytes = Library.readBytes(this, uri)
                hash = md5(bytes)
                Result.success(if (Formats.isReadable(name)) Formats.read(name, bytes) else null)
            } catch (e: Exception) {
                Result.failure(e)
            } catch (e: OutOfMemoryError) {
                Result.failure(FormatException(tr(R.string.the_file_is_too_large)))
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                findViewById<View>(R.id.progress).visibility = View.GONE
                title = name
                if (incoming && !Formats.isEmbroidery(name)) { reject(result.exceptionOrNull()); return@runOnUiThread }
                invalidateOptionsMenu()
                showActions()
                showNote()
                result.fold({ d ->
                    if (d != null) show(d) else findViewById<TextView>(R.id.info).text =
                        tr(R.string.this_format_cant_be_previewed_but)
                }) {
                    findViewById<TextView>(R.id.info).text = getString(R.string.load_error) + ": " + (it.message ?: "")
                }
            }
        }
    }

    /** Gelen dosyanın adını öğrenir; uzantı tanınmıyorsa içeriğine bakar. @return dosya bir arşiv mi */
    private fun identify(): Boolean {
        name = try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        } catch (_: Exception) { null } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "desen"
        if (Formats.isEmbroidery(name)) return false
        if (contentResolver.openInputStream(uri)?.use { Archives.isArchive(Archives.head(it)) } == true) return true
        Formats.detect(Library.readBytes(this, uri))?.let { name += ".$it" }
        return false
    }

    /** ZIP ve RAR bazı uygulamalardan türü belirsiz dosya olarak gelir. */
    private fun openArchive() = runOnUiThread {
        startActivity(Intent(Intent.ACTION_VIEW, uri, this, MainActivity::class.java).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        finish()
    }

    private fun reject(error: Throwable?) {
        MaterialAlertDialogBuilder(this)
            .setMessage(if (error != null) tr(R.string.couldnt_open_the_file_try_opening)
                else tr(R.string.isnt_an_embroidery_design_or_its, name))
            .setPositiveButton(tr(R.string.ok), null).setOnDismissListener { finish() }.show()
    }

    private fun show(d: Design) {
        view.design = d
        findViewById<TextView>(R.id.info).text = buildString {
            append(fmt("%.1f × %.1f mm  ·  ", d.widthMm, d.heightMm) + stitches(d.stitchCount) + "  ·  " + colors(d.blocks.size))
            append(tr(R.string.estimated_sewing_time, sewingTime(d)))
            if (!d.hasColors) append(tr(R.string.this_file_has_no_thread_colors))
            if (d.stitchCount > MACHINE_MAX_STITCHES) append(tr(R.string.more_than_500_000_stitches_many))
            if (Hoop.smallestFor(d.widthMm, d.heightMm) == null) append(tr(R.string.doesnt_fit_any_of_the_hoops))
        }

        // Kasnak seçimi: varsayılan, sığdığı en küçük kasnak
        val hoops = listOf(tr(R.string.dont_show_a_hoop)) + Hoop.entries.map { h ->
            h.label + (if (h.optional) tr(R.string.optional) else "") + when (h.fit(d.widthMm, d.heightMm)) {
                Hoop.Fit.YES -> tr(R.string.fits)
                Hoop.Fit.ROTATED -> tr(R.string.fits_when_turned_90)
                Hoop.Fit.NO -> tr(R.string.doesnt_fit)
            }
        }
        val chip = findViewById<Chip>(R.id.hoop)
        fun choose(i: Int) {
            view.hoop = Hoop.entries.getOrNull(i - 1)
            chip.text = if (i == 0) tr(R.string.no_hoop_shown) else tr(R.string.hoop, hoops[i])
        }
        choose(1 + (Hoop.smallestFor(d.widthMm, d.heightMm) ?: Hoop.H360).ordinal)
        chip.setOnClickListener {
            MaterialAlertDialogBuilder(this).setTitle(tr(R.string.hoop_2))
                .setSingleChoiceItems(hoops.toTypedArray(), 1 + (view.hoop?.ordinal ?: -1)) { w, i -> choose(i); w.dismiss() }.show()
        }
        findViewById<View>(R.id.design_chips).visibility = View.VISIBLE
        findViewById<Chip>(R.id.letters).setOnClickListener {
            startActivity(Intent(this, LettersActivity::class.java).putExtra(EXTRA_URI, uri.toString())
                .putExtra(EXTRA_NAME, name).putExtra(EXTRA_CATEGORY, category))
        }
        findViewById<Chip>(R.id.watch).setOnClickListener { if (player == null) startPlayer(d) else stopPlayer() }

        val list = findViewById<LinearLayout>(R.id.colors)
        val density = resources.displayMetrics.density
        for ((i, b) in d.blocks.withIndex()) {
            val row = LayoutInflater.from(this).inflate(R.layout.item_color, list, false)
            row.findViewById<View>(R.id.swatch).background = GradientDrawable().apply {
                cornerRadius = 6 * density
                setColor(b.thread.rgb or (0xFF shl 24))
                setStroke(density.toInt(), 0x60808080)
            }
            row.findViewById<TextView>(R.id.number).text = "${i + 1}"
            row.findViewById<TextView>(R.id.label).text = when {
                b.thread.label.isNotEmpty() -> b.thread.label
                d.hasColors -> "#%06X".format(b.thread.rgb)
                else -> tr(R.string.color, i + 1)
            }
            row.findViewById<TextView>(R.id.count).text = stitches(b.stitchCount)
            list.addView(row)
        }
    }

    // ---------- Dikiş sırasını izleme ----------

    /** Oynatıcı açıkken her karede çağrılan iş */
    private var player: Runnable? = null
    private var playing = false
    private var position = 0f

    private fun startPlayer(d: Design) {
        val p = view.playback ?: return
        val seek = findViewById<SeekBar>(R.id.seek)
        val label = findViewById<TextView>(R.id.play_text)
        fun show() {
            val at = position.toInt().coerceIn(1, p.total)
            view.limit = if (at >= p.total) Int.MAX_VALUE else at
            label.text = tr(R.string.play_position, fmt("%,d", p.stitches(at)), fmt("%,d", d.stitchCount), p.block(at) + 1)
        }
        var last = 0L
        player = object : Runnable {
            override fun run() {
                if (!playing || isDestroyed) return
                val now = SystemClock.uptimeMillis()
                if (last > 0) position += (now - last).coerceAtMost(100) * p.total / p.millis.toFloat()
                last = now
                if (position >= p.total) { position = p.total.toFloat(); setPlaying(false) }
                seek.progress = position.toInt()
                show()
                if (playing) view.postOnAnimation(this) else last = 0
            }
        }
        seek.max = p.total
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, value: Int, user: Boolean) { if (user) { position = value.toFloat(); show() } }
            override fun onStartTrackingTouch(s: SeekBar) { setPlaying(false); last = 0 }
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
        findViewById<View>(R.id.play).setOnClickListener {
            last = 0
            if (!playing && position >= p.total) position = 0f
            setPlaying(!playing)
        }
        findViewById<View>(R.id.player).visibility = View.VISIBLE
        findViewById<Chip>(R.id.watch).apply { text = tr(R.string.stop_watching); setChipIconResource(R.drawable.ic_close) }
        position = 0f
        setPlaying(true)
    }

    private fun setPlaying(on: Boolean) {
        playing = on
        findViewById<ImageButton>(R.id.play).apply {
            setImageResource(if (on) R.drawable.ic_pause else R.drawable.ic_play)
            contentDescription = if (on) tr(R.string.pause) else tr(R.string.play)
        }
        player?.let { view.removeCallbacks(it); if (on) view.postOnAnimation(it) }
    }

    private fun stopPlayer() {
        setPlaying(false)
        player = null
        view.limit = Int.MAX_VALUE
        findViewById<View>(R.id.player).visibility = View.GONE
        findViewById<Chip>(R.id.watch).apply { text = tr(R.string.watch_it_sew); setChipIconResource(R.drawable.ic_play) }
    }

    override fun onStop() {
        super.onStop()
        if (playing) setPlaying(false)
    }

    // ---------- Favori ve not ----------

    private fun showNote() = findViewById<TextView>(R.id.note).run {
        text = note?.text
        visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
        setOnClickListener { editNote() }
    }

    private fun saveNote(star: Boolean, text: String) {
        Drive.notes(this).set(hash ?: return, star, text)
        showNote()
        invalidateOptionsMenu()
        Drive.schedule(this)
    }

    private fun editNote() {
        val input = EditText(this).apply {
            setText(note?.text); setSelection(text.length)
            hint = tr(R.string.for_example_sewn_on_a_towel)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            filters = arrayOf(InputFilter.LengthFilter(2000))
            maxLines = 8
        }
        val pad = (20 * resources.displayMetrics.density).toInt()
        val dialog = MaterialAlertDialogBuilder(this).setTitle(tr(R.string.note))
            .setView(FrameLayout(this).apply { setPadding(pad, pad / 2, pad, 0); addView(input) })
            .setPositiveButton(tr(R.string.save)) { _, _ -> saveNote(note?.star == true, input.text.toString().trim()) }
            .setNegativeButton(tr(R.string.cancel), null).create()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()
        input.requestFocus()
    }

    private fun showActions() {
        findViewById<View>(R.id.actions).visibility = View.VISIBLE
        findViewById<Button>(R.id.share).setOnClickListener { ShareHelper(this).ask(listOf(uri to name)) }
        // Dışarıdan gelen deseni kaybetmemek için önce kategoriye ekleme önerilir
        findViewById<MaterialButton>(R.id.second).apply {
            setText(if (incoming) R.string.add_to_category else R.string.copy_usb)
            setIconResource(if (incoming) R.drawable.ic_add else R.drawable.ic_copy)
            setOnClickListener { if (incoming) addToCategory() else copier.start(listOf(uri to name)) }
        }
    }

    private val category get() = intent.getStringExtra(EXTRA_CATEGORY)

    private fun renamed(file: File) {
        uri = Uri.fromFile(file)
        name = file.name
        title = name
    }

    private fun delete() {
        val c = category
        MaterialAlertDialogBuilder(this)
            .setMessage(if (c == null) tr(R.string.permanently_delete_from_the_phone_this, name) else tr(R.string.remove_from_the_category, name, c.leaf))
            .setPositiveButton(if (c == null) tr(R.string.delete) else tr(R.string.remove)) { _, _ ->
                Device.forgetDrives()
                val ok = if (c == null) File(uri.path!!).delete() else {
                    val store = Drive.store(this)
                    Drive.state(this).removed(store, c, name)
                    store.remove(c, name).also { Drive.schedule(this) }
                }
                if (ok) finish() else MaterialAlertDialogBuilder(this).setMessage(tr(R.string.couldnt_delete_the_file)).setPositiveButton(tr(R.string.ok), null).show()
            }.setNegativeButton(tr(R.string.cancel), null).show()
    }

    private fun addToCategory() = CategoryDialogs(this).choose(listOf(uri to name)) {}

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        if (hash != null && Formats.isEmbroidery(name)) {
            val n = note
            menu.add(0, MENU_STAR, 0, if (n?.star == true) tr(R.string.remove_from_favorites) else tr(R.string.add_to_favorites))
                .setIcon(if (n?.star == true) R.drawable.ic_star else R.drawable.ic_star_border).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
            menu.add(0, MENU_NOTE, 0, if (n?.text.isNullOrEmpty()) tr(R.string.add_note) else tr(R.string.edit_note))
        }
        if (Formats.isEmbroidery(name)) {
            menu.add(0, MENU_MACHINE, 0, tr(R.string.send_to_machine_creativate))
            if (incoming) menu.add(0, MENU_COPY, 0, R.string.copy_usb) else menu.add(0, MENU_ADD, 0, R.string.add_to_category)
        }
        if (!incoming) menu.add(0, MENU_RENAME, 1, tr(R.string.rename))
        if (!incoming) menu.add(0, MENU_DELETE, 5, if (category == null) tr(R.string.delete_from_phone) else tr(R.string.remove_from_category))
        val sub = menu.addSubMenu(tr(R.string.fabric_color))
        for (f in Fabric.entries) sub.add(1, MENU_FABRIC + f.ordinal, 0, f.label).isChecked = f == view.fabric
        sub.setGroupCheckable(1, true, true)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            android.R.id.home -> finish()
            MENU_DELETE -> delete()
            MENU_STAR -> note.let { saveNote(it?.star != true, it?.text.orEmpty()) }
            MENU_NOTE -> editNote()
            MENU_MACHINE -> ShareHelper(this).toMachine(listOf(uri to name))
            MENU_RENAME -> { Device.forgetDrives(); CategoryDialogs(this).renameDesign(File(uri.path!!), category, ::renamed) }
            MENU_ADD -> addToCategory()
            MENU_COPY -> copier.start(listOf(uri to name))
            in MENU_FABRIC until MENU_FABRIC + Fabric.entries.size -> {
                val f = Fabric.entries[item.itemId - MENU_FABRIC]
                item.isChecked = true
                view.fabric = f
                Prefs(this).fabric = f
                Drive.schedule(this)
            }
            else -> return super.onOptionsItemSelected(item)
        }
        return true
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        copier.save(outState)
        if (::name.isInitialized) outState.putString(EXTRA_NAME, name)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        copier.onResult(requestCode, resultCode, data)
    }
}
