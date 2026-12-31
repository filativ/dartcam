package de.dartcam.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import de.dartcam.core.*
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

private fun percent(a: Int, b: Int) = "${(a * 100.0 / b).roundToInt()} %"
private fun dec(d: Double?) = d?.let { "%.1f".format(it) } ?: "–"

@Composable fun ProfilesPage(book: Book, notice: String?, onDismiss: () -> Unit, onCreate: (String) -> String?, onOpen: (String) -> Unit, onBack: () -> Unit) =
    Page("Profile und Statistik", notice, onDismiss, onBack) {
        var creating by remember { mutableStateOf(false) }
        Spacer(Modifier.height(8.dp))
        if (book.profiles.isEmpty()) Note("Lege für jeden Mitspieler ein Profil an. Danach wählst du ihn vor dem Spiel nur noch aus, und die App merkt sich seine Ergebnisse.", Modifier.padding(bottom = 12.dp))
        for (p in book.profiles) {
            val s = remember(book, p.id) { Stats.summary(book.matches, p.id) }
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(10.dp)).background(C.panel).clickable { onOpen(p.id) }.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.width(84.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Avatar(p.name, 48.dp)
                    Text(p.name, Modifier.padding(top = 5.dp), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(if (s.games == 0) "Noch kein Spiel" else "${s.games} ${if (s.games == 1) "Spiel" else "Spiele"}\n${s.wins} gewonnen", Modifier.weight(1f).padding(horizontal = 12.dp), color = C.dim, fontSize = 16.sp)
                if (s.average != null) Column(horizontalAlignment = Alignment.End) { Text(dec(s.average), style = num(28.sp)); Text("Schnitt", color = C.dim, fontSize = 13.sp) }
            }
        }
        if (creating) NameEntry("Neuer Spieler", "", "Anlegen", { creating = false }, onCreate)
        else if (book.profiles.size < Stats.MAX_PROFILES) Big("Neuer Spieler", Modifier.fillMaxWidth()) { creating = true } else Note("Alle ${Stats.MAX_PROFILES} Profile sind belegt.")
        if (book.matches.isNotEmpty()) {
            Heading("Letzte Spiele")
            History(book.matches.takeLast(10).reversed(), null)
        }
        Note("Profile und Statistik liegen nur auf diesem Handy. Updates behalten sie, beim Deinstallieren gehen sie verloren.", Modifier.padding(top = 20.dp))
    }

@Composable fun ProfilePage(p: Profile, matches: List<MatchRecord>, onRename: (String) -> String?, onDelete: () -> Unit, onBack: () -> Unit) = Page("Profil", null, {}, onBack) {
    var renaming by remember { mutableStateOf(false) }; var deleting by remember { mutableStateOf(false) }
    val s = remember(matches, p.id) { Stats.summary(matches, p.id) }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) { Avatar(p.name, 84.dp, C.cream, C.bg); Text(p.name, Modifier.padding(top = 8.dp), style = num(26.sp), maxLines = 1) }
    if (s.games == 0) Note("Noch kein beendetes Spiel. Gezählt wird ein Spiel, sobald es zu Ende gespielt ist.", Modifier.padding(top = 8.dp))
    else {
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Tile("${s.games}", "Spiele", Modifier.weight(1f)); Tile("${s.wins}", "Siege", Modifier.weight(1f)); Tile(if (s.versus == 0) "–" else percent(s.wins, s.versus), "Siegquote", Modifier.weight(1f)) }
        if (s.x01Games > 0) {
            Heading("X01")
            Line("Spiele / Siege", "${s.x01Games} / ${s.x01Wins}")
            Line("Schnitt pro 3 Darts", dec(s.average)); Line("Beste Aufnahme", "${s.high}"); Line("Aufnahmen ab 100", "${s.count100}"); Line("180er", "${s.count180}")
            Line("Höchster Checkout", if (s.checkoutHigh == 0) "–" else "${s.checkoutHigh}")
            Line("Checkout-Quote", if (s.checkoutTries == 0) "–" else "${percent(s.checkoutHits, s.checkoutTries)} (${s.checkoutHits} von ${s.checkoutTries})")
            Line("Lieblingsdoppel", s.favoriteDouble?.let { (d, n) -> "${if (d == "BULL") "Bull" else d} ($n×)" } ?: "–")
        }
        if (s.cricketGames > 0) { Heading("Cricket"); Line("Spiele / Siege", "${s.cricketGames} / ${s.cricketWins}"); Line("Treffer pro Runde", s.marksPerRound?.let { "%.2f".format(it) } ?: "–") }
        if (s.highscoreBest != null || s.clockBest != null) {
            Heading("Weitere Spiele")
            s.highscoreBest?.let { Line("Bester Highscore", "$it") }; s.clockBest?.let { Line("Around the Clock, wenigste Darts", "$it") }
        }
        Heading("Letzte Spiele")
        History(matches.filter { m -> m.players.any { it.profile == p.id } }.takeLast(20).reversed(), p.id)
    }
    Spacer(Modifier.height(24.dp))
    if (renaming) NameEntry("Umbenennen", p.name, "Speichern", { renaming = false }, onRename)
    else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Quiet("Umbenennen", Modifier.weight(1f)) { renaming = true }; Quiet("Löschen", Modifier.weight(1f)) { deleting = true } }
    if (deleting) AlertDialog({ deleting = false }, containerColor = C.panel, title = { Text("${p.name} löschen?") }, text = { Text("Das Profil und seine Statistik verschwinden. Das lässt sich nicht rückgängig machen. Die Spiele bleiben im Verlauf der Mitspieler.") },
        confirmButton = { TextButton({ deleting = false; onDelete() }) { Text("Löschen", color = C.amber, fontSize = 17.sp) } }, dismissButton = { TextButton({ deleting = false }) { Text("Behalten", color = C.cream, fontSize = 17.sp) } })
}

@Composable private fun Tile(value: String, label: String, modifier: Modifier) = Column(modifier.clip(RoundedCornerShape(10.dp)).background(C.panel).padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) { Text(value, style = num(32.sp), maxLines = 1); Text(label, color = C.dim, fontSize = 14.sp) }

@Composable private fun Line(label: String, value: String) = Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) { Text(label, Modifier.weight(1f), fontSize = 17.sp, color = C.dim); Text(value, style = num(22.sp)) }

/** Verlauf; mit [me] steht das Ergebnis aus Sicht dieses Profils dabei. */
@Composable private fun History(l: List<MatchRecord>, me: String?) {
    for (m in l) Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        val mine = me?.let { id -> m.players.firstOrNull { it.profile == id } }
        Row {
            Text(m.players.sortedByDescending { it.won }.joinToString("  ") { p -> if (m.players.size == 1) p.name else "${p.name} ${p.legs}" }, Modifier.weight(1f).padding(end = 8.dp), fontSize = 17.sp)
            if (mine != null && m.players.size > 1) Text(if (mine.won) "Sieg" else "Niederlage", color = if (mine.won) C.greenText else C.dim, fontSize = 15.sp)
        }
        Text("${m.title}, ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(m.time))}" + if (m.type == GameType.X01 && mine != null && mine.darts > 0) ", Schnitt ${dec(mine.points * 3.0 / mine.darts)}" else "", color = C.dim, fontSize = 14.sp)
    }
}
