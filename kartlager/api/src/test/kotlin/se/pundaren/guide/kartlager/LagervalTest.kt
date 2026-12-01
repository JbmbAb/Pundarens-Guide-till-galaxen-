package se.pundaren.guide.kartlager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LagervalTest {
    private val katalog = Katalog.parse(File(System.getProperty("guide.repoRoot") ?: "../..").resolve("data/kartlager/katalog.json").readText())

    @Test fun `standard ger allt av, bakgrunder under överlägg`() {
        val s = Lagerlista.standard(katalog)
        assertEquals(katalog.lager.size, s.lista.size)
        assertTrue(s.pa.isEmpty())
        val forstaOverlagg = s.lista.indexOfFirst { katalog.lager(it.id)!!.grupp == Grupp.OVERLAGG }
        assertTrue(s.lista.drop(forstaOverlagg).all { katalog.lager(it.id)!!.grupp == Grupp.OVERLAGG })
        assertEquals("1960", s.valFor("lm-historiska-ortofoton")!!.ar)
    }

    @Test fun `växla, flytta, opacitet och årtal`() {
        var s = Lagerlista.standard(katalog).vaxla("sgu-jordarter", true).opacitet("sgu-jordarter", 1.7f)
        assertEquals(1f, s.valFor("sgu-jordarter")!!.opacitet)
        val i = s.lista.indexOfFirst { it.id == "sgu-jordarter" }
        s = s.flytta("sgu-jordarter", +1)
        assertEquals(i + 1, s.lista.indexOfFirst { it.id == "sgu-jordarter" })
        assertEquals(s, s.flytta(s.lista.last().id, +1))
        s = s.ar(katalog, "lm-historiska-ortofoton", "2002")
        assertEquals("2002", s.valFor("lm-historiska-ortofoton")!!.ar)
        assertEquals(s, s.ar(katalog, "lm-historiska-ortofoton", "1850"))
    }

    @Test fun `sparas och läses tillbaka, okända och farliga värden faller bort`() {
        val s = Lagerlista.standard(katalog).vaxla("raa-lamningar", true).opacitet("raa-lamningar", 0.4f)
            .lage("lm-topowebb", Visningslage.Offline("lm-topowebb-orsa.pmtiles")).flytta("raa-lamningar", -1)
        assertEquals(s, Lagerlista.avkoda(s.kodad(), katalog))
        val trasig = "finns-inte\t1\t1\t\tonline\nlm-topowebb\t1\t0.5\t\toffline:../../etc/passwd\nskräp"
        val l = Lagerlista.avkoda(trasig, katalog)
        assertEquals(katalog.lager.size, l.lista.size)
        assertEquals(Visningslage.Online, l.valFor("lm-topowebb")!!.lage)
        assertEquals("lm-topowebb", l.lista.first().id)
    }
}
