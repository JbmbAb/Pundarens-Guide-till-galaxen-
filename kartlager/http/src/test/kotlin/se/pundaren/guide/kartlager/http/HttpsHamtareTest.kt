package se.pundaren.guide.kartlager.http

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import se.pundaren.guide.kartlager.Hamtsvar
import se.pundaren.guide.kartlager.Textsvar

class HttpsHamtareTest {
    @Test fun `http och andra scheman nekas utan att något hämtas`() {
        val h = HttpsHamtare("PundarensGuide/0.8 (privat app)")
        for (a in listOf("http://tile.openstreetmap.org/1/0/0.png", "ftp://download-opendata.lantmateriet.se/", "file:///etc/passwd")) {
            assertEquals(Hamtsvar.Fel("bara https tillåts", forsokIgen = false), h.hamta(a))
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun `bibliotekets standard-User-Agent godtas inte`() { HttpsHamtare("Java/17") }

    @Test fun `text hämtas bara över https`() {
        val h = HttpsHamtare("PundarensGuide/test")
        for (a in listOf("http://mimer.example/mly/nara?lat=1&lon=1", "ftp://x/y", "file:///etc/passwd")) {
            assertTrue(a, h.hamtaText(a) is se.pundaren.guide.kartlager.Textsvar.Fel)
        }
    }

    @Test
    fun bearerTokenSkickasAldrigOverHttpOchSynsInteIFel() {
        val h = HttpsHamtare("PundarensGuide-test/1.0")
        val svar = h.hamtaText("http://127.0.0.1:18443/api/map/display/layers", bearerToken = "HEMLIG-TOKEN-123")
        assertTrue(svar is Textsvar.Fel)
        assertTrue((svar as Textsvar.Fel).skal.contains("https"))
        assertTrue(!svar.skal.contains("HEMLIG-TOKEN-123"))
    }
}
