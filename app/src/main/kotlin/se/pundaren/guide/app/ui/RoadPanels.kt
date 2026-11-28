package se.pundaren.guide.app.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import se.pundaren.guide.app.AppGraph
import se.pundaren.guide.app.Fetched
import se.pundaren.guide.app.RoadReport
import se.pundaren.guide.online.RoadCamera
import se.pundaren.guide.online.RoadEvent
import se.pundaren.guide.online.RoadState
import se.pundaren.guide.online.RoadWeather
import kotlin.math.roundToInt

/*
 * Vägläget: hur vägen är just nu enligt Trafikverket. Händelser, väglag, vägväder och vägkameror nära
 * där man står. Det här är uppgifter om verkligheten och visas rakt, i sanningens färg, utan satir.
 * Ingenting hämtas förrän någon trycker på Hämta, och ingenting här rör appens egen rutt.
 */

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RoadDialog(graph: AppGraph, origin: Origin?, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var km by remember { mutableIntStateOf(50) }
    var busy by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    var report by remember { mutableStateOf<RoadReport?>(null) }

    Panel(onDismiss) {
        Text("Vägläget", color = GuideColors.Truth, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text("Händelser, väglag, vägväder och kameror från Trafikverket, hämtade när du trycker.", color = GuideColors.OnSurfaceVariant, fontSize = 13.sp)
        if (origin == null) {
            Text("Ingen startpunkt än. Vänta på kartan eller på en position.", color = GuideColors.Error, fontSize = 15.sp)
        } else {
            if (!origin.real) Text("Räknat från ${origin.name ?: "kartans mitt"}.", color = GuideColors.OnSurfaceVariant, fontSize = 14.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(20, 50, 100, 200).forEach { r -> PillButton("$r km", primary = r == km) { km = r } }
                PillButton(if (busy) "Hämtar …" else "Hämta", primary = true, enabled = !busy) {
                    busy = true; failure = null
                    scope.launch {
                        try {
                            when (val result = graph.online.roadReport(origin.point, km * 1000)) {
                                is Fetched.Ok -> report = result.value
                                is Fetched.Failed -> { report = null; failure = result.message }
                            }
                        } finally {
                            busy = false
                        }
                    }
                }
            }
        }
        failure?.let { Text(it, color = GuideColors.Error, fontSize = 15.sp) }
        report?.let { r ->
            Column(Modifier.heightIn(max = 640.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // Det som stoppar en resa står överst. Kabelarbeten och annat smått kommer sist.
                val major = r.events.filter { it.major }
                val minor = r.events.filterNot { it.major }
                if (major.isNotEmpty()) {
                    Section("Stor påverkan", null)
                    major.forEach { EventRow(it) }
                }
                Section("Väglag", if (r.states.isEmpty()) "Inga väglagsuppgifter inom $km km." else null)
                Limited(r.states, 5) { StateRow(it) }
                Section("Vägväder", if (r.weather.isEmpty()) "Ingen vägväderstation inom $km km." else null)
                r.weather.forEach { Text(weatherText(it), color = GuideColors.OnSurface, fontSize = 15.sp) }
                Section("Kameror", if (r.cameras.isEmpty()) "Ingen vägkamera inom $km km." else "Tryck på en kamera för senaste bilden.")
                Limited(r.cameras, 4) { CameraRow(graph, it) }
                Section(if (major.isEmpty()) "Händelser" else "Övriga händelser", if (r.events.isEmpty()) "Inga händelser inom $km km." else null)
                Limited(minor, 4) { EventRow(it) }
                if (r.missing.isNotEmpty()) Text("Svarade inte: ${r.missing.joinToString(", ")}.", color = GuideColors.Error, fontSize = 13.sp)
            }
        }
        Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) { PillButton("Stäng", onClick = onDismiss) }
    }
}

@Composable
private fun Section(title: String, note: String?) {
    Text(title, color = GuideColors.Truth, fontSize = 17.sp, fontWeight = FontWeight.Bold)
    note?.let { Text(it, color = GuideColors.OnSurfaceVariant, fontSize = 14.sp) }
}

/** De första raderna, och en knapp för resten, så att en lång lista inte gömmer det som står under. */
@Composable
private fun <T> Limited(items: List<T>, first: Int, row: @Composable (T) -> Unit) {
    var all by remember(items) { mutableStateOf(false) }
    (if (all) items else items.take(first)).forEach { row(it) }
    if (!all && items.size > first) PillButton("Visa alla ${items.size}") { all = true }
}

@Composable
private fun EventRow(event: RoadEvent) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(GuideColors.SurfaceHigh).padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(listOfNotNull(event.type, event.road, event.severity).joinToString(" · "), color = GuideColors.Truth, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        event.header?.let { Text(it, color = GuideColors.OnSurface, fontSize = 16.sp, fontWeight = FontWeight.Bold) }
        event.where?.let { Text(it, color = GuideColors.OnSurface, fontSize = 14.sp) }
        event.message?.let { Text(it, color = GuideColors.OnSurfaceVariant, fontSize = 14.sp) }
    }
}

@Composable
private fun StateRow(state: RoadState) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(GuideColors.SurfaceHigh).padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(listOfNotNull(state.road, state.condition).joinToString(" · "), color = GuideColors.Truth, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        state.where?.let { Text(it, color = GuideColors.OnSurface, fontSize = 14.sp) }
        val details = listOfNotNull(
            state.warnings.takeIf { it.isNotEmpty() }?.let { "Varning: ${it.joinToString(", ")}" },
            state.causes.takeIf { it.isNotEmpty() }?.let { "Orsak: ${it.joinToString(", ")}" },
            state.measures.takeIf { it.isNotEmpty() }?.let { "Åtgärd: ${it.joinToString(", ")}" },
        )
        if (details.isNotEmpty()) Text(details.joinToString(" · "), color = GuideColors.OnSurfaceVariant, fontSize = 14.sp)
    }
}

internal fun degrees(value: Double): String = "${if (value > 0) "+" else ""}${"%.1f".format(value).replace('.', ',')} °C"

internal fun weatherText(w: RoadWeather): String {
    val parts = listOfNotNull(
        w.airCelsius?.let { "luft ${degrees(it)}" },
        w.surfaceCelsius?.let { "vägbana ${degrees(it)}" },
        w.windMetersPerSecond?.let { "vind ${it.roundToInt()} m/s" },
    )
    val time = w.measuredAt?.substringAfter('T')?.take(5)?.let { " (kl. $it)" }.orEmpty()
    return "${w.name}: ${if (parts.isEmpty()) "inga mätvärden" else parts.joinToString(", ")}$time"
}

/** En kamera. Bilden hämtas först när raden öppnas. */
@Composable
private fun CameraRow(graph: AppGraph, camera: RoadCamera) {
    val scope = rememberCoroutineScope()
    var open by remember(camera.id) { mutableStateOf(false) }
    var image by remember(camera.id) { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember(camera.id) { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(GuideColors.SurfaceHigh).clickable {
            open = !open
            val url = camera.photoUrl
            if (open && image == null && url != null) scope.launch {
                image = graph.online.image(url)?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }
                failed = image == null
            }
        }.padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(camera.name, color = GuideColors.OnSurface, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Text(
            listOfNotNull(camera.type, camera.where, camera.photoTime?.substringAfter('T')?.take(5)?.let { "bild kl. $it" }).joinToString(" · "),
            color = GuideColors.OnSurfaceVariant, fontSize = 13.sp,
        )
        if (open) {
            val bitmap = image
            when {
                bitmap != null -> Image(bitmap, contentDescription = camera.name, contentScale = ContentScale.FillWidth, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)))
                camera.photoUrl == null || failed -> Text("Ingen bild att visa just nu.", color = GuideColors.Error, fontSize = 14.sp)
                else -> Text("Hämtar bilden …", color = GuideColors.OnSurfaceVariant, fontSize = 14.sp)
            }
        }
    }
}
