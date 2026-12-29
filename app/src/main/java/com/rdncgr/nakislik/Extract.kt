package com.rdncgr.nakislik

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import me.zhanghai.android.libarchive.Archive
import me.zhanghai.android.libarchive.ArchiveEntry
import me.zhanghai.android.libarchive.ArchiveException
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.Charset
import kotlin.concurrent.thread

/** ZIP, RAR (RAR5 dahil) ve 7z arşivlerindeki desenleri okur. */
object Archives {
    private const val MAX_FILE = 32 * 1024 * 1024

    fun isArchive(head: ByteArray): Boolean {
        fun starts(vararg b: Int) = head.size >= b.size && b.indices.all { head[it] == b[it].toByte() }
        return starts(0x50, 0x4B, 3, 4) || starts(0x50, 0x4B, 5, 6) || starts(0x52, 0x61, 0x72, 0x21, 0x1A, 7) || starts(0x37, 0x7A, 0xBC, 0xAF, 0x27, 0x1C)
    }

    /** Dosyanın ilk baytları */
    fun head(s: InputStream): ByteArray {
        val b = ByteArray(8)
        var n = 0
        while (n < 8) { val r = s.read(b, n, 8 - n); if (r < 0) break; n += r }
        return b.copyOf(n)
    }

    /** @param paths bulunan desenler; @param skipped desen olmayan dosya sayısı */
    class Listing(val paths: List<String>, val skipped: Int)

    fun list(file: File): Listing {
        val paths = ArrayList<String>()
        var skipped = 0
        walk(file) { a, name, isDir ->
            val p = FileOps.safePath(name)
            if (p != null) paths.add(p) else if (!isDir) skipped++
            Archive.readDataSkip(a)
        }
        return Listing(paths, skipped)
    }

    /** Desenleri sırayla verir. @return açılamayanlar */
    fun extract(file: File, each: (path: String, bytes: ByteArray) -> Unit): List<String> {
        val failed = ArrayList<String>()
        val buffer = ByteBuffer.allocateDirect(64 * 1024)
        val chunk = ByteArray(buffer.capacity())
        walk(file) { a, name, _ ->
            val path = FileOps.safePath(name) ?: return@walk Archive.readDataSkip(a)
            try {
                val out = ByteArrayOutputStream()
                while (true) {
                    buffer.clear()
                    Archive.readData(a, buffer)
                    buffer.flip()
                    val n = buffer.remaining()
                    if (n == 0) break
                    buffer.get(chunk, 0, n)
                    out.write(chunk, 0, n)
                    if (out.size() > MAX_FILE) throw IOException(tr(R.string.the_file_is_too_large_2))
                }
                each(path, out.toByteArray())
            } catch (e: ArchiveException) {
                failed.add(tr(R.string.damaged_in_the_archive, path))
            } catch (e: IOException) {
                failed.add("${path}: ${e.message ?: tr(R.string.couldnt_be_saved)}")
            }
        }
        return failed
    }

    private fun walk(file: File, visit: (archive: Long, name: String, isDir: Boolean) -> Unit) {
        var a = 0L
        try {
            a = Archive.readNew()
            Archive.setCharset(a, "UTF-8".toByteArray())
            Archive.readSupportFormatZip(a)
            Archive.readSupportFormatRar(a)
            Archive.readSupportFormatRar5(a)
            Archive.readSupportFormat7zip(a)
            Archive.readOpenFileName(a, file.path.toByteArray(), 64 * 1024)
            while (true) {
                val e = Archive.readNextHeader(a)
                if (e == 0L) break
                if (ArchiveEntry.isEncrypted(e)) throw FormatException(tr(R.string.the_archive_is_password_protected_protected))
                visit(a, name(e), ArchiveEntry.filetype(e) == ArchiveEntry.AE_IFDIR)
            }
        } catch (e: ArchiveException) {
            val m = e.message.orEmpty()
            throw FormatException(when {
                "ncrypt" in m || "assphrase" in m -> tr(R.string.the_archive_is_password_protected_protected)
                "olume" in m || "multi" in m -> tr(R.string.multi_part_archives_cant_be_opened)
                else -> tr(R.string.couldnt_open_the_archive_it_is)
            })
        } finally {
            if (a != 0L) try { Archive.free(a) } catch (_: ArchiveException) {}
        }
    }

    /** Eski ZIP'ler Türkçe adları DOS kodlamasıyla saklar. */
    private fun name(entry: Long): String {
        val raw = ArchiveEntry.pathname(entry) ?: return ArchiveEntry.pathnameUtf8(entry) ?: ""
        return try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(raw)).toString()
        } catch (_: java.nio.charset.CharacterCodingException) {
            String(raw, if (Charset.isSupported("IBM857")) Charset.forName("IBM857") else Charsets.ISO_8859_1)
        }
    }
}

/** "Aç": desen dosyasını gösterir, arşivdeki desenleri seçilen yere ayıklar. */
class OpenHelper(private val activity: Activity, private val dialogs: CategoryDialogs, private val done: (folder: File?, category: String?) -> Unit) {
    private companion object { const val REQ_OPEN = 90; const val REQ_FOLDER = 91 }
    private var title = tr(R.string.archive)
    private val temp get() = File(activity.cacheDir, "arsiv")

    fun save(out: Bundle) = out.putString("archive", title)
    fun restore(state: Bundle?) { state?.getString("archive")?.let { title = it } }

    @Suppress("DEPRECATION")
    fun pick() = activity.startActivityForResult(
        Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), REQ_OPEN)

    fun onResult(request: Int, result: Int, data: Intent?): Boolean {
        if (request != REQ_OPEN && request != REQ_FOLDER) return false
        val uri = data?.data
        if (result != Activity.RESULT_OK || uri == null) return true
        if (request == REQ_OPEN) open(uri) else {
            val dir = folderOf(uri)
            if (dir == null) message(tr(R.string.cant_extract_to_this_folder_choose))
            else extract(dir, null)
        }
        return true
    }

    fun open(uri: Uri) {
        val wait = wait(tr(R.string.opening))
        thread {
            var listing: Archives.Listing? = null
            var error: String? = null
            try {
                val name = activity.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: tr(R.string.archive)
                val input = activity.contentResolver.openInputStream(uri)?.buffered() ?: throw IOException(tr(R.string.couldnt_open_the_file))
                input.use { s ->
                    s.mark(16)
                    val head = Archives.head(s)
                    s.reset()
                    if (Archives.isArchive(head)) {
                        title = name.substringBeforeLast('.').replace(Regex("[/\\\\:*?\"<>|\\x00-\\x1f]"), "_").trim(' ', '.').take(60).ifEmpty { tr(R.string.archive) }
                        temp.outputStream().use { s.copyTo(it) }
                        listing = Archives.list(temp)
                    }
                }
            } catch (e: Exception) { error = e.message ?: tr(R.string.couldnt_open_the_file) }
            activity.runOnUiThread {
                if (activity.isDestroyed) return@runOnUiThread
                wait.dismiss()
                val l = listing
                when {
                    error != null -> message(error!!)
                    l == null -> activity.startActivity(Intent(Intent.ACTION_VIEW, uri, activity, DetailActivity::class.java)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                    l.paths.isEmpty() -> message(tr(R.string.there_are_no_embroidery_designs_in))
                    else -> ask(l)
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun ask(l: Archives.Listing) {
        val downloads = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), title)
        MaterialAlertDialogBuilder(activity)
            .setTitle(tr(R.string.in_the_archive_extract_to_where, designs(l.paths.size)))
            .setItems(arrayOf(tr(R.string.downloads, title), tr(R.string.choose_another_folder), tr(R.string.add_to_category_text))) { _, i ->
                when {
                    i == 2 -> dialogs.pick { extract(null, it) }
                    !Device.allowed(activity) -> message(tr(R.string.to_extract_to_a_folder_first))
                    i == 0 -> extract(downloads, null)
                    else -> activity.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_FOLDER)
                }
            }.setNegativeButton(tr(R.string.cancel), null).show()
    }

    private fun extract(dir: File?, category: String?) {
        if (!temp.exists()) return message(tr(R.string.the_archive_is_no_longer_open))
        val dialog = wait(tr(R.string.extracting))
        thread {
            var added = 0
            var same = 0
            var failed = emptyList<String>()
            var error: String? = null
            try {
                failed = Archives.extract(temp) { path, bytes ->
                    val new = if (dir != null) FileOps.save(dir, path, bytes)
                        else Drive.store(activity).add(category!!, path.substringAfterLast('/'), bytes) == CategoryStore.Added.NEW
                    if (new) added++ else same++
                    activity.runOnUiThread { dialog.setMessage(tr(R.string.value_2, designs(added + same), path.substringAfterLast('/'))) }
                }
            } catch (e: Exception) { error = e.message ?: tr(R.string.couldnt_open_the_archive) }
            temp.delete()
            if (added > 0 && category != null) Drive.schedule(activity.applicationContext)
            activity.runOnUiThread {
                if (activity.isDestroyed) return@runOnUiThread
                dialog.dismiss()
                if (added + same > 0) done(dir, category)
                message(buildString {
                    append(if (dir != null) tr(R.string.extracted_to_the_folder, designs(added), dir.name) else tr(R.string.extracted_to_the_category, designs(added), category?.leaf))
                    if (same > 0) append(tr(R.string.already_there, designs(same)))
                    if (failed.isNotEmpty()) append(tr(R.string.couldnt_be_extracted) + failed.joinToString("\n"))
                    error?.let { append("\n\n$it") }
                })
            }
        }
    }

    /** Klasör seçicinin verdiği adresi dosya yoluna çevirir. */
    @Suppress("DEPRECATION")
    private fun folderOf(tree: Uri): File? {
        if (tree.authority != "com.android.externalstorage.documents") return null
        val id = DocumentsContract.getTreeDocumentId(tree)
        val volume = id.substringBefore(':')
        val path = id.substringAfter(':', "")
        val root = when (volume) {
            "primary" -> Environment.getExternalStorageDirectory()
            "home" -> Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
            else -> Device.roots(activity).keys.firstOrNull { it.name.equals(volume, true) } ?: return null
        }
        return if (path.isEmpty()) root else File(root, path)
    }

    private fun wait(text: String) = MaterialAlertDialogBuilder(activity).setMessage(text).setCancelable(false).show()
    private fun message(text: String) {
        MaterialAlertDialogBuilder(activity).setMessage(text).setPositiveButton(tr(R.string.ok), null).show()
    }
}
