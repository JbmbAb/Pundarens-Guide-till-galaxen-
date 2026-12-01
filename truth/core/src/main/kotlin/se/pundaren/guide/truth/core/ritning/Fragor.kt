package se.pundaren.guide.truth.core.ritning

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import se.pundaren.guide.truth.api.GeoPoint
import se.pundaren.guide.truth.core.geo.Geo

/**
 * Frågorna till valhalla-mobile för ritade rutter, som ren och testbar text. Samma svarsformat som
 * resten av appen (OSRM med svenska beskedstexter), så att Ferrostar kan guida längs svaret.
 *
 * Gränser, ärligt beskrivna:
 * - **Undvik** blir `exclude_polygons`: en smal korridor (±[AVOID_HALF_WIDTH_M] m) runt markeringen.
 *   Valhalla 3.9 tar bara bort vägkanter som korsar korridoren; en väg som går parallellt utanför den
 *   påverkas inte. En markering där start eller mål ligger hoppas över (annars hittas ingen rutt),
 *   och allt utöver Valhallas tak för korridorernas sammanlagda omkrets ([MAX_EXCLUDE_PERIMETER_M])
 *   hoppas över. Båda fallen redovisas i [Fraga.notes].
 * - **Föredra** finns inte som vikt per väg i Valhalla 3.9. Rutten leds i stället förbi markeringens
 *   start och slut (`through`) när markeringen ligger nära vägen mellan två punkter: högst
 *   [PREFER_DETOUR_FACTOR] gånger fågelvägen plus [PREFER_DETOUR_SLACK_M] m. Annars används den inte.
 */
object Fragor {
    const val AVOID_HALF_WIDTH_M = 15.0
    const val MAX_EXCLUDE_PERIMETER_M = 10_000.0
    const val PREFER_DETOUR_FACTOR = 1.3
    const val PREFER_DETOUR_SLACK_M = 200.0
    const val MAX_PREFER_PER_LEG = 3
    const val MAX_TRACE_POINTS = 1_500

    data class Fraga(val json: String, val notes: List<String>, val locations: List<Plats>)

    /** En plats i frågan. `break` stannar (ny etapp), `via` och `through` passeras. */
    data class Plats(val point: GeoPoint, val type: String)

    /** Det ruttningen ska ta hänsyn till utöver punkterna. */
    data class Hansyn(
        val undvik: List<SparadPost> = emptyList(),
        val foredra: List<SparadPost> = emptyList(),
        /** Gång och cykel: hellre gångvägar och stigar än bilvägar. */
        val hellreStigar: Boolean = false,
    )

    private fun loc(p: Plats) = buildJsonObject { put("lat", p.point.lat); put("lon", p.point.lon); put("type", p.type) }

    private fun common(builder: kotlinx.serialization.json.JsonObjectBuilder, profil: Profil, hellreStigar: Boolean) {
        builder.put("costing", profil.costing)
        builder.put("costing_options", buildJsonObject { put(profil.costing, costingOptions(profil, hellreStigar)) })
        builder.put("format", "osrm")
        builder.put("language", "sv-SE")
        builder.put("voice_instructions", true)
        builder.put("banner_instructions", true)
        builder.put("units", "kilometers")
        builder.put("directions_options", buildJsonObject { put("language", "sv-SE"); put("units", "kilometers") })
    }

    fun costingOptions(profil: Profil, hellreStigar: Boolean): JsonObject = buildJsonObject {
        when (profil) {
            Profil.GANG -> if (hellreStigar) { put("walkway_factor", 0.8); put("use_tracks", 1.0); put("sidewalk_factor", 0.9) }
            Profil.CYKEL -> { put("bicycle_type", "Hybrid"); if (hellreStigar) put("use_roads", 0.2) }
            Profil.BIL -> {}
        }
    }

    /**
     * Rutt genom användarens punkter i ordning: första och sista stannar, punkterna däremellan
     * passeras (`via`). Aktiva undvik- och föredra-markeringar läggs till enligt gränserna ovan.
     */
    fun route(points: List<GeoPoint>, profil: Profil, hansyn: Hansyn = Hansyn()): Fraga {
        require(points.size >= 2) { "Minst två punkter behövs för en rutt" }
        val notes = ArrayList<String>()
        val locations = withPreferences(points, hansyn.foredra, notes)
        val (polygons, excludeLocations) = exclusions(points, hansyn.undvik, notes)
        val json = buildJsonObject {
            put("locations", buildJsonArray { locations.forEach { add(loc(it)) } })
            common(this, profil, hansyn.hellreStigar)
            if (polygons.isNotEmpty()) put("exclude_polygons", buildJsonArray {
                polygons.forEach { ring -> add(buildJsonArray { ring.forEach { p -> add(buildJsonArray { add(JsonPrimitive(p.lon)); add(JsonPrimitive(p.lat)) }) } }) }
            })
            if (excludeLocations.isNotEmpty()) put("exclude_locations", buildJsonArray {
                excludeLocations.forEach { p -> add(buildJsonObject { put("lat", p.lat); put("lon", p.lon) }) }
            })
        }
        return Fraga(Json.encodeToString(JsonObject.serializer(), json), notes, locations)
    }

    /** Användarens punkter med föredragna markeringar insprängda som `through`. */
    fun withPreferences(points: List<GeoPoint>, foredra: List<SparadPost>, notes: MutableList<String> = ArrayList()): List<Plats> {
        val out = ArrayList<Plats>()
        points.forEachIndexed { i, p ->
            out += Plats(p, if (i == 0 || i == points.size - 1) "break" else "via")
            if (i == points.size - 1) return@forEachIndexed
            val a = p; val b = points[i + 1]
            val direct = Geo.distanceMeters(a, b)
            val budget = direct * PREFER_DETOUR_FACTOR + PREFER_DETOUR_SLACK_M
            data class Hit(val start: GeoPoint, val end: GeoPoint, val cost: Double, val along: Double, val name: String)
            val hits = foredra.mapNotNull { post ->
                val line = post.line()
                if (line.size < 2) return@mapNotNull null
                val len = Linjer.lengthMeters(line)
                val fwd = Geo.distanceMeters(a, line.first()) + len + Geo.distanceMeters(line.last(), b)
                val rev = Geo.distanceMeters(a, line.last()) + len + Geo.distanceMeters(line.first(), b)
                val (s, e, cost) = if (fwd <= rev) Triple(line.first(), line.last(), fwd) else Triple(line.last(), line.first(), rev)
                if (cost > budget) null else Hit(s, e, cost, Geo.distanceMeters(a, s), post.namn)
            }.sortedBy { it.cost }.take(MAX_PREFER_PER_LEG).sortedBy { it.along }
            hits.forEach { h ->
                out += Plats(h.start, "through")
                out += Plats(h.end, "through")
                notes += "Föredrar \"${h.name}\""
            }
        }
        return out
    }

    /** Korridorer och punkter att undvika. Hoppar över det som skulle göra rutten omöjlig eller för stor. */
    fun exclusions(points: List<GeoPoint>, undvik: List<SparadPost>, notes: MutableList<String> = ArrayList()): Pair<List<List<GeoPoint>>, List<GeoPoint>> {
        val polygons = ArrayList<List<GeoPoint>>()
        val single = ArrayList<GeoPoint>()
        var perimeter = 0.0
        for (post in undvik) {
            val line = post.line()
            val blocksStop = points.any { p -> (Linjer.nearest(line, p)?.distanceMeters ?: Double.MAX_VALUE) <= AVOID_HALF_WIDTH_M * 1.5 + 10 }
            if (blocksStop) { notes += "Undvik \"${post.namn}\" användes inte: en punkt i rutten ligger i markeringen"; continue }
            if (line.size == 1) { single += line[0]; notes += "Undviker \"${post.namn}\""; continue }
            val rings = Linjer.corridor(line, AVOID_HALF_WIDTH_M)
            val ringPerimeter = rings.sumOf { Linjer.lengthMeters(it) }
            if (perimeter + ringPerimeter > MAX_EXCLUDE_PERIMETER_M) {
                notes += "Undvik \"${post.namn}\" användes inte: markeringarna är tillsammans för långa för ruttmotorn"
                continue
            }
            perimeter += ringPerimeter
            polygons += rings
            notes += "Undviker \"${post.namn}\""
        }
        return polygons to single
    }

    /**
     * Kartmatchning av en fingerritad linje (`trace_route`, `map_snap`): Valhalla lägger linjen på de
     * vägar och stigar i kartdata som bäst stämmer, och svarar med en körbar rutt med beskedstexter.
     * [accuracyMeters] är hur noga fingret kunde rita vid den zoomnivå det ritades (skärmens skala).
     */
    fun trace(line: List<GeoPoint>, profil: Profil, accuracyMeters: Double = 25.0): String {
        require(line.size >= 2) { "Linjen behöver minst två punkter" }
        val pts = Linjer.simplifyToMax(line, MAX_TRACE_POINTS, startTolerance = (accuracyMeters / 5).coerceAtLeast(1.0))
        val acc = accuracyMeters.coerceIn(5.0, 100.0)
        val json = buildJsonObject {
            put("shape", buildJsonArray { pts.forEach { p -> add(buildJsonObject { put("lat", p.lat); put("lon", p.lon) }) } })
            put("shape_match", "map_snap")
            common(this, profil, false)
            put("trace_options", buildJsonObject {
                put("search_radius", (acc * 2).coerceAtMost(100.0))
                put("gps_accuracy", acc)
                put("turn_penalty_factor", 200)
            })
        }
        return Json.encodeToString(JsonObject.serializer(), json)
    }

}
