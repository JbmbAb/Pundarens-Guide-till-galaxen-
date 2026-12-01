package se.pundaren.guide.kartlager

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate

class NedladdningTest {
    @get:Rule val tmp = TemporaryFolder()
    private val katalog = Katalog.parse(File(System.getProperty("guide.repoRoot") ?: "../..").resolve("data/kartlager/katalog.json").readText())
    private val orsa = Omrade(14.603654, 61.111134, 14.640853, 61.129101)
    private val idag = LocalDate.of(2026, 12, 1)
    private val proxy = "https://mimer.example.ts.net"

    @Test fun `ett tillåtet lager laddas ner till en läsbar fil via proxyn`() {
        val adresser = mutableListOf<String>()
        val n = Nedladdning({ a -> adresser += a; Hamtsvar.Bild(a.encodeToByteArray()) }, pausMs = 0)
        val ut = tmp.root.resolve("topo.pmtiles")
        val r = n.kor(Nedladdningsplan(katalog.lager("lm-topowebb")!!, null, orsa, 13..15), proxy, idag, ut)
        assertTrue(r.toString(), r is Nedladdningsresultat.Klar)
        assertEquals(33, (r as Nedladdningsresultat.Klar).rutor)
        assertTrue(adresser.all { it.startsWith("$proxy/lm/topowebb/") })
        assertArrayEquals("$proxy/lm/topowebb/14/8857/4654.png".encodeToByteArray(), PmtilesLasare(ut).ruta(14, 8857, 4654))
        assertTrue(PmtilesLasare(ut).huvud().metadata.contains("© Lantmäteriet"))
    }

    @Test fun `förbjudet lager hämtar ingenting`() {
        var anrop = 0
        val r = Nedladdning({ anrop++; Hamtsvar.Bild(byteArrayOf()) }, pausMs = 0)
            .kor(Nedladdningsplan(katalog.lager("osm-standard")!!, null, orsa, 12..14), null, idag, tmp.root.resolve("osm.pmtiles"))
        assertTrue(r is Nedladdningsresultat.Nekad)
        assertEquals(0, anrop)
        assertFalse(tmp.root.resolve("osm.pmtiles").exists())
    }

    @Test fun `fel och avbrott lämnar ingen fil, tillfälliga fel försöks igen`() {
        val l = katalog.lager("sgu-jordarter")!!
        var anrop = 0
        val r1 = Nedladdning({ anrop++; if (anrop == 1) Hamtsvar.Fel("HTTP 503", true) else if (anrop < 5) Hamtsvar.Bild(byteArrayOf(9)) else Hamtsvar.Fel("HTTP 404", false) }, pausMs = 0, sov = {})
            .kor(Nedladdningsplan(l, null, orsa, 12..15), null, idag, tmp.root.resolve("a.pmtiles"))
        assertTrue(r1.toString(), r1 is Nedladdningsresultat.Misslyckad)
        assertFalse(tmp.root.resolve("a.pmtiles").exists())
        var k = 0
        val r2 = Nedladdning({ Hamtsvar.Bild(byteArrayOf(1)) }, pausMs = 0)
            .kor(Nedladdningsplan(l, null, orsa, 12..15), null, idag, tmp.root.resolve("b.pmtiles"), avbruten = { ++k > 3 })
        assertEquals(Nedladdningsresultat.Avbruten, r2)
        assertFalse(tmp.root.resolve("b.pmtiles").exists())
        assertTrue(tmp.root.listFiles()!!.none { it.name.endsWith(".tmp") || it.name.endsWith(".delvis") })
    }
}
