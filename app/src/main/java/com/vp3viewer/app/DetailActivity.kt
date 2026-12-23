package com.vp3viewer.app

import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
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
        private const val MENU_FABRIC = 100
    }

    private lateinit var uri: Uri
    private lateinit var name: String
    private lateinit var view: DesignView
    private val copier = CopyHelper(this)
    /** WhatsApp gibi başka bir uygulamadan mı açıldı */
    private val incoming get() = intent.action == Intent.ACTION_VIEW || intent.action == Intent.ACTION_SEND

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_detail)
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
                if (incoming) identify()
                Result.success(if (Formats.isReadable(name)) Library.readDesign(this, name, uri) else null)
            } catch (e: Exception) {
                Result.failure(e)
            } catch (e: OutOfMemoryError) {
                Result.failure(FormatException("Dosya çok büyük"))
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                findViewById<View>(R.id.progress).visibility = View.GONE
                title = name
                if (incoming && !Formats.isEmbroidery(name)) { reject(result.exceptionOrNull()); return@runOnUiThread }
                invalidateOptionsMenu()
                showActions()
                result.fold({ d ->
                    if (d != null) show(d) else findViewById<TextView>(R.id.info).text =
                        "Bu formatın önizlemesi yok, ama creative expression 750 dosyayı açabilir."
                }) {
                    findViewById<TextView>(R.id.info).text = getString(R.string.load_error) + ": " + (it.message ?: "")
                }
            }
        }
    }

    /** Gelen dosyanın adını öğrenir; uzantı tanınmıyorsa içeriğine bakar. */
    private fun identify() {
        name = try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        } catch (_: Exception) { null } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "desen"
        if (!Formats.isEmbroidery(name)) Formats.detect(Library.readBytes(this, uri))?.let { name += ".$it" }
    }

    private fun reject(error: Throwable?) {
        MaterialAlertDialogBuilder(this)
            .setMessage(if (error != null) "Dosya açılamadı. Gönderen uygulamadan yeniden açmayı deneyin."
                else "\"$name\" bir nakış deseni değil ya da formatı tanınmıyor.")
            .setPositiveButton("Tamam", null).setOnDismissListener { finish() }.show()
    }

    private fun show(d: Design) {
        view.design = d
        val tr = Locale("tr")
        findViewById<TextView>(R.id.info).text = buildString {
            append(String.format(tr, "%.1f × %.1f mm  ·  %,d dikiş  ·  %d renk", d.widthMm, d.heightMm, d.stitchCount, d.blocks.size))
            if (!d.hasColors) append("\nBu dosyada iplik rengi yok; gösterilen renkler temsilîdir.")
            if (d.stitchCount > MACHINE_MAX_STITCHES) append("\n⚠ Makinenin sınırı olan yaklaşık 500.000 dikişi aşıyor.")
            if (Hoop.smallestFor(d.widthMm, d.heightMm) == null) append("\n⚠ Makinenin hiçbir kasnağına sığmıyor.")
        }

        // Kasnak seçimi: varsayılan, sığdığı en küçük kasnak
        val hoops = listOf("Kasnak gösterme") + Hoop.entries.map { h ->
            h.label + (if (h.optional) " (isteğe bağlı)" else "") + when (h.fit(d.widthMm, d.heightMm)) {
                Hoop.Fit.YES -> "  ✓ sığar"
                Hoop.Fit.ROTATED -> "  ↻ 90° çevrilirse sığar"
                Hoop.Fit.NO -> "  ✗ sığmaz"
            }
        }
        val chip = findViewById<Chip>(R.id.hoop)
        fun choose(i: Int) {
            view.hoop = Hoop.entries.getOrNull(i - 1)
            chip.text = if (i == 0) "Kasnak gösterilmiyor ▾" else "Kasnak ${hoops[i]} ▾"
        }
        choose(1 + (Hoop.smallestFor(d.widthMm, d.heightMm) ?: Hoop.H360).ordinal)
        chip.setOnClickListener {
            MaterialAlertDialogBuilder(this).setTitle("Kasnak")
                .setSingleChoiceItems(hoops.toTypedArray(), 1 + (view.hoop?.ordinal ?: -1)) { w, i -> choose(i); w.dismiss() }.show()
        }
        chip.visibility = View.VISIBLE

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
                else -> "Renk ${i + 1}"
            }
            row.findViewById<TextView>(R.id.count).text = String.format(tr, "%,d dikiş", b.stitchCount)
            list.addView(row)
        }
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
            .setMessage(if (c == null) "\"$name\" telefondan kalıcı olarak silinsin mi?\n\nBu işlem geri alınamaz." +
                " Kategorilere eklediğiniz kopyalar durur." else "\"$name\" \"$c\" kategorisinden çıkarılsın mı?")
            .setPositiveButton(if (c == null) "Sil" else "Çıkar") { _, _ ->
                val ok = if (c == null) File(uri.path!!).delete() else {
                    val store = Drive.store(this)
                    Drive.state(this).removed(store, c, name)
                    store.remove(c, name).also { Drive.schedule(this) }
                }
                if (ok) finish() else MaterialAlertDialogBuilder(this).setMessage("Dosya silinemedi.").setPositiveButton("Tamam", null).show()
            }.setNegativeButton("Vazgeç", null).show()
    }

    private fun addToCategory() = CategoryDialogs(this).choose(listOf(uri to name)) {}

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        if (Formats.isEmbroidery(name)) {
            if (incoming) menu.add(0, MENU_COPY, 0, R.string.copy_usb) else menu.add(0, MENU_ADD, 0, R.string.add_to_category)
        }
        if (!incoming) menu.add(0, MENU_RENAME, 1, "Adını değiştir")
        if (!incoming) menu.add(0, MENU_DELETE, 5, if (category == null) "Telefondan sil" else "Kategoriden çıkar")
        val sub = menu.addSubMenu("Kumaş rengi")
        for (f in Fabric.entries) sub.add(1, MENU_FABRIC + f.ordinal, 0, f.label).isChecked = f == view.fabric
        sub.setGroupCheckable(1, true, true)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            android.R.id.home -> finish()
            MENU_DELETE -> delete()
            MENU_RENAME -> CategoryDialogs(this).renameDesign(File(uri.path!!), category, ::renamed)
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
