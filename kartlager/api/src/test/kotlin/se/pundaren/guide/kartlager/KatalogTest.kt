package se.pundaren.guide.kartlager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.time.LocalDate

class KatalogTest {
    private val root = File(System.getProperty("guide.repoRoot") ?: "../..")
    private val text = root.resolve("data/kartlager/katalog.json").readText()
    private val katalog = Katalog.parse(text)

    @Test fun `katalogen i repot läses och varje lager har licens, källa och upphov`() {
        assertTrue(katalog.lager.size >= 10)
        for (l in katalog.lager) {
            assertTrue("${l.id} licenskälla", l.licens.kalla.startsWith("https://"))
            assertTrue("${l.id} offlinekälla", l.offline.kalla.startsWith("https://"))
            assertTrue("${l.id} upphov", l.upphov.isNotBlank())
            assertEquals("${l.id} verifierad", Verifieringsstatus.ACCEPT, l.verifiering.status)
        }
    }

    @Test fun `ingen nyckel, ingen token och ingen Google-tjänst i katalogen`() {
        val lower = text.lowercase()
        for (ord in listOf("apikey", "api_key", "access_token", "bearer", "authorization", "google", "gstatic")) {
            assertFalse("katalogen innehåller $ord", lower.contains(ord))
        }
        val env = System.getenv("LANTMATERIET_API_KEY")
        if (!env.isNullOrBlank()) env.split(Regex("\\s+")).filter { it.length > 8 }.forEach { assertFalse(text.contains(it)) }
    }

    @Test fun `Lantmäteriets lager går alltid via proxyn och aldrig direkt mot Lantmäteriet`() {
        val lm = katalog.lager.filter { it.utgivare == "Lantmäteriet" }
        assertEquals(3, lm.size)
        for (l in lm) {
            assertTrue(l.id, l.kraverProxy)
            assertTrue(l.id, l.mall!!.startsWith("{proxy}/"))
            assertFalse(l.id, l.mall!!.contains("lantmateriet.se"))
            assertNotNull(Adresser.mapLibreMall(l, "https://mimer.example.ts.net", null))
            assertEquals(null, Adresser.mapLibreMall(l, null, null))
            assertEquals(null, Adresser.mapLibreMall(l, "http://100.80.1.1:8080", null))
        }
    }

    @Test fun `OSM och OpenTopoMap får inte laddas ner, terrängkartan upphör 2026-12-31`() {
        assertEquals(OfflineStatus.FORBJUDEN, katalog.lager("osm-standard")!!.offline.status)
        assertEquals(OfflineStatus.FORBJUDEN, katalog.lager("opentopomap")!!.offline.status)
        val topo = katalog.lager("lm-topowebb")!!
        assertEquals(LocalDate.of(2026, 12, 31), topo.giltigTill)
        assertFalse(topo.upphort(LocalDate.of(2026, 12, 31)))
        assertTrue(topo.upphort(LocalDate.of(2027, 1, 1)))
    }

    @Test fun `historiska flygbilder har årtal och årtalet hamnar i adressen`() {
        val h = katalog.lager("lm-historiska-ortofoton")!!
        assertTrue(h.harArval)
        assertEquals(Bildtyp.JPEG, h.bildtyp)
        val m = Adresser.mapLibreMall(h, "https://mimer.example.ts.net/", "1975")!!
        assertEquals("https://mimer.example.ts.net/lm/historiska/OI.Histortho_75/{z}/{x}/{y}.jpg", m)
    }

    @Test fun `wms-lager får en 3857-mall med bbox-platshållare`() {
        val m = Adresser.mapLibreMall(katalog.lager("nv-skyddade-omraden")!!, null, null)!!
        assertTrue(m.startsWith("https://geodata.naturvardsverket.se/naturvardsregistret/wms?"))
        assertTrue(m.contains("srs=EPSG:3857"))
        assertTrue(m.contains("bbox={bbox-epsg-3857}"))
        assertTrue(m.contains("format=image%2Fpng"))
    }

    private fun fel(json: String, del: String) {
        try { Katalog.parse(json); fail("borde ha nekats: $del") } catch (e: Katalogfel) {
            assertTrue("${e.message} innehåller $del", e.message!!.contains(del))
        }
    }

    private fun ettLager(f: (String) -> String): String {
        val l = """{"id":"t","titel":"T","utgivare":"U","grupp":"overlagg","typ":"xyz","mall":"https://ex.se/{z}/{x}/{y}.png","kraverProxy":false,
            "zoom":[0,10],"snittBytePerRuta":1,"upphov":"© U","licens":{"namn":"CC0","url":"https://l","kalla":"https://k"},
            "offline":{"status":"TILLATEN","grund":"g","kalla":"https://k"},"verifiering":{"status":"ACCEPT","http":200,"datum":"d","metod":"m"}}"""
        return """{"version":1,"verifierad":"d","lager":[${f(l)}]}"""
    }

    @Test fun `trasiga kataloger nekas med lagrets id`() {
        Katalog.parse(ettLager { it })
        fel(ettLager { it.replace(""""licens":{"namn":"CC0","url":"https://l","kalla":"https://k"},""", "") }, "licens saknas")
        fel(ettLager { it.replace("https://ex.se", "http://ex.se") }, "https")
        fel(ettLager { it.replace(""""kraverProxy":false""", """"kraverProxy":true""") }, "kraverProxy")
        fel(ettLager { it.replace("TILLATEN", "KANSKE") }, "offlinestatus")
        fel(ettLager { it.replace("{y}.png", "{y}/{ar}.png") }, "{ar}")
        fel(ettLager { it.replace(""""zoom":[0,10]""", """"zoom":[10,2]""") }, "zoom")
        fel(ettLager { it.replace(""""upphov":"© U"""", """"upphov":"""""") }, "upphov")
        fel(ettLager { it.replace(""""kalla":"https://k"},"verifiering""", """"kalla":"ftp://k"},"verifiering""") }, "")
        fel("""{"version":2,"lager":[]}""", "version")
        fel(ettLager { "$it,$it" }, "dubbla")
    }

    @Test fun `Mapillary är ett vektorlager via proxyn, bara online, med visare och utan nyckel`() {
        val m = katalog.lager("mapillary")!!
        assertEquals(Lagertyp.VEKTOR, m.typ)
        assertEquals(Gatubilder.MAPILLARY, m.visare)
        assertTrue(m.kraverProxy)
        assertFalse(m.mall!!.contains("mapillary.com"))
        assertEquals("https://mimer.example.ts.net/mly/tiles/{z}/{x}/{y}.mvt", Adresser.mapLibreMall(m, "https://mimer.example.ts.net/", null))
        assertEquals(null, Adresser.mapLibreMall(m, null, null))
        assertFalse(m.offline.status == OfflineStatus.TILLATEN)
        assertTrue(m.upphov.contains("Mapillary") && m.upphov.contains("CC BY-SA 4.0"))
        val env = System.getenv("MAPILLARY_TOKEN")
        if (!env.isNullOrBlank()) assertFalse(text.contains(env))
    }

    @Test fun `vektorlager får aldrig vara tillåtna offline och måste ha en känd visare`() {
        fun lager(offline: String, visare: String?) = """{"version":1,"verifierad":"2026-12-01","lager":[{"id":"v","titel":"V","utgivare":"U","grupp":"overlagg",
            "typ":"vektor","mall":"{proxy}/v/{z}/{x}/{y}.mvt","kraverProxy":true,"zoom":[0,14],"snittBytePerRuta":1,"upphov":"U",
            ${visare?.let { "\"visare\":\"$it\"," } ?: ""}
            "licens":{"namn":"L","url":"https://x","kalla":"https://x"},"offline":{"status":"$offline","grund":"g","kalla":"https://x"},
            "verifiering":{"status":"ACCEPT","http":200,"datum":"2026-12-01","metod":"m"}}]}"""
        assertEquals(Lagertyp.VEKTOR, Katalog.parse(lager("NOT_VERIFIED", "mapillary")).lager.single().typ)
        for ((offline, visare) in listOf("TILLATEN" to "mapillary", "NOT_VERIFIED" to null, "FORBJUDEN" to "okand")) {
            try {
                Katalog.parse(lager(offline, visare)); fail("$offline/$visare borde vägras")
            } catch (e: Katalogfel) {
                assertTrue(e.message!!, e.message!!.startsWith("v:"))
            }
        }
    }
}
