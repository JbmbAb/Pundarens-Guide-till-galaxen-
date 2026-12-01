package se.pundaren.guide.truth.device

import se.pundaren.guide.truth.api.GeoPoint
import se.pundaren.guide.truth.core.geo.Geo
import se.pundaren.guide.truth.core.ritning.EgenRutt
import se.pundaren.guide.truth.core.ritning.Fragor
import se.pundaren.guide.truth.core.ritning.Grund
import se.pundaren.guide.truth.core.ritning.Linjer
import se.pundaren.guide.truth.core.ritning.Profil
import se.pundaren.guide.truth.core.ritning.SparadPost
import uniffi.ferrostar.Route

/** Vad användaren vill ha en rutt av. Alla linjer och punkter kommer från användaren själv. */
sealed interface RitFraga {
    val profil: Profil
    val namn: String

    /** Utritade punkter i ordning. Valhalla räknar vägen mellan dem. */
    data class Punkter(
        val points: List<GeoPoint>,
        override val profil: Profil,
        val hansyn: Fragor.Hansyn = Fragor.Hansyn(),
        /** Aktiva egna genvägar som ruttningen får använda. */
        val genvagar: List<SparadPost> = emptyList(),
        override val namn: String = "Utritad rutt",
    ) : RitFraga

    /** En fingerritad linje, fäst mot kartdata ([fast]) eller följd exakt. */
    data class Frihand(
        val line: List<GeoPoint>,
        override val profil: Profil,
        val fast: Boolean,
        /** Hur noga fingret kunde rita vid zoomnivån, meter. */
        val accuracyMeters: Double = 25.0,
        override val namn: String = "Ritad linje",
    ) : RitFraga

    /** En sparad eller inläst linje som följs exakt (rutt, genväg, GPX). */
    data class Folj(
        val line: List<GeoPoint>,
        override val profil: Profil,
        val grund: Grund,
        override val namn: String,
    ) : RitFraga
}

/**
 * Räknar rutter ur det användaren har ritat. Valhalla och Ferrostar på enheten, inget nätverk.
 *
 * - Punkter: en fråga genom alla punkter, med undvik och föredra. Finns en aktiv egen genväg som
 *   gör resan kortare i tid enligt Valhallas restider för anslutningarna fogas den in (kartdata fram
 *   till genvägen, genvägen, kartdata vidare).
 * - Frihand: kartmatchning (`trace_route`) eller linjen exakt som den ritades.
 * - Följ: linjen exakt.
 *
 * Ligger användaren långt från linjens början räknas en anslutning dit ur kartdata först.
 * En rutt som bygger på en egen linje låses: vid avvikelse räknas den inte om mot målet (det skulle
 * kasta bort linjen), utan sanningsremsan visar avståndet till linjen tills användaren är tillbaka.
 */
internal class DrawnRoutePlanner(
    private val provider: ValhallaRouteProvider,
    private val log: (String) -> Unit,
) {
    suspend fun plan(request: RitFraga, origin: GeoPoint?): RoutePlan = when (request) {
        is RitFraga.Punkter -> planPoints(request, origin)
        is RitFraga.Frihand -> {
            require(request.line.size >= 2) { "Rita en längre linje." }
            if (request.fast) {
                val osrm = provider.traceRawJson(Fragor.trace(request.line, request.profil, request.accuracyMeters))
                val parts = EgenRutt.matchParts(osrm)
                val gaps = parts.count { it is EgenRutt.Del.Egen }
                val notes = listOf("Linjen är fäst mot vägar och stigar i kartdata.") +
                    (if (gaps > 0) listOf("$gaps bit(ar) låg för långt från vägar och följer din ritade linje rakt.") else emptyList())
                connectAndBuild(parts, request, origin, Grund.EGEN_FAST, notes)
            } else {
                connectAndBuild(listOf(EgenRutt.Del.Egen(request.line, "din ritade linje")), request, origin, Grund.EGEN_RITAD)
            }
        }
        is RitFraga.Folj -> {
            require(request.line.size >= 2) { "Linjen har för få punkter." }
            connectAndBuild(listOf(EgenRutt.Del.Egen(request.line, request.namn)), request, origin, request.grund)
        }
    }

    private suspend fun planPoints(r: RitFraga.Punkter, origin: GeoPoint?): RoutePlan {
        require(r.points.size >= 2) { "Tryck ut minst två punkter." }
        val notes = ArrayList<String>()
        // Utan genvägar: en enda fråga genom alla punkter (punkterna däremellan passeras).
        val shortcuts = if (r.genvagar.isEmpty()) emptyList() else r.points.zipWithNext().map { (a, b) -> bestShortcut(a, b, r) }
        if (shortcuts.all { it == null }) {
            val q = Fragor.route(r.points, r.profil, r.hansyn)
            notes += q.notes
            val osrm = provider.routeRawJson(q.json)
            val recalc: (List<GeoPoint>) -> String = { pts -> Fragor.route(pts, r.profil, r.hansyn).json }
            return build(osrm, r, r.points.first(), Grund.KARTDATA, locked = false, notes = notes, recalc = recalc)
        }
        val parts = ArrayList<EgenRutt.Del>()
        r.points.zipWithNext().forEachIndexed { i, (a, b) ->
            val s = shortcuts[i]
            if (s == null) {
                val q = Fragor.route(listOf(a, b), r.profil, r.hansyn); notes += q.notes
                parts += EgenRutt.Del.Valhalla(provider.routeRawJson(q.json))
            } else {
                notes += "Använder genvägen \"${s.candidate.post.namn}\" (egen observation)"
                s.before?.let { parts += EgenRutt.Del.Valhalla(it) }
                parts += EgenRutt.Del.Egen(s.candidate.line, "genvägen ${s.candidate.post.namn}")
                s.after?.let { parts += EgenRutt.Del.Valhalla(it) }
            }
        }
        return build(EgenRutt.stitch(parts, r.profil), r, r.points.first(), Grund.HOPFOGAD, locked = true, notes = notes.distinct())
    }

    private class Shortcut(val candidate: EgenRutt.Kandidat, val before: String?, val after: String?)

    /** Den genväg som ger kortast restid mellan [a] och [b], eller null om ingen slår kartdata. */
    private suspend fun bestShortcut(a: GeoPoint, b: GeoPoint, r: RitFraga.Punkter): Shortcut? {
        val candidates = EgenRutt.candidates(a, b, r.genvagar)
        if (candidates.isEmpty()) return null
        val direct = runCatching { seconds(provider.routeRawJson(Fragor.route(listOf(a, b), r.profil, r.hansyn).json)) }.getOrNull()
        var best: Pair<Shortcut, Double>? = null
        for (c in candidates) {
            val result = runCatching {
                val before = if (EgenRutt.needsConnection(a, c.line.first())) provider.routeRawJson(Fragor.route(listOf(a, c.line.first()), r.profil, r.hansyn).json) else null
                val after = if (EgenRutt.needsConnection(c.line.last(), b)) provider.routeRawJson(Fragor.route(listOf(c.line.last(), b), r.profil, r.hansyn).json) else null
                val total = (before?.let(::seconds) ?: 0.0) + Linjer.lengthMeters(c.line) / r.profil.metersPerSecond + (after?.let(::seconds) ?: 0.0)
                Shortcut(c, before, after) to total
            }.onFailure { log("GENVÄG ${c.post.id} kunde inte anslutas: $it") }.getOrNull() ?: continue
            if (best == null || result.second < best.second) best = result
        }
        val chosen = best ?: return null
        log("GENVÄG bästa ${chosen.first.candidate.post.id}: %.0f s mot %s s direkt".format(chosen.second, direct?.let { "%.0f".format(it) } ?: "ingen väg"))
        return if (direct == null || chosen.second < direct) chosen.first else null
    }

    private fun seconds(osrm: String): Double = EgenRutt.durationSeconds(osrm)

    /** Lägger till en anslutning ur kartdata från [origin] till linjens början när den ligger en bit bort. */
    private suspend fun connectAndBuild(parts: List<EgenRutt.Del>, r: RitFraga, origin: GeoPoint?, grund: Grund, notes: List<String> = emptyList()): RoutePlan {
        val start = EgenRutt.geometry(parts.first()).first()
        val gap = origin?.let { Geo.distanceMeters(it, start) } ?: 0.0
        if (origin == null || gap <= CONNECT_FROM_M) return build(EgenRutt.assemble(parts, r.profil), r, origin ?: start, grund, locked = true, notes = notes)
        val connection = runCatching { provider.routeRawJson(Fragor.route(listOf(origin, start), r.profil).json) }
            .onFailure { log("ANSLUTNING till linjen misslyckades: $it") }.getOrNull()
            ?: return build(
                EgenRutt.assemble(parts, r.profil), r, start, grund, locked = true,
                notes = notes + "Ingen väg i kartdata till linjens början (${Geo.formatDistance(gap)} bort). Rutten börjar vid linjen.",
            )
        val stitched = EgenRutt.stitch(listOf(EgenRutt.Del.Valhalla(connection)) + parts, r.profil)
        return build(stitched, r, origin, grund, locked = true, notes = notes + "Anslutning ur kartdata till linjens början: ${Geo.formatDistance(gap)} fågelvägen.")
    }

    private fun build(
        osrm: String, r: RitFraga, origin: GeoPoint, grund: Grund, locked: Boolean, notes: List<String>,
        recalc: ((List<GeoPoint>) -> String)? = null,
    ): RoutePlan {
        val route: Route = provider.parse(osrm)
        val line = route.geometry.map { GeoPoint(it.lat, it.lng) }
        return RoutePlan(
            destination = line.last(), destinationName = r.namn, origin = origin, travelMode = r.profil.travelMode,
            distanceMeters = route.distance, seconds = route.steps.sumOf { it.duration }, line = line, steps = route.steps.size,
            route = route, basis = grund, locked = locked, notes = notes, profil = r.profil, recalc = recalc,
        )
    }

    companion object {
        /** Längre än så från linjens början räknas en anslutning ur kartdata. */
        const val CONNECT_FROM_M = 40.0
    }
}
