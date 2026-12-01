package se.pundaren.guide.truth.core.ritning

import se.pundaren.guide.truth.api.GeoPoint
import se.pundaren.guide.truth.core.geo.Geo
import kotlin.math.cos
import kotlin.math.hypot

/**
 * Linjeverktyg för ritade rutter: längd, förenkling, närmaste punkt och korridorer att undvika.
 * Korta avstånd räknas i en lokal plan projektion (ekvirektangulär kring linjens första punkt),
 * vilket ger fel under en promille för de några mil som en ritad rutt omfattar.
 */
object Linjer {

    /** Linjens längd i meter längs storcirkeln. */
    fun lengthMeters(line: List<GeoPoint>): Double =
        line.zipWithNext().sumOf { (a, b) -> Geo.distanceMeters(a, b) }

    /** Lokal plan projektion kring [origin], meter (x österut, y norrut). */
    private class Plane(origin: GeoPoint) {
        private val lat0 = origin.lat
        private val lon0 = origin.lon
        private val kx = Math.toRadians(1.0) * Geo.EARTH_RADIUS_M * cos(Math.toRadians(lat0))
        private val ky = Math.toRadians(1.0) * Geo.EARTH_RADIUS_M
        fun x(p: GeoPoint) = (p.lon - lon0) * kx
        fun y(p: GeoPoint) = (p.lat - lat0) * ky
        fun point(x: Double, y: Double) = GeoPoint(lat0 + y / ky, lon0 + x / kx)
    }

    /**
     * Douglas–Peucker: tar bort punkter som ligger närmare än [toleranceMeters] från linjen mellan
     * grannarna. Första och sista punkten behålls alltid. Iterativ, så att långa fingerdrag inte
     * spränger stacken. Dubbletter i följd tas bort först.
     */
    fun simplify(line: List<GeoPoint>, toleranceMeters: Double): List<GeoPoint> {
        val pts = line.fold(ArrayList<GeoPoint>()) { acc, p -> if (acc.lastOrNull() != p) acc += p; acc }
        if (pts.size <= 2 || toleranceMeters <= 0.0) return pts
        val plane = Plane(pts.first())
        val xs = DoubleArray(pts.size) { plane.x(pts[it]) }
        val ys = DoubleArray(pts.size) { plane.y(pts[it]) }
        val keep = BooleanArray(pts.size)
        keep[0] = true; keep[pts.size - 1] = true
        val stack = ArrayDeque<IntArray>()
        stack.addLast(intArrayOf(0, pts.size - 1))
        while (stack.isNotEmpty()) {
            val (a, b) = stack.removeLast().let { it[0] to it[1] }
            var worst = -1.0
            var index = -1
            for (i in a + 1 until b) {
                val d = segmentDistance(xs[i], ys[i], xs[a], ys[a], xs[b], ys[b])
                if (d > worst) { worst = d; index = i }
            }
            if (index >= 0 && worst > toleranceMeters) {
                keep[index] = true
                stack.addLast(intArrayOf(a, index))
                stack.addLast(intArrayOf(index, b))
            }
        }
        return pts.filterIndexed { i, _ -> keep[i] }
    }

    /** Förenklar tills linjen har högst [maxPoints] punkter (toleransen dubblas från [startTolerance]). */
    fun simplifyToMax(line: List<GeoPoint>, maxPoints: Int, startTolerance: Double = 2.0): List<GeoPoint> {
        var tol = startTolerance
        var out = simplify(line, tol)
        while (out.size > maxPoints && tol < 10_000.0) {
            tol *= 2
            out = simplify(line, tol)
        }
        return out
    }

    private fun segmentDistance(px: Double, py: Double, ax: Double, ay: Double, bx: Double, by: Double): Double {
        val dx = bx - ax; val dy = by - ay
        val len2 = dx * dx + dy * dy
        if (len2 == 0.0) return hypot(px - ax, py - ay)
        val t = (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0.0, 1.0)
        return hypot(px - (ax + t * dx), py - (ay + t * dy))
    }

    /** Närmaste punkt på en linje. [segment] är index för segmentets första punkt, [along] meter från linjens start. */
    data class Nearest(val point: GeoPoint, val distanceMeters: Double, val segment: Int, val along: Double)

    fun nearest(line: List<GeoPoint>, p: GeoPoint): Nearest? {
        if (line.isEmpty()) return null
        if (line.size == 1) return Nearest(line[0], Geo.distanceMeters(line[0], p), 0, 0.0)
        val plane = Plane(p)
        var best: Nearest? = null
        var walked = 0.0
        for (i in 0 until line.size - 1) {
            val a = line[i]; val b = line[i + 1]
            val ax = plane.x(a); val ay = plane.y(a); val bx = plane.x(b); val by = plane.y(b)
            val dx = bx - ax; val dy = by - ay
            val len2 = dx * dx + dy * dy
            val t = if (len2 == 0.0) 0.0 else ((-ax * dx - ay * dy) / len2).coerceIn(0.0, 1.0)
            val q = plane.point(ax + t * dx, ay + t * dy)
            val d = Geo.distanceMeters(q, p)
            val seg = Geo.distanceMeters(a, b)
            if (best == null || d < best.distanceMeters) best = Nearest(q, d, i, walked + t * seg)
            walked += seg
        }
        return best
    }

    /**
     * Korridor runt en linje som Valhallas `exclude_polygons`: en rektangel per segment, [halfWidthMeters]
     * åt var sida och lika långt förbi ändarna. Flera enkla ringar i stället för en buffrad yta, så att
     * en slingrig eller självkorsande linje aldrig ger en ogiltig polygon. En ensam punkt blir en kvadrat.
     */
    fun corridor(line: List<GeoPoint>, halfWidthMeters: Double): List<List<GeoPoint>> {
        val pts = simplify(line, halfWidthMeters / 4)
        if (pts.isEmpty()) return emptyList()
        if (pts.size == 1) {
            val c = pts[0]
            val plane = Plane(c)
            val w = halfWidthMeters
            return listOf(listOf(plane.point(-w, -w), plane.point(w, -w), plane.point(w, w), plane.point(-w, w), plane.point(-w, -w)))
        }
        return pts.zipWithNext().map { (a, b) ->
            val plane = Plane(a)
            val bx = plane.x(b); val by = plane.y(b)
            val len = hypot(bx, by).takeIf { it > 0 } ?: 1.0
            val ux = bx / len; val uy = by / len           // längs segmentet
            val nx = -uy; val ny = ux                        // vinkelrätt åt vänster
            val w = halfWidthMeters
            val sx = -ux * w; val sy = -uy * w               // förlängd start
            val ex = bx + ux * w; val ey = by + uy * w       // förlängt slut
            listOf(
                plane.point(sx + nx * w, sy + ny * w), plane.point(sx - nx * w, sy - ny * w),
                plane.point(ex - nx * w, ey - ny * w), plane.point(ex + nx * w, ey + ny * w),
                plane.point(sx + nx * w, sy + ny * w),
            )
        }
    }

    /** Kursändring i grader från kursen in (a→b) till kursen ut (b→c), −180..180, positiv åt höger. */
    fun turnDegrees(a: GeoPoint, b: GeoPoint, c: GeoPoint): Double {
        val d = Geo.bearingDegrees(b, c) - Geo.bearingDegrees(a, b)
        return ((d + 540.0) % 360.0) - 180.0
    }

    /** Sant om två punkter ligger inom [meters] från varandra. */
    fun near(a: GeoPoint, b: GeoPoint, meters: Double) = Geo.distanceMeters(a, b) <= meters

    /** Linjen i omvänd riktning. */
    fun reversed(line: List<GeoPoint>): List<GeoPoint> = line.asReversed().toList()

    /** Lägger ihop linjer och tar bort en dubblerad skarvpunkt (inom en meter). */
    fun join(parts: List<List<GeoPoint>>): List<GeoPoint> {
        val out = ArrayList<GeoPoint>()
        for (part in parts) part.forEachIndexed { i, p ->
            val last = out.lastOrNull()
            val duplicate = last != null && (last == p || (i == 0 && Geo.distanceMeters(last, p) < 1.0))
            if (!duplicate) out += p
        }
        return out
    }
}
