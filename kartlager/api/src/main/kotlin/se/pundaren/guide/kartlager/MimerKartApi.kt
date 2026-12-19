package se.pundaren.guide.kartlager

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import java.util.Locale

/**
 * Visningsrättsstatus enligt Mimers visningsrättsregister (verifierat i
 * components/cesium/mapPresentationClient.ts: SHOWN, EMPTY, NOT_IN_DATABASE,
 * NO_RECORDED_VERSION, DISPLAY_RIGHTS_NOT_ESTABLISHED, READ_FAULT).
 * Fail-closed: bara [FASTSTALLD] får ritas på kartan.
 */
enum class VisningsrattStatus {
    FASTSTALLD,
    EJ_FASTSTALLD,
    EJ_TOLKBAR,
    OKAND,
}

/** Verbatim upphovsuppgift som Mimer skickar med varje godkänt visningslager. */
data class MimerUpphov(
    val publisher: String,
    val licenceName: String,
    val licenceUrl: String = "",
    val sourceUrl: String = "",
) {
    fun text(): String = listOf(publisher, licenceName).filter { it.isNotBlank() }.joinToString(" · ")
}

/** En lagerpost från Mimers GET /api/map/display/layers?bbox=... */
data class MimerDisplayLayer(
    val id: String,
    val labelSv: String,
    val group: String,
    val color: String,
    val relation: String,
    val status: String,
    val statusSv: String,
    val versionHash: String?,
    val releaseLabel: String?,
    val attribution: MimerUpphov?,
    val featureCount: Int,
) {
    /**
     * Fail-closed tolkning av Mimers serverstatus:
     * - SHOWN kräver icke-null attribution (Mimers egen regel, ägarbeslut 2026-11-19).
     * - EMPTY med attribution innebär fastställd visningsrätt men 0 objekt i det lilla provutsnittet.
     * - Övriga statusar (DISPLAY_RIGHTS_NOT_ESTABLISHED, NOT_IN_DATABASE, NO_RECORDED_VERSION, READ_FAULT) nekas.
     */
    fun visningsratt(): VisningsrattStatus = when (status) {
        "SHOWN" -> if (attribution != null) VisningsrattStatus.FASTSTALLD else VisningsrattStatus.EJ_TOLKBAR
        "EMPTY" -> if (attribution != null) VisningsrattStatus.FASTSTALLD else VisningsrattStatus.EJ_FASTSTALLD
        "DISPLAY_RIGHTS_NOT_ESTABLISHED", "NOT_IN_DATABASE", "NO_RECORDED_VERSION", "READ_FAULT" -> VisningsrattStatus.EJ_FASTSTALLD
        else -> VisningsrattStatus.OKAND
    }
}

/** Ett kartlager från Mimers befintliga kart-API (/api/tiles/...). */
data class MimerLager(
    val id: String,
    val titel: String,
    val kalla: String,
    val relativVag: String,
    val vektor: Boolean,
    val sourceLayer: String?,
    val upphov: String?,
    val visningsratt: VisningsrattStatus = VisningsrattStatus.EJ_FASTSTALLD,
    val statusSv: String = "Ej kontrollerad mot Mimer ännu",
    val farg: String? = null,
    val minZoom: Int = 0,
    val maxZoom: Int = 22,
) {
    /** Deterministisk grind: bara fastställd visningsrätt + validerad /api/tiles/-rutt får ritas. */
    fun farVisas(): Boolean = visningsratt == VisningsrattStatus.FASTSTALLD && relativVag.isNotBlank()
}

class MimerKartFel(message: String) : IllegalArgumentException(message)

/**
 * Koppling mot Mimers befintliga kart-API:
 * - Visningsrätts- och lagerbesked: GET /api/map/display/layers?bbox=west,south,east,north
 *   (myndighet på servern: server/modules/map-presentation/mapDisplayLayers.ts, Bearer-auth).
 * - Rutor (MVT/raster): /api/tiles/... (verifierade i app/config/MapLayers.ts).
 *
 * Bygger ingen parallell väg mot PostGIS och lagrar inga databasuppgifter eller tokens i koden.
 */
object MimerKartApi {
    const val DISPLAY_LAYERS_PATH = "/api/map/display/layers"
    const val MAX_LAT_SPAN = 0.1
    const val MAX_LNG_SPAN = 0.2

    // Standardutsnitt i F-03 (Orsa, 0.10° × 0.07° – strikt inom Mimers maxgräns 0.2° × 0.1°).
    val STANDARD_OMRADE = Omrade(syd = 61.08, vast = 14.58, nord = 61.15, ost = 14.68)

    private val json = Json { ignoreUnknownKeys = true }
    private val TILLATEN_VAG = Regex("""^/api/tiles/[a-z0-9_/-]+/\{z\}/\{x\}/\{y\}\.(pbf|mvt|png)$""")
    private val GILTIGA_STATUSAR = setOf(
        "SHOWN", "EMPTY", "NOT_IN_DATABASE", "NO_RECORDED_VERSION", "DISPLAY_RIGHTS_NOT_ESTABLISHED", "READ_FAULT",
    )

    /**
     * Kända rutter i Mimers kart-API (verifierade i app/config/MapLayers.ts).
     * Alla startar fail-closed ([VisningsrattStatus.EJ_FASTSTALLD]) tills /api/map/display/layers
     * bekräftar användarbehörighet och fastställd visningsrätt för aktuell dataversion.
     */
    val KANDA_LAGER: List<MimerLager> = listOf(
        MimerLager("mimer-sgu-jordarter", "SGU Jordarter", "Mimer · SGU", "/api/tiles/sgu/jordarter/{z}/{x}/{y}.pbf", vektor = true, sourceLayer = "jordarter", upphov = "SGU via Mimer"),
        MimerLager("mimer-sgu-berggrund", "SGU Berggrund", "Mimer · SGU", "/api/tiles/sgu/berggrund/{z}/{x}/{y}.pbf", vektor = true, sourceLayer = "berggrund", upphov = "SGU via Mimer"),
        MimerLager("mimer-nvr-naturreservat", "Naturreservat (NVR)", "Mimer · Naturvårdsverket", "/api/tiles/nvr/naturreservat/{z}/{x}/{y}.pbf", vektor = true, sourceLayer = "naturreservat", upphov = "Naturvårdsverket via Mimer"),
        MimerLager("mimer-nvr-vmi", "Våtmarksinventeringen (VMI)", "Mimer · Naturvårdsverket", "/api/tiles/nvr/vmi/{z}/{x}/{y}.pbf", vektor = true, sourceLayer = "vmi", upphov = "Naturvårdsverket via Mimer"),
        MimerLager("mimer-smhi-svar2022", "SMHI SVAR 2022", "Mimer · SMHI", "/api/tiles/smhi/svar_2022/{z}/{x}/{y}.pbf", vektor = true, sourceLayer = "svar_2022", upphov = "SMHI via Mimer"),
        MimerLager("mimer-lm-fastighet", "Fastighetsgränser", "Mimer · Lantmäteriet", "/api/tiles/lantmateriet/fastighet/{z}/{x}/{y}.pbf", vektor = true, sourceLayer = "fastighet", upphov = "Lantmäteriet via Mimer"),
        MimerLager("mimer-nmd2023", "Nationella marktäckedata (NMD 2023)", "Mimer · Naturvårdsverket", "/api/tiles/raster/staging/nmd2023/{z}/{x}/{y}.png", vektor = false, sourceLayer = null, upphov = "Naturvårdsverket via Mimer"),
        MimerLager("mimer-lm-hojd1m", "Höjdmodell 1 m", "Mimer · Lantmäteriet", "/api/tiles/raster/lantmateriet/hojd_1m/{z}/{x}/{y}.png", vektor = false, sourceLayer = null, upphov = "Lantmäteriet via Mimer"),
    )

    /** Normaliserar Mimers kart-API-basadress (kräver https:// utan frågedel) och bygger en validerad rutmall. */
    fun rutMall(basUrl: String, relativVag: String): String? {
        val bas = Adresser.normaliseraProxy(basUrl) ?: return null
        if (!TILLATEN_VAG.matches(relativVag) || relativVag.contains("..")) return null
        return bas + relativVag
    }

    /**
     * Bygger URL till GET /api/map/display/layers?bbox=west,south,east,north.
     * Om [omrade] är större än Mimers maxgräns (0.1° lat × 0.2° lng) krymps det kring mittpunkten
     * till 0.09° × 0.19° så att servern alltid kan svara med visningsrättsbesked.
     */
    fun displayLayersAdress(basUrl: String, omrade: Omrade? = null): String? {
        val bas = Adresser.normaliseraProxy(basUrl) ?: return null
        val o = omrade ?: STANDARD_OMRADE
        val centerLat = (o.syd + o.nord) / 2.0
        val centerLng = (o.vast + o.ost) / 2.0
        val halfLat = minOf((o.nord - o.syd) / 2.0, 0.045).coerceAtLeast(0.005)
        val halfLng = minOf((o.ost - o.vast) / 2.0, 0.095).coerceAtLeast(0.005)
        val bbox = String.format(
            Locale.ROOT,
            "%.5f,%.5f,%.5f,%.5f",
            (centerLng - halfLng).coerceIn(-180.0, 180.0),
            (centerLat - halfLat).coerceIn(-85.0, 85.0),
            (centerLng + halfLng).coerceIn(-180.0, 180.0),
            (centerLat + halfLat).coerceIn(-85.0, 85.0),
        )
        return "$bas$DISPLAY_LAYERS_PATH?bbox=$bbox"
    }

    /**
     * Tolkar JSON-svaret från GET /api/map/display/layers.
     * Följer Mimers egen regel i mapPresentationClient.ts: ett trasigt svar är alltid ett fel, aldrig en tom karta,
     * och ett SHOWN-lager utan attribution eller features nekas.
     */
    fun parseDisplayLayers(text: String): List<MimerDisplayLayer> {
        val rot = try {
            json.parseToJsonElement(text) as? JsonObject
        } catch (e: Exception) {
            throw MimerKartFel("svaret är inte giltig JSON: ${e.javaClass.simpleName}")
        } ?: throw MimerKartFel("svaret är inte ett JSON-objekt")
        val ok = (rot["ok"] as? JsonPrimitive)?.booleanOrNull
        val arr = rot["layers"] as? JsonArray
        if (ok != true || arr == null) throw MimerKartFel("ogiltigt svar från Mimers kart-API")

        return arr.map { el ->
            val o = el as? JsonObject ?: throw MimerKartFel("ogiltig lagerpost")
            val id = o.str("id") ?: throw MimerKartFel("lager saknar id")
            val labelSv = o.str("label_sv") ?: throw MimerKartFel("lager $id saknar label_sv")
            val status = o.str("status") ?: throw MimerKartFel("lager $id saknar status")
            if (status !in GILTIGA_STATUSAR) throw MimerKartFel("okänd lagerstatus: $status")
            val attrObj = o["attribution"] as? JsonObject
            val attribution = attrObj?.let { a ->
                val pub = a.str("publisher")
                val lic = a.str("licence_name")
                if (pub != null && lic != null) {
                    MimerUpphov(pub, lic, a.str("licence_url").orEmpty(), a.str("source_url").orEmpty())
                } else null
            }
            val features = o["features"] as? JsonArray
            if (status == "SHOWN" && (attribution == null || features == null || features.isEmpty())) {
                throw MimerKartFel("SHOWN-lager $id saknar upphov eller geometri")
            }
            MimerDisplayLayer(
                id = id,
                labelSv = labelSv,
                group = o.str("group") ?: "environment",
                color = o.str("color") ?: "#F59E0B",
                relation = o.str("relation").orEmpty(),
                status = status,
                statusSv = o.str("status_sv").orEmpty(),
                versionHash = o.str("version_hash"),
                releaseLabel = o.str("release_label"),
                attribution = attribution,
                featureCount = (o["feature_count"] as? JsonPrimitive)?.intOrNull ?: (features?.size ?: 0),
            )
        }
    }

    /**
     * Slår ihop Mimers serverbesked med de kända /api/tiles/-rutterna.
     * Lager som Mimer inte godkänner förblir spärrade (fail-closed).
     */
    fun sammanforMedKatalog(svar: List<MimerDisplayLayer>, katalog: List<MimerLager> = KANDA_LAGER): List<MimerLager> {
        val kvar = svar.toMutableList()
        val uppdaterade = katalog.map { k ->
            val traff = kvar.firstOrNull { matchar(k, it) }
            if (traff == null) {
                k.copy(visningsratt = VisningsrattStatus.EJ_FASTSTALLD, statusSv = "Ej med i Mimers visningsrättsbesked")
            } else {
                kvar.remove(traff)
                k.copy(
                    titel = traff.labelSv,
                    upphov = traff.attribution?.text() ?: k.upphov,
                    visningsratt = traff.visningsratt(),
                    statusSv = traff.statusSv.ifBlank { traff.status },
                    farg = traff.color,
                )
            }
        }
        // Ytterligare lager från Mimer utan verifierad /api/tiles/-rutt visas bara informativt (spärrade för rutritning).
        val ovriga = kvar.map { d ->
            MimerLager(
                id = "mimer-${d.id}",
                titel = d.labelSv,
                kalla = "Mimer · ${d.group}",
                relativVag = "",
                vektor = true,
                sourceLayer = null,
                upphov = d.attribution?.text(),
                visningsratt = d.visningsratt(),
                statusSv = d.statusSv.ifBlank { d.status } + " (saknar verifierad /api/tiles/-rutt)",
                farg = d.color,
            )
        }
        return uppdaterade + ovriga
    }

    private fun matchar(k: MimerLager, d: MimerDisplayLayer): Boolean {
        val nId = d.id.lowercase(Locale.ROOT).replace('_', '-')
        val nRel = d.relation.lowercase(Locale.ROOT)
        val slug = k.sourceLayer?.lowercase(Locale.ROOT)?.replace('_', '-')
        return k.id.equals(d.id, ignoreCase = true) ||
            k.id.equals("mimer-$nId", ignoreCase = true) ||
            (slug != null && (nId == slug || nId.endsWith("-$slug") || nRel.contains(slug.replace('-', '_'))))
    }

    /** Tolkar serverns visningsrättsstatus fail-closed. Okända värden ger aldrig visningsrätt. */
    fun tolkaVisningsratt(status: String?): VisningsrattStatus = when (status?.trim()?.uppercase()) {
        "ESTABLISHED", "ALLOWED", "FASTSTALLD", "SHOWN" -> VisningsrattStatus.FASTSTALLD
        "DISPLAY_RIGHTS_NOT_ESTABLISHED", "EJ_FASTSTALLD", "NOT_IN_DATABASE", "NO_RECORDED_VERSION", "READ_FAULT" -> VisningsrattStatus.EJ_FASTSTALLD
        "DISPLAY_RIGHTS_UNRESOLVED", "EJ_TOLKBAR" -> VisningsrattStatus.EJ_TOLKBAR
        else -> VisningsrattStatus.OKAND
    }

    private fun JsonObject.str(nyckel: String): String? =
        (this[nyckel] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
}
