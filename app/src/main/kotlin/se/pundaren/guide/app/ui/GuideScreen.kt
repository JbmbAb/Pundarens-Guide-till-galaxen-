package se.pundaren.guide.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.launch
import se.pundaren.guide.app.ConvoyPhase
import se.pundaren.guide.convoy.Freshness
import se.pundaren.guide.app.AppGraph
import se.pundaren.guide.app.MapController
import se.pundaren.guide.app.MapStyle
import se.pundaren.guide.engine.api.TailCandidate
import se.pundaren.guide.truth.api.GeoPoint
import se.pundaren.guide.truth.api.GuidancePhase
import se.pundaren.guide.truth.api.PositionQuality
import se.pundaren.guide.truth.api.TravelMode
import se.pundaren.guide.truth.core.geo.Geo
import se.pundaren.guide.truth.core.handduk.DepartureCheck
import se.pundaren.guide.truth.core.platser.PlaceKind
import se.pundaren.guide.truth.core.ritning.Gpx
import se.pundaren.guide.truth.core.ritning.Grund
import se.pundaren.guide.truth.core.ritning.Linjer
import se.pundaren.guide.truth.core.ritning.OsmAndring
import se.pundaren.guide.truth.core.ritning.Profil
import se.pundaren.guide.truth.core.ritning.Slag
import se.pundaren.guide.truth.core.ritning.SparadPost
import se.pundaren.guide.truth.device.NavigatorStatus
import se.pundaren.guide.truth.device.RitFraga
import se.pundaren.guide.truth.device.RoutePlan
import se.pundaren.guide.truth.device.TestDrive
import se.pundaren.guide.voice.VoiceStatus
import java.time.Instant
import java.time.ZoneId

/** Ett mål som turen kan fortsätta mot efter ett stopp. */
private data class Onward(val point: GeoPoint, val name: String)

/** Ett valt mål som räknas eller har räknats. */
private data class Proposal(
    /** Löpnummer, så att ett sent ruttsvar inte skriver över ett nyare val. */
    val request: Int,
    val name: String,
    val plan: RoutePlan?,
    val error: String?,
    val origin: Origin?,
    /** Målet turen var på väg mot när ett matstopp valdes. Erbjuds igen efter stoppet. */
    val onward: Onward? = null,
    /** Det användaren ritade, om förslaget kommer från ritläget eller favoritlistan. */
    val drawn: RitFraga? = null,
)

/** Panelerna som kan ligga över kartan, en i taget. */
private enum class Sheet { DESTINATION, IMPROBABILITY, SNACKS, WRONG_QUESTION, PROTOCOL, HOME, ENCYCLOPEDIA, CONVOY, FAVORITES, KARTLAGER }

/** En fil som väntar på att användaren väljer var den ska sparas. */
private data class PendingExport(val fileName: String, val content: String)

/** Det som ska namnges innan det sparas i favoritlistan. */
private data class PendingSave(val slag: Slag, val grund: Grund, val line: List<GeoPoint>, val profil: Profil, val points: List<GeoPoint>, val suggestion: String)

/**
 * Huvudskärmen. Uppifrån och ned: sanningsremsan (sant, turkost), kartan, och ovanpå kartan
 * svansytan (Guiden, lila) och knapparna. Nödkortet lägger sig över allt utom sanningsremsan.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun GuideScreen(graph: AppGraph, map: MapController, onRequestLocation: () -> Unit) {
    val navigator = graph.navigator
    val guidance by navigator.display.guidance.collectAsState()
    val mapData by navigator.display.map.collectAsState()
    val power by navigator.display.power.collectAsState()
    val position by navigator.state.position.collectAsState()
    val safety by navigator.state.safety.collectAsState()
    val status by navigator.status.collectAsState()
    val simulating by navigator.simulating.collectAsState()
    val places by navigator.places.collectAsState()
    val activePackage by navigator.activePackage.collectAsState()
    val track by navigator.track.collectAsState()
    val convoy by graph.convoy.view.collectAsState()
    val voiceStatus by graph.voice.status.collectAsState()
    val shownTail by graph.stage.shown.collectAsState()
    val settings by graph.settings.value.collectAsState()
    val protocol by graph.protocols.view.collectAsState()
    val kartlager by graph.kartlager.state.collectAsState()
    val gatubild by graph.gatubilder.vy.collectAsState()
    val scope = rememberCoroutineScope()

    var sheet by remember { mutableStateOf<Sheet?>(null) }
    var proposal by remember { mutableStateOf<Proposal?>(null) }
    var requests by remember { mutableIntStateOf(0) }
    var onward by remember { mutableStateOf<Onward?>(null) }
    var sourceOf by remember { mutableStateOf<TailCandidate?>(null) }
    var following by remember { mutableStateOf(true) }
    // Ruttritning och favoriter (etapp 5).
    var drawing by remember { mutableStateOf<RitSession?>(null) }
    var pendingSave by remember { mutableStateOf<PendingSave?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var pendingExport by remember { mutableStateOf<PendingExport?>(null) }
    val libraryItems by graph.library.items.collectAsState()
    val context = LocalContext.current

    // Export och import går genom Androids filväljare: användaren väljer själv fil och plats.
    // Appen behöver ingen lagringsbehörighet och skickar ingenting någonstans.
    fun writeExport(uri: android.net.Uri?) {
        val export = pendingExport ?: return
        pendingExport = null
        if (uri == null) return
        note = runCatching {
            context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(export.content.toByteArray()) }
            graph.log.line("EXPORT ${export.fileName} (${export.content.length} tecken)")
            "Sparad som ${export.fileName}."
        }.getOrElse { "Filen kunde inte skrivas: ${it.message}" }
    }
    val gpxExporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/gpx+xml")) { writeExport(it) }
    val osmExporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/xml")) { writeExport(it) }
    fun export(fileName: String, content: String, osm: Boolean = false) {
        pendingExport = PendingExport(fileName, content)
        if (osm) osmExporter.launch(fileName) else gpxExporter.launch(fileName)
    }
    val gpxImporter = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        note = runCatching {
            val bytes = context.contentResolver.openInputStream(uri)!!.use { input ->
                val buffer = input.readNBytesCompat(MAX_GPX_BYTES + 1)
                require(buffer.size <= MAX_GPX_BYTES) { "filen är större än ${MAX_GPX_BYTES / 1_000_000} MB" }
                buffer
            }
            val doc = Gpx.parse(bytes.decodeToString())
            val saved = ArrayList<String>()
            doc.allaLinjer.filter { it.punkter.size >= 2 }.forEachIndexed { i, l ->
                val name = l.namn ?: doc.namn ?: "GPX ${i + 1}"
                graph.library.add(Slag.RUTT, name, Grund.GPX, Linjer.simplify(l.punkter, 1.0), Profil.GANG)?.let { saved += it.namn }
            }
            if (saved.isEmpty() && doc.vagpunkter.size >= 2) {
                val pts = doc.vagpunkter.map { it.second }
                graph.library.add(Slag.RUTT, doc.namn ?: "GPX-punkter", Grund.GPX, pts, Profil.GANG, pts)?.let { saved += it.namn }
            }
            graph.log.line("IMPORT GPX: ${saved.size} rutt(er)")
            if (saved.isEmpty()) "GPX-filen hade inga linjer att spara." else "Inläst: ${saved.joinToString()}. Ursprunget är okänt för appen (MISSING) och linjerna är inte kontrollerade."
        }.getOrElse { "GPX-filen kunde inte läsas: ${it.message}" }
    }

    val navigating = guidance.phase == GuidancePhase.NAVIGATING || guidance.phase == GuidancePhase.REROUTING
    /** En tur eller provtur visas: pågående, eller framme men inte kvitterad. */
    val busy = navigating || guidance.phase == GuidancePhase.ARRIVED || simulating
    val bbox = activePackage?.manifest?.omradeBbox
    val mode = if (busy) guidance.travelMode else settings.travelMode

    /**
     * Varifrån rutter och sökningar utgår. En verklig start kräver en aktuell position som ligger
     * inom kartpaketet. Under en provtur gäller provturens läge. Annars utgår allt från orten
     * närmast kartans mitt, så att starten ligger vid en väg, och rutten kan bara köras som provtur.
     */
    fun origin(): Origin? {
        val here = mapData.position
        if (simulating) return here?.let { Origin(it, real = false, name = "provturens läge") }
        // Läses av här och inte ur sammansättningen, så att ett anrop utifrån (kartans långtryck) ser paketet som gäller nu.
        val box = activePackage?.manifest?.omradeBbox
        val real = position.quality != PositionQuality.LOST && here != null &&
            (box == null || (here.lon >= box[0] && here.lon <= box[2] && here.lat >= box[1] && here.lat <= box[3]))
        if (real) return Origin(here!!, real = true, name = null)
        val center = map.center() ?: return null
        val startPlace = places.places.filter { it.kind == PlaceKind.SETTLEMENT && it.subKind in setOf("city", "town", "village") }
            .minByOrNull { Geo.distanceMeters(center, it.point) }
        return Origin(startPlace?.point ?: center, real = false, name = startPlace?.name)
    }

    fun propose(destination: GeoPoint, name: String, then: Onward? = null) {
        val from = origin()
        val request = ++requests
        if (from == null) {
            proposal = Proposal(request, name, null, "Ingen startpunkt än. Vänta på kartan eller på en position.", null, then)
            return
        }
        proposal = Proposal(request, name, null, null, from, then)
        scope.launch {
            val result = navigator.plan(destination, name, from = from.point)
            // Bara om det här fortfarande är det senaste valet, och det inte har avbrutits.
            if (proposal?.request == request) {
                proposal = Proposal(request, name, result.getOrNull(), result.exceptionOrNull()?.message, from, then)
            }
        }
    }

    /** Ett förslag ur det användaren ritade eller sparade. Räknas på enheten som alla andra rutter. */
    fun proposeDrawn(request: RitFraga) {
        val from = origin()
        val request0 = ++requests
        proposal = Proposal(request0, request.namn, null, null, from, drawn = request)
        scope.launch {
            val result = navigator.planDrawn(request, from = from?.point)
            if (proposal?.request == request0) {
                proposal = Proposal(request0, request.namn, result.getOrNull(), result.exceptionOrNull()?.message, from, drawn = request)
            }
        }
    }

    fun runSaved(post: SparadPost) {
        sheet = null
        drawing = null
        val request = when {
            post.slag == Slag.GENVAG -> RitFraga.Folj(post.line(), Profil.GANG, post.grund, "genvägen ${post.namn}")
            // En rutt av utritade punkter räknas om mot kartdata som gäller nu, med aktiva markeringar.
            post.punkter.size >= 2 && post.grund in setOf(Grund.KARTDATA, Grund.HOPFOGAD, Grund.GPX) ->
                RitFraga.Punkter(post.points(), post.profil, graph.library.hansyn(false), graph.library.activeShortcuts(), post.namn)
            else -> RitFraga.Folj(post.line(), post.profil, post.grund, post.namn)
        }
        proposeDrawn(request)
    }

    fun computeDrawing(session: RitSession) {
        val here = mapData.position?.takeIf { origin()?.real == true }
        val request = when (session.verktyg) {
            RitVerktyg.PUNKTER -> RitFraga.Punkter(
                points = listOfNotNull(here?.takeIf { session.franHar }) + session.punkter.toList(),
                profil = session.profil, hansyn = graph.library.hansyn(session.hellreStigar),
                genvagar = graph.library.activeShortcuts(),
            )
            else -> RitFraga.Frihand(
                session.line(), session.profil, session.fast,
                accuracyMeters = ((map.metersPerPixel() ?: 2.0) * 24).coerceIn(5.0, 100.0), // ungefär en fingertopps bredd
            )
        }
        proposeDrawn(request)
    }

    // Kartan får bara sanningsdata.
    LaunchedEffect(activePackage, settings.mapStyle) {
        activePackage?.let { paket ->
            map.show(paket.fil("karta.pmtiles"), settings.mapStyle)
            paket.manifest.omradeBbox?.let { b -> map.startAt(GeoPoint((b[1] + b[3]) / 2, (b[0] + b[2]) / 2), 8.0) }
        }
    }
    LaunchedEffect(places) { map.setPlaces(places) }
    // Kartlagren (etapp 5) ritas under sanningsdatan. Upphovet för det som syns står alltid på kartan.
    // Gatubilder (Mapillary) visas aldrig under en tur: Mapillarys villkor förbjuder användning med sväng-för-sväng-vägledning.
    LaunchedEffect(kartlager, busy) { map.setRasterLayers(kartlager.rasterlager(java.time.LocalDate.now(), navigering = busy)) }
    val gatubildsproxy = kartlager.gatubildsproxy(java.time.LocalDate.now(), navigering = busy)
    LaunchedEffect(gatubildsproxy) { if (gatubildsproxy == null) graph.gatubilder.stang() }
    LaunchedEffect(mapData) {
        map.setRoute(mapData.routeLine)
        map.setDestination(mapData.destination ?: proposal?.plan?.destination)
        map.setPosition(mapData.snappedPosition ?: mapData.position, navigating)
    }
    LaunchedEffect(track) { map.setTrack(track.line) }
    // Användarens egna linjer, i egna färger (aldrig sanningsfärgen).
    LaunchedEffect(libraryItems) {
        fun lines(slag: Slag) = libraryItems.filter { it.slag == slag && it.aktiv }.map { it.line() }
        map.setOverlays(lines(Slag.GENVAG), lines(Slag.UNDVIK), lines(Slag.FOREDRA))
    }
    val sketch = drawing
    val sketchLine = sketch?.line().orEmpty()
    val sketchPoints = sketch?.punkter?.toList().orEmpty()
    LaunchedEffect(sketchLine, sketchPoints, sketch?.verktyg) {
        map.setSketch(if (sketchLine.size >= 2) sketchLine else emptyList(), sketchPoints + sketchLine.take(if (sketchLine.size == 1) 1 else 0), sketch?.verktyg?.color ?: MapController.SKETCH_ROUTE)
    }
    LaunchedEffect(convoy.peer) {
        val peer = convoy.peer
        map.setPeer(peer?.takeIf { it.presentation.showOnMap }?.point, peer?.presentation?.freshness ?: Freshness.STALE)
    }
    LaunchedEffect(proposal) {
        map.setPreview(proposal?.plan?.line.orEmpty())
        map.setDestination(mapData.destination ?: proposal?.plan?.destination)
    }
    // Kartans långtryck anropas långt efter att den här sammansättningen gjordes. Hanteraren hålls
    // därför aktuell, så att den ser om en tur pågår just nu och inte hur det var vid starten.
    val longPress by rememberUpdatedState<(GeoPoint) -> Unit> { point ->
        if (!busy && !safety.emergencyActive && drawing == null) propose(point, "Punkt på kartan")
    }
    // I ritläget med Punkter blir ett kort tryck på kartan en ny punkt.
    val tap by rememberUpdatedState<(GeoPoint) -> Boolean> { point ->
        val d = drawing
        if (d != null && d.verktyg == RitVerktyg.PUNKTER && !safety.emergencyActive) {
            d.punkter.add(point); true
        } else if (d == null && gatubildsproxy != null && !busy && !safety.emergencyActive && proposal == null) {
            // Med Mapillary-lagret på visar ett tryck närmaste gatubild (bara när användaren själv trycker).
            graph.gatubilder.visaNara(point, gatubildsproxy); true
        } else false
    }
    LaunchedEffect(Unit) {
        map.onFollowingChanged = { following = it }
        map.onLongPress = { point -> longPress(point) }
        map.onTap = { point -> tap(point) }
        map.onCameraIdle = { omrade -> graph.kartlager.vidKartutsnitt(omrade) }
    }

    val systemNote = when (val s = status) {
        NavigatorStatus.Starting -> "Laddar offlinepaketet …"
        is NavigatorStatus.NoPackage -> s.reason
        is NavigatorStatus.Failed -> s.reason
        is NavigatorStatus.Ready -> null
    }
    val voiceNote = when (val v = voiceStatus) {
        VoiceStatus.Starting -> "Rösten startar …"
        is VoiceStatus.Failed -> "Ingen röst: ${v.reason}"
        is VoiceStatus.Ready -> if (settings.instructionsMuted) "Körriktningsrösten är avstängd" else null
    }

    Column(Modifier.fillMaxSize().background(GuideColors.Background)) {
        // Sanningsremsan ligger utanför kartans yta. Inget i Box nedan kan täcka den (N-6).
        TruthStrip(TruthStripModel(guidance, position, systemNote, simulating, voiceNote))

        Box(Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(factory = { map.view }, modifier = Modifier.fillMaxSize())
            // Fingerritning ovanpå kartan, bara i ritläget och inte under nödläget.
            drawing?.let { if (!safety.emergencyActive && proposal == null) DrawingOverlay(it, map) }

            Text(
                (listOf("© OpenStreetMap contributors") + kartlager.upphov(java.time.LocalDate.now(), navigering = busy)).distinct().joinToString("\n"),
                color = GuideColors.OnSurfaceVariant, fontSize = 11.sp,
                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).background(GuideColors.Background.copy(alpha = 0.6f)).padding(horizontal = 6.dp, vertical = 2.dp),
            )

            if (!safety.emergencyActive) {
                // Svansytan: Guidens plats på kartskärmen.
                Column(Modifier.align(Alignment.TopStart).padding(16.dp).widthIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    shownTail?.let { tail -> TailBubble(tail, onLongPress = { sourceOf = tail }) }
                }

                proposal?.let { p ->
                    // Handduken: avfärdskontrollen räknas på de värden som gäller just nu.
                    val check = p.plan?.let { plan ->
                        remember(plan, power, settings.home, position.quality, bbox) {
                            DepartureCheck.build(
                                batteryPercent = power.batteryPercent, charging = power.charging, packageBbox = bbox,
                                origin = plan.origin, destination = plan.destination, home = settings.home,
                                arrivalUtc = Instant.now().plusSeconds(plan.seconds.toLong()),
                                // En start som inte är enhetens verkliga position räknas inte som aktuell position.
                                positionQuality = if (p.origin?.real == true) position.quality else PositionQuality.LOST,
                                zone = ZoneId.systemDefault(),
                            )
                        }
                    }
                    ProposalCard(
                        proposal = p, check = check, mode = mode, replacesRoute = navigating,
                        onSave = p.plan?.takeIf { p.drawn != null }?.let { plan ->
                            {
                                val points = (p.drawn as? RitFraga.Punkter)?.points.orEmpty()
                                pendingSave = PendingSave(Slag.RUTT, plan.basis, plan.line, plan.profil ?: Profil.GANG, points, p.name)
                            }
                        },
                        onStart = { p.plan?.let { onward = p.onward; navigator.start(it) }; proposal = null; drawing = null },
                        onTestDrive = { factor, deviate ->
                            p.plan?.let {
                                onward = p.onward
                                navigator.start(it, TestDrive(factor, if (deviate) setOf(40, 120, 200) else emptySet()))
                            }
                            proposal = null
                            drawing = null
                        },
                        onCancel = { proposal = null },
                        modifier = Modifier.align(Alignment.Center),
                    )
                }

                Column(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    // Don't Panic: kort tryck ger en rad ur arkivet (via SafetyGate), långt tryck öppnar nödkortet.
                    Box(
                        Modifier.align(Alignment.End).size(132.dp).clip(CircleShape)
                            .background(Brush.linearGradient(listOf(GuideColors.Guide, GuideColors.GuideDim)))
                            .combinedClickable(onClick = { graph.requestWisdom() }, onLongClick = { navigator.setEmergency(true) }),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("DON'T\nPANIC", color = GuideColors.OnGuide, fontSize = 24.sp, fontWeight = FontWeight.Black, textAlign = TextAlign.Center, lineHeight = 26.sp)
                            Text("håll in: nödkort", color = GuideColors.OnGuide, fontSize = 11.sp)
                        }
                    }

                    val session = drawing
                    if (session != null && !busy) DrawingBar(
                        session = session,
                        hasRealPosition = origin()?.real == true,
                        ready = status is NavigatorStatus.Ready,
                        onCompute = { computeDrawing(session) },
                        onSaveMark = {
                            val slag = session.verktyg.slag ?: return@DrawingBar
                            val grund = if (slag == Slag.GENVAG) Grund.EGEN_STIG else Grund.EGEN_RITAD
                            pendingSave = PendingSave(slag, grund, session.line(), session.profil, emptyList(), slag.label)
                        },
                        onFavorites = { sheet = Sheet.FAVORITES },
                        onClose = { drawing = null },
                    ) else FlowRow(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (busy) {
                            PillButton(if (guidance.phase == GuidancePhase.ARRIVED) "Klar" else "Stopp") {
                                val arrived = guidance.phase == GuidancePhase.ARRIVED
                                val next = onward
                                onward = null
                                // Startpunkten läses av före stoppet: en provtur glömmer sin position när den avslutas.
                                if (arrived && next != null) propose(next.point, next.name)
                                navigator.stop()
                            }
                            if (navigating) PillButton("Fel fråga") { sheet = Sheet.WRONG_QUESTION }
                        } else {
                            PillButton("Vart?", primary = true, enabled = status is NavigatorStatus.Ready) { sheet = Sheet.DESTINATION }
                            PillButton("Lotta mål", enabled = status is NavigatorStatus.Ready) { sheet = Sheet.IMPROBABILITY }
                            PillButton("Rita") { drawing = RitSession(); proposal = null }
                            PillButton("Favoriter") { sheet = Sheet.FAVORITES }
                            PillButton(if (settings.travelMode == TravelMode.FOOT) "Till fots" else "Passagerare") {
                                graph.settings.update { it.copy(travelMode = if (it.travelMode == TravelMode.FOOT) TravelMode.PASSENGER else TravelMode.FOOT) }
                            }
                        }
                        if (guidance.phase != GuidancePhase.ARRIVED) {
                            PillButton("Snacks", enabled = status is NavigatorStatus.Ready) { sheet = Sheet.SNACKS }
                        }
                        PillButton("Hem") { sheet = Sheet.HOME }
                        // Körriktningsrösten av eller på med ett tryck. Sanningsremsan visar ändå varje besked.
                        PillButton(if (settings.instructionsMuted) "Vägröst: av" else "Vägröst: på") {
                            graph.settings.update { it.copy(instructionsMuted = !it.instructionsMuted) }
                        }
                        PillButton(settings.mapStyle.title) {
                            graph.settings.update { it.copy(mapStyle = MapStyle.entries[(it.mapStyle.ordinal + 1) % MapStyle.entries.size]) }
                        }
                        PillButton("Kartlager") { sheet = Sheet.KARTLAGER }
                        if (!following) PillButton("Centrera") { map.recenter() }
                        if (!navigator.hasLocationPermission()) PillButton("Tillåt position") { onRequestLocation() }
                        PillButton("Protokoll") { sheet = Sheet.PROTOCOL }
                        PillButton(
                            when {
                                convoy.peerEmergencyAtUtc != null -> "Convoy: NÖD"
                                convoy.phase == ConvoyPhase.SHARING -> "Convoy: delar"
                                else -> "Convoy"
                            },
                            primary = convoy.peerEmergencyAtUtc != null,
                        ) { sheet = Sheet.CONVOY }
                        // Encyklopedin nås bara när ingen tur pågår. Babel-Stoner och reglagen är egna flikar.
                        if (!busy) PillButton("Encyklopedi") { sheet = Sheet.ENCYCLOPEDIA }
                    }
                }
            } else {
                EmergencyCardView(
                    position = mapData.position, snapshot = position, home = settings.home, batteryPercent = safety.batteryPercent,
                    onReadAloud = { lines -> graph.voice.speakInstruction(lines.joinToString(" ")) },
                    onClose = { graph.voice.stopInstruction(); navigator.setEmergency(false) },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }

    // Encyklopedin är stängd så länge en tur pågår.
    if (busy && sheet == Sheet.ENCYCLOPEDIA) sheet = null
    // Nödläget stänger alla paneler: nödkortet ska aldrig ligga under något annat.
    if (!safety.emergencyActive) when (sheet) {
        Sheet.DESTINATION -> DestinationDialog(
            places = places, near = mapData.position ?: map.center(),
            onPick = { place -> sheet = null; propose(place.point, place.name) },
            onDismiss = { sheet = null },
        )
        Sheet.IMPROBABILITY -> ImprobabilityDialog(
            graph = graph, origin = origin(), mode = mode, places = places,
            onGo = { place -> sheet = null; propose(place.point, place.name) },
            onDismiss = { sheet = null },
        )
        Sheet.SNACKS -> SnackDialog(
            graph = graph, origin = origin(), destination = mapData.destination.takeIf { navigating },
            destinationName = guidance.destinationName.takeIf { navigating }, mode = mode, places = places,
            onGo = { place ->
                sheet = null
                // Väljs ett matstopp under en tur erbjuds det ursprungliga målet igen efter stoppet.
                val then = mapData.destination.takeIf { navigating }?.let { Onward(it, guidance.destinationName ?: "målet") }
                propose(place.point, place.name, then)
            },
            onDismiss = { sheet = null },
        )
        Sheet.WRONG_QUESTION -> WrongQuestionDialog(guidance, onDismiss = { sheet = null })
        Sheet.PROTOCOL -> ProtocolDialog(
            view = protocol, savedCount = remember(protocol) { graph.protocols.saved().size }, directory = graph.protocols.path,
            onDismiss = { sheet = null },
        )
        Sheet.HOME -> HomeDialog(
            home = settings.home, position = mapData.position, positionIsReal = !simulating, track = track,
            wayBack = remember(track, mapData.position) { navigator.wayBack() }, routeAllowed = status is NavigatorStatus.Ready,
            onRouteHome = { sheet = null; settings.home?.let { propose(it, "Hem") } },
            onSaveHere = { mapData.position?.let { here -> graph.settings.update { it.copy(home = here) } } },
            onShowTrack = { sheet = null; map.showLine(track.line) },
            onNewTrack = { navigator.newTrack() },
            onDismiss = { sheet = null },
        )
        Sheet.KARTLAGER -> KartlagerPanel(graph.kartlager, synligt = { map.visibleArea() }, zoom = { map.zoomLevel() }, onDismiss = { sheet = null })
        Sheet.FAVORITES -> FavoritesDialog(
            library = graph.library,
            trackAvailable = track.line.size >= 2 && !track.simulated,
            routeAllowed = status is NavigatorStatus.Ready && !busy,
            actions = FavoriteActions(
                run = ::runSaved,
                show = { post -> sheet = null; if (post.linje.size >= 2) map.showLine(post.line()) else map.showPoint(post.line().first()) },
                exportGpx = { post -> export("${fileSafe(post.namn)}.gpx", Gpx.fromPost(post)) },
                exportOsm = { post -> export("${fileSafe(post.namn)}.osc", OsmAndring.write(listOf(post to OsmAndring.Vagtyp.STIG)), osm = true) },
                importGpx = { gpxImporter.launch(arrayOf("*/*")) },
                exportTrack = {
                    export(
                        "mitt-spar.gpx",
                        Gpx.write(Gpx.Dokument(namn = "Mitt spår", beskrivning = "${Grund.SPAR.label}. Status: ${Grund.SPAR.status}.", spar = listOf(Gpx.Linje("Mitt spår", track.line)))),
                    )
                },
                saveTrack = {
                    pendingSave = PendingSave(Slag.RUTT, Grund.SPAR, Linjer.simplify(track.line, 2.0), Profil.GANG, emptyList(), "Mitt spår")
                },
            ),
            onDismiss = { sheet = null },
        )
        Sheet.CONVOY -> ConvoyDialog(graph, own = mapData.position, onShowPeer = { map.showPoint(it) }, onDismiss = { sheet = null })
        Sheet.ENCYCLOPEDIA -> EncyclopediaDialog(
            graph = graph, position = mapData.position.takeIf { !simulating && position.quality != PositionQuality.LOST }, places = places,
            onDismiss = { sheet = null },
        )
        null -> {}
    }
    gatubild?.let { vy -> GatubildDialog(vy, onBladdra = { graph.gatubilder.bladdra(it) }, onDismiss = { graph.gatubilder.stang() }) }
    sourceOf?.let { tail -> SourceDialog(tail, graph.archive.get(tail.lineId), onDismiss = { sourceOf = null }) }
    pendingSave?.let { save ->
        NameDialog(
            title = "Spara ${save.slag.label.lowercase()}",
            initial = save.suggestion,
            note = "${save.grund.label}. Sparas bara på enheten.",
            onSave = { name ->
                val saved = graph.library.add(save.slag, name, save.grund, save.line, save.profil, save.points)
                pendingSave = null
                if (saved != null && save.slag != Slag.RUTT) drawing?.clear()
                note = if (saved == null) "Kunde inte sparas." else "Sparad: ${saved.namn}." +
                    if (save.slag == Slag.GENVAG || save.slag == Slag.UNDVIK || save.slag == Slag.FOREDRA) " Den används i ruttningen så länge den är aktiv." else ""
            },
            onDismiss = { pendingSave = null },
        )
    }
    note?.let { NoteDialog(it, onDismiss = { note = null }) }
}

private const val MAX_GPX_BYTES = 20_000_000

/** Läser högst [limit] byte (InputStream.readNBytes finns först från API 33). */
private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    while (out.size() < limit) {
        val n = read(buffer, 0, minOf(buffer.size, limit - out.size()))
        if (n < 0) break
        out.write(buffer, 0, n)
    }
    return out.toByteArray()
}

/** Ett filnamn utan tecken som filsystem eller filväljare inte tål. */
private fun fileSafe(name: String): String = name.replace(Regex("[^\\p{L}\\p{N} ._-]"), "_").trim().take(60).ifBlank { "rutt" }

/** Guidens replik. Lila, rundad, och bara här. Långt tryck visar källan (E-1). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TailBubble(tail: TailCandidate, onLongPress: () -> Unit) {
    Column(
        Modifier.clip(RoundedCornerShape(28.dp)).background(GuideColors.SurfaceHigh.copy(alpha = 0.94f))
            .combinedClickable(onClick = {}, onLongClick = onLongPress).padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        Text("GUIDEN · ${originLabel(tail.origin)} · ${tail.lineId}", color = GuideColors.Guide, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Text(tail.text, color = GuideColors.GuideAlt, fontSize = 20.sp, lineHeight = 26.sp)
        Text("håll in för källa", color = GuideColors.OnSurfaceVariant, fontSize = 11.sp)
    }
}

@Composable
private fun ProposalCard(
    proposal: Proposal, check: DepartureCheck?, mode: TravelMode, replacesRoute: Boolean,
    onSave: (() -> Unit)? = null,
    onStart: () -> Unit, onTestDrive: (factor: Int, deviate: Boolean) -> Unit, onCancel: () -> Unit, modifier: Modifier = Modifier,
) {
    val plan = proposal.plan
    val real = proposal.origin?.real == true
    Column(
        modifier.padding(16.dp).widthIn(max = 560.dp).clip(RoundedCornerShape(28.dp)).background(GuideColors.Surface)
            .verticalScroll(rememberScrollState()).padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(proposal.name, color = GuideColors.OnSurface, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        when {
            proposal.error != null -> Text("Ingen rutt: ${proposal.error}", color = GuideColors.Error, fontSize = 16.sp)
            plan == null -> Text("Räknar rutten på enheten …", color = GuideColors.OnSurfaceVariant, fontSize = 16.sp)
            else -> {
                Text(
                    "${Geo.formatDistance(plan.distanceMeters)} · ${durationText(plan.seconds)} · " +
                        (plan.profil?.label?.lowercase() ?: if (mode == TravelMode.FOOT) "till fots" else "som passagerare") + " · ${plan.steps} steg",
                    color = GuideColors.OnSurface, fontSize = 18.sp,
                )
                // Varifrån rutten kommer. En egen linje är egen observation och sägs vara det.
                if (plan.basis != Grund.KARTDATA || proposal.drawn != null) {
                    Text(
                        "${plan.basis.label} · ${plan.basis.status}",
                        color = if (plan.basis.ownObservation) GuideColors.Warm else GuideColors.OnSurfaceVariant, fontSize = 14.sp,
                    )
                }
                if (plan.locked) {
                    Text("Rutten följer linjen och räknas inte om om du viker av. Remsan visar hur långt från linjen du är.", color = GuideColors.OnSurfaceVariant, fontSize = 13.sp)
                }
                plan.notes.forEach { Text("· $it", color = GuideColors.OnSurfaceVariant, fontSize = 13.sp) }
                if (!real) {
                    Text(
                        "Ingen aktuell position inom kartpaketet. Rutten är räknad från ${proposal.origin?.name ?: "kartans mitt"} och kan bara köras som provtur.",
                        color = GuideColors.OnSurfaceVariant, fontSize = 14.sp,
                    )
                }
                if (replacesRoute) Text("Den pågående turen avbryts när den här startar.", color = GuideColors.OnSurfaceVariant, fontSize = 14.sp)
                proposal.onward?.let { Text("Efter stoppet erbjuds turen mot ${it.name} igen.", color = GuideColors.OnSurfaceVariant, fontSize = 14.sp) }
                check?.let { TowelCheck(it) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (plan != null && real) PillButton("Starta", primary = true, onClick = onStart)
            if (onSave != null) PillButton("Spara", onClick = onSave)
            PillButton("Avbryt", onClick = onCancel)
        }
        if (plan != null) {
            // Provtur: simulerad position längs rutten, för att pröva appen utan att röra sig.
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton("Provtur") { onTestDrive(1, false) }
                PillButton("Provtur ×8") { onTestDrive(8, false) }
                PillButton("Avvikelseprov") { onTestDrive(4, true) }
            }
        }
    }
}

@Composable
fun PillButton(text: String, primary: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick, enabled = enabled, shape = CircleShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (primary) GuideColors.Guide else GuideColors.SurfaceHigh,
            contentColor = if (primary) GuideColors.OnGuide else GuideColors.Guide,
        ),
    ) { Text(text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
}
