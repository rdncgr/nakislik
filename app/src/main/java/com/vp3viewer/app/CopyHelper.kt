package com.vp3viewer.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.webkit.MimeTypeMap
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
        val dialog = AlertDialog.Builder(activity).setTitle("Kopyalanıyor")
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
                failed.add("Hedef klasöre erişilemedi")
            }
            activity.runOnUiThread {
                if (activity.isDestroyed) return@runOnUiThread
                dialog.dismiss()
                val ok = if (failed.firstOrNull() == "Hedef klasöre erişilemedi") 0 else files.size - failed.size
                val text = buildString {
                    append("$ok / ${files.size} dosya kopyalandı ve doğrulandı.")
                    if (renamed.isNotEmpty())
                        append("\n\nAynı adlı dosya olduğu için yeni adla kaydedilenler:\n" + renamed.joinToString("\n"))
                    if (failed.isNotEmpty()) append("\n\nKopyalanamayanlar:\n" + failed.joinToString("\n"))
                    append("\n\nUSB belleği çıkarmadan önce telefonun bildirimlerinden \"Çıkar\" seçeneğini kullanın. ")
                    append("Makine yalnızca FAT32 biçimli USB bellekleri okur.")
                }
                AlertDialog.Builder(activity).setTitle(if (failed.isEmpty()) "Tamamlandı" else "Eksik tamamlandı")
                    .setMessage(text).setPositiveButton("Tamam", null).show()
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

    private fun freeName(name: String, taken: Set<String>): String {
        if (name.lowercase() !in taken) return name
        val base = name.substringBeforeLast('.')
        val ext = name.substringAfterLast('.')
        var n = 2
        while ("$base ($n).$ext".lowercase() in taken) n++
        return "$base ($n).$ext"
    }

    private fun copyOne(source: Uri, target: Uri, name: String) {
        val resolver = activity.contentResolver
        val bytes = Library.readBytes(activity, source)
        // Uzantının değişmemesi için sistemin bildiği türü kullan
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(Formats.extension(name))
            ?: "application/octet-stream"
        val doc = DocumentsContract.createDocument(resolver, target, mime, name) ?: throw IOException("dosya oluşturulamadı")
        try {
            (resolver.openOutputStream(doc) ?: throw IOException("yazılamadı")).use { it.write(bytes) }
            if (!Library.readBytes(activity, doc).contentEquals(bytes)) throw IOException("doğrulama başarısız")
        } catch (e: Exception) {
            try { DocumentsContract.deleteDocument(resolver, doc) } catch (_: Exception) {}
            throw e
        }
    }

    private companion object { const val REQUEST = 77 }
}
