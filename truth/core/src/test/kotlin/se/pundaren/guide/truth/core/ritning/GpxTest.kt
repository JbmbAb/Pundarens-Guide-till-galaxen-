package se.pundaren.guide.truth.core.ritning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import se.pundaren.guide.truth.api.GeoPoint
import java.time.Instant

class GpxTest {
    @Test fun `läser spår, rutt och vägpunkter`() {
        val text = """
            <?xml version="1.0" encoding="UTF-8"?>
            <!-- <trkpt lat="1" lon="1"/> kommentaren ska inte läsas -->
            <gpx version="1.1" creator="någon" xmlns="http://www.topografix.com/GPX/1/1">
              <metadata><name>Orsa runt</name><desc>Prov &amp; test</desc></metadata>
              <wpt lat="61.12" lon="14.61"><name>Start</name></wpt>
              <rte><name>Utritad</name>
                <rtept lat="61.1" lon="14.6"/><rtept lat='61.2' lon='14.7'></rtept>
              </rte>
              <trk><name><![CDATA[Skogs<stigen>]]></name><trkseg>
                <trkpt lat="61.1206" lon="14.6153"><ele>170</ele><time>2026-11-30T10:00:00Z</time></trkpt>
                <trkpt lat="61.1210" lon="14.6160"><time>trasig</time></trkpt>
              </trkseg><trkseg>
                <trkpt lat="61.1220" lon="14.6170"/>
              </trkseg></trk>
            </gpx>
        """.trimIndent()
        val doc = Gpx.parse(text)
        assertEquals("Orsa runt", doc.namn)
        assertEquals("Prov & test", doc.beskrivning)
        assertEquals(listOf("Start" to GeoPoint(61.12, 14.61)), doc.vagpunkter)
        assertEquals(1, doc.rutter.size)
        assertEquals(listOf(GeoPoint(61.1, 14.6), GeoPoint(61.2, 14.7)), doc.rutter[0].punkter)
        assertEquals("Skogs<stigen>", doc.spar[0].namn)
        assertEquals(3, doc.spar[0].punkter.size)
        assertEquals(Instant.parse("2026-11-30T10:00:00Z"), doc.spar[0].tider[0])
        assertNull(doc.spar[0].tider[1])
        assertEquals(doc.spar + doc.rutter, doc.allaLinjer)
    }

    @Test fun `skriver och läser tillbaka samma sak`() {
        val doc = Gpx.Dokument(
            namn = "Min <rutt> & \"så\"",
            beskrivning = "Egen observation",
            rutter = listOf(Gpx.Linje("punkter", listOf(GeoPoint(61.0, 14.0), GeoPoint(61.001, 14.002)))),
            spar = listOf(Gpx.Linje("spår", listOf(GeoPoint(61.1, 14.1), GeoPoint(61.1000001, 14.1000002)), listOf(Instant.parse("2026-12-01T09:00:00Z"), null))),
            vagpunkter = listOf("Hem" to GeoPoint(61.2, 14.2)),
        )
        val back = Gpx.parse(Gpx.write(doc, Instant.parse("2026-12-01T10:00:00Z")))
        assertEquals(doc.namn, back.namn)
        assertEquals(doc.beskrivning, back.beskrivning)
        assertEquals(doc.rutter, back.rutter.map { it.copy(tider = emptyList()) })
        assertEquals(doc.spar[0].punkter, back.spar[0].punkter)
        assertEquals(doc.spar[0].tider, back.spar[0].tider)
        assertEquals(doc.vagpunkter, back.vagpunkter)
    }

    @Test fun `sparad post blir GPX med ursprung och status`() {
        val post = SparadPost("1", Slag.GENVAG, "Stigen", Grund.EGEN_STIG, Profil.GANG, listOf(Punkt(61.0, 14.0), Punkt(61.001, 14.0)), skapadUtc = "x", andradUtc = "x")
        val text = Gpx.fromPost(post)
        assertTrue(text.contains("Egen observation"))
        assertTrue(text.contains("NOT_VERIFIED"))
        assertEquals(post.line(), Gpx.parse(text).spar[0].punkter)
    }

    @Test fun `entiteter och DOCTYPE tolkas inte`() {
        val evil = """<?xml version="1.0"?>
            <!DOCTYPE gpx [ <!ENTITY xxe SYSTEM "file:///etc/passwd"> ]>
            <gpx><trk><name>&xxe;</name><trkseg><trkpt lat="1" lon="2"/><trkpt lat="1.1" lon="2.1"/></trkseg></trk></gpx>"""
        val doc = Gpx.parse(evil)
        assertEquals("&xxe;", doc.spar[0].namn)
    }

    @Test fun `avvisar fel filer`() {
        for (bad in listOf("hej", "<gpx></gpx>", """<gpx><trk><trkseg><trkpt lat="99" lon="2"/></trkseg></trk></gpx>""")) {
            try { Gpx.parse(bad); fail("borde ha avvisat: $bad") } catch (_: Gpx.GpxFel) {}
        }
    }
}
