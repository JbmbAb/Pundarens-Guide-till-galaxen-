package se.pundaren.guide.online

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

/*
 * Trafikverkets öppna API för trafikinformation: hur vägen är just nu. Händelser (olyckor, vägarbeten,
 * avstängningar), väglag, vägväder och vägkameror nära en punkt.
 *
 * Frågan är XML som skickas med POST, svaret är JSON. Datamängder och versioner är avlästa i
 * Trafikverkets datamodell 2026-11-28: Situation 1.6, RoadCondition 1.3, WeatherMeasurepoint 2.1 och
 * Camera 1.1. Väglaget uppdateras bara under vintersäsongen, 1 november till 30 april.
 *
 * Varje datamängd frågas för sig, så att ett fel i en av dem inte tar de andra med sig.
 */

/** En händelse på vägen: olycka, vägarbete, hinder, avstängning eller annat trafikmeddelande. */
data class RoadEvent(
    /** Trafikverkets egen typ, t.ex. "Olycka", "Vägarbete", "Hinder", "Trafikmeddelande". */
    val type: String,
    val header: String?,
    val message: String?,
    val where: String?,
    val road: String?,
    val severity: String?,
    val lat: Double?,
    val lon: Double?,
) {
    /** Stor eller mycket stor påverkan på trafiken: det man vill se först. */
    val major: Boolean get() = severity?.contains("stor påverkan", ignoreCase = true) == true
}

/** Väglaget på en sträcka. */
data class RoadState(val road: String?, val where: String?, val condition: String?, val warnings: List<String>, val causes: List<String>, val measures: List<String>) {
    /** Varning eller besvärligt väglag. */
    val troublesome: Boolean get() = warnings.isNotEmpty() || condition?.contains("besvärligt", ignoreCase = true) == true
    val normal: Boolean get() = !troublesome && condition?.startsWith("Normalt", ignoreCase = true) == true
}

/** Senaste mätningen vid en vägväderstation. Värden som stationen inte lämnar är null. */
data class RoadWeather(val name: String, val airCelsius: Double?, val surfaceCelsius: Double?, val windMetersPerSecond: Double?, val measuredAt: String?, val lat: Double?, val lon: Double?)

data class RoadCamera(val id: String, val name: String, val where: String?, val type: String?, val photoUrl: String?, val photoTime: String?, val lat: Double?, val lon: Double?)

class Trafikverket(private val key: String, private val http: HttpPort) {
    fun events(lat: Double, lon: Double, radiusMeters: Int, limit: Int = 30): List<RoadEvent> {
        val all = rows(ask("Situation", "Road.TrafficInfo", "1.6", limit, near("Deviation.Geometry.WGS84", lat, lon, radiusMeters)), "Situation")
            .flatMap { situation -> list(situation["Deviation"]) }
            .mapNotNull(::obj)
            .map { d ->
                val at = point(text(obj(obj(d["Geometry"])?.get("Point"))?.get("WGS84")) ?: text(obj(d["Geometry"])?.get("WGS84")))
                RoadEvent(
                    type = text(d["MessageType"]) ?: GENERIC,
                    header = text(d["Header"]), message = tidy(text(d["Message"])), where = text(d["LocationDescriptor"])?.trim(),
                    road = text(d["RoadNumber"]), severity = text(d["SeverityText"]), lat = at?.first, lon = at?.second,
                )
            }
            .filter { it.header != null || it.message != null || it.where != null }
        // Samma händelse ligger ofta dubbelt: som flera delar med samma text, och en gång med sin egentliga
        // typ och en gång som allmänt trafikmeddelande. En rad per händelse räcker, helst den med riktig typ.
        val merged = LinkedHashMap<List<String?>, RoadEvent>()
        for (event in all) {
            val key = listOf(event.header, event.message, event.where)
            val old = merged[key]
            merged[key] = when {
                old == null -> event
                old.type == GENERIC && event.type != GENERIC -> event.fill(old)
                else -> old.fill(event)
            }
        }
        // Störst påverkan först. Inom samma påverkan gäller Trafikverkets ordning, närmast först.
        return merged.values.sortedBy { e ->
            val s = e.severity?.lowercase().orEmpty()
            when { "mycket stor" in s -> 0; "stor" in s -> 1; "liten" in s -> 2; "ingen" in s -> 4; else -> 3 }
        }
    }

    private fun RoadEvent.fill(other: RoadEvent) = copy(road = road ?: other.road, severity = severity ?: other.severity, lat = lat ?: other.lat, lon = lon ?: other.lon)

    fun roadStates(lat: Double, lon: Double, radiusMeters: Int, limit: Int = 20): List<RoadState> =
        rows(ask("RoadCondition", "Road.TrafficInfo", "1.3", limit, near("Geometry.WGS84", lat, lon, radiusMeters)), "RoadCondition").map { r ->
            RoadState(
                road = text(r["RoadNumber"]), where = text(r["LocationText"]), condition = text(r["ConditionText"]),
                warnings = texts(r["Warning"]), causes = texts(r["Cause"]), measures = texts(r["Measure"]),
            )
        }.distinct()
            // Det besvärliga först, det normala sist.
            .sortedBy { if (it.troublesome) 0 else if (it.normal) 2 else 1 }

    fun weather(lat: Double, lon: Double, radiusMeters: Int, limit: Int = 4): List<RoadWeather> =
        rows(ask("WeatherMeasurepoint", "Road.WeatherInfo", "2.1", limit, near("Geometry.WGS84", lat, lon, radiusMeters)), "WeatherMeasurepoint").mapNotNull { r ->
            val observation = obj(r["Observation"])
            val wind = list(observation?.get("Wind")).firstOrNull()?.let(::obj)
            val at = point(text(obj(r["Geometry"])?.get("WGS84")))
            RoadWeather(
                name = text(r["Name"]) ?: return@mapNotNull null,
                airCelsius = value(obj(observation?.get("Air"))?.get("Temperature")),
                surfaceCelsius = value(obj(observation?.get("Surface"))?.get("Temperature")),
                windMetersPerSecond = value(wind?.get("Speed")),
                measuredAt = text(observation?.get("Sample")),
                lat = at?.first, lon = at?.second,
            )
        }

    fun cameras(lat: Double, lon: Double, radiusMeters: Int, limit: Int = 12): List<RoadCamera> =
        rows(
            ask("Camera", "Road.Infrastructure", "1.1", limit, "<AND><EQ name=\"Active\" value=\"true\"/>" + near("Geometry.WGS84", lat, lon, radiusMeters) + "</AND>"),
            "Camera",
        ).mapNotNull { r ->
            val at = point(text(obj(r["Geometry"])?.get("WGS84")))
            RoadCamera(
                id = text(r["Id"]) ?: return@mapNotNull null, name = text(r["Name"]) ?: return@mapNotNull null, where = text(r["Location"]) ?: text(r["Description"]),
                type = text(r["Type"]),
                photoUrl = (text(r["PhotoUrlFullsize"]) ?: text(r["PhotoUrl"]))?.takeIf { it.startsWith("https://") },
                photoTime = text(r["PhotoTime"]), lat = at?.first, lon = at?.second,
            )
        }

    private fun ask(type: String, namespace: String, version: String, limit: Int, filter: String): JsonObject {
        val body = "<REQUEST><LOGIN authenticationkey=\"${xml(key)}\"/>" +
            "<QUERY objecttype=\"$type\" namespace=\"$namespace\" schemaversion=\"$version\" limit=\"$limit\"><FILTER>$filter</FILTER></QUERY></REQUEST>"
        val response = http.post(URL, mapOf("Content-Type" to "text/xml"), body)
        return runCatching { json.parseToJsonElement(response) as JsonObject }.getOrElse { throw OnlineException(0, "Svaret gick inte att läsa.") }
    }

    internal companion object {
        const val URL = "https://api.trafikinfo.trafikverket.se/v2/data.json"
        const val GENERIC = "Trafikmeddelande"
        private val json = Json { ignoreUnknownKeys = true }

        /** Trafikverkets meddelanden slutar ofta med lösa snedstreck och dubbla punkter. De tas bort. */
        fun tidy(message: String?): String? =
            message?.split(" / ")?.map { it.trim().trim('/').trim() }?.filter { it.isNotEmpty() }?.joinToString(" ")
                ?.replace(Regex("(?<!\\.)\\.\\.(?!\\.)"), ".")?.takeIf { it.isNotBlank() }

        /** Träffar inom [radiusMeters] från punkten, närmast först. Punkten skrivs som longitud och latitud. */
        fun near(field: String, lat: Double, lon: Double, radiusMeters: Int): String =
            "<NEAR name=\"$field\" value=\"${"%.5f %.5f".format(java.util.Locale.ROOT, lon, lat)}\" mindistance=\"0\" maxdistance=\"$radiusMeters\"/>"

        fun xml(value: String): String = value.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;")

        /** Första punkten i en WKT-geometri, t.ex. "POINT (14.62 61.12)", som latitud och longitud. */
        fun point(wkt: String?): Pair<Double, Double>? {
            val numbers = Regex("-?\\d+(?:\\.\\d+)?").findAll(wkt?.substringAfter('(') ?: return null).map { it.value.toDouble() }.take(2).toList()
            return if (numbers.size == 2) numbers[1] to numbers[0] else null
        }

        private fun rows(root: JsonObject, type: String): List<JsonObject> =
            list(obj(root["RESPONSE"])?.get("RESULT")).mapNotNull(::obj).flatMap { list(it[type]) }.mapNotNull(::obj)

        private fun obj(element: JsonElement?): JsonObject? = element as? JsonObject
        private fun list(element: JsonElement?): List<JsonElement> = when (element) {
            is JsonArray -> element
            is JsonObject -> listOf(element)
            else -> emptyList()
        }
        private fun text(element: JsonElement?): String? = (element as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        private fun texts(element: JsonElement?): List<String> = list(element).mapNotNull { text(it) }

        /** Ett mätvärde: antingen talet direkt eller ett objekt med fältet Value. */
        private fun value(element: JsonElement?): Double? = when (element) {
            is JsonPrimitive -> element.doubleOrNull
            is JsonObject -> (element["Value"] as? JsonPrimitive)?.doubleOrNull
            else -> null
        }
    }
}
