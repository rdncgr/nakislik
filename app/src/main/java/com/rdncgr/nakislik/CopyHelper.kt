package com.rdncgr.nakislik

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.webkit.MimeTypeMap
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.IOException
import kotlin.concurrent.thread

/** Desenleri USB belleğe (ya da seçilen herhangi bir klasöre) kopyalar. Var olan dosyaların üzerine yazmaz. */
class CopyHelper(private val activity: Activity) {
    private var pending = ArrayList<String>() // uri, ad, uri, ad...

    fun save(out: Bundle) = out.putStringArrayList("copy", pending)
    fun restore(state: Bundle?) { state?.getStringArrayList("copy")?.let { pending = it } }

    fun start(files: List<Pair<Uri, String>>) {
        pending = ArrayList(files.flatMap { listOf(it.first.toString(), it.second) })
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        Prefs(activity).usb?.let { i.putExtra(DocumentsContract.EXTRA_INITIAL_URI, Uri.parse(it)) }
        @Suppress("DEPRECATION")
        activity.startActivityForResult(i, REQUEST)
    }

    /** Sonuç bu yardımcıya aitse true döner. */
    fun onResult(request: Int, result: Int, data: Intent?): Boolean {
        if (request != REQUEST) return false
        val files = pending.chunked(2).map { Uri.parse(it[0]) to it[1] }
        pending = ArrayList()
        val tree = data?.data
        if (result == Activity.RESULT_OK && tree != null && files.isNotEmpty()) copy(tree, files)
        return true
    }

    private fun copy(tree: Uri, files: List<Pair<Uri, String>>) {
        val target = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        Prefs(activity).usb = target.toString()
        val dialog = MaterialAlertDialogBuilder(activity).setTitle(tr(R.string.copying))
            .setMessage("0 / ${files.size}").setCancelable(false).show()
        thread {
            val failed = ArrayList<String>()
            val renamed = ArrayList<String>()
            try {
                val names = existingNames(tree)
                for ((i, f) in files.withIndex()) {
                    activity.runOnUiThread { dialog.setMessage("${i + 1} / ${files.size}\n${f.second}") }
                    val name = freeName(f.second, names)
                    try {
                        copyOne(f.first, target, name)
                        names.add(name.lowercase())
                        if (name != f.second) renamed.add(name)
                    } catch (e: Exception) {
                        failed.add(f.second + (e.message?.let { ": $it" } ?: ""))
                    }
                }
            } catch (e: Exception) {
                failed.clear()
                failed.add(tr(R.string.couldnt_access_the_target_folder))
            }
            activity.runOnUiThread {
                if (activity.isDestroyed) return@runOnUiThread
                dialog.dismiss()
                val ok = if (failed.firstOrNull() == tr(R.string.couldnt_access_the_target_folder)) 0 else files.size - failed.size
                val text = buildString {
                    append(tr(R.string.of_files_copied_and_verified, ok, files.size))
                    if (renamed.isNotEmpty())
                        append(tr(R.string.saved_under_a_new_name_because) + renamed.joinToString("\n"))
                    if (failed.isNotEmpty()) append(tr(R.string.couldnt_be_copied) + failed.joinToString("\n"))
                    append(tr(R.string.before_unplugging_the_usb_drive_choose))
                    append(tr(R.string.many_embroidery_machines_only_read_usb))
                }
                MaterialAlertDialogBuilder(activity).setTitle(if (failed.isEmpty()) tr(R.string.done) else tr(R.string.partly_done))
                    .setMessage(text).setPositiveButton(tr(R.string.ok), null).show()
            }
        }
    }

    private fun existingNames(tree: Uri): MutableSet<String> {
        val names = HashSet<String>()
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        activity.contentResolver.query(children, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
            while (it.moveToNext()) it.getString(0)?.let { n -> names.add(n.lowercase()) }
        }
        return names
    }

    private fun copyOne(source: Uri, target: Uri, name: String) {
        val resolver = activity.contentResolver
        val bytes = Library.readBytes(activity, source)
        // Uzantının değişmemesi için sistemin bildiği türü kullan
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(Formats.extension(name))
            ?: "application/octet-stream"
        val doc = DocumentsContract.createDocument(resolver, target, mime, name) ?: throw IOException(tr(R.string.the_file_couldnt_be_created))
        try {
            (resolver.openOutputStream(doc) ?: throw IOException(tr(R.string.couldnt_be_written))).use { it.write(bytes) }
            if (!Library.readBytes(activity, doc).contentEquals(bytes)) throw IOException(tr(R.string.verification_failed))
        } catch (e: Exception) {
            try { DocumentsContract.deleteDocument(resolver, doc) } catch (_: Exception) {}
            throw e
        }
    }

    private companion object { const val REQUEST = 77 }
}
