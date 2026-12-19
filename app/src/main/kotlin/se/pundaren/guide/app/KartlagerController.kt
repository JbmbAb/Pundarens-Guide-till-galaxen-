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
import se.pundaren.guide.kartlager.MimerKartApi
import se.pundaren.guide.kartlager.MimerLager
import se.pundaren.guide.kartlager.Nedladdning
import se.pundaren.guide.kartlager.Nedladdningsplan
import se.pundaren.guide.kartlager.Nedladdningsresultat
import se.pundaren.guide.kartlager.OfflineGrind
import se.pundaren.guide.kartlager.Omrade
import se.pundaren.guide.kartlager.PmtilesLasare
import se.pundaren.guide.kartlager.Textsvar
import se.pundaren.guide.kartlager.Visningslage
import se.pundaren.guide.kartlager.http.HttpsHamtare
import java.io.File
import java.time.LocalDate
import kotlin.math.abs

/**
 * Ett lager som kartan ska rita, nedersta först. [kalla] är en rutmall eller pmtiles://file://…
 * [vektor] betyder vektorrutor (Mapillarys täckning när [sourceLayer] är null, eller ett
 * visningsrättsgodkänt MVT-lager från Mimers kart-API när [sourceLayer] är satt).
 */
data class Rasterlager(
    val id: String,
    val kalla: String,
    val online: Boolean,
    val minZoom: Int,
    val maxZoom: Int,
    val opacitet: Float,
    val vektor: Boolean = false,
    val sourceLayer: String? = null,
    val farg: String? = null,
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
    val mimerApiBas: String = "",
    val mimerHarToken: Boolean = false,
    val mimerLager: List<MimerLager> = MimerKartApi.KANDA_LAGER,
    val mimerValda: Set<String> = emptySet(),
    val mimerLaddar: Boolean = false,
    val mimerFel: String? = null,
) {
    /**
     * Det som ska ritas: påslagna lager som går att visa just nu (online med adress, eller fil som finns).
     * Under [navigering] tas lager med en visare (Mapillary) bort: Mapillarys villkor förbjuder användning
     * tillsammans med sväng-för-sväng-vägledning. Mimer-lager ritas bara om visningsrätten är fastställd
     * (fail-closed) och alltid under sanningsdatan.
     */
    fun rasterlager(idag: LocalDate, navigering: Boolean = false): List<Rasterlager> {
        val katalogLager = katalog?.let { k ->
            lista.pa.mapNotNull { v ->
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
        } ?: emptyList()

        val godkandaMimer = mimerLager
            .filter { it.id in mimerValda && it.farVisas() }
            .mapNotNull { l ->
                MimerKartApi.rutMall(mimerApiBas, l.relativVag)?.let { mall ->
                    Rasterlager(
                        id = l.id,
                        kalla = mall,
                        online = true,
                        minZoom = l.minZoom,
                        maxZoom = l.maxZoom,
                        opacitet = 0.85f,
                        vektor = l.vektor,
                        sourceLayer = l.sourceLayer,
                        farg = l.farg ?: mimerFarg(l.id),
                    )
                }
            }

        return katalogLager + godkandaMimer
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
        val synliga = rasterlager(idag, navigering)
        val ids = synliga.map { it.id }.toSet()
        val franKatalog = katalog?.let { k -> lista.pa.filter { it.id in ids }.mapNotNull { k.lager(it.id)?.upphov } } ?: emptyList()
        val franMimer = mimerLager.filter { it.id in ids }.mapNotNull { it.upphov }
        return (franKatalog + franMimer).distinct()
    }

    private companion object {
        val MIMER_FARGER = listOf("#F59E0B", "#38BDF8", "#A78BFA", "#FB7185", "#34D399", "#F97316")
        fun mimerFarg(id: String): String = MIMER_FARGER[abs(id.hashCode()) % MIMER_FARGER.size]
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
    private var mimerJobb: Job? = null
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
            mimerApiBas = prefs.getString("mimer_api_bas", "").orEmpty(),
            mimerHarToken = !prefs.getString("mimer_api_token", "").isNullOrBlank(),
            mimerValda = prefs.getString("mimer_valda", "")
                .orEmpty()
                .split(',')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toSet(),
        ),
    )
    val state: StateFlow<KartlagerTillstand> = _state.asStateFlow()

    init {
        // Automatisk hämtning i bakgrunden vid start när Mimer-adress redan är sparad.
        if (_state.value.mimerApiBas.isNotBlank()) hamtaMimerLager()
    }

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

    /** Mimers kart-API-adress (https). Hämtar visningsrättsbesked automatiskt när adressen sparas. */
    fun sattMimerApiBas(adress: String, omrade: Omrade? = null): Boolean {
        val p = if (adress.isBlank()) "" else Adresser.normaliseraProxy(adress) ?: return false
        _state.update { it.copy(mimerApiBas = p, mimerFel = null) }
        prefs.edit().putString("mimer_api_bas", p).apply()
        if (p.isNotBlank()) {
            hamtaMimerLager(omrade)
        } else {
            _state.update { it.copy(mimerLager = MimerKartApi.KANDA_LAGER, mimerLaddar = false) }
        }
        return true
    }

    /** Valfri Bearer-token mot Mimers kart-API (sparas lokalt i privat lagring, loggas aldrig). */
    fun sattMimerToken(token: String, omrade: Omrade? = null) {
        val ren = token.trim()
        prefs.edit().putString("mimer_api_token", ren).apply()
        _state.update { it.copy(mimerHarToken = ren.isNotEmpty(), mimerFel = null) }
        if (_state.value.mimerApiBas.isNotBlank()) hamtaMimerLager(omrade)
    }

    /** Hämtar visningsrättsbesked från Mimers GET /api/map/display/layers?bbox=... (fail-closed). */
    fun hamtaMimerLager(omrade: Omrade? = null) {
        val adress = MimerKartApi.displayLayersAdress(_state.value.mimerApiBas, omrade)
        if (adress == null) {
            _state.update { it.copy(mimerFel = "Ange en giltig https-adress till Mimers kart-API först.", mimerLaddar = false) }
            return
        }
        mimerJobb?.cancel()
        _state.update { it.copy(mimerLaddar = true, mimerFel = null) }
        val token = prefs.getString("mimer_api_token", null)
        mimerJobb = scope.launch {
            val hamtare = HttpsHamtare("PundarensGuide/${BuildInfo.VERSION} (privat app; se.pundaren.guide)")
            val svar = withContext(Dispatchers.IO) { hamtare.hamtaText(adress, bearerToken = token) }
            when (svar) {
                is Textsvar.Text -> {
                    runCatching { MimerKartApi.sammanforMedKatalog(MimerKartApi.parseDisplayLayers(svar.text)) }
                        .onSuccess { lager ->
                            val godkanda = lager.count { it.farVisas() }
                            log("KARTLAGER Mimer visningsrätt: $godkanda av ${lager.size} lager godkända")
                            _state.update { it.copy(mimerLager = lager, mimerLaddar = false, mimerFel = null) }
                        }
                        .onFailure { e ->
                            log("KARTLAGER Mimer tolkningsfel: ${e.message}")
                            _state.update {
                                it.copy(
                                    mimerLager = MimerKartApi.KANDA_LAGER,
                                    mimerLaddar = false,
                                    mimerFel = "Visningsrättsbeskedet kunde inte tolkas (fail-closed): ${e.message}",
                                )
                            }
                        }
                }
                is Textsvar.Fel -> {
                    log("KARTLAGER Mimer fel: ${svar.skal}")
                    val text = when (svar.skal) {
                        "HTTP 401", "HTTP 403" -> "Åtkomst nekad (${svar.skal}) – ange eller uppdatera behörighetstoken mot Mimer."
                        else -> "Kunde inte hämta visningsrättsbesked från Mimer (${svar.skal})."
                    }
                    _state.update { it.copy(mimerLager = MimerKartApi.KANDA_LAGER, mimerLaddar = false, mimerFel = text) }
                }
            }
        }
    }

    /** Slår på/av ett Mimer-lager. Lager utan fastställd visningsrätt kan inte aktiveras. */
    fun vaxlaMimer(id: String, pa: Boolean) {
        if (pa && _state.value.mimerLager.none { it.id == id && it.farVisas() }) return
        val nya = if (pa) _state.value.mimerValda + id else _state.value.mimerValda - id
        _state.update { it.copy(mimerValda = nya) }
        prefs.edit().putString("mimer_valda", nya.sorted().joinToString(",")).apply()
    }

    /** Proxyns adress. Bara https godtas; en ogiltig adress sparas inte. */
    fun sattProxy(adress: String): Boolean {
        val p = if (adress.isBlank()) "" else Adresser.normaliseraProxy(adress) ?: return false
        _state.update { it.copy(proxy = p) }
        prefs.edit().putString("proxy", p).apply()
        return true
    }

    fun prova(lager: Kartlager, ar: String?, omrade: Omrade, zoom: IntRange): Grindbesked =
        OfflineGrind.prova(Nedladdningsplan(lager, ar, omrade, zoom), LocalDate.now(), _state.value.proxy)

    fun laddaNer(lager: Kartlager, ar: String?, omrade: Omrade, zoom: IntRange, namn: String) {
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
        mimerJobb?.cancel()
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
