package se.pundaren.guide.kartlager.http

import org.junit.Assert.assertEquals
import org.junit.Test
import se.pundaren.guide.kartlager.Hamtsvar

class HttpsHamtareTest {
    @Test fun `http och andra scheman nekas utan att något hämtas`() {
        val h = HttpsHamtare("PundarensGuide/0.8 (privat app)")
        for (a in listOf("http://tile.openstreetmap.org/1/0/0.png", "ftp://download-opendata.lantmateriet.se/", "file:///etc/passwd")) {
            assertEquals(Hamtsvar.Fel("bara https tillåts", forsokIgen = false), h.hamta(a))
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun `bibliotekets standard-User-Agent godtas inte`() { HttpsHamtare("Java/17") }
}
