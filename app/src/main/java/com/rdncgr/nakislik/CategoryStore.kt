package com.rdncgr.nakislik

import java.io.File
import java.io.IOException

/** Kategori yolunun son parçası: "Bebek/Çiçekler" → "Çiçekler" */
val String.leaf get() = substringAfterLast('/')
/** Üst kategorinin yolu; ana kategorilerde null */
val String.parentPath: String? get() = substringBeforeLast('/', "").ifEmpty { null }
/** Kullanıcıya gösterilen yol: "Bebek › Çiçekler" */
val String.shownPath get() = replace("/", " › ")
fun String?.child(name: String) = if (this == null) name else "$this/$name"

/**
 * Kategoriler: [root] altında her kategori için bir klasör, içinde desenlerin kopyaları ve alt kategoriler.
 * Kategori her yerde yoluyla anılır: "Bebek/Çiçekler".
 */
class CategoryStore(private val root: File) {

    enum class Added { NEW, ALREADY_THERE }

    /** Bütün kategoriler; üst kategori alt kategorilerinden önce gelir. */
    fun list(): List<String> = children(null).flatMap(::subtree)

    /** Kategorinin kendisi ve altındaki bütün kategoriler */
    fun subtree(category: String): List<String> = listOf(category) + children(category).flatMap(::subtree)

    /** Doğrudan alt kategoriler; [parent] null ise ana kategoriler */
    fun children(parent: String?): List<String> =
        (if (parent == null) root else dir(parent)).listFiles { f -> f.isDirectory && !f.name.startsWith(".") }
            ?.map { parent.child(it.name) }.orEmpty()

    fun designs(category: String): List<File> =
        dir(category).listFiles { f -> f.isFile && !f.name.startsWith(".") }?.toList().orEmpty()

    fun file(category: String, name: String) = File(dir(category), name)

    private fun dir(category: String) = File(root, category)

    /** Yeni ad geçersizse kullanıcıya gösterilecek nedeni döner. */
    fun problemWith(name: String, current: String? = null, parent: String? = null): String? = when {
        name.isBlank() -> tr(R.string.the_category_name_cant_be_empty)
        name.length > 60 -> tr(R.string.the_category_name_can_be_up)
        name.startsWith(".") || name.any { it in "/\\:*?\"<>|" || it < ' ' } ->
            tr(R.string.the_category_name_cant_start_with)
        children(parent).any { it.leaf != current && it.leaf.equals(name, ignoreCase = true) } -> tr(R.string.there_is_already_a_category_with)
        else -> null
    }

    fun create(path: String) {
        problemWith(path.leaf, null, path.parentPath)?.let { throw IOException(it) }
        path.parentPath?.let { if (!dir(it).isDirectory) throw IOException(tr(R.string.parent_category_not_found)) }
        if (!dir(path).mkdirs()) throw IOException(tr(R.string.couldnt_create_the_category))
    }

    /** Adını ya da yerini değiştirir; alt kategoriler birlikte gider. */
    fun rename(from: String, to: String) {
        problemWith(to.leaf, from.leaf.takeIf { from.parentPath == to.parentPath }, to.parentPath)?.let { throw IOException(it) }
        if (to.startsWith("$from/")) throw IOException(tr(R.string.a_category_cant_be_moved_into))
        if (from != to && !dir(from).renameTo(dir(to))) throw IOException(tr(R.string.couldnt_rename))
    }

    fun delete(category: String) {
        if (!dir(category).deleteRecursively()) throw IOException(tr(R.string.couldnt_delete_the_category))
    }

    /** Aynı içerik zaten varsa eklemez; ad doluysa "ad (2).vp3" gibi yeni ad verir. */
    fun add(category: String, name: String, bytes: ByteArray) =
        if (addFile(category, name, bytes) == null) Added.ALREADY_THERE else Added.NEW

    /** @return kaydedilen dosya; aynı içerik zaten varsa null */
    fun addFile(category: String, name: String, bytes: ByteArray): File? {
        val target = dir(category)
        if (!target.isDirectory) throw IOException(tr(R.string.category_not_found))
        val existing = designs(category)
        if (existing.any { it.length() == bytes.size.toLong() && it.readBytes().contentEquals(bytes) }) return null
        val safe = name.replace(Regex("[/\\\\:*?\"<>|\\x00-\\x1f]"), "_").trimStart('.').ifEmpty { "desen" }
        val free = freeName(safe, existing.mapTo(HashSet()) { it.name.lowercase() })
        val file = File(target, free)
        val tmp = File(target, ".tmp-${System.nanoTime()}")
        try {
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(file)) throw IOException(tr(R.string.couldnt_save))
        } finally {
            tmp.delete()
        }
        return file
    }

    fun remove(category: String, name: String) = file(category, name).delete()
}

/** [taken] küçük harfli adlar kümesidir. */
fun freeName(name: String, taken: Set<String>): String {
    if (name.lowercase() !in taken) return name
    val base = name.substringBeforeLast('.')
    val ext = if ('.' in name) "." + name.substringAfterLast('.') else ""
    var n = 2
    while ("$base ($n)$ext".lowercase() in taken) n++
    return "$base ($n)$ext"
}
