package se.pundaren.guide.app

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import se.pundaren.guide.kartlager.Adresser
import se.pundaren.guide.kartlager.Gatubilder
import se.pundaren.guide.kartlager.Grindbesked
import se.pundaren.guide.kartlager.Katalog
import se.pundaren.guide.kartlager.Kartlager
import se.pundaren.guide.kartlager.Lagerlista
import se.pundaren.guide.kartlager.Lagertyp
import se.pundaren.guide.kartlager.Malfiler
import se.pundaren.guide.kartlager.Nedladdning
import se.pundaren.guide.kartlager.Nedladdningsplan
import se.pundaren.guide.kartlager.Nedladdningsresultat
import se.pundaren.guide.kartlager.OfflineGrind
import se.pundaren.guide.kartlager.PmtilesLasare
import se.pundaren.guide.kartlager.Visningslage
import se.pundaren.guide.kartlager.http.HttpsHamtare
import java.io.File
import java.time.LocalDate

/**
 * Ett lager som kartan ska rita, nedersta först. [kalla] är en rutmall eller pmtiles://file://…
 * [vektor] betyder vektorrutor (Mapillarys täckning), som ritas som linjer och punkter i stället för bild.
 */
data class Rasterlager(
    val id: String,
    val kalla: String,
    val online: Boolean,
    val minZoom: Int,
    val maxZoom: Int,
    val opacitet: Float,
    val vektor: Boolean = false,
)

/** En nedladdad fil för ett lager. */
data class NedladdadFil(val lagerId: String, val fil: File, val namn: String, val byte: Long)

data class Pagaende(val lagerId: String, val klara: Long, val totalt: Long, val byte: Long)

data class KartlagerTillstand(
    val katalog: Katalog?,
    val katalogfel: String?,
    val lista: Lagerlista,
    val proxy: String,
    val nedladdade: List<NedladdadFil>,
    val pagaende: Pagaende? = null,
    val meddelande: String? = null,
) {
    /**
     * Det som ska ritas: påslagna lager som går att visa just nu (online med adress, eller fil som finns).
     * Under [navigering] tas lager med en visare (Mapillary) bort: Mapillarys villkor förbjuder användning
     * tillsammans med sväng-för-sväng-vägledning.
     */
    fun rasterlager(idag: LocalDate, navigering: Boolean = false): List<Rasterlager> {
        val k = katalog ?: return emptyList()
        return lista.pa.mapNotNull { v ->
            val l = k.lager(v.id) ?: return@mapNotNull null
            if (navigering && l.visare != null) return@mapNotNull null
            when (val lage = v.lage) {
                is Visningslage.Offline -> if (l.typ == Lagertyp.VEKTOR) null else nedladdade.firstOrNull { it.lagerId == l.id && it.fil.name == lage.fil }?.let {
                    Rasterlager(l.id, "pmtiles://file://" + it.fil.absolutePath, false, l.minZoom, l.maxZoom, v.opacitet)
                }
                Visningslage.Online -> {
                    if (l.upphort(idag)) return@mapNotNull null
                    Adresser.mapLibreMall(l, proxy, v.ar)?.let { Rasterlager(l.id, it, true, l.minZoom, l.maxZoom, v.opacitet, vektor = l.typ == Lagertyp.VEKTOR) }
                }
            }
        }
    }

    /** Proxyn att fråga om gatubilder, om Mapillary-lagret är påslaget och går att visa just nu. Annars null. */
    fun gatubildsproxy(idag: LocalDate, navigering: Boolean = false): String? {
        if (navigering) return null
        val k = katalog ?: return null
        val pa = rasterlager(idag).any { r -> k.lager(r.id)?.visare == Gatubilder.MAPILLARY }
        return if (pa) Adresser.normaliseraProxy(proxy) else null
    }

    /** Upphovet för allt som syns, i ritordning. Visas alltid i klartext på kartan. */
    fun upphov(idag: LocalDate, navigering: Boolean = false): List<String> {
        val k = katalog ?: return emptyList()
        val ids = rasterlager(idag, navigering).map { it.id }.toSet()
        return lista.pa.filter { it.id in ids }.mapNotNull { k.lager(it.id)?.upphov }.distinct()
    }
}

/**
 * Kartlagren (etapp 5, ägarbeslut 2026-12-01: "Möjlighet att nyttja samtliga kartlager som är godkända
 * och tillgängliga"; online som standard, nedladdning för offline som möjlighet). Katalogen följer med
 * appen (data/kartlager/katalog.json). Valen sparas i appens privata lagring. Inget här rör sanningen:
 * rutten, positionen och beskeden är desamma vilka lager som än syns.
 */
class KartlagerController(private val context: Context, private val scope: CoroutineScope, private val log: (String) -> Unit) {
    private val prefs = context.getSharedPreferences("kartlager", Context.MODE_PRIVATE)
    private val katalog: Katalog?
    private val katalogfel: String?
    private val katalogDir = File(context.getExternalFilesDir(null) ?: context.filesDir, "kartlager")
    private var jobb: Job? = null
    @Volatile private var avbryt = false

    init {
        val r = runCatching { Katalog.parse(context.assets.open("kartlager/katalog.json").use { it.readBytes().decodeToString() }) }
        katalog = r.getOrNull()
        katalogfel = r.exceptionOrNull()?.message
        log(if (katalog != null) "KARTLAGER katalog ${katalog.lager.size} lager (verifierad ${katalog.verifierad})" else "KARTLAGER katalogen kunde inte läsas: $katalogfel")
    }

    private val _state = MutableStateFlow(
        KartlagerTillstand(
            katalog = katalog, katalogfel = katalogfel,
            lista = katalog?.let { Lagerlista.avkoda(prefs.getString("val", null), it) } ?: Lagerlista(emptyList()),
            proxy = prefs.getString("proxy", "").orEmpty(),
            nedladdade = lasNedladdade(),
        ),
    )
    val state: StateFlow<KartlagerTillstand> = _state.asStateFlow()

    private fun lasNedladdade(): List<NedladdadFil> = katalogDir.listFiles().orEmpty()
        .filter { it.isFile && it.name.endsWith(".pmtiles") }
        .mapNotNull { f -> f.name.substringBefore("__").takeIf { it.isNotEmpty() }?.let { NedladdadFil(it, f, f.name.substringAfter("__").removeSuffix(".pmtiles"), f.length()) } }
        .sortedBy { it.fil.name }

    private fun spara(lista: Lagerlista) {
        _state.update { it.copy(lista = lista, meddelande = null) }
        prefs.edit().putString("val", lista.kodad()).apply()
    }

    fun vaxla(id: String, pa: Boolean) = spara(_state.value.lista.vaxla(id, pa))
    fun opacitet(id: String, v: Float) = spara(_state.value.lista.opacitet(id, v))
    fun flytta(id: String, steg: Int) = spara(_state.value.lista.flytta(id, steg))
    fun ar(id: String, ar: String) { katalog?.let { spara(_state.value.lista.ar(it, id, ar)) } }
    fun lage(id: String, lage: Visningslage) = spara(_state.value.lista.lage(id, lage))

    /** Proxyns adress. Bara https godtas; en ogiltig adress sparas inte. */
    fun sattProxy(adress: String): Boolean {
        val p = if (adress.isBlank()) "" else Adresser.normaliseraProxy(adress) ?: return false
        _state.update { it.copy(proxy = p) }
        prefs.edit().putString("proxy", p).apply()
        return true
    }

    fun prova(lager: Kartlager, ar: String?, omrade: se.pundaren.guide.kartlager.Omrade, zoom: IntRange): Grindbesked =
        OfflineGrind.prova(Nedladdningsplan(lager, ar, omrade, zoom), LocalDate.now(), _state.value.proxy)

    /**
     * Laddar ner ett område för ett lager. Grinden prövas igen innan något hämtas.
     *
     * Nedladdningen kan aldrig fälla appen: oväntade fel blir ett meddelande, och [Pagaende] nollställs
     * alltid. Den stoppas både med [avbrytNedladdning] och när coroutinen avbryts (AppGraph.close vid
     * rotation eller när aktiviteten lämnas), och samma målfil kan bara skrivas av en nedladdning åt gången.
     */
    fun laddaNer(lager: Kartlager, ar: String?, omrade: se.pundaren.guide.kartlager.Omrade, zoom: IntRange, namn: String) {
        if (jobb?.isActive == true) return
        val plan = Nedladdningsplan(lager, ar, omrade, zoom)
        val tryggtNamn = namn.lowercase().map { if (it in 'a'..'z' || it in '0'..'9' || it == '-') it else '-' }.joinToString("").trim('-').ifEmpty { "omrade" }
        val ut = File(katalogDir, "${lager.id}__${tryggtNamn}${ar?.let { "-$it" }.orEmpty()}.pmtiles")
        if (!Malfiler.reservera(ut)) {
            _state.update { it.copy(meddelande = "En nedladdning till ${ut.name} pågår redan. Vänta tills den är klar eller avbruten.") }
            return
        }
        avbryt = false
        _state.update { it.copy(pagaende = Pagaende(lager.id, 0, plan.antalRutor, 0), meddelande = null) }
        log("KARTLAGER nedladdning start ${lager.id} ${plan.antalRutor} rutor z${zoom.first}–${zoom.last}")
        jobb = scope.launch {
            var text = "Avbruten"
            try {
                val r = withContext(Dispatchers.IO) {
                    val egen = coroutineContext[Job]
                    Nedladdning(HttpsHamtare("PundarensGuide/${BuildInfo.VERSION} (privat app; se.pundaren.guide)"))
                        .kor(plan, _state.value.proxy, LocalDate.now(), ut, avbruten = { avbryt || egen?.isActive == false }) { f ->
                            _state.update { it.copy(pagaende = Pagaende(lager.id, f.klara, f.totalt, f.byte)) }
                        }
                }
                text = when (r) {
                    is Nedladdningsresultat.Klar -> {
                        // Kontroll: filen ska gå att läsa som PMTiles innan den används.
                        val ok = runCatching { PmtilesLasare(r.fil).huvud() }.isSuccess
                        if (ok) "Klart: ${r.rutor} rutor, ${r.byte / 1_000_000} MB" else "Filen gick inte att läsa och används inte"
                    }
                    is Nedladdningsresultat.Nekad -> "Nekad: ${r.skal}"
                    is Nedladdningsresultat.Misslyckad -> "Misslyckades: ${r.skal}"
                    Nedladdningsresultat.Avbruten -> "Avbruten"
                }
            } catch (e: CancellationException) {
                text = "Avbruten"
                throw e
            } catch (e: Exception) {
                text = "Misslyckades: ${e.javaClass.simpleName}"
            } finally {
                Malfiler.slapp(ut)
                log("KARTLAGER nedladdning ${lager.id}: $text")
                _state.update { it.copy(pagaende = null, nedladdade = runCatching { lasNedladdade() }.getOrDefault(it.nedladdade), meddelande = text) }
            }
        }
    }

    fun avbrytNedladdning() { avbryt = true }

    /** Anropas från AppGraph.close: en pågående nedladdning stoppas vid nästa ruta. */
    fun close() {
        avbryt = true
        jobb?.cancel()
    }

    fun taBort(fil: NedladdadFil) {
        if (fil.fil.parentFile?.canonicalPath != katalogDir.canonicalPath) return
        fil.fil.delete()
        val lista = _state.value.lista.lista.fold(_state.value.lista) { acc, v ->
            if (v.lage == Visningslage.Offline(fil.fil.name)) acc.lage(v.id, Visningslage.Online) else acc
        }
        _state.update { it.copy(nedladdade = lasNedladdade()) }
        spara(lista)
    }
}
