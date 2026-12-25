package com.vp3viewer.app

/**
 * Desenlerin bulunduğu klasörlerin ağacı; içinde (alt klasörleriyle birlikte) desen olmayan klasörler yoktur.
 * Klasör null ise en üsttür: tek depolama birimi varsa onun içi, birden çoksa birimlerin listesi.
 */
class FolderTree(files: List<String>, roots: Collection<String>) {
    private val direct = HashSet<String>()
    private val totals = HashMap<String, Int>()
    private val inside = HashMap<String, LinkedHashSet<String>>()
    private val tops = LinkedHashSet<String>()

    init {
        for (f in files) {
            var dir = f.substringBeforeLast('/')
            direct.add(dir)
            val root = roots.filter { dir == it || dir.startsWith("$it/") }.maxByOrNull { it.length } ?: dir
            tops.add(root)
            totals.merge(dir, 1, Int::plus)
            while (dir != root) {
                val parent = dir.substringBeforeLast('/')
                inside.getOrPut(parent) { LinkedHashSet() }.add(dir)
                totals.merge(parent, 1, Int::plus)
                dir = parent
            }
        }
    }

    /** Tek depolama birimi varsa o; en üstte onun içi gösterilir */
    val single get() = tops.singleOrNull()

    /** Alt klasörleriyle birlikte desen sayısı */
    fun total(dir: String) = totals[dir] ?: 0

    fun folders(dir: String?): List<String> {
        val here = dir ?: single ?: return tops.toList()
        return inside[here].orEmpty().toList()
    }

    /** İçinde desen olmayan ve tek alt klasörü bulunan ara klasör ("Android/media/…" gibi) */
    private fun passing(dir: String) = dir !in direct && inside[dir]?.size == 1

    /** Klasöre girer; ara klasörlerde durmadan ilk dolu ya da dallanan klasöre iner. */
    fun enter(dir: String): String {
        var d = dir
        while (passing(d)) d = inside[d]!!.first()
        return d
    }

    /** Üst klasör; en üstteyse null. Listeden düşmüş (boşalmış) klasörde de çalışır. */
    private fun parent(dir: String): String? {
        if (dir in tops) return null
        val p = dir.substringBeforeLast('/', "")
        return p.takeIf { it.isNotEmpty() && it != single && tops.any { t -> it == t || it.startsWith("$t/") } }
    }

    /** Geri: [enter] ile atlanan ara klasörler geri çıkarken de atlanır. */
    fun up(dir: String): String? {
        var p = parent(dir)
        while (p != null && passing(p)) p = parent(p)
        return p
    }

    /** En üstten bu klasöre kadar bütün klasörler (en üst hariç) */
    fun steps(dir: String) = generateSequence(dir, ::parent).toList().reversed()

    /** [chosen] klasörleri ve altlarındaki desenli klasörler; en derindeki önce */
    fun below(chosen: List<String>) = totals.keys.filter { d -> chosen.any { d == it || d.startsWith("$it/") } }.sortedByDescending { it.count { c -> c == '/' } }
}
