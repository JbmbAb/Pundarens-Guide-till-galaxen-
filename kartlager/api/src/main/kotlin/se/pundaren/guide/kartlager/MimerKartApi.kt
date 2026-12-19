package se.pundaren.guide.kartlager

/**
 * Visningsrättsstatus enligt Mimers visningsrättsregister (t.ex. DISPLAY_RIGHTS_NOT_ESTABLISHED och
 * DISPLAY_RIGHTS_UNRESOLVED i Mimer). Fail-closed: bara [FASTSTALLD] får ritas på kartan.
 */
enum class VisningsrattStatus {
    FASTSTALLD,
    EJ_FASTSTALLD,
    EJ_TOLKBAR,
    OKAND,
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
    val minZoom: Int = 0,
    val maxZoom: Int = 22,
) {
    /** Deterministisk grind: databasens läsbehörighet ger aldrig visningsrätt; endast [VisningsrattStatus.FASTSTALLD] får ritas. */
    fun farVisas(): Boolean = visningsratt == VisningsrattStatus.FASTSTALLD
}

/**
 * Koppling mot Mimers befintliga kart-API (/api/tiles/...).
 *
 * Bygger ingen parallell väg mot PostGIS och lagrar inga databasuppgifter eller tokens i koden.
 * Rutter under /api/tiles/... är hämtade från Mimers app/config/MapLayers.ts; behörighets- och
 * visningsrättssvar per dataversion måste bekräftas av Mimers kart-API innan ett lager tillåts ritas.
 */
object MimerKartApi {
    private val TILLATEN_VAG = Regex("""^/api/tiles/[a-z0-9_/-]+/\{z\}/\{x\}/\{y\}\.(pbf|mvt|png)$""")

    /**
     * Kända rutter i Mimers kart-API (verifierade i app/config/MapLayers.ts).
     * Alla startar fail-closed ([VisningsrattStatus.EJ_FASTSTALLD]) tills Mimers kart-API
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

    /** Tolkar serverns visningsrättsstatus fail-closed. Okända värden ger aldrig visningsrätt. */
    fun tolkaVisningsratt(status: String?): VisningsrattStatus = when (status?.trim()?.uppercase()) {
        "ESTABLISHED", "ALLOWED", "FASTSTALLD" -> VisningsrattStatus.FASTSTALLD
        "DISPLAY_RIGHTS_NOT_ESTABLISHED", "EJ_FASTSTALLD" -> VisningsrattStatus.EJ_FASTSTALLD
        "DISPLAY_RIGHTS_UNRESOLVED", "EJ_TOLKBAR" -> VisningsrattStatus.EJ_TOLKBAR
        else -> VisningsrattStatus.OKAND
    }
}
