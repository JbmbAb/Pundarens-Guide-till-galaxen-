package se.pundaren.guide.truth.core.ritning

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import se.pundaren.guide.truth.api.GeoPoint
import se.pundaren.guide.truth.core.geo.Geo

class FragorTest {
    private val a = GeoPoint(61.12, 14.61)
    private val b = Geo.destination(a, 90.0, 2000.0)
    private fun post(slag: Slag, namn: String, vararg pts: GeoPoint) =
        SparadPost(namn, slag, namn, Grund.EGEN_RITAD, Profil.GANG, pts.map(Punkt::of), skapadUtc = "", andradUtc = "")

    @Test fun `rutt genom punkter med svenska besked`() {
        val mid = Geo.destination(a, 90.0, 1000.0)
        val q = Fragor.route(listOf(a, mid, b), Profil.CYKEL)
        val o = Json.parseToJsonElement(q.json).jsonObject
        assertEquals("bicycle", o["costing"]!!.jsonPrimitive.content)
        assertEquals("osrm", o["format"]!!.jsonPrimitive.content)
        assertEquals("sv-SE", o["language"]!!.jsonPrimitive.content)
        assertEquals(listOf("break", "via", "break"), o["locations"]!!.jsonArray.map { it.jsonObject["type"]!!.jsonPrimitive.content })
        assertNull(o["exclude_polygons"])
    }

    @Test fun `undvik blir korridorer, utom där en punkt ligger i markeringen`() {
        val crossing = Geo.destination(a, 90.0, 1000.0)
        val road = post(Slag.UNDVIK, "Bron", Geo.destination(crossing, 0.0, 100.0), Geo.destination(crossing, 180.0, 100.0))
        val atStart = post(Slag.UNDVIK, "Gården", Geo.destination(a, 0.0, 5.0), Geo.destination(a, 180.0, 5.0))
        val point = post(Slag.UNDVIK, "Bommen", Geo.destination(a, 90.0, 1500.0))
        val q = Fragor.route(listOf(a, b), Profil.GANG, Fragor.Hansyn(undvik = listOf(road, atStart, point)))
        val o = Json.parseToJsonElement(q.json).jsonObject
        val rings = o["exclude_polygons"]!!.jsonArray
        assertEquals(1, rings.size)
        assertEquals(5, rings[0].jsonArray.size)
        assertEquals(1, o["exclude_locations"]!!.jsonArray.size)
        assertTrue(q.notes.any { it.contains("Gården") && it.contains("användes inte") })
        assertTrue(q.notes.any { it == "Undviker \"Bron\"" })
    }

    @Test fun `för långa undvik-markeringar hoppas över och redovisas`() {
        val long = post(Slag.UNDVIK, "Lång", Geo.destination(a, 0.0, 500.0), Geo.destination(Geo.destination(a, 0.0, 500.0), 90.0, 6000.0))
        val (polys, _) = Fragor.exclusions(listOf(a, b), listOf(long), ArrayList())
        assertTrue(polys.isEmpty())
    }

    @Test fun `föredra leds förbi när den ligger nära vägen, annars inte`() {
        val near = post(Slag.FOREDRA, "Strandstigen", Geo.destination(Geo.destination(a, 90.0, 1400.0), 0.0, 100.0), Geo.destination(Geo.destination(a, 90.0, 600.0), 0.0, 100.0))
        val far = post(Slag.FOREDRA, "Fjället", Geo.destination(a, 0.0, 5000.0), Geo.destination(a, 0.0, 6000.0))
        val notes = ArrayList<String>()
        val locs = Fragor.withPreferences(listOf(a, b), listOf(near, far), notes)
        assertEquals(listOf("break", "through", "through", "break"), locs.map { it.type })
        // Rätt håll: markeringen ritades österifrån men passeras västerifrån.
        assertTrue(Geo.distanceMeters(a, locs[1].point) < Geo.distanceMeters(a, locs[2].point))
        assertEquals(listOf("Föredrar \"Strandstigen\""), notes)
    }

    @Test fun `kartmatchning med begränsat antal punkter`() {
        val line = (0..5000 step 2).map { Geo.destination(Geo.destination(a, 90.0, it.toDouble()), 0.0, if (it % 4 == 0) 3.0 else -3.0) }
        val o = Json.parseToJsonElement(Fragor.trace(line, Profil.GANG, 20.0)).jsonObject
        assertEquals("map_snap", o["shape_match"]!!.jsonPrimitive.content)
        assertTrue(o["shape"]!!.jsonArray.size <= Fragor.MAX_TRACE_POINTS)
        assertEquals("pedestrian", o["costing"]!!.jsonPrimitive.content)
    }
}
