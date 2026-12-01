package se.pundaren.guide.kartlager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class GatubilderTest {
    private val proxy = "https://mimer.example.ts.net/"
    private val bild = """{"id":"1901193303716366","lat":61.1201,"lon":14.615,"tagen":"2024-07-30T10:21:32Z","fotograf":"bruno360",
        "sekvens":"JdBYhxcUyWvf23Hg0QzT6j","kompass":91.5,"sida":"https://www.mapillary.com/app/?pKey=1901193303716366","licens":"CC BY-SA 4.0"}"""

    @Test fun `adresserna går bara till proxyn och bara med giltiga värden`() {
        assertEquals("https://mimer.example.ts.net/mly/nara?lat=61.120000&lon=14.615000", Gatubilder.naraAdress(proxy, 61.12, 14.615))
        assertEquals("https://mimer.example.ts.net/mly/bild/123", Gatubilder.bildAdress(proxy, "123"))
        assertEquals("https://mimer.example.ts.net/mly/bild/123.jpg", Gatubilder.bildfilAdress(proxy, "123"))
        assertEquals("https://mimer.example.ts.net/mly/sekvens/Ab_c-1", Gatubilder.sekvensAdress(proxy, "Ab_c-1"))
        assertNull(Gatubilder.naraAdress("http://mimer:8787", 61.0, 14.0))
        assertNull(Gatubilder.naraAdress(proxy, 89.0, 14.0))
        assertNull(Gatubilder.naraAdress(proxy, Double.NaN, 14.0))
        assertNull(Gatubilder.bildAdress(proxy, "12/../x"))
        assertNull(Gatubilder.sekvensAdress(proxy, "a?b"))
    }

    @Test fun `en bild läses med fotograf, licens och länk, och upphovet visar alla tre`() {
        val b = Gatubilder.bild(bild)
        assertEquals("1901193303716366", b.id)
        assertEquals("JdBYhxcUyWvf23Hg0QzT6j", b.sekvens)
        assertEquals("Foto: bruno360, 2024-07-30 · CC BY-SA 4.0 · Mapillary", b.upphov)
        assertEquals(b, Gatubilder.nara("""{"bild":$bild}"""))
        assertNull(Gatubilder.nara("""{"bild":null}"""))
    }

    @Test fun `utan fotograf, licens eller länk till Mapillary visas ingen bild`() {
        for (bort in listOf("fotograf", "licens", "sida", "id", "lat")) {
            val text = bild.replace(Regex("\"$bort\":(\"[^\"]*\"|[0-9.]+),?"), "")
            try {
                Gatubilder.bild(text); fail("utan $bort borde vägras")
            } catch (e: Gatubildsfel) {
                assertTrue(e.message!!, e.message!!.isNotBlank())
            }
        }
        try {
            Gatubilder.bild(bild.replace("https://www.mapillary.com/app/", "https://annan.example/")); fail("fel länk borde vägras")
        } catch (_: Gatubildsfel) {}
        try {
            Gatubilder.bild("inte json"); fail()
        } catch (_: Gatubildsfel) {}
    }

    @Test fun `sekvensen ger föregående och nästa, och ogiltiga id tas bort`() {
        val s = Gatubilder.sekvens("""{"sekvens":"S","bilder":["1","2","x;y","3"]}""")
        assertEquals(listOf("1", "2", "3"), s)
        assertEquals("1", Gatubilder.granne(s, "2", -1))
        assertEquals("3", Gatubilder.granne(s, "2", 1))
        assertNull(Gatubilder.granne(s, "1", -1))
        assertNull(Gatubilder.granne(s, "3", 1))
        assertNull(Gatubilder.granne(s, "9", 1))
    }
}
