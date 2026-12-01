package se.pundaren.guide.truth.core.ritning

import se.pundaren.guide.truth.api.GeoPoint
import se.pundaren.guide.truth.api.TravelMode

/** Färdsätt för ritade rutter och punkt-till-punkt-rutter, med Valhallas kostnadsmodell. */
enum class Profil(val costing: String, val travelMode: TravelMode, val label: String, val metersPerSecond: Double) {
    /** Gångfart i terräng utan väg: 4 km/h. */
    GANG("pedestrian", TravelMode.FOOT, "Gång", 4.0 / 3.6),
    CYKEL("bicycle", TravelMode.BICYCLE, "Cykel", 15.0 / 3.6),
    BIL("auto", TravelMode.PASSENGER, "Bil", 50.0 / 3.6),
}

/**
 * Varifrån en linje kommer, och därmed hur mycket den bevisar. Byggplanen: det användaren själv har
 * ritat eller gått är egen observation, ett bevis av lägre grad. Inget här blir ACCEPT av sig självt;
 * en egen linje står som NOT_VERIFIED mot kartdata tills något annat har prövat den.
 */
enum class Grund(val label: String, val ownObservation: Boolean, val status: Granskning) {
    /** Räknad av Valhalla på enheten ur offlinepaketets kartdata (OSM). */
    KARTDATA("Kartdata (offlinepaketet, OSM)", false, Granskning.NOT_VERIFIED),
    /** Fingerritad linje, oförändrad. */
    EGEN_RITAD("Egen observation: ritad med fingret (lägre bevisgrad)", true, Granskning.NOT_VERIFIED),
    /** Fingerritad linje som Valhallas kartmatchning har fäst mot vägar och stigar i kartdata. */
    EGEN_FAST("Egen observation, fäst mot kartdata (lägre bevisgrad)", true, Granskning.NOT_VERIFIED),
    /** Egen gångväg eller genväg som inte finns i kartdata. */
    EGEN_STIG("Egen observation: egen gångväg, finns inte i kartdata (lägre bevisgrad)", true, Granskning.NOT_VERIFIED),
    /** Inläst ur en GPX-fil. Filens ursprung är okänt för appen. */
    GPX("Importerad GPX: ursprung MISSING, ej kontrollerad", false, Granskning.NOT_VERIFIED),
    /** Det egna spåret: positioner enheten faktiskt har haft. */
    SPAR("Eget spår (GNSS, egen observation)", true, Granskning.NOT_VERIFIED),
    /** Hopfogad: kartdata och egen gångväg i samma rutt. */
    HOPFOGAD("Kartdata + egen gångväg (delvis egen observation, lägre bevisgrad)", true, Granskning.NOT_VERIFIED),
}

/** Byggplanens grindstatus. PASS finns inte: utan bevis är det NOT_VERIFIED. */
enum class Granskning { ACCEPT, REVISE, REJECT, NOT_VERIFIED }

/** Vad en sparad post är. */
enum class Slag(val label: String) {
    /** En rutt att köra igen. */
    RUTT("Rutt"),
    /** Egen gångväg eller genväg som inte finns i kartdata. Används i ruttningen när den är aktiv. */
    GENVAG("Genväg"),
    /** Vägar att undvika. Skickas som `exclude_polygons` när den är aktiv. */
    UNDVIK("Undvik"),
    /** Vägar att föredra. Rutten leds förbi när markeringen ligger nära vägen (se [Fragor]). */
    FOREDRA("Föredra"),
}

data class Punkt(val lat: Double, val lon: Double) {
    fun geo() = GeoPoint(lat, lon)
    companion object { fun of(p: GeoPoint) = Punkt(p.lat, p.lon) }
}

/**
 * En sparad rutt, genväg eller markering. Allt ligger lokalt i appens interna lagring och lämnar
 * aldrig enheten utom när användaren själv exporterar en fil.
 */
data class SparadPost(
    val id: String,
    val slag: Slag,
    val namn: String,
    val grund: Grund,
    val profil: Profil = Profil.GANG,
    /** Linjen att följa (rutt, genväg) eller markeringen (undvik, föredra). */
    val linje: List<Punkt>,
    /** Punkterna användaren tryckte ut, om rutten byggdes så. Rutten kan då räknas om mot ny kartdata. */
    val punkter: List<Punkt> = emptyList(),
    /** Favorit visas först i listan. */
    val favorit: Boolean = false,
    /** Används i ruttningen (genväg, undvik, föredra). Rutter påverkas inte. */
    val aktiv: Boolean = true,
    val skapadUtc: String,
    val andradUtc: String,
) {
    fun line(): List<GeoPoint> = linje.map { it.geo() }
    fun points(): List<GeoPoint> = punkter.map { it.geo() }
    val langdMeter: Double get() = Linjer.lengthMeters(line())
}
