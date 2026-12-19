package se.pundaren.guide.kartlager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MimerKartApiTest {
    @Test
    fun rutMallKraverHttpsOchTillatenApiTilesVag() {
        assertEquals(
            "https://mimer.tail20d3ce.ts.net/api/tiles/sgu/jordarter/{z}/{x}/{y}.pbf",
            MimerKartApi.rutMall("https://mimer.tail20d3ce.ts.net/", "/api/tiles/sgu/jordarter/{z}/{x}/{y}.pbf"),
        )
        assertNull(MimerKartApi.rutMall("http://127.0.0.1:55435", "/api/tiles/sgu/jordarter/{z}/{x}/{y}.pbf"))
        assertNull(MimerKartApi.rutMall("https://mimer.tail20d3ce.ts.net", "/postgis/tiles/public.vagar/{z}/{x}/{y}.mvt"))
        assertNull(MimerKartApi.rutMall("https://mimer.tail20d3ce.ts.net", "/api/tiles/../secret/{z}/{x}/{y}.pbf"))
    }

    @Test
    fun visningsrattArFailClosed() {
        assertEquals(VisningsrattStatus.FASTSTALLD, MimerKartApi.tolkaVisningsratt("ESTABLISHED"))
        assertEquals(VisningsrattStatus.EJ_FASTSTALLD, MimerKartApi.tolkaVisningsratt("DISPLAY_RIGHTS_NOT_ESTABLISHED"))
        assertEquals(VisningsrattStatus.EJ_TOLKBAR, MimerKartApi.tolkaVisningsratt("DISPLAY_RIGHTS_UNRESOLVED"))
        assertEquals(VisningsrattStatus.OKAND, MimerKartApi.tolkaVisningsratt(null))
        assertEquals(VisningsrattStatus.OKAND, MimerKartApi.tolkaVisningsratt("SOMETHING_ELSE"))

        for (lager in MimerKartApi.KANDA_LAGER) {
            assertFalse("Lager ${lager.id} måste starta fail-closed", lager.farVisas())
        }
        val godkant = MimerKartApi.KANDA_LAGER.first().copy(visningsratt = VisningsrattStatus.FASTSTALLD)
        assertTrue(godkant.farVisas())
    }
}
