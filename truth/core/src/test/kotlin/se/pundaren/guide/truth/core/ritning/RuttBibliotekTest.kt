package se.pundaren.guide.truth.core.ritning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import se.pundaren.guide.truth.api.GeoPoint
import java.io.File
import java.time.Instant

class RuttBibliotekTest {
    @get:Rule val tmp = TemporaryFolder()

    private var now = Instant.parse("2026-12-01T10:00:00Z")
    private var ids = 0
    private fun lib(file: File) = RuttBibliotek(file, clock = { now }, newId = { "id-${++ids}" })
    private val line = listOf(GeoPoint(61.12, 14.61), GeoPoint(61.13, 14.62))

    @Test fun `spara, byt namn, favorit, radera och läs in igen`() {
        val file = File(tmp.root, "ritning/bibliotek.json")
        val a = lib(file)
        val r = a.add(Slag.RUTT, "  Till sjön  ", Grund.KARTDATA, line, Profil.CYKEL, punkter = line)
        now = now.plusSeconds(60)
        val g = a.add(Slag.GENVAG, "", Grund.EGEN_STIG, line)
        assertEquals("Till sjön", r.namn)
        assertEquals("Genväg", g.namn) // tomt namn får slagets namn
        assertEquals(listOf(g.id, r.id), a.all().map { it.id }) // senast ändrad först
        now = now.plusSeconds(60)
        a.setFavorite(r.id, true)
        assertEquals(r.id, a.all().first().id) // favoriter först
        a.rename(g.id, "Skogsstigen\nbakom ladan")
        a.setActive(g.id, false)

        val b = lib(file)
        assertEquals(2, b.all().size)
        val r2 = b.get(r.id)!!
        assertTrue(r2.favorit)
        assertEquals(Profil.CYKEL, r2.profil)
        assertEquals(line, r2.line())
        assertEquals(line, r2.points())
        assertEquals("Skogsstigen bakom ladan", b.get(g.id)!!.namn)
        assertTrue(b.active(Slag.GENVAG).isEmpty())
        assertTrue(b.delete(g.id))
        assertFalse(b.delete(g.id))
        assertNull(lib(file).get(g.id))
        assertFalse(File(file.parentFile, "bibliotek.json.tmp").exists())
    }

    @Test fun `en trasig fil flyttas undan och raderas inte`() {
        val file = tmp.newFile("bibliotek.json")
        file.writeText("{inte json")
        val a = lib(file)
        assertTrue(a.all().isEmpty())
        val aside = tmp.root.listFiles()!!.single { it.name.startsWith("bibliotek.json.trasig-") }
        assertEquals("{inte json", aside.readText())
        a.add(Slag.UNDVIK, "Grusvägen", Grund.EGEN_RITAD, line)
        assertEquals(1, lib(file).all().size)
    }

    @Test fun `koder fram och tillbaka och avvisar okänd version`() {
        val post = SparadPost("x", Slag.FOREDRA, "Å \"citat\"", Grund.EGEN_RITAD, Profil.BIL, line.map(Punkt::of), emptyList(), true, false, "a", "b")
        assertEquals(listOf(post), RuttBibliotek.decode(RuttBibliotek.encode(listOf(post))))
        try { RuttBibliotek.decode("""{"version":99,"poster":[]}"""); throw AssertionError("borde ha kastat") } catch (_: IllegalArgumentException) {}
    }
}
