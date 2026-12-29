package com.rdncgr.nakislik

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatDelegate
import java.util.Locale

/** Uygulamada seçilen dildeki metinler; ekranı olmayan yerlerde (okuyucular, yedekleme) de çalışır. */
object Text {
    private var app: Context? = null
    private var made: Pair<String, Resources>? = null

    fun init(c: Context) { app = c.applicationContext }

    /** Android 13'ten eski telefonlarda seçilen dil yalnızca ekranlara uygulanır; bu yüzden burada ayrıca kurulur */
    val resources: Resources? get() {
        val c = app ?: return null
        val tags = AppCompatDelegate.getApplicationLocales().toLanguageTags()
        if (tags.isEmpty()) return c.resources
        made?.let { if (it.first == tags) return it.second }
        val config = Configuration(c.resources.configuration).apply { setLocale(Locale.forLanguageTag(tags.substringBefore(','))) }
        return c.createConfigurationContext(config).resources.also { made = tags to it }
    }

    /** Sayı biçimi ve sıralama, metinlerin diliyle aynı olsun */
    val locale: Locale get() {
        val r = resources ?: return Locale.ENGLISH
        val language = r.getString(R.string.language_code)
        return r.configuration.locales[0].takeIf { it.language == language } ?: Locale(language)
    }
}

fun tr(@StringRes id: Int, vararg args: Any?): String {
    val r = Text.resources ?: return "#$id"
    return if (args.isEmpty()) r.getString(id) else String.format(Text.locale, r.getString(id), *args)
}

fun fmt(pattern: String, vararg args: Any?): String = String.format(Text.locale, pattern, *args)

private fun count(@PluralsRes id: Int, n: Int) = Text.resources?.let { String.format(Text.locale, it.getQuantityString(id, n), n) } ?: "$n"

fun designs(n: Int) = count(R.plurals.designs, n)
fun categories(n: Int) = count(R.plurals.categories, n)
fun folders(n: Int) = count(R.plurals.folders, n)
fun subfolders(n: Int) = count(R.plurals.subfolders, n)
fun stitches(n: Int) = count(R.plurals.stitches, n)
fun colors(n: Int) = count(R.plurals.colors, n)
