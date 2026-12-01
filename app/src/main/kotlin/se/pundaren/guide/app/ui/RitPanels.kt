package se.pundaren.guide.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import se.pundaren.guide.app.MapController
import se.pundaren.guide.app.RouteLibrary
import se.pundaren.guide.truth.api.GeoPoint
import se.pundaren.guide.truth.core.geo.Geo
import se.pundaren.guide.truth.core.ritning.Linjer
import se.pundaren.guide.truth.core.ritning.Profil
import se.pundaren.guide.truth.core.ritning.Slag
import se.pundaren.guide.truth.core.ritning.SparadPost

/** Ritverktygen. Allt som ritas är användarens egen observation (lägre bevisgrad). */
enum class RitVerktyg(val label: String, val hint: String, val color: String, val slag: Slag?) {
    FRIHAND(
        "Frihand", "Rita rutten med fingret. Flera drag fogas ihop i ordning. \"Fäst mot väg\" lägger linjen på vägar och stigar i kartan; av följer du linjen exakt.",
        MapController.SKETCH_ROUTE, null,
    ),
    PUNKTER("Punkter", "Tryck ut punkter på kartan i ordning. Ruttmotorn räknar vägen mellan dem. Kartan kan flyttas och zoomas som vanligt.", MapController.SKETCH_ROUTE, null),
    GENVAG("Egen gångväg", "Rita en gångväg eller genväg som saknas i kartan. Den sparas på enheten och används i ruttningen när den är aktiv.", MapController.SKETCH_OWN, Slag.GENVAG),
    UNDVIK("Undvik", "Rita tvärs över vägar som rutterna ska undvika. Ett tryck markerar en punkt (till exempel en bom).", MapController.SKETCH_AVOID, Slag.UNDVIK),
    FOREDRA("Föredra", "Rita längs en väg du hellre tar. Rutten leds förbi den när den ligger nära vägen mellan dina punkter.", MapController.SKETCH_PREFER, Slag.FOREDRA),
}

/** Det som ritas just nu. Lever bara medan ritläget är öppet; inget sparas utan att användaren väljer det. */
class RitSession {
    var verktyg by mutableStateOf(RitVerktyg.FRIHAND)
    var profil by mutableStateOf(Profil.GANG)
    var fast by mutableStateOf(true)
    var panorera by mutableStateOf(false)
    var hellreStigar by mutableStateOf(false)
    var franHar by mutableStateOf(true)
    val drag = mutableStateListOf<List<GeoPoint>>()
    val current = mutableStateListOf<GeoPoint>()
    val punkter = mutableStateListOf<GeoPoint>()

    val ritarLinje: Boolean get() = verktyg != RitVerktyg.PUNKTER

    /** Draget i ordning som en linje. En ensam tryckpunkt (undvik) blir en punkt. */
    fun line(): List<GeoPoint> = Linjer.join(drag.toList() + listOf(current.toList()))

    fun isEmpty() = drag.isEmpty() && current.isEmpty() && punkter.isEmpty()

    fun undo() { if (verktyg == RitVerktyg.PUNKTER) punkter.removeLastOrNull() else drag.removeLastOrNull() }

    fun clear() { drag.clear(); current.clear(); punkter.clear() }

    fun choose(v: RitVerktyg) {
        if (v == verktyg) return
        clear()
        verktyg = v
        panorera = false
    }
}

/**
 * Fångar fingret över kartan medan en linje ritas. När "Flytta kartan" är valt, eller verktyget är
 * Punkter, ligger inget här och kartan tar emot fingret som vanligt.
 */
@Composable
fun DrawingOverlay(session: RitSession, map: MapController, modifier: Modifier = Modifier) {
    if (!session.ritarLinje || session.panorera) return
    Box(
        modifier.fillMaxSize()
            .pointerInput(session, session.verktyg) {
                detectTapGestures(onTap = { o ->
                    if (session.verktyg == RitVerktyg.UNDVIK) map.toGeo(o.x, o.y)?.let { session.drag.add(listOf(it)) }
                })
            }
            .pointerInput(session, session.verktyg) {
                var last: Offset? = null
                detectDragGestures(
                    onDragStart = { o ->
                        last = o
                        session.current.clear()
                        map.toGeo(o.x, o.y)?.let { session.current.add(it) }
                    },
                    onDrag = { change, _ ->
                        val p = change.position
                        val prev = last
                        // Var fjärde bildpunkt räcker; tätare än så är bara darr.
                        if (prev == null || (p - prev).getDistance() >= 4f) {
                            last = p
                            map.toGeo(p.x, p.y)?.let { session.current.add(it) }
                        }
                        change.consume()
                    },
                    onDragEnd = {
                        if (session.current.size >= 2) session.drag.add(session.current.toList())
                        session.current.clear()
                    },
                    onDragCancel = { session.current.clear() },
                )
            },
    )
}

/** Verktygsraden i ritläget. Ersätter knapparna längst ned medan ritläget är öppet. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DrawingBar(
    session: RitSession,
    hasRealPosition: Boolean,
    ready: Boolean,
    onCompute: () -> Unit,
    onSaveMark: () -> Unit,
    onFavorites: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val line = session.line()
    val length = Linjer.lengthMeters(line)
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(GuideColors.Surface.copy(alpha = 0.96f)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Rita · ${session.verktyg.label}", color = GuideColors.OnSurface, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(session.verktyg.hint, color = GuideColors.OnSurfaceVariant, fontSize = 13.sp)
        Text("Det du ritar är din egen observation: lägre bevisgrad, inte kontrollerad mot verkligheten.", color = GuideColors.Warm, fontSize = 12.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            RitVerktyg.entries.forEach { v -> PillButton(v.label, primary = v == session.verktyg) { session.choose(v) } }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (session.verktyg.slag == null) {
                PillButton(session.profil.label) { session.profil = Profil.entries[(session.profil.ordinal + 1) % Profil.entries.size] }
            }
            if (session.verktyg == RitVerktyg.FRIHAND) {
                PillButton(if (session.fast) "Fäst mot väg: på" else "Fäst mot väg: av") { session.fast = !session.fast }
            }
            if (session.verktyg == RitVerktyg.PUNKTER) {
                if (hasRealPosition) PillButton(if (session.franHar) "Från min position: ja" else "Från min position: nej") { session.franHar = !session.franHar }
                if (session.profil != Profil.BIL) PillButton(if (session.hellreStigar) "Hellre stigar: ja" else "Hellre stigar: nej") { session.hellreStigar = !session.hellreStigar }
            }
            if (session.ritarLinje) PillButton(if (session.panorera) "Rita" else "Flytta kartan") { session.panorera = !session.panorera }
        }
        val summary = when {
            session.verktyg == RitVerktyg.PUNKTER -> "${session.punkter.size} punkter"
            line.size == 1 -> "1 punkt"
            else -> "${session.drag.size} drag · ${Geo.formatDistance(length)}"
        }
        Text(summary, color = GuideColors.OnSurfaceVariant, fontSize = 13.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            PillButton("Ångra", enabled = !session.isEmpty()) { session.undo() }
            PillButton("Rensa", enabled = !session.isEmpty()) { session.clear() }
            if (session.verktyg.slag == null) {
                val enough = if (session.verktyg == RitVerktyg.PUNKTER) session.punkter.size + (if (session.franHar && hasRealPosition) 1 else 0) >= 2 else line.size >= 2
                PillButton("Räkna rutt", primary = true, enabled = ready && enough, onClick = onCompute)
            } else {
                val enough = if (session.verktyg == RitVerktyg.UNDVIK) line.isNotEmpty() else line.size >= 2
                PillButton("Spara ${session.verktyg.label.lowercase()}", primary = true, enabled = enough, onClick = onSaveMark)
            }
            PillButton("Favoriter", onClick = onFavorites)
            PillButton("Stäng", onClick = onClose)
        }
    }
}

/** Namnge eller byt namn. */
@Composable
fun NameDialog(title: String, initial: String, note: String? = null, confirm: String = "Spara", onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(initial) }
    Panel(onDismiss) {
        Text(title, color = GuideColors.OnSurface, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        OutlinedTextField(value = name, onValueChange = { name = it.take(80) }, singleLine = true, modifier = Modifier.fillMaxWidth(), label = { Text("Namn") })
        note?.let { Text(it, color = GuideColors.OnSurfaceVariant, fontSize = 13.sp) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End), modifier = Modifier.fillMaxWidth()) {
            PillButton("Avbryt", onClick = onDismiss)
            PillButton(confirm, primary = true) { onSave(name) }
        }
    }
}

/** Ett kort meddelande (till exempel resultatet av en import). */
@Composable
fun NoteDialog(text: String, onDismiss: () -> Unit) {
    Panel(onDismiss) {
        Text(text, color = GuideColors.OnSurface, fontSize = 16.sp)
        Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) { PillButton("OK", onClick = onDismiss) }
    }
}

/** Vad användaren kan göra med en post i favoritlistan. */
data class FavoriteActions(
    val run: (SparadPost) -> Unit,
    val show: (SparadPost) -> Unit,
    val exportGpx: (SparadPost) -> Unit,
    val exportOsm: (SparadPost) -> Unit,
    val importGpx: () -> Unit,
    val exportTrack: () -> Unit,
    val saveTrack: () -> Unit,
)

/**
 * Favoritlistan: sparade rutter, egna genvägar och markeringar. Spara, namnge, byt namn, radera,
 * öppna. Allt ligger på enheten. Varje rad visar varifrån linjen kommer och vad den bevisar.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FavoritesDialog(
    library: RouteLibrary,
    trackAvailable: Boolean,
    routeAllowed: Boolean,
    actions: FavoriteActions,
    onDismiss: () -> Unit,
) {
    val items by library.items.collectAsState()
    var filter by remember { mutableStateOf<Slag?>(null) }
    var open by remember { mutableStateOf<String?>(null) }
    var renaming by remember { mutableStateOf<SparadPost?>(null) }
    var deleting by remember { mutableStateOf<SparadPost?>(null) }
    val shown = items.filter { filter == null || it.slag == filter }

    Panel(onDismiss) {
        Text("Favoriter", color = GuideColors.OnSurface, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text("Sparade rutter, egna genvägar och markeringar. Allt ligger bara på den här enheten.", color = GuideColors.OnSurfaceVariant, fontSize = 13.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            PillButton("Alla", primary = filter == null) { filter = null }
            Slag.entries.forEach { s -> PillButton(s.label, primary = filter == s) { filter = s } }
        }
        if (shown.isEmpty()) {
            Text(
                if (items.isEmpty()) "Inget sparat än. Öppna \"Rita\" och rita en rutt eller en genväg, eller läs in en GPX-fil." else "Inget av det slaget sparat.",
                color = GuideColors.OnSurfaceVariant, fontSize = 15.sp,
            )
        }
        LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(shown, key = { it.id }) { post ->
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(GuideColors.SurfaceHigh)
                        .clickable { open = if (open == post.id) null else post.id }.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text((if (post.favorit) "★ " else "") + post.namn, color = GuideColors.OnSurface, fontSize = 18.sp)
                            Text(
                                "${post.slag.label} · ${if (post.linje.size == 1) "punkt" else Geo.formatDistance(post.langdMeter)}" +
                                    (if (post.slag == Slag.RUTT) " · ${post.profil.label}" else "") +
                                    (if (post.slag != Slag.RUTT) if (post.aktiv) " · aktiv" else " · avstängd" else ""),
                                color = GuideColors.OnSurfaceVariant, fontSize = 13.sp,
                            )
                            Text("${post.grund.label} · ${post.grund.status}", color = if (post.grund.ownObservation) GuideColors.Warm else GuideColors.OnSurfaceVariant, fontSize = 12.sp)
                        }
                    }
                    if (open == post.id) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            when (post.slag) {
                                Slag.RUTT -> PillButton("Kör", primary = true, enabled = routeAllowed) { actions.run(post) }
                                Slag.GENVAG -> PillButton("Gå genvägen", primary = true, enabled = routeAllowed) { actions.run(post) }
                                else -> {}
                            }
                            PillButton("Visa") { actions.show(post) }
                            if (post.slag != Slag.RUTT) PillButton(if (post.aktiv) "Stäng av" else "Slå på") { library.setActive(post.id, !post.aktiv) }
                            PillButton(if (post.favorit) "Ta bort ★" else "★ Favorit") { library.setFavorite(post.id, !post.favorit) }
                            PillButton("Byt namn") { renaming = post }
                            if (post.linje.size >= 2) PillButton("GPX") { actions.exportGpx(post) }
                            if (post.slag == Slag.GENVAG) PillButton("OSM-fil") { actions.exportOsm(post) }
                            PillButton("Radera") { deleting = post }
                        }
                    }
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            PillButton("Läs in GPX", onClick = actions.importGpx)
            if (trackAvailable) {
                PillButton("Spåret som GPX", onClick = actions.exportTrack)
                PillButton("Spara spåret", onClick = actions.saveTrack)
            }
            PillButton("Stäng", onClick = onDismiss)
        }
    }
    renaming?.let { post ->
        NameDialog("Byt namn", post.namn, onSave = { library.rename(post.id, it); renaming = null }, onDismiss = { renaming = null })
    }
    deleting?.let { post ->
        Panel({ deleting = null }) {
            Text("Radera \"${post.namn}\"?", color = GuideColors.OnSurface, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text("Posten tas bort från enheten. Det går inte att ångra.", color = GuideColors.OnSurfaceVariant, fontSize = 14.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End), modifier = Modifier.fillMaxWidth()) {
                PillButton("Avbryt") { deleting = null }
                PillButton("Radera", primary = true) { library.delete(post.id); if (open == post.id) open = null; deleting = null }
            }
        }
    }
}
