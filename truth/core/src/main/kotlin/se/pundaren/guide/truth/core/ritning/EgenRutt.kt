package se.pundaren.guide.truth.core.ritning

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import se.pundaren.guide.truth.api.GeoPoint
import se.pundaren.guide.truth.core.geo.Geo
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Egna rutter i OSRM-format, så att Ferrostar kan guida längs dem precis som längs Valhallas rutter:
 *
 * - [forLine]: en linje som ska följas exakt (fingerritad utan fästning, egen genväg, GPX). Beskeden
 *   räknas ur linjens egen form: en sväng där kursen ändras minst [TURN_MIN_DEG] grader.
 * - [stitch]: Valhallas rutter och egna linjer hopfogade i ordning till en enda rutt med en etapp per
 *   del, till exempel kartdata fram till genvägen, genvägen, och kartdata vidare till målet.
 *
 * Linjen bevisar bara att användaren har ritat den. Den är inte kontrollerad mot verkligheten, och
 * texterna säger därför "din linje" eller genvägens namn och aldrig något om vägen själv.
 */
object EgenRutt {
    const val GEOMETRY_TOLERANCE_M = 3.0
    const val TURN_MIN_DEG = 35.0
    const val TURN_LOOK_M = 20.0
    const val TURN_MIN_SPACING_M = 25.0

    private val json = Json { ignoreUnknownKeys = true }

    /** Ett fullständigt OSRM-svar för att följa [line] exakt. */
    fun forLine(line: List<GeoPoint>, profil: Profil, namn: String = "din ritade linje"): String =
        stitch(listOf(Del.Egen(line, namn)), profil)

    /** En del av en hopfogad rutt. */
    sealed interface Del {
        /** Ett helt OSRM-svar från valhalla-mobile. Den första rutten används. */
        data class Valhalla(val osrmResponse: String) : Del
        /** En egen linje som följs exakt. */
        data class Egen(val line: List<GeoPoint>, val namn: String) : Del
    }

    /** Fogar ihop delarna till ett OSRM-svar. Kastar om en del saknar rutt eller har för få punkter. */
    fun stitch(parts: List<Del>, profil: Profil): String {
        require(parts.isNotEmpty()) { "Inget att foga ihop" }
        val legs = ArrayList<JsonObject>()
        val lines = ArrayList<List<GeoPoint>>()
        var distance = 0.0
        var duration = 0.0
        // Valhallas rutt börjar och slutar på närmaste väg, inte i genvägens ände ute i terrängen.
        // Glappet fylls med en rak bit som hör till den egna linjen (den är ju egen observation).
        val valhallaLines = parts.map { (it as? Del.Valhalla)?.let { v -> geometry(v.osrmResponse) } }
        val ownLines = parts.mapIndexed { i, part ->
            if (part !is Del.Egen) return@mapIndexed null
            val before = valhallaLines.getOrNull(i - 1)?.lastOrNull()?.takeIf { part.line.isNotEmpty() && needsConnection(it, part.line.first(), 1.0) }
            val after = valhallaLines.getOrNull(i + 1)?.firstOrNull()?.takeIf { part.line.isNotEmpty() && needsConnection(part.line.last(), it, 1.0) }
            listOfNotNull(before) + part.line + listOfNotNull(after)
        }
        parts.forEachIndexed { i, part ->
            val last = i == parts.size - 1
            when (part) {
                is Del.Valhalla -> {
                    val route = firstRoute(part.osrmResponse)
                    val geometry = valhallaLines[i]!!
                    require(geometry.size >= 2) { "Valhallas rutt saknar linje" }
                    val nextName = (parts.getOrNull(i + 1) as? Del.Egen)?.namn
                    route["legs"]!!.jsonArray.forEachIndexed { li, leg ->
                        val lastLeg = li == route["legs"]!!.jsonArray.size - 1
                        legs += if (lastLeg && !last) handOver(leg.jsonObject, nextName) else leg.jsonObject
                    }
                    lines += geometry
                    distance += route.num("distance")
                    duration += route.num("duration")
                }
                is Del.Egen -> {
                    val geometry = Linjer.simplify(ownLines[i]!!, GEOMETRY_TOLERANCE_M)
                    require(geometry.size >= 2) { "${part.namn}: linjen behöver minst två punkter" }
                    val (leg, d, t) = ownLeg(geometry, profil, part.namn, first = i == 0, last = last)
                    legs += leg
                    lines += geometry
                    distance += d
                    duration += t
                }
            }
        }
        val whole = Linjer.join(lines)
        val waypoints = buildJsonArray {
            add(waypoint(lines.first().first()))
            lines.forEach { add(waypoint(it.last())) }
        }
        val response = buildJsonObject {
            put("code", "Ok")
            put("routes", buildJsonArray {
                add(buildJsonObject {
                    put("distance", distance)
                    put("duration", duration)
                    put("geometry", Polyline6.encode(whole))
                    put("weight", duration)
                    put("weight_name", "egen")
                    put("legs", JsonArray(legs))
                })
            })
            put("waypoints", waypoints)
        }
        return json.encodeToString(JsonObject.serializer(), response)
    }

    /**
     * Valhallas kartmatchning (`trace_route` i OSRM-format) svarar som OSRM:s match-tjänst: rutterna
     * ligger under `matchings`, inte `routes`. Bryts matchningen (en bit av linjen låg för långt från
     * alla vägar) blir det flera. Här blir varje matchning en del, och glappen mellan dem fylls med den
     * ritade linjens raka bit ([gapName]), som då är egen observation. Ett vanligt ruttsvar blir en del.
     */
    fun matchParts(osrm: String, gapName: String = "din ritade linje"): List<Del> {
        val root = json.parseToJsonElement(osrm).jsonObject
        val code = root["code"]?.jsonPrimitive?.content
        require(code == "Ok") { "Kartmatchningen svarade ${code ?: "utan kod"}: ${root["message"]?.jsonPrimitive?.content ?: ""}".trim() }
        if (root["routes"] != null) return listOf(Del.Valhalla(osrm))
        val matchings = root["matchings"]?.jsonArray?.map { it.jsonObject }.orEmpty()
        require(matchings.isNotEmpty()) { "Linjen gick inte att lägga på någon väg i kartdata" }
        val parts = ArrayList<Del>()
        var previousEnd: GeoPoint? = null
        for (m in matchings) {
            val line = Polyline6.decode(m["geometry"]!!.jsonPrimitive.content)
            if (line.size < 2) continue
            // Matchningen saknar ruttens waypoints; start och slut läggs till så att Ferrostar har ett mål.
            val wrapped = json.encodeToString(JsonObject.serializer(), buildJsonObject {
                put("code", "Ok")
                put("routes", buildJsonArray { add(m) })
                put("waypoints", buildJsonArray { add(waypoint(line.first())); add(waypoint(line.last())) })
            })
            previousEnd?.let { end -> if (needsConnection(end, line.first(), 1.0)) parts += Del.Egen(listOf(end, line.first()), gapName) }
            parts += Del.Valhalla(wrapped)
            previousEnd = line.last()
        }
        require(parts.isNotEmpty()) { "Kartmatchningen gav ingen linje" }
        return parts
    }

    /** Ett OSRM-ruttsvar av delarna: en ensam Valhalla-del oförändrad, annars hopfogat. */
    fun assemble(parts: List<Del>, profil: Profil): String =
        (parts.singleOrNull() as? Del.Valhalla)?.osrmResponse ?: stitch(parts, profil)

    /** Linjen för en del. */
    fun geometry(part: Del): List<GeoPoint> = when (part) {
        is Del.Valhalla -> geometry(part.osrmResponse)
        is Del.Egen -> part.line
    }

    /** Den första rutten i ett OSRM-svar, eller ett fel med Valhallas egen förklaring. */
    fun firstRoute(osrmResponse: String): JsonObject {
        val root = json.parseToJsonElement(osrmResponse).jsonObject
        val code = root["code"]?.jsonPrimitive?.content
        require(code == "Ok") { "Ruttmotorn svarade ${code ?: "utan kod"}: ${root["message"]?.jsonPrimitive?.content ?: ""}".trim() }
        return root["routes"]?.jsonArray?.firstOrNull()?.jsonObject ?: throw IllegalArgumentException("Ingen rutt i svaret")
    }

    /** Restiden för första rutten, sekunder. */
    fun durationSeconds(osrmResponse: String): Double = firstRoute(osrmResponse).num("duration")

    /** Linjen i första rutten (för kartan och för hopfogning). */
    fun geometry(osrmResponse: String): List<GeoPoint> = Polyline6.decode(firstRoute(osrmResponse)["geometry"]!!.jsonPrimitive.content)

    private fun JsonObject.num(key: String): Double = this[key]?.jsonPrimitive?.doubleOrNull ?: 0.0

    private fun waypoint(p: GeoPoint) = buildJsonObject {
        put("location", coord(p))
        put("name", "")
    }

    private fun coord(p: GeoPoint) = buildJsonArray { add(JsonPrimitive(p.lon)); add(JsonPrimitive(p.lat)) }

    /**
     * En Valhalla-etapp som inte är den sista: framkomststeget tas bort (resan fortsätter på nästa del)
     * och beskeden om framkomst i etappens sista steg byts mot ett besked om övergången.
     */
    private fun handOver(leg: JsonObject, nextName: String?): JsonObject {
        val steps = leg["steps"]!!.jsonArray.map { it.jsonObject }.toMutableList()
        if (steps.size >= 2 && steps.last()["maneuver"]?.jsonObject?.get("type")?.jsonPrimitive?.content == "arrive") steps.removeAt(steps.size - 1)
        if (steps.isNotEmpty()) {
            val text = if (nextName != null) "Fortsätt in på $nextName" else "Fortsätt"
            val lastStep = steps.last()
            val dist = lastStep.num("distance")
            steps[steps.size - 1] = JsonObject(
                lastStep + mapOf(
                    "voiceInstructions" to voiceFor(dist, text),
                    "bannerInstructions" to bannerFor(dist, text, "continue", "straight"),
                ),
            )
        }
        return JsonObject(leg + mapOf("steps" to JsonArray(steps)))
    }

    private data class Leg(val leg: JsonObject, val distance: Double, val duration: Double)

    private data class Maneuver(val index: Int, val type: String, val modifier: String?, val instruction: String)

    /** En etapp längs en egen linje, med steg vid varje tydlig sväng. */
    private fun ownLeg(geometry: List<GeoPoint>, profil: Profil, namn: String, first: Boolean, last: Boolean): Leg {
        val turns = turnIndices(geometry)
        val starts = listOf(0) + turns.map { it.first }
        val maneuvers = starts.mapIndexed { k, idx ->
            if (k == 0) Maneuver(0, if (first) "depart" else "continue", if (first) null else "straight", "Följ $namn")
            else {
                val (type, modifier, verb) = turnWords(turns[k - 1].second)
                Maneuver(idx, type, modifier, "$verb längs $namn")
            }
        }
        val steps = ArrayList<JsonObject>()
        var legDistance = 0.0
        maneuvers.forEachIndexed { k, m ->
            val endIdx = maneuvers.getOrNull(k + 1)?.index ?: (geometry.size - 1)
            val part = geometry.subList(m.index, endIdx + 1)
            val dist = Linjer.lengthMeters(part)
            legDistance += dist
            val next = maneuvers.getOrNull(k + 1)
            val upcoming = when {
                next != null -> next.instruction
                last -> "Du är framme vid slutet av $namn"
                else -> "Slutet av $namn, fortsätt på vägen"
            }
            val upType = next?.type ?: if (last) "arrive" else "continue"
            val upMod = next?.modifier ?: if (last) null else "straight"
            steps += step(
                part, dist, dist / profil.metersPerSecond, m, profil,
                voice = voiceFor(dist, upcoming, opening = if (k == 0 && first) m.instruction else null),
                banner = bannerFor(dist, upcoming, upType, upMod),
            )
        }
        if (last) {
            val end = geometry.last()
            val arrive = Maneuver(geometry.size - 1, "arrive", null, "Du är framme vid slutet av $namn")
            steps += step(listOf(end, end), 0.0, 0.0, arrive, profil, voice = JsonArray(emptyList()), banner = bannerFor(0.0, arrive.instruction, "arrive", null))
        }
        val duration = legDistance / profil.metersPerSecond
        val leg = buildJsonObject {
            put("distance", legDistance)
            put("duration", duration)
            put("summary", namn)
            put("weight", duration)
            put("steps", JsonArray(steps))
        }
        return Leg(leg, legDistance, duration)
    }

    private fun step(
        part: List<GeoPoint>, distance: Double, duration: Double, m: Maneuver, profil: Profil, voice: JsonArray, banner: JsonArray,
    ): JsonObject {
        val at = part.first()
        val after = part.firstOrNull { Geo.distanceMeters(at, it) > 0.5 }?.let { Geo.bearingDegrees(at, it) } ?: 0.0
        return buildJsonObject {
            put("distance", distance)
            put("duration", duration)
            put("weight", duration)
            put("geometry", Polyline6.encode(part))
            put("name", "")
            put("mode", if (profil == Profil.BIL) "driving" else if (profil == Profil.CYKEL) "cycling" else "walking")
            put("driving_side", "right")
            put("maneuver", buildJsonObject {
                put("location", coord(at))
                put("bearing_before", 0)
                put("bearing_after", after.roundToInt() % 360)
                put("type", m.type)
                m.modifier?.let { put("modifier", it) }
                put("instruction", m.instruction)
            })
            put("intersections", buildJsonArray {
                add(buildJsonObject {
                    put("location", coord(at))
                    put("bearings", buildJsonArray { add(JsonPrimitive(after.roundToInt() % 360)) })
                    put("entry", buildJsonArray { add(JsonPrimitive(true)) })
                    put("out", 0)
                })
            })
            put("voiceInstructions", voice)
            put("bannerInstructions", banner)
        }
    }

    /** Talbesked inför nästa manöver: ett förvarsel (om steget är långt) och ett vid manövern. */
    private fun voiceFor(stepDistance: Double, upcoming: String, opening: String? = null): JsonArray = buildJsonArray {
        fun say(text: String, at: Double) = add(buildJsonObject { put("announcement", text); put("distanceAlongGeometry", at) })
        if (opening != null) say(if (stepDistance > 60) "$opening. Efter ${roundMeters(stepDistance)}: ${upcoming.lowercaseFirst()}" else opening, stepDistance)
        if (stepDistance > 250 && opening == null) say("Om ${roundMeters(150.0)}: ${upcoming.lowercaseFirst()}", 150.0)
        say(upcoming, minOf(20.0, stepDistance))
    }

    private fun bannerFor(stepDistance: Double, text: String, type: String, modifier: String?): JsonArray = buildJsonArray {
        add(buildJsonObject {
            put("distanceAlongGeometry", stepDistance)
            put("primary", buildJsonObject {
                put("text", text)
                put("type", type)
                modifier?.let { put("modifier", it) }
                put("components", buildJsonArray { add(buildJsonObject { put("type", "text"); put("text", text) }) })
            })
        })
    }

    private fun roundMeters(m: Double): String = when {
        m >= 1000 -> "${Geo.dec(m / 1000, 1)} kilometer"
        m >= 100 -> "${(m / 50).roundToInt() * 50} meter"
        else -> "${(m / 10).roundToInt() * 10} meter"
    }

    private fun String.lowercaseFirst() = replaceFirstChar { it.lowercaseChar() }

    /** OSRM-typ, modifierare och svensk verbfras för en kursändring (positiv åt höger). */
    internal fun turnWords(deg: Double): Triple<String, String, String> {
        val side = if (deg > 0) "right" else "left"
        val sv = if (deg > 0) "höger" else "vänster"
        val a = abs(deg)
        return when {
            a >= 150 -> Triple("turn", "uturn", "Vänd")
            a >= 120 -> Triple("turn", "sharp $side", "Sväng skarpt $sv")
            a >= 60 -> Triple("turn", side, "Sväng $sv")
            else -> Triple("turn", "slight $side", "Håll $sv")
        }
    }

    /**
     * Index i [geometry] där linjen svänger tydligt, med kursändringen. Kursen mäts över minst
     * [TURN_LOOK_M] meter före och efter punkten, så att små darrningar i fingerdraget inte blir
     * svängar, och två svängar ligger minst [TURN_MIN_SPACING_M] meter isär.
     */
    internal fun turnIndices(geometry: List<GeoPoint>): List<Pair<Int, Double>> {
        if (geometry.size < 3) return emptyList()
        val along = DoubleArray(geometry.size)
        for (i in 1 until geometry.size) along[i] = along[i - 1] + Geo.distanceMeters(geometry[i - 1], geometry[i])
        val total = along.last()
        val out = ArrayList<Pair<Int, Double>>()
        var lastAt = -Double.MAX_VALUE
        for (i in 1 until geometry.size - 1) {
            if (along[i] < TURN_LOOK_M || total - along[i] < TURN_LOOK_M) continue
            if (along[i] - lastAt < TURN_MIN_SPACING_M) continue
            var b = i - 1
            while (b > 0 && along[i] - along[b] < TURN_LOOK_M) b--
            var f = i + 1
            while (f < geometry.size - 1 && along[f] - along[i] < TURN_LOOK_M) f++
            val turn = Linjer.turnDegrees(geometry[b], geometry[i], geometry[f])
            if (abs(turn) >= TURN_MIN_DEG) {
                out += i to turn
                lastAt = along[i]
            }
        }
        return out
    }

    // ------------------------------------------------------------------------------------------
    // Genvägar i ruttningen
    // ------------------------------------------------------------------------------------------

    /** En genväg som kan vara värd att pröva mellan [from] och [to], åt det håll den passar bäst. */
    data class Kandidat(val post: SparadPost, val line: List<GeoPoint>, val estimateMeters: Double)

    /**
     * Genvägar som fågelvägen kan korta resan med: start → genvägens ena ände, genvägen, andra änden
     * → mål, jämfört med fågelvägen hela vägen gånger [detourFactor]. Bara en grov sållning; vilken som
     * faktiskt är bäst avgörs av Valhallas restider för anslutningarna.
     */
    fun candidates(from: GeoPoint, to: GeoPoint, paths: List<SparadPost>, max: Int = 3, detourFactor: Double = 1.5): List<Kandidat> {
        val direct = Geo.distanceMeters(from, to)
        return paths.mapNotNull { post ->
            val line = post.line()
            if (line.size < 2) return@mapNotNull null
            val len = Linjer.lengthMeters(line)
            val fwd = Geo.distanceMeters(from, line.first()) + len + Geo.distanceMeters(line.last(), to)
            val rev = Geo.distanceMeters(from, line.last()) + len + Geo.distanceMeters(line.first(), to)
            val (l, est) = if (fwd <= rev) line to fwd else Linjer.reversed(line) to rev
            if (est <= direct * detourFactor + 100) Kandidat(post, l, est) else null
        }.sortedBy { it.estimateMeters }.take(max)
    }

    /** Sant om en Valhalla-anslutning behövs (punkterna ligger mer än [meters] isär). */
    fun needsConnection(a: GeoPoint, b: GeoPoint, meters: Double = 15.0) = !Linjer.near(a, b, meters)

}
