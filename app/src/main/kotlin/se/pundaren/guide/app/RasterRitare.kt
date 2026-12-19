package se.pundaren.guide.app

import org.maplibre.android.MapLibre
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.Layer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.RasterSource
import org.maplibre.android.style.sources.TileSet
import org.maplibre.android.style.sources.VectorSource

/**
 * Ritar kartlagren (etapp 5) under det egna spåret, rutten och positionen, så att sanningsdatan alltid
 * ligger överst. MapLibre är frånkopplat (MapController) tills ett påslaget lager strömmas online via
 * MapLibre; offlinepaket, nedladdade PMTiles och GeoJSON-lager från Mimers behörighetskontrollerade
 * kart-API ritas utan att MapLibre själv öppnar nätförbindelser.
 */
internal class RasterRitare(private val log: (String) -> Unit) {
    private var lager: List<Rasterlager> = emptyList()
    private var ritat: List<Triple<String, String, Boolean>> = emptyList()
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
        val nyckel = lager.map { Triple(it.id, it.kalla, it.geoJson != null) }
        if (style === ritadStil && nyckel == ritat) {
            lager.forEach { l ->
                if (l.geoJson != null) {
                    style.getSourceAs<GeoJsonSource>(KALLA + l.id)?.setGeoJson(l.geoJson)
                    val farg = l.farg ?: MIMER_FARG
                    style.getLayer(LAGER + l.id + YTA)?.setProperties(
                        PropertyFactory.fillColor(farg),
                        PropertyFactory.fillOutlineColor(farg),
                        PropertyFactory.fillOpacity(l.opacitet * 0.28f),
                    )
                    style.getLayer(LAGER + l.id + LINJE)?.setProperties(
                        PropertyFactory.lineColor(farg),
                        PropertyFactory.lineOpacity(l.opacitet),
                    )
                    style.getLayer(LAGER + l.id + PUNKT)?.setProperties(
                        PropertyFactory.circleColor(farg),
                        PropertyFactory.circleOpacity(l.opacitet),
                    )
                } else if (l.vektor) {
                    style.getLayer(LAGER + l.id + SEKVENS)?.setProperties(PropertyFactory.lineOpacity(l.opacitet))
                    style.getLayer(LAGER + l.id + OVERSIKT)?.setProperties(PropertyFactory.circleOpacity(l.opacitet))
                    style.getLayer(LAGER + l.id + BILD)?.setProperties(PropertyFactory.circleOpacity(l.opacitet))
                } else {
                    style.getLayer(LAGER + l.id)?.setProperties(PropertyFactory.rasterOpacity(l.opacitet))
                }
            }
            return
        }
        if (style === ritadStil) {
            ritat.forEach { (id, _, _) ->
                for (del in listOf("", OVERSIKT, SEKVENS, BILD, YTA, LINJE, PUNKT)) style.removeLayer(LAGER + id + del)
                style.removeSource(KALLA + id)
            }
        }
        fun lagg(layer: Layer) { if (style.getLayer(under) != null) style.addLayerBelow(layer, under) else style.addLayer(layer) }
        for (l in lager) {
            if (l.geoJson != null) {
                val farg = l.farg ?: MIMER_FARG
                style.addSource(GeoJsonSource(KALLA + l.id, l.geoJson))
                lagg(FillLayer(LAGER + l.id + YTA, KALLA + l.id)
                    .withFilter(Expression.eq(Expression.geometryType(), Expression.literal("Polygon")))
                    .withProperties(
                        PropertyFactory.fillColor(farg),
                        PropertyFactory.fillOpacity(l.opacitet * 0.28f),
                        PropertyFactory.fillOutlineColor(farg),
                    ))
                lagg(LineLayer(LAGER + l.id + LINJE, KALLA + l.id)
                    .withFilter(Expression.eq(Expression.geometryType(), Expression.literal("LineString")))
                    .withProperties(
                        PropertyFactory.lineColor(farg),
                        PropertyFactory.lineWidth(2.5f),
                        PropertyFactory.lineOpacity(l.opacitet),
                    ))
                lagg(CircleLayer(LAGER + l.id + PUNKT, KALLA + l.id)
                    .withFilter(Expression.eq(Expression.geometryType(), Expression.literal("Point")))
                    .withProperties(
                        PropertyFactory.circleColor(farg),
                        PropertyFactory.circleRadius(5f),
                        PropertyFactory.circleOpacity(l.opacitet),
                        PropertyFactory.circleStrokeColor("#FFFFFF"),
                        PropertyFactory.circleStrokeWidth(1.5f),
                    ))
                continue
            }
            if (l.vektor) {
                style.addSource(VectorSource(KALLA + l.id, TileSet("2.2.0", l.kalla).apply { minZoom = l.minZoom.toFloat(); maxZoom = l.maxZoom.toFloat() }))
                // Mapillarys rutor: "overview" (z0–5), "sequence" (z6–14), "image" (z14).
                lagg(CircleLayer(LAGER + l.id + OVERSIKT, KALLA + l.id).withSourceLayer("overview").withProperties(
                    PropertyFactory.circleRadius(2f), PropertyFactory.circleColor(MAPILLARY_GRON), PropertyFactory.circleOpacity(l.opacitet)))
                lagg(LineLayer(LAGER + l.id + SEKVENS, KALLA + l.id).withSourceLayer("sequence").withProperties(
                    PropertyFactory.lineWidth(2f), PropertyFactory.lineColor(MAPILLARY_GRON), PropertyFactory.lineOpacity(l.opacitet)))
                lagg(CircleLayer(LAGER + l.id + BILD, KALLA + l.id).withSourceLayer("image").withProperties(
                    PropertyFactory.circleRadius(3f), PropertyFactory.circleColor(MAPILLARY_GRON), PropertyFactory.circleOpacity(l.opacitet)).apply { minZoom = 15f })
                continue
            }
            val kalla = if (l.kalla.startsWith("pmtiles://")) {
                RasterSource(KALLA + l.id, l.kalla, 256)
            } else {
                RasterSource(KALLA + l.id, TileSet("2.2.0", l.kalla).apply { minZoom = l.minZoom.toFloat(); maxZoom = l.maxZoom.toFloat() }, 256)
            }
            style.addSource(kalla)
            lagg(RasterLayer(LAGER + l.id, KALLA + l.id).withProperties(PropertyFactory.rasterOpacity(l.opacitet)))
        }
        ritadStil = style
        ritat = nyckel
        if (lager.isNotEmpty()) log("KARTA kartlager ${lager.joinToString { "${it.id}${if (it.geoJson != null) " (geojson)" else if (it.online) "" else " (fil)"}" }}")
    }

    private companion object {
        const val KALLA = "kartlager-kalla-"
        const val LAGER = "kartlager-"
        const val OVERSIKT = "-oversikt"
        const val SEKVENS = "-sekvens"
        const val BILD = "-bild"
        const val YTA = "-yta"
        const val LINJE = "-linje"
        const val PUNKT = "-punkt"
        const val MAPILLARY_GRON = "#05CB63"
        const val MIMER_FARG = "#F59E0B"
    }
}
