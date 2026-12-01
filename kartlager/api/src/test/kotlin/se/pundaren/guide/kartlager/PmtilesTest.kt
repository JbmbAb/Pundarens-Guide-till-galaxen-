package se.pundaren.guide.kartlager

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PmtilesTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `tile id enligt specifikationen`() {
        assertEquals(0, Pmtiles.tileId(0, 0, 0))
        assertEquals(1, Pmtiles.tileId(1, 0, 0))
        assertEquals(2, Pmtiles.tileId(1, 0, 1))
        assertEquals(3, Pmtiles.tileId(1, 1, 1))
        assertEquals(4, Pmtiles.tileId(1, 1, 0))
        assertEquals(5, Pmtiles.tileId(2, 0, 0))
        // Specifikationens exempel: z12 x3423 y1763 -> 19078479.
        assertEquals(19078479, Pmtiles.tileId(12, 3423, 1763))
    }

    @Test fun `skriv och läs tillbaka, lika rutor lagras en gång`() {
        val orsa = Omrade(14.603654, 61.111134, 14.640853, 61.129101)
        val fil = tmp.root.resolve("t.pmtiles")
        val tom = byteArrayOf(1, 2, 3)
        PmtilesSkrivare(fil, Bildtyp.PNG).use { w ->
            for (r in Rutor.rutor(orsa, 10..15)) w.lagg(r, if (r.z < 14) tom else "${r.z}/${r.x}/${r.y}".encodeToByteArray())
            w.avsluta(orsa, """{"attribution":"© test"}""")
        }
        val l = PmtilesLasare(fil)
        val h = l.huvud()
        assertEquals(10, h.minZoom); assertEquals(15, h.maxZoom); assertEquals(2, h.tileType)
        assertEquals(Rutor.antal(orsa, 10..15), h.adresserade)
        assertEquals(1 + Rutor.antal(orsa, 14..15), h.innehall)
        assertTrue(h.metadata.contains("© test"))
        for (r in Rutor.rutor(orsa, 10..15)) {
            assertArrayEquals(if (r.z < 14) tom else "${r.z}/${r.x}/${r.y}".encodeToByteArray(), l.ruta(r.z, r.x, r.y))
        }
        assertNull(l.ruta(5, 0, 0))
        assertTrue(!tmp.root.resolve("t.pmtiles.rutor.tmp").exists())
    }

    @Test fun `stora arkiv får bladkataloger och går ändå att läsa`() {
        val omr = Omrade(13.0, 60.8, 16.0, 62.0)
        val zoom = 10..14
        assertTrue(Rutor.antal(omr, zoom) > 10_000)
        val fil = tmp.root.resolve("stor.pmtiles")
        PmtilesSkrivare(fil, Bildtyp.JPEG).use { w ->
            for (r in Rutor.rutor(omr, zoom)) w.lagg(r, "${r.z}/${r.x}/${r.y}".encodeToByteArray())
            w.avsluta(omr, "{}")
        }
        val l = PmtilesLasare(fil)
        for (r in Rutor.rutor(omr, zoom).filterIndexed { i, _ -> i % 97 == 0 }) {
            assertArrayEquals("${r.z}/${r.x}/${r.y}".encodeToByteArray(), l.ruta(r.z, r.x, r.y))
        }
    }
}
