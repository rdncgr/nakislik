package com.rdncgr.nakislik

import org.json.JSONObject
import java.io.File

/** Favori işareti ve not. */
class Note(val star: Boolean, val text: String)

/**
 * Favoriler ve notlar. Dosya adına değil içeriğe (MD5) bağlıdır: desen taşınsa, adı değişse ya da
 * kategoriye kopyalansa da notu onunla gelir.
 */
class NoteStore(private val file: File, private val now: () -> Long = System::currentTimeMillis) {
    // md5 → {y: yıldız, n: not, t: değişme zamanı}. Silinen not, başka telefondan geri gelmesin diye boş olarak durur.
    private var json = try { JSONObject(file.readText()) } catch (_: Exception) { JSONObject() }

    @Synchronized fun get(md5: String?): Note? = md5?.let { json.optJSONObject(it) }
        ?.let { Note(it.optBoolean("y"), it.optString("n")) }?.takeIf { it.star || it.text.isNotEmpty() }

    @Synchronized fun set(md5: String, star: Boolean, text: String) {
        json.put(md5, JSONObject().put("y", star).put("n", text).put("t", now()))
        save()
    }

    @Synchronized fun isEmpty() = json.length() == 0

    /** Yedekteki kayıtlardan daha yeni olanları alır. */
    @Synchronized fun merge(other: JSONObject) { join(json, other); save() }

    /** Yedeğe yazılacak birleşik kayıt */
    @Synchronized fun mergedInto(remote: JSONObject): JSONObject = remote.also { join(it, json) }

    /** İçerik değişince değişen kısa özet */
    @Synchronized fun stamp(): String = if (json.length() == 0) "" else
        md5(json.keys().asSequence().sorted().joinToString("\n") { k -> json.getJSONObject(k).let { "$k ${it.optLong("t")}" } }.toByteArray())

    private fun join(into: JSONObject, from: JSONObject) {
        for (k in from.keys()) {
            val n = from.optJSONObject(k) ?: continue
            if (n.optLong("t") > (into.optJSONObject(k)?.optLong("t") ?: -1)) into.put(k, JSONObject(n.toString()))
        }
    }

    private fun save() {
        val tmp = File(file.path + ".tmp")
        file.parentFile?.mkdirs()
        tmp.writeText(json.toString())
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }
}
