package com.vp3viewer.app

import java.io.File
import java.io.IOException

/** Desen dosyalarını kaydetme, yeniden adlandırma ve silme. */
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

    /** Uzantısı aynı kalan yeni dosya; ad uygun değilse nedenini söyleyen hata. */
    fun renamed(file: File, base: String): File {
        val name = base + if ('.' in file.name) "." + file.name.substringAfterLast('.') else ""
        val problem = when {
            base.isBlank() -> "Ad boş olamaz."
            base.startsWith(".") || base.any { it in "/\\:*?\"<>|" || it < ' ' } -> "Ad nokta ile başlayamaz ve / \\ : * ? \" < > | içeremez."
            name.toByteArray().size > 240 -> "Ad çok uzun."
            // Telefon belleği büyük/küçük harf ayırmaz
            file.parentFile!!.list().orEmpty().any { it != file.name && it.equals(name, true) } -> "Bu adda bir dosya zaten var."
            else -> null
        }
        if (problem != null) throw IOException(problem)
        return File(file.parentFile, name)
    }

    fun rename(file: File, base: String): File {
        val to = renamed(file, base)
        if (to.name == file.name) return to
        if (to.name.equals(file.name, true)) {
            // Telefon belleği yalnızca harf büyüklüğü değişince adı olduğu gibi bırakır; ara addan geçir
            val between = File(file.parentFile, freeName(file.name, file.parentFile!!.list().orEmpty().mapTo(HashSet()) { it.lowercase() }))
            if (!file.renameTo(between)) throw IOException("Ad değiştirilemedi.")
            if (!between.renameTo(to)) { between.renameTo(file); throw IOException("Ad değiştirilemedi.") }
        } else if (!file.renameTo(to)) throw IOException("Ad değiştirilemedi.")
        return to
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
