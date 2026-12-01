package se.pundaren.guide.truth.core.ritning

import se.pundaren.guide.truth.api.GeoPoint
import kotlin.math.roundToLong

/**
 * Kodad polylinje (Googles algoritm, öppet beskriven och fri att använda), här med sex decimaler som
 * Valhalla och Ferrostars OSRM-parser använder (`createOsrmResponseParser(6u)`). Ren matematik.
 */
object Polyline6 {
    private const val FACTOR = 1e6

    fun encode(points: List<GeoPoint>): String = buildString {
        var lastLat = 0L
        var lastLon = 0L
        for (p in points) {
            val lat = (p.lat * FACTOR).roundToLong()
            val lon = (p.lon * FACTOR).roundToLong()
            value(lat - lastLat)
            value(lon - lastLon)
            lastLat = lat
            lastLon = lon
        }
    }

    private fun StringBuilder.value(v: Long) {
        var x = if (v < 0) (v shl 1).inv() else v shl 1
        while (x >= 0x20) {
            append(((0x20L or (x and 0x1f)) + 63).toInt().toChar())
            x = x shr 5
        }
        append((x + 63).toInt().toChar())
    }

    fun decode(encoded: String): List<GeoPoint> {
        val out = ArrayList<GeoPoint>()
        var i = 0
        var lat = 0L
        var lon = 0L
        fun next(): Long {
            var result = 0L
            var shift = 0
            while (true) {
                require(i < encoded.length) { "Avbruten polylinje" }
                val b = encoded[i++].code - 63
                result = result or ((b and 0x1f).toLong() shl shift)
                shift += 5
                if (b < 0x20) break
            }
            return if (result and 1L != 0L) (result shr 1).inv() else result shr 1
        }
        while (i < encoded.length) {
            lat += next()
            lon += next()
            out += GeoPoint(lat / FACTOR, lon / FACTOR)
        }
        return out
    }
}
