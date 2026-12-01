package se.pundaren.guide.truth.core.ritning

import java.util.Locale

/**
 * Egna gångvägar som en osmChange-fil (OSM API 0.6), för den som själv vill dela dem med
 * OpenStreetMap, till exempel genom JOSM. Appen laddar aldrig upp något: filen skrivs bara när
 * användaren väljer att exportera, och vart den tar vägen bestämmer användaren.
 *
 * Nya noder och vägar får negativa id (OSM:s konvention för objekt som inte finns än). Filen bär
 * inga personuppgifter och ingen tid; källan anges som egen observation, och en fixme-tagg ber
 * mottagaren kontrollera vägen på plats innan den laddas upp. Samma fil kan användas i verkstaden
 * (`osmium apply-changes`) för att bygga in genvägarna i Valhallas vägnät.
 */
object OsmAndring {

    /** OSM-taggen `highway` för en egen väg. Stig i terräng som standard. */
    enum class Vagtyp(val highway: String, val label: String) {
        STIG("path", "Stig"), GANGVAG("footway", "Gångväg"), TRAPPA("steps", "Trappa"), TRAKTORVAG("track", "Traktorväg"),
    }

    fun write(paths: List<Pair<SparadPost, Vagtyp>>): String {
        require(paths.isNotEmpty()) { "Inget att exportera" }
        var nextId = -1L
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<osmChange version=\"0.6\" generator=\"Pundarens Guide\">\n")
        sb.append("  <create>\n")
        val ways = StringBuilder()
        for ((post, typ) in paths) {
            val line = Linjer.simplify(post.line(), 1.0)
            require(line.size >= 2) { "${post.namn}: en väg behöver minst två punkter" }
            val nodeIds = line.map { p ->
                val id = nextId--
                sb.append("    <node id=\"$id\" version=\"0\" lat=\"${num(p.lat)}\" lon=\"${num(p.lon)}\"/>\n")
                id
            }
            val wayId = nextId--
            ways.append("    <way id=\"$wayId\" version=\"0\">\n")
            nodeIds.forEach { ways.append("      <nd ref=\"$it\"/>\n") }
            ways.append("      <tag k=\"highway\" v=\"${typ.highway}\"/>\n")
            if (post.namn.isNotBlank() && post.namn != Slag.GENVAG.label) ways.append("      <tag k=\"description\" v=\"${Gpx.esc(post.namn)}\"/>\n")
            ways.append("      <tag k=\"source\" v=\"survey\"/>\n")
            ways.append("      <tag k=\"fixme\" v=\"Egen observation ritad i en app, inte inmätt. Kontrollera på plats innan uppladdning.\"/>\n")
            ways.append("    </way>\n")
        }
        sb.append(ways)
        sb.append("  </create>\n")
        sb.append("</osmChange>\n")
        return sb.toString()
    }

    private fun num(v: Double) = String.format(Locale.ROOT, "%.7f", v)
}
