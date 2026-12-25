package com.vp3viewer.app

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.cos
import kotlin.math.sin

/**
 * Yazı ekranındaki bir katman. Konum kasnağın ortasına göre mm'dir (y aşağı doğru artar).
 * @param text null ise katman bir desendir
 * @param font yazının fontu, bkz. [LetterFont.id]
 * @param size yazıda boy (mm), desende yüzde
 * @param angle saat yönünde derece
 * @param source desenin uygulamadaki kopyasının yolu
 * @param name desenin dosya adı
 */
data class Layer(
    val id: Int, val text: String? = null, val font: String = "", val size: Float = 100f, val rgb: Int = 0,
    val x: Float = 0f, val y: Float = 0f, val angle: Float = 0f, val visible: Boolean = true,
    val source: String = "", val name: String = ""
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
            .put("rgb", l.rgb).put("x", l.x.toDouble()).put("y", l.y.toDouble()).put("angle", l.angle.toDouble()).put("visible", l.visible).put("source", l.source).put("name", l.name)
    })).toString()

    companion object {
        fun fromJson(s: String): Composition {
            val j = JSONObject(s)
            val a = j.getJSONArray("layers")
            return Composition(Hoop.valueOf(j.getString("hoop")), j.getBoolean("turned"), (0 until a.length()).map { a.getJSONObject(it) }.map { l ->
                Layer(l.getInt("id"), if (l.isNull("text")) null else l.getString("text"), l.getString("font"), l.getDouble("size").toFloat(),
                    l.getInt("rgb"), l.getDouble("x").toFloat(), l.getDouble("y").toFloat(), l.getDouble("angle").toFloat(), l.getBoolean("visible"), l.getString("source"), l.getString("name"))
            })
        }
    }
}

object Composer {
    /** Dikişleri kendi ortaları etrafında döndürüp katmanın yerine koyar (0.1 mm); deseni boyutlandırır, dikiş sayısı değişmez. */
    fun place(d: Design, l: Layer): Design {
        val rad = Math.toRadians(l.angle.toDouble())
        // Dik açılarda yuvarlama hatası olmasın
        val quarter = l.angle.mod(90f) == 0f
        val c = cos(rad).let { if (quarter) Math.rint(it) else it }.toFloat()
        val s = sin(rad).let { if (quarter) Math.rint(it) else it }.toFloat()
        val k = if (l.text == null) l.size / 100 else 1f
        val ox = d.centerX; val oy = d.centerY
        return Design(d.blocks.map { b ->
            val xs = FloatArray(b.size); val ys = FloatArray(b.size)
            for (i in 0 until b.size) {
                val x = (b.xs[i] - ox) * k; val y = (b.ys[i] - oy) * k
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

    /** Dikişler korunarak boyutlandırıldığı için sıklık değişir; %80–120 arası güvenlidir. */
    fun scaleAdvice(percent: Float): String? = when {
        percent > 120.5f -> "Desen %120'den fazla büyütüldü: dikişler seyrekleşir, kumaş görünebilir."
        percent < 79.5f -> "Desen %80'in altına küçültüldü: dikişler sıklaşır, kumaş sertleşebilir ya da iplik kopabilir."
        else -> null
    }

    /** ZigZag'in uyarılarını Türkçeye çevirir. */
    fun advice(notes: String): String? = when {
        notes.isBlank() -> null
        "too thin" in notes || "is under" in notes -> "Harflerin ince yerleri saten için çok dar; yazıyı büyütün ya da daha kalın bir font seçin."
        "Sewn as a fill" in notes -> "Harfler 8 mm'den kalın olduğu için saten yerine dolgu dikilecek; saten için yazıyı küçültün."
        else -> null
    }
}
