package se.pundaren.guide.kartlager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

class OfflineGrindTest {
    private val katalog = Katalog.parse(File(System.getProperty("guide.repoRoot") ?: "../..").resolve("data/kartlager/katalog.json").readText())
    private val orsa = Omrade(14.603654, 61.111134, 14.640853, 61.129101)
    private val idag = LocalDate.of(2026, 12, 1)
    private val proxy = "https://mimer.example.ts.net"

    private fun nekad(b: Grindbesked, del: String) {
        assertTrue("väntade nekad: $b", b is Grindbesked.Nekad)
        assertTrue((b as Grindbesked.Nekad).skal, b.skal.contains(del))
    }

    @Test fun `tillåtna lager släpps igenom`() {
        assertEquals(Grindbesked.Tillaten, OfflineGrind.prova(Nedladdningsplan(katalog.lager("sgu-jordarter")!!, null, orsa, 10..16), idag, null))
        assertEquals(Grindbesked.Tillaten, OfflineGrind.prova(Nedladdningsplan(katalog.lager("lm-topowebb")!!, null, orsa, 10..15), idag, proxy))
        assertEquals(Grindbesked.Tillaten, OfflineGrind.prova(Nedladdningsplan(katalog.lager("lm-historiska-ortofoton")!!, "1960", orsa, 12..17), idag, proxy))
    }

    @Test fun `förbjudna och overifierade lager nekas`() {
        nekad(OfflineGrind.prova(Nedladdningsplan(katalog.lager("osm-standard")!!, null, orsa, 10..12), idag, null), "inte tillåten")
        nekad(OfflineGrind.prova(Nedladdningsplan(katalog.lager("opentopomap")!!, null, orsa, 10..12), idag, null), "inte tillåten")
        val overifierad = katalog.lager("sgu-jordarter")!!.let { it.copy(offline = it.offline.copy(status = OfflineStatus.NOT_VERIFIED)) }
        nekad(OfflineGrind.prova(Nedladdningsplan(overifierad, null, orsa, 10..12), idag, null), "inte verifierade")
    }

    @Test fun `terrängkartan nekas efter 2026-12-31`() {
        nekad(OfflineGrind.prova(Nedladdningsplan(katalog.lager("lm-topowebb")!!, null, orsa, 10..15), LocalDate.of(2027, 1, 1), proxy), "upphörde")
    }

    @Test fun `proxy krävs, och bara https`() {
        val l = katalog.lager("lm-topowebb")!!
        nekad(OfflineGrind.prova(Nedladdningsplan(l, null, orsa, 10..15), idag, null), "kartproxyn")
        nekad(OfflineGrind.prova(Nedladdningsplan(l, null, orsa, 10..15), idag, "http://100.80.110.33:8080"), "kartproxyn")
    }

    @Test fun `årtal, zoom och tak`() {
        nekad(OfflineGrind.prova(Nedladdningsplan(katalog.lager("lm-historiska-ortofoton")!!, "1850", orsa, 12..17), idag, proxy), "årtal")
        nekad(OfflineGrind.prova(Nedladdningsplan(katalog.lager("lm-topowebb")!!, null, orsa, 10..16), idag, proxy), "utanför")
        nekad(OfflineGrind.prova(Nedladdningsplan(katalog.lager("sgu-jordarter")!!, null, Omrade.F03, 8..15), idag, null), "för många")
    }

    @Test fun `Mapillary kan aldrig laddas ner`() {
        nekad(OfflineGrind.prova(Nedladdningsplan(katalog.lager("mapillary")!!, null, orsa, 12..14), idag, proxy), "vektorlager")
    }
}
