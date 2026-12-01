package se.pundaren.guide.kartlager

/** Hur ett påslaget lager visas: strömmat från källan, eller från en nedladdad fil på enheten. */
sealed interface Visningslage {
    data object Online : Visningslage
    data class Offline(val fil: String) : Visningslage
}

/** Ett lagers val: på/av, genomskinlighet, årtal och läge. Ordningen ges av listans ordning. */
data class Lagerval(
    val id: String,
    val pa: Boolean = false,
    val opacitet: Float = 1f,
    val ar: String? = null,
    val lage: Visningslage = Visningslage.Online,
)

/**
 * Alla lagers val, nedersta först. Rena funktioner: varje ändring ger ett nytt värde, som appen
 * sparar. Okända id (ett lager som tagits bort ur katalogen) faller bort, nya läggs till avslagna.
 */
data class Lagerlista(val lista: List<Lagerval>) {
    fun valFor(id: String): Lagerval? = lista.firstOrNull { it.id == id }
    val pa: List<Lagerval> get() = lista.filter { it.pa }

    fun vaxla(id: String, pa: Boolean) = andra(id) { it.copy(pa = pa) }
    fun opacitet(id: String, varde: Float) = andra(id) { it.copy(opacitet = varde.coerceIn(0f, 1f)) }
    fun lage(id: String, lage: Visningslage) = andra(id) { it.copy(lage = lage) }

    fun ar(katalog: Katalog, id: String, ar: String): Lagerlista {
        val l = katalog.lager(id) ?: return this
        if (l.ar.none { it.ar == ar }) return this
        return andra(id) { it.copy(ar = ar) }
    }

    /** Flyttar lagret ett steg uppåt (+1, ritas ovanpå) eller nedåt (-1). */
    fun flytta(id: String, steg: Int): Lagerlista {
        val i = lista.indexOfFirst { it.id == id }
        val j = i + steg
        if (i < 0 || j !in lista.indices) return this
        val ny = lista.toMutableList()
        ny[i] = lista[j]; ny[j] = lista[i]
        return Lagerlista(ny)
    }

    private fun andra(id: String, f: (Lagerval) -> Lagerval) = Lagerlista(lista.map { if (it.id == id) f(it) else it })

    /** Enkel textform för SharedPreferences: en rad per lager. */
    fun kodad(): String = lista.joinToString("\n") { v ->
        val lage = when (val l = v.lage) { Visningslage.Online -> "online"; is Visningslage.Offline -> "offline:" + l.fil }
        listOf(v.id, if (v.pa) "1" else "0", v.opacitet.toString(), v.ar.orEmpty(), lage).joinToString("\t")
    }

    companion object {
        /** Startvärde: katalogens ordning (bakgrunder under överlägg), allt avslaget. */
        fun standard(katalog: Katalog): Lagerlista = Lagerlista(
            katalog.lager.sortedBy { if (it.grupp == Grupp.BAKGRUND) 0 else 1 }.map { Lagerval(it.id, ar = it.ar.firstOrNull()?.ar) },
        )

        /** Läser sparade val och stämmer av mot katalogen. Trasiga rader hoppas över. */
        fun avkoda(text: String?, katalog: Katalog): Lagerlista {
            val sparade = text.orEmpty().lines().mapNotNull { rad ->
                val f = rad.split("\t")
                if (f.size != 5) return@mapNotNull null
                val l = katalog.lager(f[0]) ?: return@mapNotNull null
                val lage = when {
                    f[4] == "online" -> Visningslage.Online
                    f[4].startsWith("offline:") && f[4].length > 8 && !f[4].contains("/") && !f[4].contains("..") -> Visningslage.Offline(f[4].removePrefix("offline:"))
                    else -> Visningslage.Online
                }
                Lagerval(
                    id = l.id, pa = f[1] == "1", opacitet = (f[2].toFloatOrNull() ?: 1f).coerceIn(0f, 1f),
                    ar = f[3].takeIf { a -> l.ar.any { it.ar == a } } ?: l.ar.firstOrNull()?.ar, lage = lage,
                )
            }.distinctBy { it.id }
            val saknas = standard(katalog).lista.filter { s -> sparade.none { it.id == s.id } }
            return Lagerlista(sparade + saknas)
        }
    }
}
