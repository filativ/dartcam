package de.dartcam.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import de.dartcam.core.*
import kotlin.math.min

data class CamStatus(val label: String, val text: String, val ok: Boolean)

private const val WARMUP_TEXT = "misst Board ein"
private const val BLOCKED_TEXT = "Sicht verdeckt"

fun camStatus(label: String, calibrated: Boolean, s: VisionState) = when {
    !calibrated -> CamStatus(label, "nicht ausgerichtet", false)
    s == VisionState.WARMUP -> CamStatus(label, WARMUP_TEXT, false)
    s == VisionState.BLOCKED -> CamStatus(label, BLOCKED_TEXT, false)
    s == VisionState.MOTION -> CamStatus(label, "Bewegung", true)
    else -> CamStatus(label, "bereit", true)
}

class GameActions(val next: () -> Unit, val undo: () -> Unit, val setDart: ((Int, Segment) -> Unit)?, val rescan: () -> Unit, val leave: () -> Unit, val rematch: (() -> Unit)?)

/** Was gerade zu tun ist: ein Wort und eine Farbe für den ganzen Bildschirmrand. */
data class Signal(val text: String, val color: Color, val onColor: Color)

fun signalFor(s: GameState, shown: Int?, cams: List<CamStatus>): Signal {
    fun amber(t: String) = Signal(t, C.amber, C.bg)
    return when {
        s.outcome == Outcome.MATCH -> Signal("Match gewonnen", C.green, Color.White)
        s.outcome == Outcome.LEG -> Signal("Leg gewonnen", C.green, Color.White)
        s.outcome == Outcome.BUST -> Signal("Überworfen", C.red, Color.White)
        s.visitDone -> amber("Darts ziehen")
        s.visit.any(::unsure) -> amber("Treffer prüfen")
        // solange eine Kamera zählt, kann weitergespielt werden
        cams.isNotEmpty() && cams.none { it.ok } -> amber(if (cams.any { it.text == WARMUP_TEXT }) "Kurz warten" else "Kamera prüfen")
        shown != null && shown != s.current -> Signal("${s.player.name} wirft", C.line, C.cream)
        else -> Signal("Wirf!", C.green, Color.White)
    }
}

/** Spielanzeige; [shown] = nur dieser Spieler groß, null = Versus-Board. */
@Composable fun GameScreen(s: GameState, shown: Int?, cams: List<CamStatus>, notice: String?, onDismiss: () -> Unit, a: GameActions, diagnosis: () -> String = { "" }, menuExtra: @Composable () -> Unit = {}) {
    var edit by remember { mutableStateOf<Int?>(null) }
    var menu by remember { mutableStateOf(false) }
    val signal = signalFor(s, shown, cams)
    Column(Modifier.fillMaxSize().border(6.dp, signal.color).padding(bottom = 6.dp)) {
        TopBar(s, signal) { menu = true }
        // Kamerastatus nur, wenn etwas nicht stimmt; beim Ziehen der Darts ist verdeckte Sicht normal
        val trouble = cams.filter { !it.ok && !(s.visitDone && it.text == BLOCKED_TEXT) }
        if (trouble.isNotEmpty()) Text(trouble.joinToString("\n") { "${it.label}: ${it.text}" }, Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp), color = C.amber, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        else Spacer(Modifier.height(8.dp))
        if (notice != null) NoticeBar(notice, onDismiss)
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val mw = maxWidth; val wide = mw > maxHeight
            val main: @Composable (Modifier) -> Unit = { m -> if (s.config.type == GameType.CRICKET) CricketBoard(s, shown, m) else FocusBoard(s, shown, wide, m) }
            if (wide) Row(Modifier.fillMaxSize()) {
                main(Modifier.weight(1f).fillMaxHeight())
                Column(Modifier.width(min(mw.value * 0.32f, 340f).dp).fillMaxHeight().padding(end = 12.dp)) {
                    VisitPanel(s, a, true, Modifier.weight(1f).fillMaxWidth()) { edit = it }
                    Controls(s, a)
                }
            } else Column(Modifier.fillMaxSize()) {
                main(Modifier.weight(1f).fillMaxWidth())
                VisitPanel(s, a, false, Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 10.dp).height(100.dp)) { edit = it }
                if (a.setDart != null) Text(if (s.visit.isEmpty()) "" else "Falsch erkannt? Dart antippen.", Modifier.fillMaxWidth().padding(top = 4.dp), color = C.dim, fontSize = 14.sp, textAlign = TextAlign.Center)
                Box(Modifier.padding(horizontal = 12.dp)) { Controls(s, a) }
            }
        }
    }
    edit?.let { i -> SegmentPicker(if (i < s.visit.size) "Dart ${i + 1} korrigieren" else "Dart ${i + 1} eintragen", { edit = null }) { a.setDart?.invoke(i, it); edit = null } }
    if (menu) AlertDialog({ menu = false }, confirmButton = { TextButton({ menu = false }) { Text("Schließen", color = C.cream) } }, title = { Text("Spiel") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            menuExtra()
            Quiet("Board neu einmessen", Modifier.fillMaxWidth()) { menu = false; a.rescan() }
            Note("Vorher alle Darts ziehen. Hilft nach Lichtwechsel oder wenn das Stativ gewackelt hat.")
            Note("Diagnose: ${diagnosis()}")
            Quiet("Zum Menü", Modifier.fillMaxWidth()) { menu = false; a.leave() }
        }
    })
}

@Composable private fun TopBar(s: GameState, signal: Signal, onMenu: () -> Unit) = Row(Modifier.fillMaxWidth().background(signal.color).height(54.dp).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
    val c = s.config
    val t = when (c.type) { GameType.X01 -> "${c.start}"; GameType.CRICKET -> "Cricket"; GameType.CLOCK -> "Clock"; GameType.HIGHSCORE -> "Highscore" }
    Column(Modifier.width(74.dp)) {
        Text(t, style = num(19.sp, signal.onColor), maxLines = 1, softWrap = false)
        Text("Leg ${s.legNo}", color = signal.onColor, fontSize = 13.sp, maxLines = 1)
    }
    FitText(signal.text, Modifier.weight(1f).fillMaxHeight().padding(vertical = 5.dp), signal.onColor, 34.sp)
    TextButton(onMenu, Modifier.width(74.dp).heightIn(min = 48.dp)) { Text("Menü", color = signal.onColor, fontSize = 16.sp, maxLines = 1) }
}

/** Text, der den vorhandenen Platz ausfüllt. */
@Composable fun FitText(text: String, modifier: Modifier = Modifier, color: Color = C.cream, max: TextUnit = 400.sp) = BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
    val m = rememberTextMeasurer()
    val r = remember(text) { m.measure(text, num(100.sp)).size }
    val w = constraints.maxWidth.toFloat(); val h = constraints.maxHeight.toFloat()
    val f = min(min(w / r.width, h / (r.height * 0.95f)) * 100f * 0.96f, max.value)
    Text(text, style = num(f.coerceAtLeast(8f).sp, color), maxLines = 1, softWrap = false)
}

@Composable private fun Legs(n: Int, of: Int) = Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.semantics { contentDescription = "$n von $of Legs" }) {
    if (of <= 5) for (i in 0 until of) Box(Modifier.size(12.dp).border(1.5.dp, C.dim, CircleShape).background(if (i < n) C.red else Color.Transparent, CircleShape)) else Text("$n / $of", style = num(18.sp))
}

/** Wer wirft, bekommt den Platz; die anderen folgen klein in Wurfreihenfolge. */
@Composable private fun FocusBoard(s: GameState, shown: Int?, wide: Boolean, modifier: Modifier) = Column(modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val big = shown ?: s.winner ?: s.current
    PlayerPanel(s, big, wide, Modifier.weight(1f).fillMaxWidth())
    val rest = (1 until s.players.size).map { (big + it) % s.players.size }
    if (wide && rest.size > 1) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (i in rest) OtherPlayer(s, i, 50.dp, Modifier.weight(1f), true) }
    else for (i in rest) OtherPlayer(s, i, if (wide) 50.dp else if (rest.size > 1) 56.dp else 64.dp, Modifier.fillMaxWidth())
}

private fun scoreText(s: GameState, p: PlayerState) = if (s.config.type != GameType.CLOCK) "${p.score}" else when (p.target) { 25 -> "Bull"; 26 -> "✓"; else -> "${p.target}" }

/** Checkout-Weg, sobald stellbar; für den wartenden Spieler mit drei Darts gerechnet. */
private fun routeFor(s: GameState, i: Int): List<Segment>? {
    val p = s.players[i]; val on = s.current == i
    if (s.config.type != GameType.X01 || s.winner != null || !p.opened || (on && s.visitDone)) return null
    return Rules.checkout(p.score, if (on) 3 - s.visit.size else 3, s.config.doubleOut)
}

@Composable private fun OtherPlayer(s: GameState, i: Int, height: Dp, modifier: Modifier, tight: Boolean = false) {
    val p = s.players[i]; val on = s.current == i && s.winner == null
    Row(modifier.height(height).clip(RoundedCornerShape(10.dp)).background(C.panel).then(if (on) Modifier.border(3.dp, C.cream, RoundedCornerShape(10.dp)) else Modifier).padding(horizontal = if (tight) 9.dp else 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (tight) 6.dp else 12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(p.name, fontSize = if (tight) 15.sp else 18.sp, fontWeight = FontWeight.SemiBold, color = if (on) C.cream else C.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Legs(p.legs, s.config.legsToWin)
        }
        if (!tight) routeFor(s, i)?.let { Text(it.joinToString(" ") { d -> d.code }, style = num(20.sp, C.amber), maxLines = 1, softWrap = false) }
        Text(scoreText(s, p), style = num(if (tight) 30.sp else if (height < 60.dp) 38.sp else 46.sp, if (on) C.cream else C.dim), maxLines = 1, softWrap = false)
    }
}

@Composable private fun PlayerPanel(s: GameState, i: Int, wide: Boolean, modifier: Modifier) {
    val p = s.players[i]; val on = s.current == i
    val won = s.winner == i && (s.outcome == Outcome.LEG || s.outcome == Outcome.MATCH)
    Column(modifier.clip(RoundedCornerShape(12.dp)).background(if (won) C.green else C.panel).then(if (on && !won) Modifier.border(3.dp, C.cream, RoundedCornerShape(12.dp)) else Modifier).padding(horizontal = 14.dp, vertical = if (wide) 8.dp else 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(p.name, Modifier.weight(1f), fontSize = 28.sp, fontWeight = FontWeight.SemiBold, color = if (on || won) C.cream else C.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (wide && s.config.type != GameType.CLOCK) Text("Ø %.1f".format(p.average), Modifier.padding(end = 14.dp), color = C.dim, fontSize = 18.sp, maxLines = 1)
            Legs(p.legs, s.config.legsToWin)
        }
        val info = if (won) C.cream else C.dim
        val average = if (s.config.type == GameType.CLOCK) "${p.darts} Darts" else "Ø %.1f".format(p.average)
        val route = routeFor(s, i)
        FitText(scoreText(s, p), Modifier.weight(1f).fillMaxWidth(), if (on || won) C.cream else C.dim)
        // Checkout-Weg groß, auch schon während der Gegner wirft
        if (route != null) CheckoutRoute(route, on, Modifier.weight(0.6f).fillMaxWidth())
        val hint = when {
            on && s.visitDone -> ""
            on && s.config.type == GameType.X01 && !p.opened -> "Doppel zum Start"
            on && s.config.type == GameType.HIGHSCORE -> "Runde ${kotlin.math.min(p.rounds + 1, s.config.rounds)} von ${s.config.rounds}"
            else -> ""
        }
        if (hint.isNotEmpty()) Text(hint, Modifier.fillMaxWidth().heightIn(min = 46.dp), textAlign = TextAlign.Center, style = num(40.sp, C.amber), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        if (!wide) Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(average, color = info, fontSize = 18.sp, maxLines = 1)
            p.lastVisit?.let { Text("Zuletzt $it", color = info, fontSize = 18.sp, maxLines = 1) }
        }
    }
}

/** Die Darts zum Auschecken so groß wie möglich: nebeneinander, in schmalen Spalten untereinander. */
@Composable private fun CheckoutRoute(route: List<Segment>, active: Boolean, modifier: Modifier) = BoxWithConstraints(modifier.semantics(mergeDescendants = true) { contentDescription = "Checkout: " + route.joinToString { it.code } }) {
    val w = maxWidth; val h = maxHeight
    val chip: @Composable (Segment, Modifier) -> Unit = { seg, m ->
        Box(m.clip(RoundedCornerShape(8.dp)).then(if (active) Modifier.background(C.amber) else Modifier.border(2.dp, C.line, RoundedCornerShape(8.dp))).padding(horizontal = 6.dp, vertical = 2.dp)) {
            FitText(seg.code, Modifier.fillMaxSize(), if (active) C.bg else C.amber, 96.sp)
        }
    }
    // die Anordnung wählen, bei der die Schrift größer wird
    if (h / 3 - 9.dp > (w / 3 - 12.dp) / 2) Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(5.dp)) { for (r in route) chip(r, Modifier.weight(1f).fillMaxWidth()); repeat(3 - route.size) { Spacer(Modifier.weight(1f)) } }
    else Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(6.dp)) { for (r in route) chip(r, Modifier.weight(1f).fillMaxHeight()) }
}

@Composable private fun CricketBoard(s: GameState, shown: Int?, modifier: Modifier) {
    val cols = if (shown != null) listOf(shown) else s.players.indices.toList()
    val two = cols.size == 2; val many = cols.size > 2
    val labelWidth = if (many) 50.dp else 64.dp
    // Bei zwei Spielern stehen die Zahlen in der Mitte, sonst links
    val row: @Composable RowScope.(@Composable (Modifier) -> Unit, @Composable (Int, Modifier) -> Unit) -> Unit = { label, cell ->
        if (!two) label(Modifier.width(labelWidth))
        cols.forEachIndexed { k, i -> if (two && k == 1) label(Modifier.width(labelWidth)); cell(i, Modifier.weight(1f)) }
    }
    Column(modifier.padding(horizontal = 12.dp).clip(RoundedCornerShape(12.dp)).background(C.panel).padding(horizontal = if (many) 6.dp else 10.dp, vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth().weight(2.4f), verticalAlignment = Alignment.CenterVertically) {
            row({ Spacer(it) }) { i, m ->
                val p = s.players[i]; val on = s.current == i; val won = s.winner == i && s.outcome >= Outcome.LEG; val col = if (on || won) C.cream else C.dim
                Column(m.fillMaxHeight().clip(RoundedCornerShape(8.dp)).then(if (won) Modifier.background(C.green) else if (on) Modifier.border(3.dp, C.cream, RoundedCornerShape(8.dp)) else Modifier).padding(horizontal = if (many) 5.dp else 8.dp, vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (many) { Text(p.name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = col, maxLines = 1, overflow = TextOverflow.Ellipsis); Legs(p.legs, s.config.legsToWin) }
                    else Row(verticalAlignment = Alignment.CenterVertically) { Text(p.name, Modifier.weight(1f, false).padding(end = 8.dp), fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = col, maxLines = 1, overflow = TextOverflow.Ellipsis); Legs(p.legs, s.config.legsToWin) }
                    FitText("${p.score}", Modifier.weight(1f).fillMaxWidth(), col)
                }
            }
            if (shown != null && s.players.size == 2) { val o = s.players[1 - shown]; Column(Modifier.padding(start = 12.dp)) { Text(o.name, color = C.dim, fontSize = 14.sp, maxLines = 1); Text("${o.score}", style = num(30.sp, C.dim)) } }
        }
        for (n in CRICKET_NUMBERS) {
            val dead = s.players.size > 1 && s.players.all { (it.marks[n] ?: 0) >= 3 }
            HorizontalDivider(color = C.line)
            Row(Modifier.fillMaxWidth().weight(1f).alpha(if (dead) 0.35f else 1f), verticalAlignment = Alignment.CenterVertically) {
                row({ Box(it.fillMaxHeight(), contentAlignment = Alignment.Center) { FitText(if (n == 25) "Bull" else "$n", Modifier.fillMaxSize().padding(vertical = 3.dp), max = 40.sp) } }) { i, m -> Marks(s.players[i].marks[n] ?: 0, m.fillMaxHeight()) }
                if (shown != null && s.players.size == 2) Marks(s.players[1 - shown].marks[n] ?: 0, Modifier.width(56.dp).fillMaxHeight().alpha(0.5f))
            }
        }
    }
}

/** Klassische Cricket-Striche: /, X, eingekreistes X. */
@Composable private fun Marks(n: Int, modifier: Modifier) = Canvas(modifier.semantics { contentDescription = "$n Treffer" }) {
    val r = min(size.width, size.height) * 0.3f; val w = (r * 0.24f).coerceAtLeast(4f); val c = center
    val col = if (n >= 3) C.greenText else C.cream
    if (n >= 1) drawLine(col, Offset(c.x - r, c.y + r), Offset(c.x + r, c.y - r), w, StrokeCap.Round)
    if (n >= 2) drawLine(col, Offset(c.x - r, c.y - r), Offset(c.x + r, c.y + r), w, StrokeCap.Round)
    if (n >= 3) drawCircle(col, r * 1.42f, c, style = Stroke(w))
}

private fun unsure(t: Throw) = t.pos != null && (t.confidence < 0.65 || Board.distToWire(t.pos!!) < 1.5)

/** Die drei Darts der Aufnahme groß; Antippen öffnet die Tastatur zum Korrigieren oder Eintragen. */
@Composable private fun VisitPanel(s: GameState, a: GameActions, stacked: Boolean, modifier: Modifier, onEdit: (Int) -> Unit) {
    val dart: @Composable (Int, Modifier) -> Unit = { i, m ->
        val t = s.visit.getOrNull(i)
        val can = a.setDart != null && i <= s.visit.size && (t != null || !s.visitDone) && s.outcome != Outcome.MATCH
        Box(m.clip(RoundedCornerShape(10.dp)).background(if (t != null) C.cream else C.panel)
            .then(if (t != null && unsure(t)) Modifier.border(5.dp, C.amber, RoundedCornerShape(10.dp)) else Modifier).clickable(enabled = can, onClickLabel = "Dart ${i + 1} ändern") { onEdit(i) }.padding(horizontal = 8.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
            FitText(t?.segment?.code?.let { if (it == "MISS") "–" else it } ?: if (can) "+" else "", Modifier.fillMaxSize(), if (t != null) C.bg else C.dim, if (t == null) 34.sp else 80.sp)
        }
    }
    val sum = s.config.type == GameType.X01 || s.config.type == GameType.HIGHSCORE
    val total: @Composable (Modifier) -> Unit = { m -> FitText(if (s.visit.isEmpty()) "" else "${s.visitScore}", m, C.cream, 64.sp) }
    if (stacked) Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) { for (i in 0..2) dart(i, Modifier.weight(1f).fillMaxWidth()); if (sum) total(Modifier.weight(0.9f).fillMaxWidth()) }
    else Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (i in 0..2) dart(i, Modifier.weight(1f).fillMaxHeight()); if (sum) total(Modifier.weight(0.85f).fillMaxHeight()) }
}

@Composable private fun Controls(s: GameState, a: GameActions) = Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Quiet("Rückgängig", Modifier.weight(1.2f), onClick = a.undo)
    if (s.outcome == Outcome.MATCH) { if (a.rematch != null) Big("Revanche", Modifier.weight(1f), onClick = a.rematch) }
    else Big(if (s.outcome == Outcome.LEG) "Nächstes Leg" else "Weiter", Modifier.weight(1f), onClick = a.next)
}

/** Große Tastatur: erst Single, Double oder Triple, dann die Zahl. Ein Tipp auf die Zahl übernimmt. */
@Composable fun SegmentPicker(title: String, onCancel: () -> Unit, onPick: (Segment) -> Unit) = Dialog(onCancel, DialogProperties(usePlatformDefaultWidth = false)) {
    var m by remember { mutableIntStateOf(1) }
    @Composable fun RowScope.key(t: String, col: Color, text: Color = C.cream, label: String = t, act: () -> Unit) =
        Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(8.dp)).background(col).clickable(onClickLabel = label, onClick = act), contentAlignment = Alignment.Center) { Text(t, style = num(24.sp, text), maxLines = 1, softWrap = false) }
    BoxWithConstraints(Modifier.fillMaxSize().padding(8.dp), contentAlignment = Alignment.BottomCenter) {
        val wide = maxWidth > maxHeight
        val perRow = if (wide) 10 else 4
        val rowH = if (wide) 56.dp else 60.dp
        Surface(Modifier.widthIn(max = if (wide) 900.dp else 520.dp).fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = C.panel) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) { Text(title, Modifier.weight(1f), fontSize = 20.sp, fontWeight = FontWeight.SemiBold); TextButton(onCancel, Modifier.heightIn(min = 48.dp)) { Text("Abbrechen", color = C.cream, fontSize = 16.sp) } }
                @Composable fun line(content: @Composable RowScope.() -> Unit) = Row(Modifier.fillMaxWidth().height(rowH), horizontalArrangement = Arrangement.spacedBy(6.dp), content = content)
                line { for ((k, n) in listOf(1 to "Single", 2 to "Double", 3 to "Triple")) key(n, if (m == k) C.cream else C.bg, if (m == k) C.bg else C.cream) { m = k } }
                for (r in (1..20).chunked(perRow)) line { for (n in r) key(Segment(n, m).code, C.line) { onPick(Segment(n, m)) } }
                line { key("Daneben", C.bg) { onPick(Segment.MISS) }; key("25", C.green) { onPick(Segment(25, 1)) }; key("Bull", C.red) { onPick(Segment.BULL) } }
            }
        }
    }
}
