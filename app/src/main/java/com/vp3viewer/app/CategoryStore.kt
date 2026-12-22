package com.vp3viewer.app

import java.io.File
import java.io.IOException

/** Kategoriler: [root] altında her kategori için bir klasör, içinde desenlerin kopyaları. */
class CategoryStore(private val root: File) {

    enum class Added { NEW, ALREADY_THERE }

    fun list(): List<String> =
        root.listFiles { f -> f.isDirectory && !f.name.startsWith(".") }?.map { it.name }.orEmpty()

    fun designs(category: String): List<File> =
        dir(category).listFiles { f -> f.isFile && !f.name.startsWith(".") }?.toList().orEmpty()

    fun file(category: String, name: String) = File(dir(category), name)

    private fun dir(category: String) = File(root, category)

    /** Yeni ad geçersizse kullanıcıya gösterilecek nedeni döner. */
    fun problemWith(name: String, current: String? = null): String? = when {
        name.isBlank() -> "Kategori adı boş olamaz."
        name.length > 60 -> "Kategori adı en fazla 60 karakter olabilir."
        name.startsWith(".") || name.any { it in "/\\:*?\"<>|" || it < ' ' } ->
            "Kategori adı nokta ile başlayamaz ve / \\ : * ? \" < > | içeremez."
        list().any { it != current && it.equals(name, ignoreCase = true) } -> "Bu adda bir kategori zaten var."
        else -> null
    }

    fun create(name: String) {
        problemWith(name)?.let { throw IOException(it) }
        if (!dir(name).mkdirs()) throw IOException("Kategori oluşturulamadı")
    }

    fun rename(from: String, to: String) {
        problemWith(to, from)?.let { throw IOException(it) }
        if (from != to && !dir(from).renameTo(dir(to))) throw IOException("Ad değiştirilemedi")
    }

    fun delete(category: String) {
        if (!dir(category).deleteRecursively()) throw IOException("Kategori silinemedi")
    }

    /** Aynı içerik zaten varsa eklemez; ad doluysa "ad (2).vp3" gibi yeni ad verir. */
    fun add(category: String, name: String, bytes: ByteArray) =
        if (addFile(category, name, bytes) == null) Added.ALREADY_THERE else Added.NEW

    /** @return kaydedilen dosya; aynı içerik zaten varsa null */
    fun addFile(category: String, name: String, bytes: ByteArray): File? {
        val target = dir(category)
        if (!target.isDirectory) throw IOException("Kategori bulunamadı")
        val existing = designs(category)
        if (existing.any { it.length() == bytes.size.toLong() && it.readBytes().contentEquals(bytes) }) return null
        val safe = name.replace(Regex("[/\\\\:*?\"<>|\\x00-\\x1f]"), "_").trimStart('.').ifEmpty { "desen" }
        val free = freeName(safe, existing.mapTo(HashSet()) { it.name.lowercase() })
        val file = File(target, free)
        val tmp = File(target, ".tmp-${System.nanoTime()}")
        try {
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(file)) throw IOException("Kaydedilemedi")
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
