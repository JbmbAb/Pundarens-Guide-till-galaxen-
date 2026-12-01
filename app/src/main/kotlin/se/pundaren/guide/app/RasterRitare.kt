package se.pundaren.guide.app

import org.maplibre.android.MapLibre
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.sources.RasterSource
import org.maplibre.android.style.sources.TileSet

/**
 * Ritar kartlagren (etapp 5) som rasterlager under det egna spåret, rutten och positionen, så att
 * sanningsdatan alltid ligger överst. MapLibre är frånkopplat (MapController) tills ett påslaget lager
 * strömmas online; då, och bara då, kopplas det in. Offlinepaketet och nedladdade lager läses från fil.
 */
internal class RasterRitare(private val log: (String) -> Unit) {
    private var lager: List<Rasterlager> = emptyList()
    private var ritat: List<Pair<String, String>> = emptyList()
    private var ritadStil: Style? = null
    private var ansluten = false

    fun satt(nya: List<Rasterlager>) {
        lager = nya
        val online = nya.any { it.online }
        if (online != ansluten) {
            ansluten = online
            MapLibre.setConnected(online)
            log("KARTA nät för kartlager: ${if (online) "på (${nya.filter { it.online }.joinToString { it.id }})" else "av"}")
        }
    }

    /** Lägger lagren i [style] under [under] (det egna spårets lager). */
    fun rita(style: Style, under: String) {
        val nyckel = lager.map { it.id to it.kalla }
        if (style === ritadStil && nyckel == ritat) {
            lager.forEach { l -> style.getLayer(LAGER + l.id)?.setProperties(PropertyFactory.rasterOpacity(l.opacitet)) }
            return
        }
        if (style === ritadStil) {
            ritat.forEach { (id, _) -> style.removeLayer(LAGER + id); style.removeSource(KALLA + id) }
        }
        for (l in lager) {
            val kalla = if (l.kalla.startsWith("pmtiles://")) {
                RasterSource(KALLA + l.id, l.kalla, 256)
            } else {
                RasterSource(KALLA + l.id, TileSet("2.2.0", l.kalla).apply { minZoom = l.minZoom.toFloat(); maxZoom = l.maxZoom.toFloat() }, 256)
            }
            style.addSource(kalla)
            val rl = RasterLayer(LAGER + l.id, KALLA + l.id).withProperties(PropertyFactory.rasterOpacity(l.opacitet))
            if (style.getLayer(under) != null) style.addLayerBelow(rl, under) else style.addLayer(rl)
        }
        ritadStil = style
        ritat = nyckel
        if (lager.isNotEmpty()) log("KARTA kartlager ${lager.joinToString { "${it.id}${if (it.online) "" else " (fil)"}" }}")
    }

    private companion object {
        const val KALLA = "kartlager-kalla-"
        const val LAGER = "kartlager-"
    }
}
