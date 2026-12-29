package com.rdncgr.nakislik

/**
 * Desenlerin bulunduğu klasörlerin ağacı; içinde (alt klasörleriyle birlikte) desen olmayan klasörler yoktur.
 * Klasör null ise en üsttür: telefonun ana klasörleri ve yanlarında takılı bellekler (USB, SD kart).
 *
 * @param main telefonun kendi belleği
 * @param times dosyaların tarihleri
 * @param drives takılı bellekler; içlerinde desen olmasa da listelenir
 */
class FolderTree(files: List<String>, val main: String, private val drives: List<String> = emptyList(), times: List<Long> = emptyList()) {
    private val direct = HashSet<String>()
    private val totals = HashMap<String, Int>()
    private val inside = HashMap<String, LinkedHashSet<String>>()
    private val roots = drives + main
    private val newest = HashMap<String, Long>()

    init {
        for ((i, f) in files.withIndex()) {
            val time = times.getOrElse(i) { 0 }
            var dir = f.substringBeforeLast('/')
            // Çıkarılmış bellekteki desenler
            val root = roots.filter { dir == it || dir.startsWith("$it/") }.maxByOrNull { it.length } ?: continue
            direct.add(dir)
            totals.merge(dir, 1, Int::plus)
            newest.merge(dir, time, ::maxOf)
            while (dir != root) {
                val parent = dir.substringBeforeLast('/')
                inside.getOrPut(parent) { LinkedHashSet() }.add(dir)
                totals.merge(parent, 1, Int::plus)
                newest.merge(parent, time, ::maxOf)
                dir = parent
            }
        }
    }

    /** Alt klasörleriyle birlikte desen sayısı */
    fun total(dir: String) = totals[dir] ?: 0

    /** Altındaki en yeni desenin tarihi */
    fun modified(dir: String) = newest[dir] ?: 0

    /** Klasörün bulunduğu takılı bellek; telefondaysa null */
    fun drive(dir: String?) = drives.firstOrNull { dir == it || dir?.startsWith("$it/") == true }

    fun folders(dir: String?): List<String> = (if (dir == null) drives else emptyList()) + inside[dir ?: main].orEmpty()

    /** İçinde desen olmayan ve tek alt klasörü bulunan ara klasör ("Android/media/…" gibi) */
    private fun passing(dir: String) = dir !in direct && inside[dir]?.size == 1

    /** Klasöre girer; ara klasörlerde durmadan ilk dolu ya da dallanan klasöre iner. */
    fun enter(dir: String): String {
        // Belleğin içi dosya yöneticisi gibi adım adım gezilir
        if (drive(dir) != null) return dir
        var d = dir
        while (passing(d)) d = inside[d]!!.first()
        return d
    }

    /** Üst klasör; en üstteyse null. Listeden düşmüş (boşalmış) klasörde de çalışır. */
    private fun parent(dir: String): String? {
        if (dir in roots) return null
        val p = dir.substringBeforeLast('/', "")
        return p.takeIf { it != main && roots.any { t -> it == t || it.startsWith("$t/") } }
    }

    /** Geri: [enter] ile atlanan ara klasörler geri çıkarken de atlanır. */
    fun up(dir: String): String? {
        var p = parent(dir)
        while (p != null && drive(p) == null && passing(p)) p = parent(p)
        return p
    }

    /** En üstten bu klasöre kadar bütün klasörler (en üst hariç) */
    fun steps(dir: String) = generateSequence(dir, ::parent).toList().reversed()

    /** [chosen] klasörleri ve altlarındaki desenli klasörler; en derindeki önce */
    fun below(chosen: List<String>) = totals.keys.filter { d -> chosen.any { d == it || d.startsWith("$it/") } }.sortedByDescending { it.count { c -> c == '/' } }
}
