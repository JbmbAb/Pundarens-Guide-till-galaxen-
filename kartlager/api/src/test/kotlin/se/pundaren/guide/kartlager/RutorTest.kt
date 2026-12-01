package se.pundaren.guide.kartlager

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class RutorTest {
    private val orsa = Omrade(14.603654, 61.111134, 14.640853, 61.129101)

    @Test fun `rutor över Orsa och F-03 stämmer med verkstadens beräkning`() {
        // Samma värden som provhämtningen 2026-11-30 (lantmateriet-prov) och storleksuppskattningen.
        assertEquals(9, Rutor.antal(orsa, 14))
        assertEquals(20, Rutor.antal(orsa, 15))
        assertEquals(8856, Rutor.xFor(orsa.vast, 14))
        assertEquals(4653, Rutor.yFor(orsa.nord, 14))
        assertEquals(2808, Rutor.antal(Omrade.F03, 12))
        assertEquals(43677, Rutor.antal(Omrade.F03, 14))
        assertEquals(Rutor.antal(orsa, 10..15), Rutor.rutor(orsa, 10..15).count().toLong())
    }

    @Test fun `rutans 3857-kanter`() {
        assertArrayEquals(doubleArrayOf(-Rutor.HALV, -Rutor.HALV, Rutor.HALV, Rutor.HALV), Ruta(0, 0, 0).bbox3857(), 1e-6)
        assertArrayEquals(doubleArrayOf(0.0, 0.0, Rutor.HALV, Rutor.HALV), Ruta(1, 1, 0).bbox3857(), 1e-6)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `vänt område nekas`() { Omrade(15.0, 61.0, 14.0, 62.0) }
}
