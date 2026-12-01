package se.pundaren.guide.kartlager

import java.time.LocalDate

/** En begärd nedladdning: ett lager (och ev. årtal) över ett område och ett zoomintervall. */
data class Nedladdningsplan(val lager: Kartlager, val ar: String?, val omrade: Omrade, val zoom: IntRange) {
    val antalRutor: Long get() = Rutor.antal(omrade, zoom)
    /** Uppskattad storlek ur katalogens snitt per ruta (mätt på prov över Orsa, tätort: snarare för högt). */
    val uppskattadeByte: Long get() = antalRutor * lager.snittBytePerRuta
}

sealed interface Grindbesked {
    data object Tillaten : Grindbesked
    data class Nekad(val skal: String) : Grindbesked
}

/**
 * Licensgrinden för offline (deterministisk, som SafetyGate). Nedladdning släpps bara igenom när
 * katalogen uttryckligen säger TILLATEN med källa, tjänsten inte har upphört, proxyn finns för de lager
 * som kräver den, och området håller sig inom taket. Allt annat nekas med ett skäl som visas.
 */
object OfflineGrind {
    /** Taket per nedladdning: skonar tjänsterna och enhetens minne. */
    const val MAX_RUTOR = 30_000L

    fun prova(plan: Nedladdningsplan, idag: LocalDate, proxy: String?): Grindbesked {
        val l = plan.lager
        if (l.typ == Lagertyp.VEKTOR) return Grindbesked.Nekad("${l.titel}: vektorlager kan inte laddas ner")
        when (l.offline.status) {
            OfflineStatus.FORBJUDEN -> return Grindbesked.Nekad("${l.titel}: nedladdning är inte tillåten (${l.offline.grund})")
            OfflineStatus.NOT_VERIFIED -> return Grindbesked.Nekad("${l.titel}: villkoren för nedladdning är inte verifierade")
            OfflineStatus.TILLATEN -> Unit
        }
        if (!l.offline.kalla.startsWith("https://")) return Grindbesked.Nekad("${l.titel}: offlinebeskedet saknar källa")
        if (l.upphort(idag)) return Grindbesked.Nekad("${l.titel}: tjänsten upphörde ${l.giltigTill}")
        if (l.kraverProxy && Adresser.normaliseraProxy(proxy) == null) return Grindbesked.Nekad("${l.titel}: kräver kartproxyn (https), som inte är inställd")
        if (l.harArval && l.ar.none { it.ar == plan.ar }) return Grindbesked.Nekad("${l.titel}: välj ett årtal")
        if (plan.zoom.isEmpty() || plan.zoom.first < l.minZoom || plan.zoom.last > l.maxZoom) {
            return Grindbesked.Nekad("${l.titel}: zoom ${plan.zoom.first}–${plan.zoom.last} ligger utanför lagrets ${l.minZoom}–${l.maxZoom}")
        }
        val n = plan.antalRutor
        if (n > MAX_RUTOR) return Grindbesked.Nekad("${l.titel}: $n rutor är för många (högst $MAX_RUTOR). Välj mindre område eller lägre zoom.")
        return Grindbesked.Tillaten
    }
}
