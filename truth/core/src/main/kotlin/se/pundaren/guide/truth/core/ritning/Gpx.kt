package se.pundaren.guide.truth.core.ritning

import se.pundaren.guide.truth.api.GeoPoint
import java.time.Instant

/**
 * GPX 1.1 in och ut, utan XML-bibliotek. Läsaren är medvetet enkel och tålig: den läser `wpt`,
 * `rte`/`rtept` och `trk`/`trkseg`/`trkpt` med `lat`/`lon`, namn och tid, och struntar i allt annat.
 * Den tolkar aldrig DOCTYPE eller entiteter (inga externa referenser kan följas), och den har ett tak
 * för antalet punkter så att en jättefil inte kan fylla minnet.
 */
object Gpx {
    const val MAX_POINTS = 200_000

    data class Linje(val namn: String?, val punkter: List<GeoPoint>, val tider: List<Instant?> = emptyList())
    data class Dokument(
        val namn: String? = null,
        val beskrivning: String? = null,
        val rutter: List<Linje> = emptyList(),
        val spar: List<Linje> = emptyList(),
        val vagpunkter: List<Pair<String?, GeoPoint>> = emptyList(),
    ) {
        /** Alla linjer, spår först (de är oftast det man vill följa). */
        val allaLinjer: List<Linje> get() = spar + rutter
    }

    class GpxFel(message: String) : IllegalArgumentException(message)

    // ------------------------------------------------------------------------------------------
    // Läsning
    // ------------------------------------------------------------------------------------------

    private val tag = Regex("""<(/?)([A-Za-z_][\w.\-]*:)?([A-Za-z_][\w.\-]*)([^<>]*?)(/?)>""", RegexOption.DOT_MATCHES_ALL)
    private val attr = Regex("""([A-Za-z_][\w.\-:]*)\s*=\s*("([^"]*)"|'([^']*)')""")

    fun parse(text: String): Dokument {
        val body = clean(text.removePrefix("\uFEFF"))
        if (!Regex("""<([A-Za-z_][\w.\-]*:)?gpx[\s>]""").containsMatchIn(body)) throw GpxFel("Filen är ingen GPX-fil (inget gpx-element)")
        var docName: String? = null
        var docDesc: String? = null
        val routes = ArrayList<Linje>()
        val tracks = ArrayList<Linje>()
        val waypoints = ArrayList<Pair<String?, GeoPoint>>()
        var total = 0

        // Tillstånd medan vi går igenom taggarna.
        val stack = ArrayList<String>()
        var current: MutableList<GeoPoint>? = null
        var currentTimes: MutableList<Instant?>? = null
        var currentName: String? = null
        var pendingPoint: GeoPoint? = null
        var pendingName: String? = null
        var pendingTime: Instant? = null
        var textStart = -1

        fun addPoint(p: GeoPoint) {
            if (++total > MAX_POINTS) throw GpxFel("Filen har fler än $MAX_POINTS punkter")
        }

        for (m in tag.findAll(body)) {
            val closing = m.groupValues[1] == "/"
            val name = m.groupValues[3].lowercase()
            val attrs = m.groupValues[4]
            val selfClosing = m.groupValues[5] == "/" || attrs.endsWith("/")
            if (m.value.startsWith("<!") || m.value.startsWith("<?")) continue
            if (!closing) {
                when (name) {
                    "rte", "trk" -> { current = ArrayList(); currentTimes = ArrayList(); currentName = null }
                    "trkseg" -> if (current == null) { current = ArrayList(); currentTimes = ArrayList() }
                    "wpt", "rtept", "trkpt" -> {
                        val p = point(attrs) ?: throw GpxFel("$name saknar giltiga lat/lon")
                        addPoint(p)
                        pendingPoint = p; pendingName = null; pendingTime = null
                        if (selfClosing) {
                            finishPoint(name, p, null, null, current, currentTimes, waypoints)
                            pendingPoint = null
                        }
                    }
                }
                if (!selfClosing) { stack += name; textStart = m.range.last + 1 }
            } else {
                val text = if (textStart in 0..m.range.first) unescape(body.substring(textStart, m.range.first).trim()) else ""
                val parent = stack.getOrNull(stack.size - 2)
                when (name) {
                    "name" -> when (parent) {
                        "wpt", "rtept", "trkpt" -> pendingName = text
                        "rte", "trk" -> currentName = text
                        "metadata", "gpx" -> if (docName == null) docName = text
                    }
                    "desc" -> if (parent == "metadata" || parent == "gpx") docDesc = docDesc ?: text
                    "time" -> if (parent in setOf("wpt", "rtept", "trkpt")) pendingTime = runCatching { Instant.parse(text) }.getOrNull()
                    "wpt", "rtept", "trkpt" -> {
                        pendingPoint?.let { finishPoint(name, it, pendingName, pendingTime, current, currentTimes, waypoints) }
                        pendingPoint = null
                    }
                    "rte" -> { current?.takeIf { it.isNotEmpty() }?.let { routes += Linje(currentName, it.toList(), currentTimes.orEmpty().toList()) }; current = null }
                    "trk" -> { current?.takeIf { it.isNotEmpty() }?.let { tracks += Linje(currentName, it.toList(), currentTimes.orEmpty().toList()) }; current = null }
                }
                val idx = stack.lastIndexOf(name)
                if (idx >= 0) while (stack.size > idx) stack.removeAt(stack.size - 1)
                textStart = m.range.last + 1
            }
        }
        if (routes.isEmpty() && tracks.isEmpty() && waypoints.isEmpty()) throw GpxFel("GPX-filen innehåller inga punkter")
        return Dokument(docName, docDesc, routes, tracks, waypoints)
    }

    /** Tar bort kommentarer och DOCTYPE (med intern del) och gör CDATA till vanlig, kodad text. */
    private fun clean(text: String): String {
        var s = Regex("""<!--.*?-->""", RegexOption.DOT_MATCHES_ALL).replace(text, "")
        s = Regex("""<!\[CDATA\[(.*?)]]>""", RegexOption.DOT_MATCHES_ALL).replace(s) { esc(it.groupValues[1]) }
        s = Regex("""<!DOCTYPE[^\[>]*(\[.*?])?\s*>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)).replace(s, "")
        return s
    }

    private fun finishPoint(
        kind: String, p: GeoPoint, name: String?, time: Instant?,
        current: MutableList<GeoPoint>?, times: MutableList<Instant?>?, waypoints: MutableList<Pair<String?, GeoPoint>>,
    ) {
        if (kind == "wpt" || current == null) waypoints += name to p
        else { current += p; times?.add(time) }
    }

    private fun point(attrs: String): GeoPoint? {
        val map = attr.findAll(attrs).associate { it.groupValues[1].lowercase() to (it.groups[3]?.value ?: it.groups[4]?.value ?: "") }
        val lat = map["lat"]?.trim()?.toDoubleOrNull() ?: return null
        val lon = map["lon"]?.trim()?.toDoubleOrNull() ?: return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0 || lat.isNaN() || lon.isNaN()) return null
        return GeoPoint(lat, lon)
    }

    private fun unescape(s: String): String {
        return Regex("&(#x[0-9a-fA-F]+|#[0-9]+|amp|lt|gt|quot|apos);").replace(s) { m ->
            when (val e = m.groupValues[1]) {
                "amp" -> "&"; "lt" -> "<"; "gt" -> ">"; "quot" -> "\""; "apos" -> "'"
                else -> {
                    val cp = if (e.startsWith("#x")) e.drop(2).toInt(16) else e.drop(1).toInt()
                    if (Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else ""
                }
            }
        }
    }

    // ------------------------------------------------------------------------------------------
    // Skrivning
    // ------------------------------------------------------------------------------------------

    /**
     * Skriver en GPX-fil. [beskrivning] hamnar i metadata, och appen skriver alltid in varifrån linjen
     * kommer (till exempel "Egen observation"), så att den som läser filen vet vad den bevisar.
     */
    fun write(doc: Dokument, created: Instant? = null): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        append("<gpx version=\"1.1\" creator=\"Pundarens Guide\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
        append("  <metadata>\n")
        doc.namn?.let { append("    <name>${esc(it)}</name>\n") }
        doc.beskrivning?.let { append("    <desc>${esc(it)}</desc>\n") }
        created?.let { append("    <time>$it</time>\n") }
        append("  </metadata>\n")
        for ((name, p) in doc.vagpunkter) {
            append("  <wpt lat=\"${num(p.lat)}\" lon=\"${num(p.lon)}\">")
            name?.let { append("<name>${esc(it)}</name>") }
            append("</wpt>\n")
        }
        for (r in doc.rutter) {
            append("  <rte>\n")
            r.namn?.let { append("    <name>${esc(it)}</name>\n") }
            r.punkter.forEach { append("    <rtept lat=\"${num(it.lat)}\" lon=\"${num(it.lon)}\"/>\n") }
            append("  </rte>\n")
        }
        for (t in doc.spar) {
            append("  <trk>\n")
            t.namn?.let { append("    <name>${esc(it)}</name>\n") }
            append("    <trkseg>\n")
            t.punkter.forEachIndexed { i, p ->
                val time = t.tider.getOrNull(i)
                if (time == null) append("      <trkpt lat=\"${num(p.lat)}\" lon=\"${num(p.lon)}\"/>\n")
                else append("      <trkpt lat=\"${num(p.lat)}\" lon=\"${num(p.lon)}\"><time>$time</time></trkpt>\n")
            }
            append("    </trkseg>\n")
            append("  </trk>\n")
        }
        append("</gpx>\n")
    }

    /** En sparad post som GPX: linjen som spår, utritade punkter som rutt. */
    fun fromPost(post: SparadPost): String = write(
        Dokument(
            namn = post.namn,
            beskrivning = "${post.slag.label}. ${post.grund.label}. Status: ${post.grund.status}.",
            rutter = if (post.punkter.size >= 2) listOf(Linje("${post.namn} (utritade punkter)", post.points())) else emptyList(),
            spar = listOf(Linje(post.namn, post.line())),
        ),
    )

    private fun num(v: Double) = String.format(java.util.Locale.ROOT, "%.7f", v).trimEnd('0').trimEnd('.')

    internal fun esc(s: String): String = buildString {
        for (c in s) when {
            c == '&' -> append("&amp;"); c == '<' -> append("&lt;"); c == '>' -> append("&gt;")
            c == '"' -> append("&quot;"); c == '\'' -> append("&apos;")
            c < ' ' && c != '\n' && c != '\t' -> append(' ')
            else -> append(c)
        }
    }
}
