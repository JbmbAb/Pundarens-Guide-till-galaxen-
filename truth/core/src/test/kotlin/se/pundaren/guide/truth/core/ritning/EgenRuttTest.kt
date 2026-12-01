package se.pundaren.guide.truth.core.ritning

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import se.pundaren.guide.truth.api.GeoPoint
import se.pundaren.guide.truth.core.geo.Geo

class EgenRuttTest {
    private val a = GeoPoint(61.12, 14.61)

    /** 300 m österut, sedan 200 m norrut (en vänstersväng), med punkter var femte meter. */
    private val lShape: List<GeoPoint> = run {
        val east = (0..300 step 5).map { Geo.destination(a, 90.0, it.toDouble()) }
        val corner = east.last()
        east + (5..200 step 5).map { Geo.destination(corner, 0.0, it.toDouble()) }
    }

    /** Svaren sparas under build/ så att de kan provas mot Ferrostars egen OSRM-parser (verkstaden). */
    private fun dump(name: String, text: String) {
        val dir = java.io.File("build/ritning-osrm").apply { mkdirs() }
        java.io.File(dir, name).writeText(text)
    }

    private fun route(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject["routes"]!!.jsonArray[0].jsonObject

    @Test fun `linje blir OSRM-rutt med avfärd, sväng och framkomst`() {
        val text = EgenRutt.forLine(lShape, Profil.GANG)
        dump("egen-linje.json", text)
        val root = Json.parseToJsonElement(text).jsonObject
        assertEquals("Ok", root["code"]!!.jsonPrimitive.content)
        val r = route(text)
        assertEquals(500.0, r["distance"]!!.jsonPrimitive.double, 2.0)
        assertEquals(500.0 / Profil.GANG.metersPerSecond, r["duration"]!!.jsonPrimitive.double, 3.0)
        val steps = r["legs"]!!.jsonArray[0].jsonObject["steps"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("depart", "turn", "arrive"), steps.map { it["maneuver"]!!.jsonObject["type"]!!.jsonPrimitive.content })
        assertEquals("left", steps[1]["maneuver"]!!.jsonObject["modifier"]!!.jsonPrimitive.content)
        assertEquals("Sväng vänster längs din ritade linje", steps[1]["maneuver"]!!.jsonObject["instruction"]!!.jsonPrimitive.content)
        // Första stegets banner visar nästa manöver, och sista talbeskedet ligger nära svängen.
        val banner = steps[0]["bannerInstructions"]!!.jsonArray[0].jsonObject["primary"]!!.jsonObject
        assertEquals("turn", banner["type"]!!.jsonPrimitive.content)
        val voices = steps[0]["voiceInstructions"]!!.jsonArray.map { it.jsonObject }
        assertTrue(voices.first()["announcement"]!!.jsonPrimitive.content.startsWith("Följ din ritade linje"))
        assertEquals(20.0, voices.last()["distanceAlongGeometry"]!!.jsonPrimitive.double, 0.01)
        // Stegens linjer går ihop till rutten.
        val stepLen = steps.sumOf { Linjer.lengthMeters(Polyline6.decode(it["geometry"]!!.jsonPrimitive.content)) }
        assertEquals(r["distance"]!!.jsonPrimitive.double, stepLen, 0.5)
        assertEquals(2, root["waypoints"]!!.jsonArray.size)
        // Framkomststeget har två likadana punkter, som Ferrostar väntar sig.
        val arrive = Polyline6.decode(steps[2]["geometry"]!!.jsonPrimitive.content)
        assertEquals(2, arrive.size)
    }

    @Test fun `darr i fingret blir inga svängar`() {
        val shaky = (0..800 step 4).map { Geo.destination(Geo.destination(a, 90.0, it.toDouble()), 0.0, if (it % 8 == 0) 2.0 else -2.0) }
        assertTrue(EgenRutt.turnIndices(Linjer.simplify(shaky, EgenRutt.GEOMETRY_TOLERANCE_M)).isEmpty())
    }

    @Test fun `svängord`() {
        assertEquals("Håll höger", EgenRutt.turnWords(40.0).third)
        assertEquals("sharp left", EgenRutt.turnWords(-130.0).second)
        assertEquals("uturn", EgenRutt.turnWords(170.0).second)
    }

    /** Ett OSRM-svar som valhalla-mobile skulle ge, i förenklad form. */
    private fun valhalla(from: GeoPoint, to: GeoPoint): String {
        val line = listOf(from, to)
        val d = Geo.distanceMeters(from, to)
        fun step(type: String, g: List<GeoPoint>, dist: Double, voice: String) = """
            {"distance":$dist,"duration":${dist / 1.4},"geometry":"${Polyline6.encode(g)}","name":"Storgatan","mode":"walking",
             "maneuver":{"location":[${g[0].lon},${g[0].lat}],"bearing_before":0,"bearing_after":90,"type":"$type","instruction":"x"},
             "intersections":[{"location":[${g[0].lon},${g[0].lat}],"bearings":[90],"entry":[true],"out":0}],
             "voiceInstructions":[{"announcement":"$voice","distanceAlongGeometry":$dist}],
             "bannerInstructions":[{"distanceAlongGeometry":$dist,"primary":{"text":"$voice","type":"arrive","components":[]}}]}"""
        return """{"code":"Ok","waypoints":[],"routes":[{"distance":$d,"duration":${d / 1.4},"geometry":"${Polyline6.encode(line)}",
            "legs":[{"distance":$d,"duration":${d / 1.4},"steps":[${step("depart", line, d, "Du är framme vid din destination")},${step("arrive", listOf(to, to), 0.0, "Du är framme")}]}]}]}"""
    }

    @Test fun `hopfogning av kartdata, genväg och kartdata`() {
        val pathStart = Geo.destination(a, 90.0, 500.0)
        val roadEnd = Geo.destination(pathStart, 180.0, 20.0) // Valhalla slutar på vägen, 20 m från stigen
        val pathEnd = Geo.destination(pathStart, 0.0, 400.0)
        val goal = Geo.destination(pathEnd, 90.0, 600.0)
        val path = listOf(pathStart, Geo.destination(pathStart, 0.0, 200.0), pathEnd)
        val text = EgenRutt.stitch(
            listOf(EgenRutt.Del.Valhalla(valhalla(a, roadEnd)), EgenRutt.Del.Egen(path, "genvägen Skogsstigen"), EgenRutt.Del.Valhalla(valhalla(pathEnd, goal))),
            Profil.GANG,
        )
        dump("hopfogad.json", text)
        val r = route(text)
        val legs = r["legs"]!!.jsonArray.map { it.jsonObject }
        assertEquals(3, legs.size)
        // Första etappens framkomst är borta och sista beskedet handlar om övergången.
        val first = legs[0]["steps"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("depart"), first.map { it["maneuver"]!!.jsonObject["type"]!!.jsonPrimitive.content })
        assertEquals("Fortsätt in på genvägen Skogsstigen", first[0]["voiceInstructions"]!!.jsonArray.last().jsonObject["announcement"]!!.jsonPrimitive.content)
        // Den egna etappen börjar där vägen slutade (glappet fylls) och slutar utan framkomst.
        val own = legs[1]["steps"]!!.jsonArray.map { it.jsonObject }
        assertEquals("continue", own[0]["maneuver"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        val ownStart = Polyline6.decode(own[0]["geometry"]!!.jsonPrimitive.content).first()
        assertTrue(Geo.distanceMeters(ownStart, roadEnd) < 0.5)
        assertTrue(own.none { it["maneuver"]!!.jsonObject["type"]!!.jsonPrimitive.content == "arrive" })
        // Sista etappen är orörd och slutar med framkomst.
        assertEquals("arrive", legs[2]["steps"]!!.jsonArray.last().jsonObject["maneuver"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        val total = Linjer.lengthMeters(EgenRutt.geometry(text))
        assertEquals(r["distance"]!!.jsonPrimitive.double, total, 2.0)
        assertEquals(4, Json.parseToJsonElement(text).jsonObject["waypoints"]!!.jsonArray.size)
    }

    @Test fun `ett fel från ruttmotorn syns`() {
        try { EgenRutt.firstRoute("""{"code":"NoRoute","message":"Ingen väg"}"""); throw AssertionError() } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("NoRoute"))
        }
    }

    @Test fun `genvägskandidater väljs och vänds rätt`() {
        val goal = Geo.destination(a, 90.0, 2000.0)
        val onTheWay = SparadPost("p", Slag.GENVAG, "Stigen", Grund.EGEN_STIG, Profil.GANG,
            listOf(Geo.destination(a, 90.0, 1500.0), Geo.destination(a, 90.0, 500.0)).map(Punkt::of), skapadUtc = "", andradUtc = "")
        val faraway = onTheWay.copy(id = "q", linje = listOf(Geo.destination(a, 0.0, 9000.0), Geo.destination(a, 0.0, 9500.0)).map(Punkt::of))
        val c = EgenRutt.candidates(a, goal, listOf(onTheWay, faraway))
        assertEquals(listOf("p"), c.map { it.post.id })
        assertTrue(Geo.distanceMeters(a, c[0].line.first()) < Geo.distanceMeters(a, c[0].line.last()))
    }
}
