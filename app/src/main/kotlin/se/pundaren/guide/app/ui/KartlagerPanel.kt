package se.pundaren.guide.app.ui

import androidx.compose.foundation.background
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import se.pundaren.guide.app.KartlagerController
import se.pundaren.guide.app.KartlagerTillstand
import se.pundaren.guide.kartlager.Grindbesked
import se.pundaren.guide.kartlager.Kartlager
import se.pundaren.guide.kartlager.Lagerval
import se.pundaren.guide.kartlager.Nedladdningsplan
import se.pundaren.guide.kartlager.OfflineStatus
import se.pundaren.guide.kartlager.Omrade
import se.pundaren.guide.kartlager.Verifieringsstatus
import se.pundaren.guide.kartlager.Visningslage
import java.time.LocalDate
import kotlin.math.floor

/**
 * Lagerväljaren (etapp 5): slå på och av, ordning, genomskinlighet, årtal, upphov och licens per lager,
 * och valbar nedladdning av det synliga området där licensen tillåter det. Överst i listan ritas överst.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun KartlagerPanel(
    kartlager: KartlagerController,
    synligt: () -> Omrade?,
    zoom: () -> Double?,
    onDismiss: () -> Unit,
) {
    val s by kartlager.state.collectAsState()
    val idag = LocalDate.now()
    Panel(onDismiss) {
        Column(Modifier.heightIn(max = 720.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Kartlager", color = GuideColors.Guide, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Text(
                "Online-lager hämtas från källan över nätet. Nedladdade områden fungerar utan nät. " +
                    "Rutten, positionen och beskeden påverkas aldrig av vilka lager som syns.",
                color = GuideColors.OnSurfaceVariant, fontSize = 13.sp,
            )
            s.katalogfel?.let { Text("Katalogen kunde inte läsas: $it", color = GuideColors.Error, fontSize = 14.sp) }

            ProxyRad(s, kartlager)
            MimerKartApiSektion(s, kartlager, synligt)

            s.pagaende?.let { p ->
                Text("Laddar ner ${p.lagerId}: ${p.klara} av ${p.totalt} rutor, ${p.byte / 1_000_000} MB", color = GuideColors.OnSurface, fontSize = 14.sp)
                PillButton("Avbryt nedladdningen") { kartlager.avbrytNedladdning() }
            }
            s.meddelande?.let { Text(it, color = GuideColors.OnSurface, fontSize = 14.sp) }

            val katalog = s.katalog ?: return@Column
            for (v in s.lista.lista.asReversed()) {
                val l = katalog.lager(v.id) ?: continue
                // Nyckel per lager-id: kortets tillstånd (t.ex. ett öppet nedladdningsformulär) följer
                // lagret när ordningen ändras med Upp/Ned, inte platsen i listan.
                key(l.id) { LagerKort(l, v, s, kartlager, idag, synligt, zoom) }
            }
        }
    }
}

@Composable
private fun ProxyRad(s: KartlagerTillstand, kartlager: KartlagerController) {
    var text by remember { mutableStateOf(s.proxy) }
    var fel by remember { mutableStateOf(false) }
    Text("Kartproxy för Lantmäteriet och Mapillary (https, t.ex. via Tailscale Serve på ledig port)", color = GuideColors.OnSurface, fontSize = 14.sp)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(value = text, onValueChange = { text = it; fel = false }, singleLine = true, modifier = Modifier.weight(1f), placeholder = { Text("https://mimer.<tailnet>.ts.net") })
        PillButton("Spara") { fel = !kartlager.sattProxy(text) }
    }
    if (fel) Text("Bara en https-adress utan frågedel godtas.", color = GuideColors.Error, fontSize = 13.sp)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LagerKort(
    l: Kartlager, v: Lagerval, s: KartlagerTillstand, kartlager: KartlagerController, idag: LocalDate,
    synligt: () -> Omrade?, zoom: () -> Double?,
) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(GuideColors.SurfaceHigh).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(l.titel, color = GuideColors.OnSurface, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(l.utgivare + if (l.grupp == se.pundaren.guide.kartlager.Grupp.OVERLAGG) " · överlägg" else " · bakgrund", color = GuideColors.OnSurfaceVariant, fontSize = 12.sp)
            }
            Switch(checked = v.pa, onCheckedChange = { kartlager.vaxla(l.id, it) })
        }
        val varningar = buildList {
            if (l.kraverProxy && s.proxy.isEmpty()) add("Kräver kartproxyn, som inte är inställd.")
            if (l.upphort(idag)) add("Tjänsten upphörde ${l.giltigTill}. Bara nedladdade områden kan visas.")
            else if (l.giltigTill != null) add("Fri strömning upphör ${l.giltigTill}. ${l.giltighetsnot.orEmpty()}")
        }
        varningar.forEach { Text(it, color = GuideColors.Warm, fontSize = 13.sp) }

        if (v.pa) {
            Text("Genomskinlighet ${(v.opacitet * 100).toInt()} %", color = GuideColors.OnSurfaceVariant, fontSize = 13.sp)
            Slider(value = v.opacitet, onValueChange = { kartlager.opacitet(l.id, it) }, valueRange = 0.1f..1f)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton("Upp") { kartlager.flytta(l.id, +1) }
                PillButton("Ned") { kartlager.flytta(l.id, -1) }
            }
            if (l.harArval) {
                Text("Årtal", color = GuideColors.OnSurfaceVariant, fontSize = 13.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (a in l.ar) {
                        val namn = a.ar + when (a.tackning) { Verifieringsstatus.MISSING -> " (tom över Orsa)"; Verifieringsstatus.ACCEPT -> ""; else -> " (?)" }
                        PillButton(namn, primary = v.ar == a.ar) { kartlager.ar(l.id, a.ar) }
                    }
                }
            }
            val filer = s.nedladdade.filter { it.lagerId == l.id }
            if (filer.isNotEmpty()) {
                Text("Visa från", color = GuideColors.OnSurfaceVariant, fontSize = 13.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    PillButton("Online", primary = v.lage == Visningslage.Online) { kartlager.lage(l.id, Visningslage.Online) }
                    for (f in filer) {
                        PillButton("${f.namn} (${f.byte / 1_000_000} MB)", primary = v.lage == Visningslage.Offline(f.fil.name)) { kartlager.lage(l.id, Visningslage.Offline(f.fil.name)) }
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (f in filer) PillButton("Ta bort ${f.namn}") { kartlager.taBort(f) }
                }
            }
        }

        Text("Upphov: ${l.upphov}", color = GuideColors.OnSurfaceVariant, fontSize = 12.sp)
        Text("Licens: ${l.licens.namn} (${l.licens.kalla})", color = GuideColors.OnSurfaceVariant, fontSize = 12.sp)
        l.licensnot?.let { Text(it, color = GuideColors.OnSurfaceVariant, fontSize = 12.sp) }
        val offlineText = when (l.offline.status) {
            OfflineStatus.TILLATEN -> "Nedladdning för offline: tillåten. ${l.offline.grund}"
            OfflineStatus.FORBJUDEN -> "Nedladdning för offline: inte tillåten. ${l.offline.grund}"
            OfflineStatus.NOT_VERIFIED -> "Nedladdning för offline: villkoren är inte verifierade."
        }
        Text(offlineText, color = GuideColors.OnSurfaceVariant, fontSize = 12.sp)

        if (l.offline.status == OfflineStatus.TILLATEN && s.pagaende == null) Nedladdningsval(l, v, kartlager, synligt, zoom)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Nedladdningsval(l: Kartlager, v: Lagerval, kartlager: KartlagerController, synligt: () -> Omrade?, zoom: () -> Double?) {
    var oppen by remember(l.id) { mutableStateOf(false) }
    if (!oppen) { PillButton("Ladda ner synligt område …") { oppen = true }; return }
    // Området och zoomen läses när formuläret öppnas, och igen vid "Försök igen" om kartan inte var klar.
    var forsok by remember(l.id) { mutableIntStateOf(0) }
    val omrade = remember(l.id, forsok) { synligt() }
    val nu = remember(l.id, forsok) { zoom() }
    if (omrade == null || nu == null) {
        Text("Kartan är inte klar än.", color = GuideColors.Error, fontSize = 13.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PillButton("Försök igen") { forsok++ }
            PillButton("Stäng") { oppen = false }
        }
        return
    }
    val fran = floor(nu).toInt().coerceIn(l.minZoom, l.maxZoom)
    var till by remember(l.id) { mutableStateOf(minOf(fran + 2, l.maxZoom)) }
    var namn by remember(l.id) { mutableStateOf("omrade") }
    Text("Synligt område, zoom $fran till $till", color = GuideColors.OnSurface, fontSize = 14.sp)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (z in fran..minOf(fran + 5, l.maxZoom)) PillButton("z$z", primary = z == till) { till = z }
    }
    val plan = Nedladdningsplan(l, v.ar, omrade, fran..till)
    Text("${plan.antalRutor} rutor, cirka ${plan.uppskattadeByte / 1_000_000} MB (uppskattat)", color = GuideColors.OnSurfaceVariant, fontSize = 13.sp)
    OutlinedTextField(value = namn, onValueChange = { namn = it.take(32) }, singleLine = true, label = { Text("Namn") })
    when (val b = kartlager.prova(l, v.ar, omrade, fran..till)) {
        is Grindbesked.Nekad -> Text(b.skal, color = GuideColors.Warm, fontSize = 13.sp)
        Grindbesked.Tillaten -> PillButton("Ladda ner", primary = true) { kartlager.laddaNer(l, v.ar, omrade, fran..till, namn); oppen = false }
    }
    PillButton("Stäng") { oppen = false }
}

@Composable
private fun MimerKartApiSektion(s: KartlagerTillstand, kartlager: KartlagerController, synligt: () -> Omrade?) {
    var apiText by remember { mutableStateOf(s.mimerApiBas) }
    var tokenText by remember { mutableStateOf("") }
    var visaToken by remember { mutableStateOf(false) }
    var fel by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(GuideColors.SurfaceHigh).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Mimer kart-API (GeoJSON)", color = GuideColors.OnSurface, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "Hämtar GeoJSON, visningsrättsbesked, dataversion och upphov från /api/map/display/layers för kartans aktuella utsnitt.",
                    color = GuideColors.OnSurfaceVariant, fontSize = 12.sp,
                )
            }
            PillButton(if (s.mimerLaddar) "Hämtar…" else "Uppdatera") {
                if (!s.mimerLaddar) kartlager.hamtaMimerLager(synligt())
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = apiText,
                onValueChange = { apiText = it; fel = false },
                singleLine = true,
                modifier = Modifier.weight(1f),
                placeholder = { Text("https://mimer.<tailnet>.ts.net") },
            )
            PillButton("Spara") { fel = !kartlager.sattMimerApiBas(apiText, synligt()) }
        }
        if (fel) Text("Bara en https-adress utan frågedel godtas.", color = GuideColors.Error, fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            PillButton(if (s.mimerHarToken) "Ändra token (sparad)" else "Behörighetstoken (valfri)") { visaToken = !visaToken }
            if (s.mimerHarToken) PillButton("Rensa token") { tokenText = ""; kartlager.sattMimerToken("", synligt()) }
        }
        if (visaToken) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = tokenText,
                    onValueChange = { tokenText = it },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Bearer-token från Mimer") },
                )
                PillButton("Spara") { kartlager.sattMimerToken(tokenText, synligt()); tokenText = ""; visaToken = false }
            }
        }
        s.mimerFel?.let { Text(it, color = GuideColors.Error, fontSize = 13.sp) }
        if (s.mimerApiBas.isNotBlank() && s.mimerLager.isEmpty() && !s.mimerLaddar && s.mimerFel == null) {
            Text("Flytta kartan eller tryck Uppdatera för att hämta lager för aktuellt utsnitt.", color = GuideColors.OnSurfaceVariant, fontSize = 12.sp)
        }
        for (l in s.mimerLager) {
            val detaljer = buildList {
                if (l.farVisas()) {
                    add("${l.featureCount} objekt" + if (l.truncated) " (begränsat)" else "")
                    l.versionText()?.let { add("v $it") }
                    l.attribution?.text()?.let { add(it) }
                } else {
                    add(l.statusSv.ifBlank { l.status })
                    l.versionText()?.let { add("v $it") }
                }
            }.joinToString(" · ")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(l.labelSv, color = GuideColors.OnSurface, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Text(
                        detaljer,
                        color = if (l.farVisas()) GuideColors.OnSurfaceVariant else GuideColors.Warm,
                        fontSize = 12.sp,
                    )
                }
                Switch(
                    checked = l.id in s.mimerValda && l.farVisas(),
                    enabled = l.farVisas() && s.mimerApiBas.isNotBlank(),
                    onCheckedChange = { kartlager.vaxlaMimer(l.id, it) },
                )
            }
        }
    }
}
