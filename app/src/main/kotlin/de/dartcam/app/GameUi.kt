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
import de.dartcam.core.*
import kotlin.math.min

data class CamStatus(val label: String, val text: String, val ok: Boolean)

fun camStatus(label: String, calibrated: Boolean, s: VisionState) = when {
    !calibrated -> CamStatus(label, "nicht ausgerichtet", false)
    s == VisionState.WARMUP -> CamStatus(label, "misst Board ein", false)
    s == VisionState.BLOCKED -> CamStatus(label, "Sicht verdeckt", false)
    s == VisionState.MOTION -> CamStatus(label, "Bewegung", true)
    else -> CamStatus(label, "bereit", true)
}

class GameActions(val next: () -> Unit, val undo: () -> Unit, val setDart: ((Int, Segment) -> Unit)?, val rescan: () -> Unit, val leave: () -> Unit, val rematch: (() -> Unit)?)

/** Spielanzeige; [shown] = nur dieser Spieler groß, null = Versus-Board. */
@Composable fun GameScreen(s: GameState, shown: Int?, cams: List<CamStatus>, notice: String?, onDismiss: () -> Unit, a: GameActions, diagnosis: () -> String = { "" }, menuExtra: @Composable () -> Unit = {}) {
    var edit by remember { mutableStateOf<Int?>(null) }
    var menu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        TopBar(s, cams) { menu = true }
        if (notice != null) NoticeBar(notice, onDismiss)
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val mw = maxWidth; val mh = maxHeight; val wide = mw > mh
            val main: @Composable (Modifier) -> Unit = { m ->
                if (s.config.type == GameType.CRICKET) CricketBoard(s, shown, m) else Row(m.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    for (i in if (shown != null) listOf(shown) else s.players.indices.toList()) PlayerPanel(s, i, shown != null, !wide && shown == null && s.players.size > 1, Modifier.weight(1f).fillMaxHeight())
                }
            }
            if (wide) Row(Modifier.fillMaxSize()) {
                main(Modifier.weight(1f).fillMaxHeight())
                Column(Modifier.width(min(mw.value * 0.34f, 360f).dp).fillMaxHeight().padding(end = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    MiniBoard(s, Modifier.weight(1f).aspectRatio(1f))
                    VisitRow(s, a, Modifier.padding(top = 8.dp)) { edit = it }
                    Controls(s, a)
                }
            } else Column(Modifier.fillMaxSize()) {
                main(Modifier.weight(1f).fillMaxWidth())
                if (s.config.type != GameType.CRICKET || mh > 720.dp) MiniBoard(s, Modifier.padding(top = 10.dp).height(mh * 0.3f).aspectRatio(1f).align(Alignment.CenterHorizontally))
                VisitRow(s, a, Modifier.padding(horizontal = 12.dp).padding(top = 10.dp)) { edit = it }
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

@Composable private fun TopBar(s: GameState, cams: List<CamStatus>, onMenu: () -> Unit) = Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
    val c = s.config
    val t = when (c.type) { GameType.X01 -> "${c.start}"; GameType.CRICKET -> "Cricket"; GameType.CLOCK -> "Around the Clock"; GameType.HIGHSCORE -> "Highscore" }
    Text(t, style = num(22.sp), maxLines = 1)
    Text("Leg ${s.legNo}", Modifier.padding(start = 12.dp), color = C.dim, fontSize = 15.sp, maxLines = 1)
    Spacer(Modifier.weight(1f))
    Column(horizontalAlignment = Alignment.End) {
        for (m in cams) Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(9.dp).background(if (m.ok) C.greenText else C.amber, CircleShape))
            Text("${m.label}: ${m.text}", Modifier.padding(start = 6.dp), fontSize = 13.sp, color = if (m.ok) C.dim else C.amber, maxLines = 1)
        }
    }
    TextButton(onMenu, Modifier.heightIn(min = 48.dp)) { Text("Menü", color = C.cream, fontSize = 16.sp) }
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

@Composable private fun PlayerPanel(s: GameState, i: Int, solo: Boolean, narrow: Boolean, modifier: Modifier) {
    val p = s.players[i]; val on = s.current == i
    val won = s.winner == i && (s.outcome == Outcome.LEG || s.outcome == Outcome.MATCH)
    Column(modifier.clip(RoundedCornerShape(12.dp)).background(if (won) C.green else C.panel).then(if (on && !won) Modifier.border(3.dp, C.cream, RoundedCornerShape(12.dp)) else Modifier).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(p.name, Modifier.weight(1f), fontSize = if (solo) 26.sp else 20.sp, fontWeight = FontWeight.SemiBold, color = if (on || won) C.cream else C.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Legs(p.legs, s.config.legsToWin)
        }
        val value = when (s.config.type) { GameType.CLOCK -> when (p.target) { 25 -> "Bull"; 26 -> "✓"; else -> "${p.target}" }; else -> "${p.score}" }
        FitText(value, Modifier.weight(1f).fillMaxWidth(), if (on || won) C.cream else C.dim)
        // Checkout-Weg groß, auch schon während der Gegner wirft
        val idle = !on || !s.visitDone
        val route = if (s.config.type == GameType.X01 && s.winner == null && idle && p.opened) Rules.checkout(p.score, if (on) 3 - s.visit.size else 3, s.config.doubleOut) else null
        if (route != null) CheckoutRoute(route, on, Modifier.weight(if (narrow) 1.7f else if (solo) 0.8f else 0.9f).fillMaxWidth())
        val hint = when {
            won -> if (s.outcome == Outcome.MATCH) "Match gewonnen" else "Leg gewonnen"
            on && s.outcome == Outcome.BUST -> "Überworfen"
            on && s.visitDone -> "Darts ziehen"
            on && s.config.type == GameType.X01 && !p.opened -> "Doppel zum Start"
            on && s.config.type == GameType.HIGHSCORE -> "Runde ${kotlin.math.min(p.rounds + 1, s.config.rounds)} von ${s.config.rounds}"
            else -> ""
        }
        if (route == null) Text(hint, Modifier.fillMaxWidth().heightIn(min = 34.dp), textAlign = TextAlign.Center, style = num(if (solo) 32.sp else 24.sp, if (s.outcome == Outcome.BUST && on) C.red else if (won) C.cream else C.amber), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            val info = if (won) C.cream else C.dim
            Text(if (s.config.type == GameType.CLOCK) "${p.darts} Darts" else "Ø %.1f".format(p.average), color = info, fontSize = 15.sp, maxLines = 1)
            if (solo && s.players.size > 1) { val o = s.players[1 - i]; Text("${o.name}: ${if (s.config.type == GameType.CLOCK) o.target else o.score}", color = info, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            else p.lastVisit?.let { Text("Zuletzt $it", color = info, fontSize = 15.sp, maxLines = 1) }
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
    val two = cols.size == 2
    Column(modifier.padding(horizontal = 12.dp).clip(RoundedCornerShape(12.dp)).background(C.panel).padding(horizontal = 10.dp, vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth().weight(1.6f), verticalAlignment = Alignment.CenterVertically) {
            @Composable fun head(i: Int, m: Modifier) { val p = s.players[i]; val on = s.current == i; val won = s.winner == i && s.outcome >= Outcome.LEG
                Column(m.fillMaxHeight().clip(RoundedCornerShape(8.dp)).then(if (won) Modifier.background(C.green) else if (on) Modifier.border(3.dp, C.cream, RoundedCornerShape(8.dp)) else Modifier).padding(horizontal = 8.dp, vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(verticalAlignment = Alignment.CenterVertically) { Text(p.name, Modifier.weight(1f, false).padding(end = 8.dp), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = if (on || won) C.cream else C.dim, maxLines = 1, overflow = TextOverflow.Ellipsis); Legs(p.legs, s.config.legsToWin) }
                    FitText("${p.score}", Modifier.weight(1f).fillMaxWidth(), if (on || won) C.cream else C.dim)
                } }
            head(cols[0], Modifier.weight(1f))
            if (two) { Spacer(Modifier.width(64.dp)); head(cols[1], Modifier.weight(1f)) }
            else if (shown != null && s.players.size > 1) { val o = s.players[1 - shown]; Column(Modifier.padding(start = 12.dp)) { Text(o.name, color = C.dim, fontSize = 14.sp, maxLines = 1); Text("${o.score}", style = num(30.sp, C.dim)) } }
        }
        for (n in CRICKET_NUMBERS) {
            val dead = s.players.size > 1 && s.players.all { (it.marks[n] ?: 0) >= 3 }
            HorizontalDivider(color = C.line)
            Row(Modifier.fillMaxWidth().weight(1f).alpha(if (dead) 0.35f else 1f), verticalAlignment = Alignment.CenterVertically) {
                @Composable fun label() = Box(Modifier.width(64.dp).fillMaxHeight(), contentAlignment = Alignment.Center) { FitText(if (n == 25) "Bull" else "$n", Modifier.fillMaxSize().padding(vertical = 3.dp), max = 40.sp) }
                if (!two) label()
                Marks(s.players[cols[0]].marks[n] ?: 0, Modifier.weight(1f).fillMaxHeight())
                if (two) { label(); Marks(s.players[cols[1]].marks[n] ?: 0, Modifier.weight(1f).fillMaxHeight()) }
                else if (shown != null && s.players.size > 1) Marks(s.players[1 - shown].marks[n] ?: 0, Modifier.width(56.dp).fillMaxHeight().alpha(0.5f))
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

@Composable private fun VisitRow(s: GameState, a: GameActions, modifier: Modifier, onEdit: (Int) -> Unit) = Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
    for (i in 0..2) {
        val t = s.visit.getOrNull(i)
        val can = a.setDart != null && i <= s.visit.size && (t != null || !s.visitDone) && s.outcome != Outcome.MATCH
        val q = t != null && unsure(t)
        Box(Modifier.weight(1f).height(56.dp).clip(RoundedCornerShape(8.dp)).background(if (t != null) C.cream else C.panel)
            .then(if (q) Modifier.border(4.dp, C.amber, RoundedCornerShape(8.dp)) else Modifier).clickable(enabled = can, onClickLabel = "Dart ${i + 1} ändern") { onEdit(i) }, contentAlignment = Alignment.Center) {
            Text(t?.segment?.code?.let { if (it == "MISS") "–" else it } ?: if (can) "+" else "", style = num(if ((t?.segment?.code?.length ?: 0) > 3) 22.sp else 27.sp, if (t != null) C.bg else C.dim), maxLines = 1)
        }
    }
    if (s.config.type == GameType.X01 || s.config.type == GameType.HIGHSCORE) Text(if (s.visit.isEmpty()) "" else "${s.visitScore}", Modifier.width(54.dp), textAlign = TextAlign.End, style = num(28.sp, C.cream), maxLines = 1, softWrap = false)
}

@Composable private fun Controls(s: GameState, a: GameActions) = Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Quiet("Rückgängig", Modifier.weight(1.2f), onClick = a.undo)
    if (s.outcome == Outcome.MATCH) { if (a.rematch != null) Big("Revanche", Modifier.weight(1f), onClick = a.rematch) }
    else Big(if (s.outcome == Outcome.LEG) "Nächstes Leg" else "Weiter", Modifier.weight(1f), onClick = a.next)
}

/** Gezeichnetes Board mit den Treffern der Aufnahme. */
@Composable fun MiniBoard(s: GameState, modifier: Modifier) = Canvas(modifier.semantics { contentDescription = "Treffer: " + s.visit.joinToString { it.segment.code } }) {
    drawBoard()
    val k = min(size.width, size.height) / 2f / 205f
    s.visit.forEachIndexed { i, t ->
        val p = t.pos ?: Board.centerOf(t.segment); val r = p.len; val q = if (r > 196) p * (196 / r) else p
        val c = center + Offset(q.x.toFloat() * k, q.y.toFloat() * k)
        drawCircle(Color.Black, 11f * k, c); drawCircle(if (unsure(t)) C.amber else Color(0xFF58B7FF), 8.5f * k, c)
        if (i == s.visit.size - 1) drawCircle(Color.White, 15f * k, c, style = Stroke(3f * k))
    }
}

fun DrawScope.drawBoard() {
    val k = min(size.width, size.height) / 2f / 205f
    drawCircle(Color(0xFF0B0B09), 205f * k)
    fun ring(r0: Double, r1: Double, a: Float, col: Color) { val r = ((r0 + r1) / 2).toFloat() * k
        drawArc(col, a - 99f, 18f, false, center - Offset(r, r), Size(2 * r, 2 * r), style = Stroke((r1 - r0).toFloat() * k)) }
    for (i in 0 until 20) {
        val dark = i % 2 == 0; val a = i * 18f
        val f = if (dark) Color(0xFF26241C) else C.cream; val m = if (dark) C.red else C.green
        ring(Board.R_OUTER_BULL, Board.R_TRIPLE_IN, a, f); ring(Board.R_TRIPLE_IN, Board.R_TRIPLE_OUT, a, m)
        ring(Board.R_TRIPLE_OUT, Board.R_DOUBLE_IN, a, f); ring(Board.R_DOUBLE_IN, Board.R_DOUBLE_OUT, a, m)
    }
    drawCircle(C.green, Board.R_OUTER_BULL.toFloat() * k); drawCircle(C.red, Board.R_BULL.toFloat() * k)
    drawIntoCanvas { cv ->
        val p = android.graphics.Paint().apply { color = 0xFFEADFC6.toInt(); textSize = 23f * k; textAlign = android.graphics.Paint.Align.CENTER; isAntiAlias = true; typeface = android.graphics.Typeface.create("sans-serif-condensed", android.graphics.Typeface.BOLD) }
        for (i in 0 until 20) { val q = Board.polar(i * 18.0, 187.0); cv.nativeCanvas.drawText("${Board.ORDER[i]}", center.x + q.x.toFloat() * k, center.y + q.y.toFloat() * k + 8f * k, p) }
    }
}

@Composable fun SegmentPicker(title: String, onCancel: () -> Unit, onPick: (Segment) -> Unit) {
    var m by remember { mutableIntStateOf(1) }
    AlertDialog(onCancel, title = { Text(title) }, confirmButton = { TextButton(onCancel) { Text("Abbrechen", color = C.cream) } }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Choice(listOf(1, 2, 3), m, { listOf("", "Einfach", "Doppel", "Triple")[it] }) { m = it }
            @Composable fun RowScope.key(t: String, col: Color, s: Segment) = Box(Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(6.dp)).background(col).clickable { onPick(s) }, contentAlignment = Alignment.Center) { Text(t, style = num(20.sp)) }
            for (r in (1..20).chunked(5)) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { for (n in r) key("$n", C.line, Segment(n, m)) }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { key("Daneben", C.line, Segment.MISS); key("25", C.green, Segment(25, 1)); key("Bull", C.red, Segment.BULL) }
        }
    })
}
