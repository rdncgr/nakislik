package com.vp3viewer.app

import android.app.Activity
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import java.util.Locale
import kotlin.concurrent.thread

class DetailActivity : Activity() {

    companion object {
        const val EXTRA_URI = "uri"
        const val EXTRA_NAME = "name"
        private const val MENU_COPY = 1
        private const val MENU_ADD = 2
        private const val MENU_FABRIC = 100
    }

    private lateinit var uri: Uri
    private lateinit var name: String
    private lateinit var view: DesignView
    private val copier = CopyHelper(this)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_detail)
        actionBar?.setDisplayHomeAsUpEnabled(true)
        copier.restore(savedInstanceState)
        uri = Uri.parse(intent.getStringExtra(EXTRA_URI))
        name = intent.getStringExtra(EXTRA_NAME) ?: ""
        title = name
        view = findViewById(R.id.design)
        view.fabric = Prefs(this).fabric

        thread {
            val result = try {
                Result.success(Library.readDesign(this, name, uri))
            } catch (e: Exception) {
                Result.failure(e)
            } catch (e: OutOfMemoryError) {
                Result.failure(FormatException("Dosya çok büyük"))
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                findViewById<View>(R.id.progress).visibility = View.GONE
                result.fold(::show) {
                    findViewById<TextView>(R.id.info).text = getString(R.string.load_error) + ": " + (it.message ?: "")
                }
            }
        }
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
        val spinner = findViewById<Spinner>(R.id.hoop)
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item,
            listOf("Kasnak gösterme") + Hoop.entries.map { h ->
                h.label + (if (h.optional) " (isteğe bağlı)" else "") + when (h.fit(d.widthMm, d.heightMm)) {
                    Hoop.Fit.YES -> "  ✓ sığar"
                    Hoop.Fit.ROTATED -> "  ↻ 90° çevrilirse sığar"
                    Hoop.Fit.NO -> "  ✗ sığmaz"
                }
            })
        spinner.setSelection(1 + (Hoop.smallestFor(d.widthMm, d.heightMm) ?: Hoop.H360).ordinal)
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                view.hoop = Hoop.entries.getOrNull(pos - 1)
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        findViewById<View>(R.id.hoop_row).visibility = View.VISIBLE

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

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(0, MENU_COPY, 0, R.string.copy_usb).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
        menu.add(0, MENU_ADD, 0, R.string.add_to_category)
        val sub = menu.addSubMenu("Kumaş rengi")
        for (f in Fabric.entries) sub.add(1, MENU_FABRIC + f.ordinal, 0, f.label).isChecked = f == view.fabric
        sub.setGroupCheckable(1, true, true)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            android.R.id.home -> finish()
            MENU_ADD -> CategoryDialogs(this).choose(listOf(uri to name)) {}
            MENU_COPY -> copier.start(listOf(uri to name))
            in MENU_FABRIC until MENU_FABRIC + Fabric.entries.size -> {
                val f = Fabric.entries[item.itemId - MENU_FABRIC]
                item.isChecked = true
                view.fabric = f
                Prefs(this).fabric = f
            }
            else -> return super.onOptionsItemSelected(item)
        }
        return true
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        copier.save(outState)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        copier.onResult(requestCode, resultCode, data)
    }
}
