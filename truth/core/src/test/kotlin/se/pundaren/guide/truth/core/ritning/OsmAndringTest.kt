package se.pundaren.guide.truth.core.ritning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OsmAndringTest {
    @Test fun `egen gångväg blir osmChange med negativa id och källa`() {
        val post = SparadPost("1", Slag.GENVAG, "Bakom <ladan>", Grund.EGEN_STIG, Profil.GANG,
            listOf(Punkt(61.12, 14.61), Punkt(61.121, 14.611), Punkt(61.122, 14.613)), skapadUtc = "2026-12-01T10:00:00Z", andradUtc = "x")
        val xml = OsmAndring.write(listOf(post to OsmAndring.Vagtyp.STIG))
        assertTrue(xml.startsWith("<?xml"))
        assertTrue(xml.contains("<osmChange version=\"0.6\""))
        assertEquals(3, Regex("<node id=\"-\\d+\"").findAll(xml).count())
        assertEquals(1, Regex("<way id=\"-4\"").findAll(xml).count())
        assertTrue(xml.contains("k=\"highway\" v=\"path\""))
        assertTrue(xml.contains("k=\"source\" v=\"survey\""))
        assertTrue(xml.contains("Bakom &lt;ladan&gt;"))
        // Ingen tid och inget annat som pekar ut personen.
        assertFalse(xml.contains("2026"))
        assertFalse(xml.contains("user="))
    }
}
