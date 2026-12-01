package se.pundaren.guide.kartlager

import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.sinh
import kotlin.math.tan

/** Ett område i WGS84, västra, södra, östra och norra kanten i grader. */
data class Omrade(val vast: Double, val syd: Double, val ost: Double, val nord: Double) {
    init {
        require(vast < ost && syd < nord) { "området är tomt eller vänt" }
        require(syd >= -85.0511 && nord <= 85.0511 && vast >= -180.0 && ost <= 180.0) { "området ligger utanför webbmercator" }
    }

    companion object {
        /** F-03: Orsa, Mora, Rättvik, Ljusdal, Härjedalen och Älvdalen (paketmanifestets omradeBbox). */
        val F03 = Omrade(12.036, 60.645, 16.652, 62.785)
    }
}

data class Ruta(val z: Int, val x: Int, val y: Int) {
    /** Rutans kanter i EPSG:3857 (meter): västra, södra, östra, norra. */
    fun bbox3857(): DoubleArray {
        val n = 1 shl z
        val size = 2 * Rutor.HALV / n
        val minX = -Rutor.HALV + x * size
        val maxY = Rutor.HALV - y * size
        return doubleArrayOf(minX, maxY - size, minX + size, maxY)
    }
}

/** Webbmercators rutnät (XYZ, rutan 0/0/0 täcker hela världen, y räknas från norr). */
object Rutor {
    const val HALV = 20037508.342789244

    fun xFor(lon: Double, z: Int): Int = floor((lon + 180.0) / 360.0 * (1 shl z)).toInt().coerceIn(0, (1 shl z) - 1)

    fun yFor(lat: Double, z: Int): Int {
        val r = Math.toRadians(lat)
        return floor((1.0 - ln(tan(r) + 1.0 / cos(r)) / PI) / 2.0 * (1 shl z)).toInt().coerceIn(0, (1 shl z) - 1)
    }

    fun lonFor(x: Int, z: Int): Double = x.toDouble() / (1 shl z) * 360.0 - 180.0
    fun latFor(y: Int, z: Int): Double = Math.toDegrees(atan(sinh(PI * (1 - 2.0 * y / (1 shl z)))))

    /** Antalet rutor som täcker området på en zoomnivå. */
    fun antal(o: Omrade, z: Int): Long {
        val x0 = xFor(o.vast, z); val x1 = xFor(o.ost, z)
        val y0 = yFor(o.nord, z); val y1 = yFor(o.syd, z)
        return (x1 - x0 + 1).toLong() * (y1 - y0 + 1).toLong()
    }

    fun antal(o: Omrade, zoom: IntRange): Long = zoom.sumOf { antal(o, it) }

    /** Rutorna som täcker området, nivå för nivå. */
    fun rutor(o: Omrade, zoom: IntRange): Sequence<Ruta> = sequence {
        for (z in zoom) {
            val x0 = xFor(o.vast, z); val x1 = xFor(o.ost, z)
            val y0 = yFor(o.nord, z); val y1 = yFor(o.syd, z)
            for (x in x0..x1) for (y in y0..y1) yield(Ruta(z, x, y))
        }
    }
}

/**
 * Bygger adresser ur katalogen. För MapLibre används platshållarna kvar ({z}/{x}/{y} och
 * {bbox-epsg-3857}), för nedladdningen fylls de i ruta för ruta.
 */
object Adresser {
    /** Mallen MapLibre får, eller null om lagret kräver en proxy som inte är inställd. */
    fun mapLibreMall(lager: Kartlager, proxy: String?, ar: String?): String? {
        return when (lager.typ) {
            Lagertyp.XYZ, Lagertyp.VEKTOR -> {
                var m = lager.mall ?: return null
                if (lager.kraverProxy) {
                    val p = normaliseraProxy(proxy) ?: return null
                    m = m.replace("{proxy}", p)
                }
                if (lager.harArval) {
                    val kod = lager.ar.firstOrNull { it.ar == ar }?.kod ?: lager.ar.first().kod
                    m = m.replace("{ar}", kod)
                }
                m
            }
            Lagertyp.WMS -> lager.wmsUrl + "?service=WMS&version=1.1.1&request=GetMap&styles=&srs=EPSG:3857" +
                "&layers=" + kodaLager(lager.wmsLager.orEmpty()) + "&format=" + lager.format.replace("/", "%2F") +
                "&transparent=true&width=256&height=256&bbox={bbox-epsg-3857}"
        }
    }

    /** Adressen till en enskild ruta, för nedladdningen. */
    fun rutadress(lager: Kartlager, proxy: String?, ar: String?, ruta: Ruta): String? {
        val m = mapLibreMall(lager, proxy, ar) ?: return null
        val b = ruta.bbox3857()
        return m.replace("{z}", ruta.z.toString()).replace("{x}", ruta.x.toString()).replace("{y}", ruta.y.toString())
            .replace("{bbox-epsg-3857}", b.joinToString(",") { "%.3f".format(java.util.Locale.ROOT, it) })
    }

    /** Proxyns basadress: bara https, utan avslutande snedstreck. Annars null. */
    fun normaliseraProxy(proxy: String?): String? {
        val p = proxy?.trim()?.trimEnd('/') ?: return null
        if (!p.startsWith("https://") || p.length <= "https://".length || p.any { it.isWhitespace() } || p.contains("?") || p.contains("#")) return null
        return p
    }

    private fun kodaLager(s: String): String = s.split(",").joinToString(",") { del ->
        del.trim().encodeToByteArray().joinToString("") { b ->
            val c = (b.toInt() and 0xff).toChar()
            if (c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in "._-:") c.toString() else "%%%02X".format(b.toInt() and 0xff)
        }
    }
}
