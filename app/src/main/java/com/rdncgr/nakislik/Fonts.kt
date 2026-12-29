package com.rdncgr.nakislik

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.InputStream

/** Yazılarda kullanılabilen font. [id]: "uygulama/…", "telefon/…" (tam yol) ya da "eklenen/…" */
class LetterFont(val id: String, val title: String, val file: File?, private val asset: String?) {
    enum class Group(private val title: Int) { APP(R.string.fonts_in_the_app), OWN(R.string.fonts_you_added), PHONE(R.string.fonts_on_the_phone);
        val label get() = tr(title)
    }

    val group get() = if (asset != null) Group.APP else if (id.startsWith(Fonts.OWN)) Group.OWN else Group.PHONE

    fun open(c: Context): InputStream = if (asset != null) c.assets.open(asset) else file!!.inputStream()

    private var info: FontFile? = null
    @Synchronized fun info(c: Context) = info ?: FontFile(open(c).use { it.readBytes() }).also { info = it }

    private var face: Typeface? = null
    fun typeface(c: Context): Typeface = face ?: (try {
        if (asset != null) Typeface.createFromAsset(c.assets, asset) else Typeface.createFromFile(file)
    } catch (_: RuntimeException) { Typeface.DEFAULT }).also { face = it }

    /** Önceden okunmuş bilgiyi verir; büyük font dosyaları iki kez okunmasın */
    fun with(i: FontFile) = apply { info = i }
}

object Fonts {
    const val OWN = "eklenen/"
    private const val PHONE = "telefon"
    private const val MAX = 20L * 1024 * 1024
    const val TURKISH = "abcçdefgğhıijklmnoöprsştuüvyzABCÇDEFGĞHIİJKLMNOÖPRSŞTUÜVYZ0123456789"

    /** Hepsinde Türkçe harfler tamdır (bkz. ComposeTest). */
    val APP = listOf("oswald" to "Oswald", "dancing-script" to "Dancing Script", "pacifico" to "Pacifico", "lobster" to "Lobster",
        "kaushan-script" to "Kaushan Script", "playball" to "Playball", "berkshire-swash" to "Berkshire Swash", "norican" to "Norican",
        "yellowtail" to "Yellowtail", "great-vibes" to "Great Vibes", "alex-brush" to "Alex Brush", "allura" to "Allura",
        "sacramento" to "Sacramento", "sriracha" to "Sriracha", "poppins-bold" to "Poppins Bold", "bebas-neue" to "Bebas Neue",
        "anton" to "Anton", "righteous" to "Righteous", "bangers" to "Bangers", "racing-sans-one" to "Racing Sans One",
        "staatliches" to "Staatliches", "graduate" to "Graduate", "abril-fatface" to "Abril Fatface", "alfa-slab-one" to "Alfa Slab One"
    ).map { (file, title) -> LetterFont("uygulama/$file", title, null, "fonts/$file.ttf") }

    private var phone: List<LetterFont>? = null
    private var own: List<LetterFont>? = null

    private fun dir(c: Context) = File(c.filesDir, "fontlar")

    /** İlk çağrıda telefonun font dosyalarını okur; arka planda çağrılmalı. */
    @Synchronized fun all(c: Context): List<LetterFont> {
        val o = own ?: dir(c).listFiles().orEmpty().sortedBy { it.name.lowercase() }.mapNotNull { read(OWN + it.name, it) }.also { own = it }
        val p = phone ?: listOf("/system/fonts", "/product/fonts", "/system_ext/fonts", "/data/fonts/files")
            .flatMap { File(it).listFiles().orEmpty().toList() }.filter { isFont(it.name) && it.length() < MAX }
            .mapNotNull { f -> read(PHONE + f.path, f) }
            .filter { it.info(c).run { upright && missing(TURKISH).isEmpty() } }
            .distinctBy { it.title }.filter { f -> APP.none { it.title == f.title || "${it.title} Regular" == f.title } }.sortedBy { it.title.lowercase() }
            .also { phone = it }
        return APP + o + p
    }

    fun find(c: Context, id: String) = APP.firstOrNull { it.id == id } ?: all(c).firstOrNull { it.id == id }

    private fun isFont(name: String) = name.lowercase().let { it.endsWith(".ttf") || it.endsWith(".otf") }

    private fun read(id: String, f: File): LetterFont? = try {
        val info = FontFile(f.readBytes())
        LetterFont(id, info.title.ifEmpty { f.nameWithoutExtension }, f, null).with(info)
    } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }

    /** Seçilen TTF ya da OTF dosyasını uygulamaya kopyalar. */
    @Synchronized fun add(c: Context, uri: Uri): LetterFont {
        val name = c.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "font.ttf"
        val bytes = Library.readBytes(c, uri)
        val info = try { FontFile(bytes) } catch (_: Exception) { throw FormatException(tr(R.string.isnt_a_ttf_or_otf_font, name)) }
        val list = dir(c).apply { mkdirs() }.listFiles().orEmpty()
        val old = list.firstOrNull { it.length() == bytes.size.toLong() && it.readBytes().contentEquals(bytes) }
        val safe = name.replace(Regex("[/\\\\:*?\"<>|\\x00-\\x1f]"), "_").trimStart('.').let { if (isFont(it)) it else "$it.ttf" }
        val f = old ?: File(dir(c), freeName(safe, list.mapTo(HashSet()) { it.name.lowercase() })).also { it.writeBytes(bytes) }
        // Bozuk dosyada Android'in yazı çizicisi hata verir
        try { Typeface.createFromFile(f) } catch (_: RuntimeException) { f.delete(); throw FormatException(tr(R.string.couldnt_open, name)) }
        own = null
        return LetterFont(OWN + f.name, info.title.ifEmpty { f.nameWithoutExtension }, f, null).with(info)
    }

    @Synchronized fun remove(f: LetterFont) { if (f.group == LetterFont.Group.OWN) { f.file!!.delete(); own = null } }
}

/** TTF/OTF dosyasının adı ve içindeki harfler. Bulunmayan harfler motorda boş kutu olarak dikilir, bu yüzden önceden denetlenir. */
class FontFile(d: ByteArray) {
    /** Aralıktaki hangi harflerin gerçekten bulunduğu */
    private val table: BooleanArray
    val title: String
    /** İtalik olmayan, normal ya da kalın yazı */
    val upright: Boolean

    init {
        // Dosyanın kendisi nesnede tutulmaz: telefonda yüzlerce büyük font olabilir
        fun u16(at: Int) = (d[at].toInt() and 255 shl 8) or (d[at + 1].toInt() and 255)
        fun i32(at: Int) = (u16(at) shl 16) or u16(at + 2)
        fun tag(at: Int) = String(d, at, 4, Charsets.ISO_8859_1)
        if (d.size < 100 || i32(0) != 0x00010000 && tag(0) != "OTTO" && tag(0) != "true") throw FormatException(tr(R.string.not_a_font))
        val tables = (0 until u16(4)).map { 12 + 16 * it }.associate { tag(it) to i32(it + 8) }
        val cmap = tables["cmap"] ?: throw FormatException(tr(R.string.not_a_font))
        val t = (0 until u16(cmap + 2)).map { cmap + i32(cmap + 8 + 8 * it) }.firstOrNull { u16(it) == 4 } ?: throw FormatException(tr(R.string.no_character_table))
        val n = u16(t + 6) / 2
        val ends = IntArray(n) { u16(t + 14 + 2 * it) }
        val starts = IntArray(n) { u16(t + 16 + 2 * (n + it)) }
        // Nakışta kullanılan yazılar ilk 0x2700 karakterdedir
        table = BooleanArray(LIMIT)
        for (i in 0 until n) for (c in starts[i]..minOf(ends[i], LIMIT - 1)) {
            val offsetAt = t + 16 + 2 * (3 * n + i)
            val offset = u16(offsetAt)
            val at = offsetAt + offset + 2 * (c - starts[i])
            table[c] = if (offset == 0) (c + u16(t + 16 + 2 * (2 * n + i))) and 0xFFFF != 0 else at + 1 < d.size && u16(at) != 0
        }
        val names = HashMap<Int, String>()
        tables["name"]?.let { at ->
            val store = at + u16(at + 4)
            for (i in 0 until u16(at + 2)) {
                val r = at + 6 + 12 * i
                val wide = u16(r) != 1
                val from = store + u16(r + 10); val size = u16(r + 8)
                if (from + size > d.size || wide && u16(r) == 3 && u16(r + 4) != 0x409) continue
                names[u16(r + 6)] = String(d, from, size, if (wide) Charsets.UTF_16BE else Charsets.ISO_8859_1).trim()
            }
        }
        val family = names[16] ?: names[1] ?: ""
        val style = names[17] ?: names[2] ?: ""
        title = if (style.isEmpty() || style == "Regular" || family.endsWith(style)) family else "$family $style"
        upright = style in setOf("", "Regular", "Bold")
    }

    operator fun contains(c: Char) = c.code < LIMIT && table[c.code]

    /** [text] içinde fontta bulunmayan karakterler */
    fun missing(text: String): String {
        val out = LinkedHashSet<String>()
        var i = 0
        while (i < text.length) {
            val n = Character.charCount(text.codePointAt(i))
            if (n > 1 || text[i] != '\n' && text[i] !in this) out.add(text.substring(i, i + n))
            i += n
        }
        return out.joinToString(" ")
    }

    private companion object { const val LIMIT = 0x2700 }
}
