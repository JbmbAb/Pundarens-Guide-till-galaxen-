package se.pundaren.guide.truth.core.ritning

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import se.pundaren.guide.truth.api.GeoPoint
import se.pundaren.guide.truth.core.geo.Geo
import java.io.File

/**
 * Prov mot riktiga svar från Valhalla 3.9 (pyvalhalla 3.9.3 i verkstaden) över offlinepaketets Orsa.
 *
 * Frågorna byggs här med [Fragor] och skrivs till `build/ritning-osrm/fragor/`. Verkstadens skript
 * kör dem mot paketets Valhalla och sparar svaren under `src/test/resources/ritning/valhalla/`
 * (incheckade, så att provet går utan verkstaden). Hopfogningen av svaren skrivs till
 * `build/ritning-osrm/` och provas där mot Ferrostars egen OSRM-parser (Rust, verkstaden).
 */
class ValhallaSvarTest {
    private fun resource(name: String): String = javaClass.getResource("/ritning/$name")!!.readText()
    private fun svar(name: String): String? = javaClass.getResource("/ritning/valhalla/$name")?.readText()

    private val finger: List<GeoPoint> = resource("orsa-finger.txt").lines().filter { it.isNotBlank() }.map {
        val (lat, lon) = it.split(","); GeoPoint(lat.toDouble(), lon.toDouble())
    }
    private val a = finger.first()
    private val b = finger.last()
    private fun post(slag: Slag, namn: String, line: List<GeoPoint>) =
        SparadPost(namn, slag, namn, Grund.EGEN_RITAD, Profil.GANG, line.map(Punkt::of), skapadUtc = "", andradUtc = "")

    /** En korridor tvärs över fingerdragets mitt: rutten måste ta en annan väg. */
    private val avoid = run {
        val mid = finger[finger.size / 2]
        val bearing = Geo.bearingDegrees(finger[finger.size / 2 - 1], finger[finger.size / 2 + 1])
        post(Slag.UNDVIK, "Mitten", listOf(Geo.destination(mid, bearing - 90, 40.0), Geo.destination(mid, bearing + 90, 40.0)))
    }

    /** En egen stig i terrängen, öster om starten, 300 m norrut. */
    private val pathStart = Geo.destination(a, 90.0, 250.0)
    private val ownPath = listOf(pathStart, Geo.destination(pathStart, 20.0, 150.0), Geo.destination(pathStart, 0.0, 300.0))

    private fun dump(dir: String, name: String, text: String) {
        val d = File("build/ritning-osrm/$dir").apply { mkdirs() }
        File(d, name).writeText(text)
    }

    @Test fun `frågorna skrivs för verkstaden`() {
        dump("fragor", "trace.json", Fragor.trace(finger, Profil.GANG, 20.0))
        dump("fragor", "rutt-direkt.json", Fragor.route(listOf(a, b), Profil.GANG).json)
        val q = Fragor.route(listOf(a, b), Profil.GANG, Fragor.Hansyn(undvik = listOf(avoid)))
        assertEquals(listOf("Undviker \"Mitten\""), q.notes)
        dump("fragor", "rutt-undvik.json", q.json)
        dump("fragor", "rutt-till-stig.json", Fragor.route(listOf(a, ownPath.first()), Profil.GANG).json)
        dump("fragor", "rutt-fran-stig.json", Fragor.route(listOf(ownPath.last(), b), Profil.GANG).json)
        dump("fragor", "rutt-cykel-stigar.json", Fragor.route(listOf(a, finger[finger.size / 2], b), Profil.CYKEL, Fragor.Hansyn(hellreStigar = true)).json)
    }

    @Test fun `kartmatchningens svar blir en körbar rutt nära fingerdraget`() {
        val text = svar("trace.json") ?: return
        val parts = EgenRutt.matchParts(text)
        assertTrue(parts.first() is EgenRutt.Del.Valhalla)
        val osrm = EgenRutt.assemble(parts, Profil.GANG)
        dump("", "valhalla-trace.json", osrm)
        val line = EgenRutt.geometry(osrm)
        // Den matchade linjen ligger på vägen; fingret darrade högst 8 m åt sidan.
        val worst = finger.maxOf { p -> Linjer.nearest(line, p)!!.distanceMeters }
        assertTrue("fingerdraget ligger $worst m från den matchade linjen", worst < 25.0)
        assertEquals(Linjer.lengthMeters(finger), Linjer.lengthMeters(line), Linjer.lengthMeters(finger) * 0.25)
    }

    @Test fun `undvik ger en annan väg som inte korsar korridoren`() {
        val direct = svar("rutt-direkt.json") ?: return
        val avoided = svar("rutt-undvik.json") ?: return
        val d = EgenRutt.geometry(direct)
        val v = EgenRutt.geometry(avoided)
        val mid = finger[finger.size / 2]
        assertTrue("direkta rutten går genom mitten", Linjer.nearest(d, mid)!!.distanceMeters < 20.0)
        assertTrue("rutten med undvik går inte genom mitten", Linjer.nearest(v, mid)!!.distanceMeters > 15.0)
        assertTrue(Linjer.lengthMeters(v) >= Linjer.lengthMeters(d))
    }

    @Test fun `kartdata, egen stig och kartdata fogas ihop`() {
        val to = svar("rutt-till-stig.json") ?: return
        val from = svar("rutt-fran-stig.json") ?: return
        val text = EgenRutt.stitch(
            listOf(EgenRutt.Del.Valhalla(to), EgenRutt.Del.Egen(ownPath, "genvägen Prov"), EgenRutt.Del.Valhalla(from)), Profil.GANG,
        )
        dump("", "valhalla-hopfogad.json", text)
        val route = Json.parseToJsonElement(text).jsonObject["routes"]!!.jsonArray[0].jsonObject
        assertEquals(3, route["legs"]!!.jsonArray.size)
        val line = EgenRutt.geometry(text)
        assertTrue(Linjer.nearest(line, ownPath[1])!!.distanceMeters < 3.0)
        // Ingen framkomst mitt i rutten.
        val types = route["legs"]!!.jsonArray.flatMap { leg -> leg.jsonObject["steps"]!!.jsonArray.map { it.jsonObject["maneuver"]!!.jsonObject["type"]!!.jsonPrimitive.content } }
        assertEquals(1, types.count { it == "arrive" })
        assertEquals("arrive", types.last())
    }

    @Test fun `cykel genom punkter med via`() {
        val text = svar("rutt-cykel-stigar.json") ?: return
        dump("", "valhalla-cykel.json", EgenRutt.assemble(EgenRutt.matchParts(text), Profil.CYKEL))
        assertTrue(Linjer.lengthMeters(EgenRutt.geometry(text)) > 1000)
    }
}
