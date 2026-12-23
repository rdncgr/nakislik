package com.vp3viewer.app

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.content.FileProvider
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File
import kotlin.concurrent.thread

/** Desenleri WhatsApp gibi uygulamalara dosya ya da resim olarak gönderir. */
class ShareHelper(private val activity: Activity) {
    private companion object {
        const val MAX = 100
        const val IMAGE = 1400
        const val KEEP_MS = 24 * 3600 * 1000L
    }

    fun ask(files: List<Pair<Uri, String>>) {
        if (files.isEmpty()) return
        if (files.size > MAX) { message("Bir seferde en fazla $MAX desen paylaşılabilir."); return }
        if (files.none { Formats.isReadable(it.second) }) { prepare(files, false) { send(it, false) }; return }
        val what = if (files.size == 1) "\"${files[0].second}\"" else "${files.size} desen"
        MaterialAlertDialogBuilder(activity).setTitle("$what paylaş")
            .setItems(arrayOf("Desen dosyası olarak\n(makinede açılır)", "Resim olarak\n(yalnızca görüntü)")) { _, i -> prepare(files, i == 1) { send(it, i == 1) } }
            .setNegativeButton("Vazgeç", null).show()
    }

    /** Desenleri CREATIVATE Vault sayfasına götürür. */
    fun toMachine(files: List<Pair<Uri, String>>) {
        if (files.isEmpty()) return
        if (files.size > MAX) { message("Bir seferde en fazla $MAX desen gönderilebilir."); return }
        prepare(files, false) {
            activity.startActivity(Intent(activity, VaultActivity::class.java).putParcelableArrayListExtra(VaultActivity.EXTRA_FILES, ArrayList(it)))
        }
    }

    private fun prepare(files: List<Pair<Uri, String>>, asImage: Boolean, done: (List<Uri>) -> Unit) {
        val dialog = MaterialAlertDialogBuilder(activity).setMessage("Hazırlanıyor…").setCancelable(false).show()
        thread {
            val failed = ArrayList<String>()
            val ready = ArrayList<Uri>()
            val root = File(activity.cacheDir, "paylas")
            // Alıcı uygulama dosyayı sonradan okuyabilir; bir günden eskiler silinir
            root.listFiles()?.filter { it.lastModified() < System.currentTimeMillis() - KEEP_MS }?.forEach { it.deleteRecursively() }
            val dir = File(root, System.nanoTime().toString()).apply { mkdirs() }
            val names = HashSet<String>()
            val fabric = Prefs(activity).fabric
            for ((uri, name) in files) try {
                val safe = name.replace(Regex("[/\\\\\\x00-\\x1f]"), "_")
                val out = File(dir, freeName(if (asImage) safe.substringBeforeLast('.') + ".jpg" else safe, names))
                if (asImage) {
                    if (!Formats.isReadable(name)) throw FormatException("bu formatın önizlemesi yok")
                    val bmp = Renderer.thumbnail(Library.readDesign(activity, name, uri), IMAGE, fabric)
                    out.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                } else out.writeBytes(Library.readBytes(activity, uri))
                names.add(out.name.lowercase())
                ready.add(FileProvider.getUriForFile(activity, activity.packageName + ".paylas", out))
            } catch (e: Exception) {
                failed.add(name + ": " + (e.message ?: "okunamadı"))
            } catch (e: OutOfMemoryError) {
                failed.add("$name: dosya çok büyük")
            }
            activity.runOnUiThread {
                if (activity.isDestroyed) return@runOnUiThread
                dialog.dismiss()
                if (failed.isEmpty()) done(ready)
                else MaterialAlertDialogBuilder(activity).setMessage("Hazırlanamayanlar:\n" + failed.joinToString("\n"))
                    .setPositiveButton(if (ready.isEmpty()) "Tamam" else "Kalanlarla devam et") { _, _ -> if (ready.isNotEmpty()) done(ready) }.show()
            }
        }
    }

    private fun send(uris: List<Uri>, asImage: Boolean) {
        val i = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
            else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        i.type = if (asImage) "image/jpeg" else "application/octet-stream"
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        i.clipData = ClipData.newRawUri(null, uris[0]).apply { for (u in uris.drop(1)) addItem(ClipData.Item(u)) }
        // Kendi uygulamamız paylaşım listesinde görünmesin
        activity.startActivity(Intent.createChooser(i, "Paylaş").putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS,
            arrayOf(android.content.ComponentName(activity, DetailActivity::class.java))))
    }

    private fun message(text: String) {
        MaterialAlertDialogBuilder(activity).setMessage(text).setPositiveButton("Tamam", null).show()
    }
}
