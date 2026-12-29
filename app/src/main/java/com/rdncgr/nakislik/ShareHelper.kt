package com.rdncgr.nakislik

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
        if (files.size > MAX) { message(tr(R.string.you_can_share_up_to_at, designs(MAX))); return }
        if (files.none { Formats.isReadable(it.second) }) { prepare(files, false) { send(it, false) }; return }
        val what = if (files.size == 1) "\"${files[0].second}\"" else designs(files.size)
        MaterialAlertDialogBuilder(activity).setTitle(tr(R.string.share_text, what))
            .setItems(arrayOf(tr(R.string.as_a_design_file_opens_on), tr(R.string.as_a_picture_image_only))) { _, i -> prepare(files, i == 1) { send(it, i == 1) } }
            .setNegativeButton(tr(R.string.cancel), null).show()
    }

    /** Desenleri CREATIVATE Vault sayfasına götürür. */
    fun toMachine(files: List<Pair<Uri, String>>) {
        if (files.isEmpty()) return
        if (files.size > MAX) { message(tr(R.string.you_can_send_up_to_at, designs(MAX))); return }
        prepare(files, false) {
            activity.startActivity(Intent(activity, VaultActivity::class.java).putParcelableArrayListExtra(VaultActivity.EXTRA_FILES, ArrayList(it)))
        }
    }

    private fun prepare(files: List<Pair<Uri, String>>, asImage: Boolean, done: (List<Uri>) -> Unit) {
        val dialog = MaterialAlertDialogBuilder(activity).setMessage(tr(R.string.preparing)).setCancelable(false).show()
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
                    if (!Formats.isReadable(name)) throw FormatException(tr(R.string.this_format_has_no_preview))
                    val bmp = Renderer.thumbnail(Library.readDesign(activity, name, uri), IMAGE, fabric)
                    out.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                } else out.writeBytes(Library.readBytes(activity, uri))
                names.add(out.name.lowercase())
                ready.add(FileProvider.getUriForFile(activity, activity.packageName + ".paylas", out))
            } catch (e: Exception) {
                failed.add(name + ": " + (e.message ?: tr(R.string.couldnt_be_read)))
            } catch (e: OutOfMemoryError) {
                failed.add(tr(R.string.the_file_is_too_large_3, name))
            }
            activity.runOnUiThread {
                if (activity.isDestroyed) return@runOnUiThread
                dialog.dismiss()
                if (failed.isEmpty()) done(ready)
                else MaterialAlertDialogBuilder(activity).setMessage(tr(R.string.couldnt_be_prepared) + failed.joinToString("\n"))
                    .setPositiveButton(if (ready.isEmpty()) tr(R.string.ok) else tr(R.string.continue_with_the_rest)) { _, _ -> if (ready.isNotEmpty()) done(ready) }.show()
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
        activity.startActivity(Intent.createChooser(i, tr(R.string.share_2)).putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS,
            arrayOf(android.content.ComponentName(activity, DetailActivity::class.java))))
    }

    private fun message(text: String) {
        MaterialAlertDialogBuilder(activity).setMessage(text).setPositiveButton(tr(R.string.ok), null).show()
    }
}
