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

/**
 * Ett visningslager från Mimers behörighets- och visningsrättskontrollerade kart-API
 * (GET /api/map/display/layers?bbox=...). Bär både serverns visningsrättsbesked, dataversion,
 * upphovsinformation och de returnerade GeoJSON-objekten ([geoJson]) för kartans aktuella utsnitt.
 */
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
    val truncated: Boolean,
    val geoJson: String?,
) {
    /** Fail-closed visningsrättsstatus utifrån Mimers serverbesked. */
    fun visningsratt(): VisningsrattStatus = when (status) {
        "SHOWN" -> if (attribution != null && !geoJson.isNullOrBlank()) VisningsrattStatus.FASTSTALLD else VisningsrattStatus.EJ_TOLKBAR
        "EMPTY", "DISPLAY_RIGHTS_NOT_ESTABLISHED", "NOT_IN_DATABASE", "NO_RECORDED_VERSION", "READ_FAULT" -> VisningsrattStatus.EJ_FASTSTALLD
        else -> VisningsrattStatus.OKAND
    }

    /** Deterministisk grind: bara SHOWN-lager med upphov och GeoJSON-objekt får ritas i MapLibre. */
    fun farVisas(): Boolean = status == "SHOWN" && attribution != null && !geoJson.isNullOrBlank()

    /** Kort etikett för serverns dataversion (release_label och/eller förkortad version_hash). */
    fun versionText(): String? {
        val parts = listOfNotNull(
            releaseLabel?.takeIf { it.isNotBlank() },
            versionHash?.takeIf { it.isNotBlank() }?.take(8),
        )
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }
}

class MimerKartFel(message: String) : IllegalArgumentException(message)

/**
 * Koppling mot Mimers befintliga, behörighetskontrollerade kart-API:
 * GET /api/map/display/layers?bbox=west,south,east,north
 * (myndighet på servern: server/modules/map-presentation/mapDisplayLayers.ts, Bearer-auth).
 *
 * Hämtar och visar GeoJSON-objekten direkt utifrån kartans aktuella utsnitt, med serverns
 * visningsrättsbesked, dataversion och upphovsinformation. Använder inga /api/tiles/-rutter,
 * ingen egen kartproxy och ingen databasanslutning.
 */
object MimerKartApi {
    const val DISPLAY_LAYERS_PATH = "/api/map/display/layers"
    const val MAX_LAT_SPAN = 0.1
    const val MAX_LNG_SPAN = 0.2

    private val json = Json { ignoreUnknownKeys = true }
    private val GILTIGA_STATUSAR = setOf(
        "SHOWN", "EMPTY", "NOT_IN_DATABASE", "NO_RECORDED_VERSION", "DISPLAY_RIGHTS_NOT_ESTABLISHED", "READ_FAULT",
    )

    /**
     * Bygger URL till GET /api/map/display/layers?bbox=west,south,east,north utifrån kartans
     * aktuella utsnitt [omrade]. Om utsnittet är större än Mimers maxgräns (0.1° lat × 0.2° lng)
     * krymps det mjukt kring kartans mittpunkt till 0.09° × 0.19°.
     */
    fun displayLayersAdress(basUrl: String, omrade: Omrade): String? {
        val bas = Adresser.normaliseraProxy(basUrl) ?: return null
        if (omrade.syd >= omrade.nord || omrade.vast >= omrade.ost) return null
        val centerLat = (omrade.syd + omrade.nord) / 2.0
        val centerLng = (omrade.vast + omrade.ost) / 2.0
        val halfLat = minOf((omrade.nord - omrade.syd) / 2.0, 0.045).coerceAtLeast(0.001)
        val halfLng = minOf((omrade.ost - omrade.vast) / 2.0, 0.095).coerceAtLeast(0.001)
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
     * Följer Mimers egen regel i mapPresentationClient.ts: ett trasigt svar är alltid ett fel,
     * aldrig en tom karta, och ett SHOWN-lager utan attribution eller features avvisas.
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
            val geoJson = if (status == "SHOWN" && features != null) {
                JsonObject(
                    mapOf(
                        "type" to JsonPrimitive("FeatureCollection"),
                        "features" to features,
                    ),
                ).toString()
            } else null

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
                truncated = (o["truncated"] as? JsonPrimitive)?.booleanOrNull == true,
                geoJson = geoJson,
            )
        }
    }

    private fun JsonObject.str(nyckel: String): String? =
        (this[nyckel] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
}
