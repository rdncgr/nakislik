package com.vp3viewer.app

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.cos
import kotlin.math.sin

/**
 * Yazı ekranındaki bir katman. Konum kasnağın ortasına göre mm'dir (y aşağı doğru artar).
 * @param text null ise asıl desen
 * @param size yazı boyu (mm)
 * @param angle saat yönünde derece
 */
data class Layer(
    val id: Int, val text: String? = null, val font: String = "", val size: Float = 0f, val rgb: Int = 0,
    val x: Float = 0f, val y: Float = 0f, val angle: Float = 0f, val visible: Boolean = true
) {
    /** Aynı anahtar aynı dikişler demektir; renk ve konum dikişleri değiştirmez. */
    val key get() = "$font|$size|$text"
}

/**
 * @param turned kasnak yan çevrilmiş gösteriliyor
 * @param layers alttaki (önce dikilen) katman başta
 */
data class Composition(val hoop: Hoop, val turned: Boolean, val layers: List<Layer>) {
    fun with(l: Layer) = copy(layers = layers.map { if (it.id == l.id) l else it })

    fun toJson(): String = JSONObject().put("hoop", hoop.name).put("turned", turned).put("layers", JSONArray(layers.map { l ->
        JSONObject().put("id", l.id).put("text", l.text ?: JSONObject.NULL).put("font", l.font).put("size", l.size.toDouble())
            .put("rgb", l.rgb).put("x", l.x.toDouble()).put("y", l.y.toDouble()).put("angle", l.angle.toDouble()).put("visible", l.visible)
    })).toString()

    companion object {
        fun fromJson(s: String): Composition {
            val j = JSONObject(s)
            val a = j.getJSONArray("layers")
            return Composition(Hoop.valueOf(j.getString("hoop")), j.getBoolean("turned"), (0 until a.length()).map { a.getJSONObject(it) }.map { l ->
                Layer(l.getInt("id"), if (l.isNull("text")) null else l.getString("text"), l.getString("font"), l.getDouble("size").toFloat(),
                    l.getInt("rgb"), l.getDouble("x").toFloat(), l.getDouble("y").toFloat(), l.getDouble("angle").toFloat(), l.getBoolean("visible"))
            })
        }
    }
}

object Composer {
    /** Deseni kendi ortası etrafında döndürüp katmanın yerine koyar (0.1 mm). */
    fun place(d: Design, l: Layer): Design {
        val rad = Math.toRadians(l.angle.toDouble())
        // Dik açılarda yuvarlama hatası olmasın
        val quarter = l.angle.mod(90f) == 0f
        val c = cos(rad).let { if (quarter) Math.rint(it) else it }.toFloat()
        val s = sin(rad).let { if (quarter) Math.rint(it) else it }.toFloat()
        val ox = d.centerX; val oy = d.centerY
        return Design(d.blocks.map { b ->
            val xs = FloatArray(b.size); val ys = FloatArray(b.size)
            for (i in 0 until b.size) {
                val x = b.xs[i] - ox; val y = b.ys[i] - oy
                xs[i] = x * c - y * s + l.x * 10
                ys[i] = x * s + y * c + l.y * 10
            }
            ColorBlock(if (l.text == null) b.thread else ThreadInfo(l.rgb), xs, ys, b.jumps)
        }, true)
    }

    /** Yerleştirilmiş katmanları dikiş sırasıyla tek desende toplar; art arda aynı renkteki katmanlar için iplik değiştirtmez. */
    fun merge(parts: List<Design>): Design {
        val out = ArrayList<ColorBlock>()
        for (p in parts) for ((i, b) in p.blocks.withIndex()) {
            val last = out.lastOrNull()
            if (i == 0 && last != null && last.thread.rgb == b.thread.rgb)
                out[out.lastIndex] = ColorBlock(if (last.thread.label.isEmpty()) b.thread else last.thread, last.xs + b.xs, last.ys + b.ys, last.jumps + b.jumps)
            else out.add(b)
        }
        return Design(out, true)
    }

    /** Desen, ortası (0, 0) olan kasnağın içinde mi */
    fun fits(d: Design, h: Hoop, turned: Boolean): Boolean {
        val x = (if (turned) h.h else h.w) * 5f + 0.5f; val y = (if (turned) h.w else h.h) * 5f + 0.5f
        return d.minX >= -x && d.maxX <= x && d.minY >= -y && d.maxY <= y
    }

    /** ZigZag'in uyarılarını Türkçeye çevirir. */
    fun advice(notes: String): String? = when {
        notes.isBlank() -> null
        "too thin" in notes || "is under" in notes -> "Harflerin ince yerleri saten için çok dar; yazıyı büyütün ya da daha kalın bir font seçin."
        "Sewn as a fill" in notes -> "Harfler 8 mm'den kalın olduğu için saten yerine dolgu dikilecek; saten için yazıyı küçültün."
        else -> null
    }
}

/** Uygulamayla gelen saten yazı fontları (hepsi Türkçe harfleri içerir). */
enum class LetterFont(val family: String, val file: String) {
    OSWALD("Oswald", "oswald.ttf"),
    DANCING("Dancing Script", "dancing-script.ttf"),
    SACRAMENTO("Sacramento", "sacramento.ttf"),
    YELLOWTAIL("Yellowtail", "yellowtail.ttf"),
    BEBAS("Bebas Neue", "bebas-neue.ttf"),
    RIGHTEOUS("Righteous", "righteous.ttf"),
    GRADUATE("Graduate", "graduate.ttf"),
    STAATLICHES("Staatliches", "staatliches.ttf");

    companion object { fun of(family: String) = entries.first { it.family == family } }
}

/** Fontta hangi harflerin bulunduğu. Bulunmayanlar motorda boş kutu olarak dikilir, bu yüzden önceden denetlenir. */
class FontChars(private val d: ByteArray) {
    private fun u16(at: Int) = (d[at].toInt() and 255 shl 8) or (d[at + 1].toInt() and 255)
    private fun i32(at: Int) = (u16(at) shl 16) or u16(at + 2)
    private val table: Int

    init {
        val cmap = (0 until u16(4)).map { 12 + 16 * it }.first { String(d, it, 4, Charsets.ISO_8859_1) == "cmap" }.let { i32(it + 8) }
        table = (0 until u16(cmap + 2)).map { cmap + i32(cmap + 8 + 8 * it) }.first { u16(it) == 4 }
    }

    operator fun contains(c: Char): Boolean {
        val n = u16(table + 6) / 2
        for (i in 0 until n) {
            if (c.code > u16(table + 14 + 2 * i)) continue
            val start = u16(table + 16 + 2 * (n + i))
            if (c.code < start) return false
            val offsetAt = table + 16 + 2 * (3 * n + i)
            val offset = u16(offsetAt)
            return if (offset == 0) (c.code + u16(table + 16 + 2 * (2 * n + i))) and 0xFFFF != 0 else u16(offsetAt + offset + 2 * (c.code - start)) != 0
        }
        return false
    }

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
}
