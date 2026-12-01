package se.pundaren.guide.truth.device

import com.stadiamaps.ferrostar.core.CustomRouteProvider
import com.valhalla.valhalla.Valhalla
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import se.pundaren.guide.truth.api.GeoPoint
import se.pundaren.guide.truth.api.TravelMode
import uniffi.ferrostar.Route
import uniffi.ferrostar.UserLocation
import uniffi.ferrostar.Waypoint
import uniffi.ferrostar.createOsrmResponseParser

/**
 * Ferrostars ruttkälla för lokal ruttning (CustomRouteProvider, T-11): valhalla-mobile räknar
 * rutten mot tar-utdraget på enheten och svarar i OSRM-format, som läses med Ferrostars egen
 * OSRM-parser (T-12). Inget nätverk. Flyttad från etapp 2-prototypens ValhallaRuttkalla.
 */
internal class ValhallaRouteProvider(
    private val valhalla: Valhalla,
    private val log: (String) -> Unit,
) : CustomRouteProvider {

    /** Färdsättet för nästa ruttfråga. v1: till fots eller som passagerare (F-05). */
    @Volatile var travelMode: TravelMode = TravelMode.FOOT

    /**
     * Frågan vid omräkning för en rutt med egna val (färdsätt, undvik, föredra). Utan den räknas om med
     * standardfrågan för [travelMode]. Ferrostar räknar om mot de återstående punkterna.
     */
    @Volatile var recalcRequest: ((List<GeoPoint>) -> String)? = null

    private val parser = createOsrmResponseParser(6u)

    /** En färdig ruttfråga (OSRM-format) mot valhalla-mobile. Svaret är rå OSRM-JSON. */
    suspend fun routeRawJson(request: String): String = withContext(Dispatchers.IO) { timed("RUTT (ritad)") { valhalla.routeRaw(request) } }

    /** Kartmatchning (`trace_route`) mot valhalla-mobile. Svaret är rå OSRM-JSON. */
    suspend fun traceRawJson(request: String): String = withContext(Dispatchers.IO) { timed("KARTMATCHNING") { valhalla.traceRouteRaw(request) } }

    /** Läser ett OSRM-svar med Ferrostars egen parser, samma som för vanliga rutter. */
    fun parse(osrm: String): Route = parser.parseResponse(osrm.toByteArray()).firstOrNull() ?: error("Ingen rutt i svaret")

    private inline fun timed(what: String, block: () -> String): String {
        val started = System.nanoTime()
        val answer = block()
        log("$what: ${(System.nanoTime() - started) / 1_000_000} ms i valhalla-mobile, ${answer.length} tecken")
        return answer
    }

    /** Ferrostar frågar här, både vid start och vid omräkning. En ritad rutt bär sin egen omräkningsfråga. */
    override suspend fun getRoutes(userLocation: UserLocation, waypoints: List<Waypoint>): List<Route> =
        routes(userLocation, waypoints, recalcRequest)

    /** En vanlig rutt med färdsättets standardfråga, oavsett vilken rutt som körs just nu. */
    suspend fun plainRoutes(userLocation: UserLocation, waypoints: List<Waypoint>): List<Route> =
        routes(userLocation, waypoints, null)

    private suspend fun routes(userLocation: UserLocation, waypoints: List<Waypoint>, custom: ((List<GeoPoint>) -> String)?): List<Route> =
        withContext(Dispatchers.IO) {
            val points = listOf(GeoPoint(userLocation.coordinates.lat, userLocation.coordinates.lng)) +
                waypoints.map { GeoPoint(it.coordinate.lat, it.coordinate.lng) }
            val costing = costing(travelMode)
            val started = System.nanoTime()
            val answer = valhalla.routeRaw(custom?.invoke(points) ?: routeRequest(points, costing))
            val millis = (System.nanoTime() - started) / 1_000_000
            val routes = parser.parseResponse(answer.toByteArray())
            log(
                "RUTT $costing ${points.size} punkter: $millis ms i valhalla-mobile, ${routes.size} rutt(er), " +
                    "${routes.firstOrNull()?.steps?.size ?: 0} steg, %.2f km".format((routes.firstOrNull()?.distance ?: 0.0) / 1000),
            )
            routes
        }

    /**
     * Restider från en punkt till flera mål (Valhallas `sources_to_targets`, T-06). Sekunder per mål,
     * eller null där ingen väg finns. Underlag för osannolikhetsdriften och snacks (A-16).
     */
    suspend fun travelSeconds(from: GeoPoint, targets: List<GeoPoint>, mode: TravelMode): List<Double?> =
        withContext(Dispatchers.IO) {
            if (targets.isEmpty()) return@withContext emptyList()
            val answer = JSONObject(valhalla.matrixRaw(matrixRequest(from, targets, costing(mode))))
            val row = answer.getJSONArray("sources_to_targets").getJSONArray(0)
            List(targets.size) { i ->
                val cell = row.optJSONObject(i)
                if (cell == null || cell.isNull("time")) null else cell.getDouble("time")
            }
        }

    /** Restider från flera startpunkter till ett mål. Sekunder per startpunkt, eller null där ingen väg finns. */
    suspend fun travelSecondsTo(sources: List<GeoPoint>, target: GeoPoint, mode: TravelMode): List<Double?> =
        withContext(Dispatchers.IO) {
            if (sources.isEmpty()) return@withContext emptyList()
            val request = JSONObject()
                .put("sources", JSONArray().apply { sources.forEach { put(location(it)) } })
                .put("targets", JSONArray().put(location(target)))
                .put("costing", costing(mode))
                .put("units", "kilometers")
                .toString()
            val rows = JSONObject(valhalla.matrixRaw(request)).getJSONArray("sources_to_targets")
            List(sources.size) { i ->
                val cell = rows.optJSONArray(i)?.optJSONObject(0)
                if (cell == null || cell.isNull("time")) null else cell.getDouble("time")
            }
        }

    companion object {
        fun costing(mode: TravelMode): String = when (mode) {
            TravelMode.FOOT -> "pedestrian"
            TravelMode.BICYCLE -> "bicycle"
            else -> "auto"
        }

        private fun location(p: GeoPoint) = JSONObject().put("lat", p.lat).put("lon", p.lon)

        /** Samma fråga som verkstadens ruttprov (tools/verkstad/04-ruttprov.py). */
        fun routeRequest(points: List<GeoPoint>, costing: String): String = JSONObject()
            .put("locations", JSONArray().apply { points.forEach { put(location(it)) } })
            .put("costing", costing)
            .put("format", "osrm")
            .put("language", "sv-SE")
            .put("voice_instructions", true)
            .put("banner_instructions", true)
            .put("units", "kilometers")
            .put("directions_options", JSONObject().put("language", "sv-SE").put("units", "kilometers"))
            .toString()

        fun matrixRequest(from: GeoPoint, targets: List<GeoPoint>, costing: String): String = JSONObject()
            .put("sources", JSONArray().put(location(from)))
            .put("targets", JSONArray().apply { targets.forEach { put(location(it)) } })
            .put("costing", costing)
            .put("units", "kilometers")
            .toString()
    }
}
