package se.pundaren.guide.truth.core.ritning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import se.pundaren.guide.truth.api.GeoPoint
import se.pundaren.guide.truth.core.geo.Geo

class LinjerTest {
    private val orsa = GeoPoint(61.1206, 14.6153)

    /** En rak linje österut med en punkt var tionde meter och lite darr i sidled. */
    private fun shakyLine(meters: Int, wobble: Double): List<GeoPoint> = (0..meters step 10).map { m ->
        val p = Geo.destination(orsa, 90.0, m.toDouble())
        Geo.destination(p, 0.0, if ((m / 10) % 2 == 0) wobble else -wobble)
    }

    @Test fun `polylinje sex decimaler fram och tillbaka`() {
        val line = listOf(GeoPoint(61.120601, 14.615302), GeoPoint(61.121, 14.62), GeoPoint(-33.9, 151.2), GeoPoint(0.0, -0.000001))
        val back = Polyline6.decode(Polyline6.encode(line))
        assertEquals(line.size, back.size)
        line.zip(back).forEach { (a, b) -> assertEquals(a.lat, b.lat, 1e-6); assertEquals(a.lon, b.lon, 1e-6) }
    }

    @Test fun `polylinje stämmer med Valhallas kända exempel`() {
        // Googles referensexempel, med sex decimaler (värdena ×10).
        val line = listOf(GeoPoint(3.85, -12.02), GeoPoint(4.07, -12.095), GeoPoint(4.3252, -12.6453))
        assertEquals(line, Polyline6.decode(Polyline6.encode(line)))
        assertEquals("_izlhA~rlgdF_{geC~ywl@_kwzCn`{nI", Polyline6.encode(listOf(GeoPoint(38.5, -120.2), GeoPoint(40.7, -120.95), GeoPoint(43.252, -126.453))))
    }

    @Test fun `förenkling tar bort darr men behåller ändarna`() {
        val line = shakyLine(1000, 1.0)
        val simple = Linjer.simplify(line, 3.0)
        assertEquals(2, simple.size)
        assertEquals(line.first(), simple.first())
        assertEquals(line.last(), simple.last())
    }

    @Test fun `förenkling behåller en tydlig sväng`() {
        val east = (0..200 step 10).map { Geo.destination(orsa, 90.0, it.toDouble()) }
        val corner = east.last()
        val north = (10..200 step 10).map { Geo.destination(corner, 0.0, it.toDouble()) }
        val simple = Linjer.simplify(east + north, 3.0)
        assertEquals(3, simple.size)
        assertTrue(Geo.distanceMeters(simple[1], corner) < 0.5)
    }

    @Test fun `förenkling till högsta antal punkter`() {
        val line = shakyLine(5000, 4.0)
        assertTrue(Linjer.simplifyToMax(line, 50).size <= 50)
    }

    @Test fun `längd och närmaste punkt`() {
        val line = listOf(orsa, Geo.destination(orsa, 90.0, 1000.0))
        assertEquals(1000.0, Linjer.lengthMeters(line), 0.5)
        val off = Geo.destination(Geo.destination(orsa, 90.0, 400.0), 0.0, 30.0)
        val n = Linjer.nearest(line, off)!!
        assertEquals(30.0, n.distanceMeters, 0.5)
        assertEquals(400.0, n.along, 1.0)
        assertEquals(0, n.segment)
    }

    @Test fun `korridoren täcker linjen och är slutna ringar`() {
        val line = listOf(orsa, Geo.destination(orsa, 90.0, 300.0), Geo.destination(Geo.destination(orsa, 90.0, 300.0), 0.0, 200.0))
        val rings = Linjer.corridor(line, 15.0)
        assertEquals(2, rings.size)
        rings.forEach { r -> assertEquals(5, r.size); assertEquals(r.first(), r.last()) }
        // Första rektangeln: 300 m + 2×15 lång, 30 m bred.
        assertEquals(2 * (330.0 + 30.0), Linjer.lengthMeters(rings[0]), 1.0)
        assertEquals(1, Linjer.corridor(listOf(orsa), 15.0).size)
    }

    @Test fun `kursändring positiv åt höger`() {
        val a = orsa
        val b = Geo.destination(a, 0.0, 100.0)
        assertEquals(90.0, Linjer.turnDegrees(a, b, Geo.destination(b, 90.0, 100.0)), 0.5)
        assertEquals(-90.0, Linjer.turnDegrees(a, b, Geo.destination(b, 270.0, 100.0)), 0.5)
    }

    @Test fun `hopfogning tar bort skarvpunkten`() {
        val a = listOf(orsa, Geo.destination(orsa, 90.0, 100.0))
        val b = listOf(Geo.destination(orsa, 90.0, 100.3), Geo.destination(orsa, 90.0, 200.0))
        assertEquals(3, Linjer.join(listOf(a, b)).size)
    }
}
