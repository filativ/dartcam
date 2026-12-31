package de.dartcam.app

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.*
import de.dartcam.core.*
import kotlin.math.*

@Composable fun HomeScreen(profiles: List<Profile>, seats: List<Seat>, pick: PlayerActions, c: GameConfig, onConfig: (GameConfig) -> Unit, camText: String, camOk: Boolean, linkText: String, callerText: String, updateText: String, updateReady: Boolean, resumable: Boolean, notice: String?, onDismiss: () -> Unit,
                           go: (Screen) -> Unit, onStart: () -> Unit, onResume: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        if (notice != null) NoticeBar(notice, onDismiss)
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
                Text("DartCam", Modifier.padding(top = 16.dp), style = num(40.sp))
                if (!camOk) { Spacer(Modifier.height(12.dp)); SetupRow("Board ausrichten", camText, false) { go(Screen.CALIBRATE) } }
                PlayerPicker(profiles, seats, pick) { go(Screen.PROFILES) }
                Heading("Spiel")
                Choice(GameType.entries, c.type, { it.title }) { onConfig(c.copy(type = it)) }
                Spacer(Modifier.height(12.dp))
                when (c.type) {
                    GameType.X01 -> {
                        Choice(listOf(301, 501, 701), c.start, { "$it" }) { onConfig(c.copy(start = it)) }
                        Toggle("Double Out", c.doubleOut) { onConfig(c.copy(doubleOut = it)) }
                        Toggle("Double In", c.doubleIn) { onConfig(c.copy(doubleIn = it)) }
                    }
                    GameType.CRICKET -> Choice(CricketMode.entries, c.cricket, { it.title }) { onConfig(c.copy(cricket = it)) }
                    GameType.CLOCK -> Note("Der Reihe nach 1 bis 20 treffen, dann Bull. Doppel und Triple zählen wie einfach.")
                    GameType.HIGHSCORE -> Choice(listOf(5, 8, 10), c.rounds, { "$it Runden" }) { onConfig(c.copy(rounds = it)) }
                }
                Heading("Legs zum Sieg")
                Choice(listOf(1, 2, 3, 5), c.legsToWin, { "$it" }) { onConfig(c.copy(legsToWin = it)) }
                Heading("Einrichten")
                if (camOk) SetupRow("Board ausrichten", camText, true) { go(Screen.CALIBRATE) }
                SetupRow("Zweites Handy", linkText, null) { go(Screen.LINK) }
                SetupRow("Caller", callerText, null) { go(Screen.CALLER) }
                SetupRow("Version und Update", updateText, if (updateReady) true else null) { go(Screen.UPDATE) }
                Spacer(Modifier.height(20.dp))
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (resumable) Quiet("Fortsetzen", Modifier.weight(1f), onClick = onResume)
            Big(when (seats.size) { 0 -> "Spieler wählen"; 1 -> "Training starten"; else -> "Spiel starten" }, Modifier.weight(1.5f), enabled = seats.isNotEmpty(), onClick = onStart)
        }
    }
}

class PlayerActions(val toggle: (Profile) -> Unit, val guest: () -> Unit, val remove: (Seat) -> Unit, val create: (String) -> String?)

/** Auswahl der Mitspieler: antippen genügt, die Zahl zeigt die Wurfreihenfolge. */
@OptIn(ExperimentalLayoutApi::class)
@Composable private fun PlayerPicker(profiles: List<Profile>, seats: List<Seat>, a: PlayerActions, onProfiles: () -> Unit) {
    var creating by remember { mutableStateOf(false) }
    Heading("Wer spielt?")
    // Bildchen mit Initiale, darunter der Name; die grüne Zahl ist der Platz in der Reihenfolge
    val tile: @Composable (String, Int, String?, () -> Unit) -> Unit = { name, no, sign, click ->
        Column(Modifier.width(78.dp).clip(RoundedCornerShape(12.dp)).background(if (no > 0) C.panel else Color.Transparent).clickable(onClick = click).padding(vertical = 8.dp, horizontal = 2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box {
                if (sign != null) Box(Modifier.size(56.dp).border(2.dp, C.line, CircleShape), contentAlignment = Alignment.Center) { Text(sign, style = num(30.sp, C.dim)) }
                else Avatar(name, 56.dp, if (no > 0) C.cream else C.line, if (no > 0) C.bg else C.cream)
                if (no > 0) Box(Modifier.align(Alignment.TopEnd).offset(x = 6.dp, y = (-4).dp).size(24.dp).background(C.green, CircleShape), contentAlignment = Alignment.Center) { Text("$no", style = num(15.sp, Color.White)) }
            }
            Text(name, Modifier.padding(top = 6.dp), color = if (no > 0) C.cream else C.dim, fontSize = 15.sp, fontWeight = if (no > 0) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (p in profiles) tile(p.name, seats.indexOfFirst { it.profile == p.id } + 1, null) { a.toggle(p) }
        for (s in seats) if (s.profile == null) tile(s.name, seats.indexOf(s) + 1, null) { a.remove(s) }
        if (profiles.size < Stats.MAX_PROFILES) tile("Neu", 0, "+") { creating = true }
        if (seats.size < Stats.MAX_PLAYERS) tile("Gast", 0, "+", a.guest)
    }
    if (creating) NameEntry("Neuer Spieler", "", "Anlegen", { creating = false }, a.create)
    Note("Antippen zum Aus- und Abwählen, bis zu ${Stats.MAX_PLAYERS} Spieler. Die Zahl ist die Wurfreihenfolge.", Modifier.padding(top = 8.dp, bottom = 10.dp))
    SetupRow("Profile und Statistik", if (profiles.isEmpty()) "Noch keine Profile" else "${profiles.size} von ${Stats.MAX_PROFILES} Profilen angelegt", null, onProfiles)
}

/** Namenseingabe direkt in der Seite; [onSave] liefert eine Meldung, wenn der Name nicht geht. */
@Composable fun NameEntry(title: String, start: String, button: String, onClose: () -> Unit, onSave: (String) -> String?) {
    var name by remember { mutableStateOf(start) }; var error by remember { mutableStateOf<String?>(null) }
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    val save = { error = onSave(name); if (error == null) onClose() }
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp).clip(RoundedCornerShape(12.dp)).background(C.panel).border(2.dp, C.cream, RoundedCornerShape(12.dp)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        OutlinedTextField(name, { name = it.take(Stats.MAX_NAME); error = null }, Modifier.fillMaxWidth().focusRequester(focus), label = { Text("Name") }, singleLine = true, isError = error != null,
            keyboardOptions = KeyboardOptions(capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Words, imeAction = androidx.compose.ui.text.input.ImeAction.Done),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { save() }),
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = C.cream, unfocusedBorderColor = C.line, focusedLabelColor = C.cream, unfocusedLabelColor = C.dim, cursorColor = C.cream))
        error?.let { Note(it, color = C.amber) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Quiet("Abbrechen", Modifier.weight(1f), onClick = onClose); Big(button, Modifier.weight(1f)) { save() } }
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
}

@Composable private fun SetupRow(title: String, sub: String, ok: Boolean?, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(10.dp)).background(C.panel).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold); Text(sub, color = when (ok) { false -> C.amber; true -> C.greenText; null -> C.dim }, fontSize = 15.sp) }
        Text("›", fontSize = 26.sp, color = C.dim)
    }

@Composable fun Field(label: String, value: String, number: Boolean = false, onChange: (String) -> Unit) =
    OutlinedTextField(value, onChange, Modifier.fillMaxWidth().padding(top = 8.dp), label = { Text(label) }, singleLine = true, keyboardOptions = if (number) KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default,
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = C.cream, unfocusedBorderColor = C.line, focusedLabelColor = C.cream, unfocusedLabelColor = C.dim, cursorColor = C.cream))

// ---- Ausrichten ----

@Composable fun CalibrateScreen(bitmap: Bitmap?, cal: Calibration?, score: Double?, saved: Boolean, busy: Boolean, lenses: List<Lens>, lensId: String?, zoom: Float, zoomRange: ClosedFloatingPointRange<Float>, cameraError: String?,
                                notice: String?, onDismiss: () -> Unit, onLens: (String) -> Unit, onZoom: (Float) -> Unit, onMove: (Int, Pt) -> Unit, onAuto: () -> Unit, onRefine: () -> Unit, onSave: () -> Unit, onBack: () -> Unit) {
    val view: @Composable (Modifier) -> Unit = { m -> CalibrationView(bitmap, cal, m, onMove) }
    val panel: @Composable (Modifier) -> Unit = { m ->
        Column(m.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Note(when {
                cameraError != null -> cameraError
                cal == null -> "Alle Darts ziehen und das Board möglichst groß ins Bild nehmen. Die 20 muss oben sein."
                else -> "Das Drahtgitter muss genau auf den Drähten liegen. Punkte bei Bedarf ziehen."
            }, color = C.cream)
            if (cal != null && cal.pxPerMm < 1.4) Note("Das Board ist klein im Bild. Näher heran oder mehr Zoom erhöht die Trefferquote.", color = C.amber)
            if (score != null) Note("Übereinstimmung ${(score * 100).roundToInt()} %", color = C.greenText)
            Big(if (busy) "Suche Board …" else "Board automatisch finden", Modifier.fillMaxWidth(), enabled = !busy && bitmap != null, color = if (cal == null) C.green else C.line, onClick = onAuto)
            if (cal != null) {
                Quiet("Verfeinern", Modifier.fillMaxWidth(), enabled = !busy, onClick = onRefine)
                Big(if (saved) "Gespeichert" else "Speichern", Modifier.fillMaxWidth(), enabled = !busy, onClick = onSave)
            }
            if (lenses.size > 1) { Note("Linse"); Choice(lenses, lenses.firstOrNull { it.id == lensId }, { it?.label ?: "" }) { it?.let { l -> onLens(l.id) } } }
            val steps = (listOf(zoomRange.start, 1f, 1.5f, 2f, 3f)).filter { it in zoomRange }.distinctBy { (it * 10).roundToInt() }
            if (steps.size > 1) { Note("Zoom (wechselt bei vielen Handys selbst die Linse)"); Choice(steps, steps.minBy { abs(it - zoom) }, { "%.1f×".format(it) }, onSelect = onZoom) }
        }
    }
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 8.dp)) {
            TextButton(onBack, Modifier.heightIn(min = 48.dp)) { Text("‹ Zurück", color = C.cream, fontSize = 16.sp) }
            Text("Board ausrichten", style = num(22.sp))
        }
        if (notice != null) NoticeBar(notice, onDismiss)
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val mw = maxWidth; val mh = maxHeight
            if (mw > mh) Row(Modifier.fillMaxSize()) { view(Modifier.weight(1f).fillMaxHeight()); panel(Modifier.width(min(mw.value * 0.36f, 320f).dp)) }
            else Column(Modifier.fillMaxSize()) { view(Modifier.weight(1f).fillMaxWidth()); panel(Modifier.fillMaxWidth().heightIn(max = mh * 0.48f)) }
        }
    }
}

@Composable private fun CalibrationView(bitmap: Bitmap?, cal: Calibration?, modifier: Modifier, onMove: (Int, Pt) -> Unit) {
    val calNow by rememberUpdatedState(cal); val move by rememberUpdatedState(onMove)
    var drag by remember { mutableStateOf<Int?>(null) }
    BoxWithConstraints(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
        if (bitmap == null) { Note("Kamera startet …"); return@BoxWithConstraints }
        val iw = cal?.width ?: (bitmap.width * 2); val ih = cal?.height ?: (bitmap.height * 2)
        val vw = constraints.maxWidth.toFloat(); val vh = constraints.maxHeight.toFloat()
        val s = min(vw / iw, vh / ih); val ox = (vw - iw * s) / 2; val oy = (vh - ih * s) / 2
        val img = remember(bitmap) { bitmap.asImageBitmap() }
        val wire = remember { wireframe() }
        Canvas(Modifier.fillMaxSize().pointerInput(iw, ih, vw, vh) {
            detectDragGestures(onDragStart = { p ->
                val c = calNow ?: return@detectDragGestures
                drag = (0..3).minBy { (Offset(ox + c.points[it].x.toFloat() * s, oy + c.points[it].y.toFloat() * s) - p).getDistance() }
                    .takeIf { (Offset(ox + c.points[it].x.toFloat() * s, oy + c.points[it].y.toFloat() * s) - p).getDistance() < 72.dp.toPx() }
            }, onDragEnd = { drag = null }, onDragCancel = { drag = null }) { ch, d ->
                ch.consume()
                val c = calNow; val i = drag
                // halbe Geschwindigkeit: der Finger verdeckt den Punkt nicht und trifft genauer
                if (c != null && i != null) move(i, Pt((c.points[i].x + d.x / s * 0.5).coerceIn(0.0, iw.toDouble()), (c.points[i].y + d.y / s * 0.5).coerceIn(0.0, ih.toDouble())))
            }
        }) {
            drawImage(img, dstOffset = IntOffset(ox.roundToInt(), oy.roundToInt()), dstSize = IntSize((iw * s).roundToInt(), (ih * s).roundToInt()))
            val h = cal?.toImage ?: return@Canvas
            fun at(p: Pt) = h.map(p).let { Offset(ox + it.x.toFloat() * s, oy + it.y.toFloat() * s) }
            for (l in wire) for (i in 1 until l.size) drawLine(Color(0xFF00E5FF), at(l[i - 1]), at(l[i]), 1.5.dp.toPx())
            cal.points.forEachIndexed { i, p ->
                val o = Offset(ox + p.x.toFloat() * s, oy + p.y.toFloat() * s)
                drawCircle(Color(0xFFFF4FD8), if (drag == i) 20.dp.toPx() else 14.dp.toPx(), o, style = Stroke(3.dp.toPx()))
                drawIntoCanvas { cv -> cv.nativeCanvas.drawText(Board.CAL_NAMES[i], o.x + 18.dp.toPx(), o.y - 14.dp.toPx(), android.graphics.Paint().apply { color = -1; textSize = 15.sp.toPx(); isAntiAlias = true; setShadowLayer(6f, 0f, 0f, 0xFF000000.toInt()) }) }
            }
            // Lupe für den gezogenen Punkt, oben in der gegenüberliegenden Ecke
            val i = drag
            if (i != null) {
                val p = cal.points[i]; val r = 62.dp.toPx(); val src = 60
                val c = Offset(if (p.x < iw / 2) vw - r - 8.dp.toPx() else r + 8.dp.toPx(), r + 8.dp.toPx())
                val sx = (p.x * bitmap.width / iw).roundToInt(); val sy = (p.y * bitmap.height / ih).roundToInt()
                clipPath(Path().apply { addOval(Rect(c, r)) }) {
                    drawRect(Color.Black, c - Offset(r, r), Size(2 * r, 2 * r))
                    val x0 = (sx - src / 2).coerceIn(0, max(0, bitmap.width - src)); val y0 = (sy - src / 2).coerceIn(0, max(0, bitmap.height - src))
                    val z = 2 * r / src
                    drawImage(img, IntOffset(x0, y0), IntSize(src, src), IntOffset((c.x - (sx - x0) * z).roundToInt(), (c.y - (sy - y0) * z).roundToInt()), IntSize((src * z).roundToInt(), (src * z).roundToInt()))
                    drawLine(Color(0xFFFF4FD8), c - Offset(r, 0f), c + Offset(r, 0f), 1.5f.dp.toPx()); drawLine(Color(0xFFFF4FD8), c - Offset(0f, r), c + Offset(0f, r), 1.5f.dp.toPx())
                }
                drawCircle(Color.White, r, c, style = Stroke(2.dp.toPx()))
            }
        }
    }
}

private fun wireframe(): List<List<Pt>> = listOf(Board.R_BULL, Board.R_OUTER_BULL, Board.R_TRIPLE_IN, Board.R_TRIPLE_OUT, Board.R_DOUBLE_IN, Board.R_DOUBLE_OUT).map { r -> (0..60).map { Board.polar(it * 6.0, r) } } +
    (0 until 20).map { listOf(Board.polar(9 + it * 18.0, Board.R_OUTER_BULL), Board.polar(9 + it * 18.0, Board.R_DOUBLE_OUT)) }

// ---- Zweites Handy ----

@Composable fun LinkScreen(role: Role, code: String, port: Int, addresses: List<String>, remoteName: String?, remoteReady: Boolean, status: LinkClient.Status?, found: List<FoundHost>, split: Boolean, swapped: Boolean, players: List<String>,
                           notice: String?, onDismiss: () -> Unit, onHost: () -> Unit, onSearch: () -> Unit, onConnect: (String, Int, String) -> Unit, onSplit: (Boolean) -> Unit, onSwap: (Boolean) -> Unit, onStop: () -> Unit, onBack: () -> Unit) =
    Page("Zweites Handy", notice, onDismiss, onBack) {
        when (role) {
            Role.SOLO -> {
                var join by remember { mutableStateOf(false) }
                Note("Das zweite Handy schaut aus einem anderen Winkel auf das Board. Es erkennt Darts, die für die erste Kamera verdeckt sind, und zeigt einen der Spieler an. Beide Handys müssen im selben WLAN sein. Ohne WLAN geht auch der Hotspot eines der beiden Handys.")
                Spacer(Modifier.height(16.dp))
                Big("Dies ist das Haupthandy", Modifier.fillMaxWidth(), onClick = onHost)
                Note("Hier wird das Spiel eingestellt und der Caller spricht.", Modifier.padding(top = 6.dp, bottom = 16.dp))
                Big("Dies ist die 2. Kamera", Modifier.fillMaxWidth(), color = if (join) C.line else C.cream) { join = true; onSearch() }
                if (join || status == LinkClient.Status.WRONG_CODE) {
                    var code2 by remember { mutableStateOf("") }; var ip by remember { mutableStateOf("") }
                    if (status == LinkClient.Status.WRONG_CODE) Note("Der Code stimmt nicht. Bitte vom Haupthandy ablesen.", Modifier.padding(top = 12.dp), C.amber)
                    Field("Code vom Haupthandy", code2, true) { v -> code2 = v.filter(Char::isDigit).take(6) }
                    Heading("Gefundene Haupthandys")
                    if (found.isEmpty()) Note("Suche läuft … Wird nichts gefunden, unten die Adresse eintippen.")
                    for (h in found) Quiet("${h.name}  (${h.address})", Modifier.fillMaxWidth().padding(bottom = 8.dp), enabled = code2.length == 6) { onConnect(h.address, h.port, code2) }
                    Field("Adresse, z. B. 192.168.178.20", ip) { ip = it.trim().take(60) }
                    Spacer(Modifier.height(10.dp))
                    val a = ip.substringBefore(':'); val p = ip.substringAfter(':', "${LinkHost.PORT}").toIntOrNull() ?: 0
                    Quiet("Mit Adresse verbinden", Modifier.fillMaxWidth(), enabled = code2.length == 6 && a.isNotEmpty() && p in 1..65535) { onConnect(a, p, code2) }
                }
            }
            Role.HOST -> {
                Note("Auf dem zweiten Handy „Zweites Handy“ und dann „Dies ist die 2. Kamera“ antippen und diesen Code eingeben:")
                Text(code.chunked(3).joinToString(" "), Modifier.padding(vertical = 8.dp), style = num(72.sp), maxLines = 1)
                Note("Adresse: " + if (addresses.isEmpty()) "kein WLAN verbunden" else addresses.joinToString("  oder  ") { if (port == LinkHost.PORT) it else "$it:$port" })
                Spacer(Modifier.height(12.dp))
                Text(if (remoteName == null) "Warte auf das zweite Handy …" else "Verbunden: $remoteName" + if (remoteReady) "" else " (Board dort noch ausrichten)", color = if (remoteName != null && remoteReady) C.greenText else C.amber, fontSize = 18.sp)
                Heading("Anzeige")
                Toggle("Jedes Handy zeigt einen Spieler", split, onSplit)
                if (split && players.size != 2) Note("Gilt nur bei genau zwei Spielern. Sonst zeigen beide Handys, wer gerade wirft.")
                if (split && players.size == 2) {
                    val n1 = players.getOrElse(0) { "Spieler 1" }; val n2 = players.getOrElse(1) { "Spieler 2" }
                    Choice(listOf(false, true), swapped, { if (!it) "Hier $n2, dort $n1" else "Hier $n1, dort $n2" }, onSelect = onSwap)
                }
                Spacer(Modifier.height(20.dp)); Quiet("Verbindung beenden", Modifier.fillMaxWidth(), onClick = onStop)
            }
            Role.CLIENT -> {
                Text(statusText(status), color = if (status == LinkClient.Status.CONNECTED) C.greenText else C.amber, fontSize = 20.sp, modifier = Modifier.padding(vertical = 12.dp))
                if (status != LinkClient.Status.CONNECTED) Note("Prüfe, ob beide Handys im selben WLAN sind. Die App versucht es weiter.")
                Spacer(Modifier.height(16.dp)); Quiet("Verbindung beenden", Modifier.fillMaxWidth(), onClick = onStop)
            }
        }
    }

fun statusText(s: LinkClient.Status?) = when (s) { LinkClient.Status.CONNECTED -> "Mit dem Haupthandy verbunden"; LinkClient.Status.WRONG_CODE -> "Falscher Code"; LinkClient.Status.LOST -> "Haupthandy nicht erreichbar"; else -> "Verbinde …" }

// ---- Update ----

@Composable fun UpdateScreen(version: String, configured: Boolean, release: Release?, text: String?, busy: Boolean, auto: Boolean, mayInstall: Boolean, onAuto: (Boolean) -> Unit, onCheck: () -> Unit, onInstall: () -> Unit, onAllow: () -> Unit, onBack: () -> Unit) =
    Page("Version und Update", null, {}, onBack) {
        Note("Installiert ist Version $version.", Modifier.padding(top = 8.dp), C.cream)
        if (release != null) {
            Heading("Version ${release.version} ist da")
            if (release.notes.isNotBlank()) Note(release.notes)
            Spacer(Modifier.height(14.dp))
            if (mayInstall) Big("Laden und installieren (${(release.size + 500_000) / 1_000_000} MB)", Modifier.fillMaxWidth(), enabled = !busy, onClick = onInstall)
            else {
                Note("Android muss DartCam einmalig erlauben, Updates zu installieren.", color = C.amber)
                Spacer(Modifier.height(8.dp)); Big("Erlaubnis öffnen", Modifier.fillMaxWidth(), onClick = onAllow)
            }
        }
        if (text != null) Note(text, Modifier.padding(vertical = 12.dp), C.cream)
        Spacer(Modifier.height(10.dp))
        Quiet("Nach Updates suchen", Modifier.fillMaxWidth(), enabled = configured && !busy, onClick = onCheck)
        Toggle("Einmal am Tag automatisch suchen", auto, onAuto)
        Heading("Sicherheit")
        Note("Updates kommen nur verschlüsselt von der GitHub-Seite dieser App. Vor der Installation prüft die App Prüfsumme und Signatur, danach fragt Android dich um Bestätigung. Von selbst wird nichts installiert.")
        Note("Kamerabilder verlassen das Handy nicht. Es gibt kein Konto, keine Werbung und keine Auswertung deines Verhaltens.", Modifier.padding(top = 10.dp))
    }

// ---- Caller ----

@Composable fun CallerScreen(source: CallerSource, volume: Int, onVolume: (Int) -> Unit, everyDart: Boolean, folder: Uri?, info: String?, onSource: (CallerSource) -> Unit, onEvery: (Boolean) -> Unit, onFolder: (Uri) -> Unit, onCopy: (CallerSource) -> Unit, onReload: () -> Unit, onTest: () -> Unit, onBack: () -> Unit) {
    val pick = rememberLauncherForActivityResult(object : ActivityResultContracts.OpenDocumentTree() {
        override fun createIntent(context: android.content.Context, input: Uri?) = super.createIntent(context, input).addFlags(CallerPlayer.FLAGS or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
    }) { it?.let(onFolder) }
    CallerPage(source, volume, onVolume, everyDart, folder != null, info, { if (it == CallerSource.FOLDER && folder == null) pick.launch(null) else onSource(it) }, onEvery, { pick.launch(null) }, onCopy, onReload, onTest, onBack)
}

@Composable fun CallerPage(source: CallerSource, volume: Int, onVolume: (Int) -> Unit, everyDart: Boolean, hasFolder: Boolean, info: String?, onSource: (CallerSource) -> Unit, onEvery: (Boolean) -> Unit, onPick: () -> Unit, onCopy: (CallerSource) -> Unit, onReload: () -> Unit, onTest: () -> Unit, onBack: () -> Unit) =
    Page("Caller", null, {}, onBack) {
        Choice(CallerSource.entries, source, { it.title }, Modifier.padding(top = 8.dp), onSource)
        Spacer(Modifier.height(8.dp))
        if (source != CallerSource.OFF) {
            VolumeControl(volume, onVolume, onTest)
            Note("Noch zu leise? Zusätzlich die Medienlautstärke mit den Tasten am Handy erhöhen.")
        }
        Toggle("Jeden Dart einzeln ansagen", everyDart, onEvery)
        Quiet("Probe hören", Modifier.fillMaxWidth(), enabled = source != CallerSource.OFF, onClick = onTest)
        Heading("Eigener Caller")
        Note("Lege Tondateien in einen Ordner deiner Wahl, zum Beispiel Musik/Caller. Der Dateiname bestimmt die Ansage: 180.mp3, 26.mp3, bust.mp3, gameshot.mp3, t20.mp3. Erlaubt sind mp3, ogg, wav und m4a.")
        Spacer(Modifier.height(12.dp))
        Big(if (hasFolder) "Anderen Ordner wählen" else "Ordner wählen", Modifier.fillMaxWidth(), color = if (hasFolder) C.line else C.green, onClick = onPick)
        if (hasFolder) {
            if (info != null) Note(info, Modifier.padding(vertical = 12.dp), C.cream)
            Quiet("Ordner neu einlesen", Modifier.fillMaxWidth(), onClick = onReload)
            Note("Als Vorlage kannst du alle Beispieldateien in deinen Ordner kopieren und nach und nach ersetzen. Vorhandene Dateien bleiben erhalten.", Modifier.padding(top = 16.dp, bottom = 8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Quiet("Englisch kopieren", Modifier.weight(1f)) { onCopy(CallerSource.ENGLISH) }; Quiet("Deutsch kopieren", Modifier.weight(1f)) { onCopy(CallerSource.GERMAN) } }
        }
    }
