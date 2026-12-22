package com.vp3viewer.app

import java.io.File
import java.io.IOException

/** Telefondaki desen dosyalarını kaydetme ve silme. */
object FileOps {
    /** Arşivdeki yolu güvenli bir göreli yola çevirir; nakış dosyası değilse null. */
    fun safePath(entry: String): String? {
        if (entry.endsWith("/") || entry.endsWith("\\")) return null
        val parts = entry.split('/', '\\').filter { it.isNotBlank() && it != "." && it != ".." }
        if (parts.isEmpty() || parts.any { it == "__MACOSX" || it.startsWith(".") } || !Formats.isEmbroidery(parts.last())) return null
        return parts.joinToString("/") { it.replace(Regex("[:*?\"<>|\\x00-\\x1f]"), "_").trim() }
    }

    /** Var olan dosyanın üzerine yazmaz. @return aynı dosya zaten varsa false */
    fun save(dir: File, path: String, bytes: ByteArray): Boolean {
        val wanted = File(dir, path)
        val parent = wanted.parentFile!!
        if (!parent.isDirectory && !parent.mkdirs()) throw IOException("klasör oluşturulamadı")
        if (wanted.length() == bytes.size.toLong() && wanted.isFile && wanted.readBytes().contentEquals(bytes)) return false
        val file = File(parent, freeName(wanted.name, parent.list().orEmpty().mapTo(HashSet()) { it.lowercase() }))
        try { file.writeBytes(bytes) } catch (e: IOException) { file.delete(); throw e }
        return true
    }

    private fun designs(dir: File) = dir.listFiles().orEmpty().filter { Formats.isEmbroidery(it.name) && it.isFile }

    /** Klasörde desen dışında kalan dosya ve alt klasör sayısı */
    fun others(dir: File) = dir.listFiles().orEmpty().size - designs(dir).size

    /** Klasördeki desenleri siler; klasör boş kaldıysa ve [keep] değilse onu da siler. @return silinemeyenler */
    fun deleteFolder(dir: File, keep: Boolean): List<String> {
        val failed = designs(dir).filter { !it.delete() }.map { it.name }
        if (!keep && dir.list()?.isEmpty() == true) dir.delete()
        return failed
    }
}
