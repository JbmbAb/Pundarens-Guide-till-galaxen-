package se.pundaren.guide.online

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrafikverketTest {
    private class Canned(private val reply: String) : HttpPort {
        var body: String? = null
        var headers: Map<String, String> = emptyMap()
        var url: String? = null
        override fun get(url: String, headers: Map<String, String>): String = error("ska inte användas")
        override fun post(url: String, headers: Map<String, String>, body: String): String {
            this.url = url; this.headers = headers; this.body = body
            return reply
        }
    }

    @Test fun `händelser läses ur situationens delar, och samma händelse räknas en gång`() {
        val http = Canned(
            """{"RESPONSE":{"RESULT":[{"Situation":[
              {"Id":"S1","Deviation":[
                {"MessageType":"Vägarbete","Header":"Beläggningsarbete","Message":"Ett körfält avstängt.","LocationDescriptor":"E45 mellan Orsa och Mora",
                 "RoadNumber":"E45","SeverityText":"Liten påverkan","Geometry":{"Point":{"WGS84":"POINT (14.58 61.07)"}}},
                {"MessageType":"Vägarbete","Header":"Beläggningsarbete","Message":"Ett körfält avstängt.","LocationDescriptor":"E45 mellan Orsa och Mora"}
              ]},
              {"Id":"S2","Deviation":[{"Message":"Vilt på vägen.","Geometry":{"WGS84":"LINESTRING (14.7 61.2, 14.8 61.3)"}}]}
            ]}]}}""",
        )
        val events = Trafikverket("NYCKEL", http).events(61.12, 14.62, 50_000)
        assertEquals(2, events.size)
        assertEquals(RoadEvent("Vägarbete", "Beläggningsarbete", "Ett körfält avstängt.", "E45 mellan Orsa och Mora", "E45", "Liten påverkan", 61.07, 14.58), events[0])
        assertEquals("Trafikmeddelande", events[1].type)
        assertEquals(61.2, events[1].lat!!, 1e-9)
        assertEquals("https://api.trafikinfo.trafikverket.se/v2/data.json", http.url)
        assertEquals("text/xml", http.headers["Content-Type"])
        val body = http.body!!
        assertTrue("""<LOGIN authenticationkey="NYCKEL"/>""" in body)
        assertTrue("""<QUERY objecttype="Situation" namespace="Road.TrafficInfo" schemaversion="1.6" limit="30">""" in body)
        assertTrue("""<NEAR name="Deviation.Geometry.WGS84" value="14.62000 61.12000" mindistance="0" maxdistance="50000"/>""" in body)
    }

    @Test fun `väglag, vägväder och kameror läses, och det som saknas blir tomt i stället för fel`() {
        val roads = Trafikverket("K", Canned("""{"RESPONSE":{"RESULT":[{"RoadCondition":[
            {"RoadNumber":"Väg 70","LocationText":"Mora - Älvdalen","ConditionText":"Besvärligt (risk för)","Warning":["Halka"],"Cause":["Snöfall"],"Measure":["Saltning"]},
            {"RoadNumber":"Väg 70","LocationText":"Mora - Älvdalen","ConditionText":"Besvärligt (risk för)","Warning":["Halka"],"Cause":["Snöfall"],"Measure":["Saltning"]}
        ]}]}}""")).roadStates(61.0, 14.5, 80_000)
        assertEquals(listOf(RoadState("Väg 70", "Mora - Älvdalen", "Besvärligt (risk för)", listOf("Halka"), listOf("Snöfall"), listOf("Saltning"))), roads)

        val weather = Trafikverket("K", Canned("""{"RESPONSE":{"RESULT":[{"WeatherMeasurepoint":[
            {"Name":"Orsa","Geometry":{"WGS84":"POINT Z (14.62 61.12 170)"},
             "Observation":{"Sample":"2026-11-28T16:40:00+01:00","Air":{"Temperature":{"Value":-3.4}},"Surface":{"Temperature":{"Value":-1.2}},"Wind":[{"Speed":{"Value":2.5}}]}},
            {"Name":"Tom station"},
            {"Observation":{"Air":{"Temperature":{"Value":1.0}}}}
        ]}]}}""")).weather(61.12, 14.62, 60_000)
        assertEquals(RoadWeather("Orsa", -3.4, -1.2, 2.5, "2026-11-28T16:40:00+01:00", 61.12, 14.62), weather[0])
        assertEquals(RoadWeather("Tom station", null, null, null, null, null, null), weather[1])
        assertEquals(2, weather.size)

        val http = Canned("""{"RESPONSE":{"RESULT":[{"Camera":[
            {"Id":"SE_STA_CAMERA_1","Name":"Orsa norra","Location":"E45 vid Orsa","Type":"Väglagskamera",
             "PhotoUrl":"https://api.trafikinfo.trafikverket.se/v2/Images/x.Jpeg","PhotoTime":"2026-11-28T16:35:00+01:00","Geometry":{"WGS84":"POINT (14.61 61.13)"}},
            {"Id":"2","Name":"Utan bild","PhotoUrl":"http://osaker.example/x.jpg"},
            {"Name":"saknar id"}
        ]}]}}""")
        val cameras = Trafikverket("K", http).cameras(61.12, 14.62, 40_000)
        assertEquals(2, cameras.size)
        assertEquals("https://api.trafikinfo.trafikverket.se/v2/Images/x.Jpeg", cameras[0].photoUrl)
        assertEquals(61.13, cameras[0].lat!!, 1e-9)
        assertNull("bara https-bilder godtas", cameras[1].photoUrl)
        assertTrue("""<AND><EQ name="Active" value="true"/><NEAR name="Geometry.WGS84"""" in http.body!!)

        assertTrue(Trafikverket("K", Canned("""{"RESPONSE":{"RESULT":[{}]}}""")).events(61.0, 14.0, 1000).isEmpty())
    }

    @Test fun `dubbla meddelanden slås ihop, skräptecken tas bort och det värsta kommer först`() {
        val events = Trafikverket("K", Canned("""{"RESPONSE":{"RESULT":[{"Situation":[
            {"Deviation":[
              {"MessageType":"Trafikmeddelande","Message":"Kabelarbete i mark. / ","LocationDescriptor":"Väg 991 från A till B","RoadNumber":"Väg 991","SeverityText":"Liten påverkan"},
              {"MessageType":"Vägarbete","Message":"Kabelarbete i mark. / ","LocationDescriptor":"Väg 991 från A till B","SeverityText":"Liten påverkan"}]},
            {"Deviation":[{"MessageType":"Trafikmeddelande","RoadNumber":"Väg 938"}]},
            {"Deviation":[{"MessageType":"Olycka","Message":"Vägen avstängd.","LocationDescriptor":"E45 vid Orsa","SeverityText":"Mycket stor påverkan"}]}
        ]}]}}""")).events(61.0, 14.5, 50_000)
        assertEquals(listOf("Olycka", "Vägarbete"), events.map { it.type })
        assertTrue(events[0].major)
        assertFalse(events[1].major)
        assertEquals("Kabelarbete i mark.", events[1].message)
        assertEquals("den egentliga typen ärver vägnumret från dubbletten", "Väg 991", events[1].road)
        assertEquals("Lednings/telearbete, arbetsfordon på vägen.", Trafikverket.tidy("Lednings/telearbete, arbetsfordon på vägen.. /  / "))
        assertNull(Trafikverket.tidy(" / "))

        val states = Trafikverket("K", Canned("""{"RESPONSE":{"RESULT":[{"RoadCondition":[
            {"RoadNumber":"Väg 70","ConditionText":"Normalt","Measure":["Förebyggande halkbekämpning"]},
            {"RoadNumber":"Väg 1025","ConditionText":"Is- och snövägbana"},
            {"RoadNumber":"E 45","ConditionText":"Besvärligt (risk för)","Warning":["Risk för halka"]}
        ]}]}}""")).roadStates(61.0, 14.5, 50_000)
        assertEquals(listOf("E 45", "Väg 1025", "Väg 70"), states.map { it.road })
    }

    @Test fun `nyckeln skrivs säkert i frågan, och ett oläsligt svar ger ett fel utan nyckel`() {
        assertEquals("a&amp;b&quot;c&lt;d&gt;", Trafikverket.xml("a&b\"c<d>"))
        assertEquals(61.12 to 14.62, Trafikverket.point("POINT (14.62 61.12)"))
        assertNull(Trafikverket.point(null))
        assertNull(Trafikverket.point("POINT EMPTY"))
        val error = runCatching { Trafikverket("HEMLIG", Canned("<html>fel</html>")).cameras(61.0, 14.0, 1000) }.exceptionOrNull() as OnlineException
        assertFalse("HEMLIG" in error.message.orEmpty())
    }
}
