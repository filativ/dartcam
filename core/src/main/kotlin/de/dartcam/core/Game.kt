package de.dartcam.core

import java.net.URLDecoder
import java.net.URLEncoder

enum class GameType(val title: String) { X01("X01"), CRICKET("Cricket"), CLOCK("Around the Clock"), HIGHSCORE("Highscore") }
enum class CricketMode(val title: String) { STANDARD("Standard"), CUTTHROAT("Cut-Throat"), NO_SCORE("Ohne Punkte") }

data class GameConfig(
    val type: GameType = GameType.X01,
    val start: Int = 501,
    val doubleIn: Boolean = false,
    val doubleOut: Boolean = true,
    val cricket: CricketMode = CricketMode.STANDARD,
    val legsToWin: Int = 2,
    /** Aufnahmen pro Spieler bei Highscore. */
    val rounds: Int = 8,
    val players: List<String> = listOf("Spieler 1", "Spieler 2"),
) {
    fun encode() = (listOf(type.name, start, doubleIn, doubleOut, cricket.name, legsToWin, rounds) + players.map { URLEncoder.encode(it, "UTF-8") }).joinToString(",")

    companion object {
        fun decode(s: String): GameConfig {
            val p = s.split(",")
            return GameConfig(GameType.valueOf(p[0]), p[1].toInt(), p[2].toBoolean(), p[3].toBoolean(), CricketMode.valueOf(p[4]), p[5].toInt(), p[6].toInt(),
                p.drop(7).map { URLDecoder.decode(it, "UTF-8").filter { c -> !c.isISOControl() }.take(20) }).also {
                    require(it.players.size in 1..Stats.MAX_PLAYERS && it.start in 2..1001 && it.legsToWin in 1..99 && it.rounds in 1..99) { "Ungültige Spieldaten" }
                }
        }
    }
}

/** Ein geworfener Dart; [pos] nur bei Kameraerkennung. */
data class Throw(val segment: Segment, val pos: Pt? = null, val confidence: Double = 1.0)

sealed interface GameEvent {
    data class Dart(val t: Throw) : GameEvent
    data object Next : GameEvent
}

val CRICKET_NUMBERS = listOf(20, 19, 18, 17, 16, 15, 25)

data class PlayerState(
    val name: String,
    val score: Int = 0,
    val legs: Int = 0,
    val legsPlayed: Int = 0,
    val opened: Boolean = false,
    val marks: Map<Int, Int> = emptyMap(),
    /** Around the Clock: nächstes Ziel 1..20, 25 = Bull, 26 = fertig. */
    val target: Int = 1,
    val rounds: Int = 0,
    val darts: Int = 0,
    val points: Int = 0,
    val lastVisit: Int? = null,
) {
    /** Punkte je 3 Darts. */
    val average: Double get() = if (darts == 0) 0.0 else points * 3.0 / darts
}

enum class Outcome { NONE, BUST, LEG, MATCH }

data class GameState(
    val config: GameConfig,
    val players: List<PlayerState>,
    val current: Int = 0,
    val starter: Int = 0,
    val visit: List<Throw> = emptyList(),
    val visitScore: Int = 0,
    /** Aufnahme beendet, es wird auf das Ziehen der Darts bzw. "Weiter" gewartet. */
    val visitDone: Boolean = false,
    val outcome: Outcome = Outcome.NONE,
    val winner: Int? = null,
    val legNo: Int = 1,
    /** Stand vor der laufenden Aufnahme (für Überwerfen). */
    internal val before: PlayerState? = null,
) {
    val player get() = players[current]
}

/** Reine Spiellogik: jeder Zustand ergibt sich aus Konfiguration und Ereignisliste. */
object Rules {
    private fun freshLeg(c: GameConfig, p: PlayerState) = p.copy(score = if (c.type == GameType.X01) c.start else 0, opened = !c.doubleIn, marks = emptyMap(), target = 1, rounds = 0, lastVisit = null)

    fun start(c: GameConfig): GameState = GameState(c, c.players.map { freshLeg(c, PlayerState(it)) })

    fun apply(s: GameState, e: GameEvent): GameState = when (e) {
        is GameEvent.Dart -> dart(if (s.visitDone && s.outcome != Outcome.MATCH) next(s) else s, e.t)
        GameEvent.Next -> next(s)
    }

    private fun GameState.with(i: Int, p: PlayerState) = copy(players = players.mapIndexed { k, o -> if (k == i) p else o })

    private fun dart(s0: GameState, t: Throw): GameState {
        if (s0.outcome == Outcome.MATCH) return s0
        val c = s0.config
        val before = s0.before ?: s0.player
        var s = s0.copy(before = before, visit = s0.visit + t)
        var p = s.player.copy(darts = s.player.darts + 1)
        val seg = t.segment
        var gained = 0; var outcome = Outcome.NONE; var won = false
        when (c.type) {
            GameType.X01 -> {
                val opens = p.opened || seg.isDouble
                val v = if (opens) seg.score else 0
                val rest = p.score - v
                val bust = rest < 0 || (c.doubleOut && rest == 1) || (rest == 0 && c.doubleOut && !seg.isDouble)
                if (bust) {
                    p = before.copy(darts = p.darts, points = before.points)
                    s = s.copy(visitScore = 0); outcome = Outcome.BUST
                } else {
                    p = p.copy(score = rest, opened = opens, points = p.points + v); gained = v; won = rest == 0
                }
            }
            GameType.CRICKET -> {
                if (seg.number in CRICKET_NUMBERS && seg.mult > 0) {
                    val had = p.marks[seg.number] ?: 0
                    val now = had + seg.mult
                    p = p.copy(marks = p.marks + (seg.number to minOf(3, now)))
                    val extra = (now - 3).coerceAtLeast(0) - (had - 3).coerceAtLeast(0)
                    val others = s.players.indices.filter { it != s.current }
                    val open = others.filter { (s.players[it].marks[seg.number] ?: 0) < 3 }
                    if (extra > 0 && open.isNotEmpty()) {
                        val pts = extra * seg.number
                        when (c.cricket) {
                            CricketMode.STANDARD -> { p = p.copy(score = p.score + pts, points = p.points + pts); gained = pts }
                            CricketMode.CUTTHROAT -> { for (o in open) s = s.with(o, s.players[o].let { it.copy(score = it.score + pts) }); gained = pts }
                            CricketMode.NO_SCORE -> {}
                        }
                    }
                }
                val closed = CRICKET_NUMBERS.all { (p.marks[it] ?: 0) >= 3 }
                val rivals = s.players.filterIndexed { i, _ -> i != s.current }
                won = closed && when (c.cricket) {
                    CricketMode.STANDARD -> rivals.all { p.score >= it.score }
                    CricketMode.CUTTHROAT -> rivals.all { p.score <= it.score }
                    CricketMode.NO_SCORE -> true
                }
            }
            GameType.CLOCK -> if (seg.number == p.target && seg.mult > 0) {
                val n = when (p.target) { 20 -> 25; 25 -> 26; else -> p.target + 1 }
                p = p.copy(target = n, score = p.score + 1, points = p.points + 1); gained = 1; won = n == 26
            }
            GameType.HIGHSCORE -> { p = p.copy(score = p.score + seg.score, points = p.points + seg.score); gained = seg.score }
        }
        s = s.with(s.current, p)
        if (outcome != Outcome.BUST) s = s.copy(visitScore = s.visitScore + gained)
        val done = outcome == Outcome.BUST || won || s.visit.size == 3
        if (done) s = finishVisit(s)
        if (c.type == GameType.HIGHSCORE && done && s.players.all { it.rounds >= c.rounds }) {
            val best = s.players.maxOf { it.score }
            // Gleichstand: eine weitere Runde entscheidet
            if (s.players.count { it.score == best } == 1 || s.players.size == 1) return winLeg(s, s.players.indexOfFirst { it.score == best })
        }
        if (won) return winLeg(s, s.current)
        return s.copy(visitDone = done, outcome = outcome)
    }

    private fun finishVisit(s: GameState) = s.with(s.current, s.player.copy(rounds = s.player.rounds + 1, lastVisit = s.visitScore))

    private fun winLeg(s: GameState, w: Int): GameState {
        val p = s.players[w].let { it.copy(legs = it.legs + 1) }
        val match = p.legs >= s.config.legsToWin
        return s.with(w, p).copy(visitDone = true, winner = w, outcome = if (match) Outcome.MATCH else Outcome.LEG)
    }

    private fun next(s: GameState): GameState {
        if (s.outcome == Outcome.MATCH) return s
        if (s.outcome == Outcome.LEG) {
            val st = (s.starter + 1) % s.players.size
            return GameState(s.config, s.players.map { freshLeg(s.config, it) }, current = st, starter = st, legNo = s.legNo + 1)
        }
        // Nicht erkannte Darts der Aufnahme gelten als daneben
        var q = s
        while (!q.visitDone) q = dart(q, Throw(Segment.MISS))
        if (q.outcome == Outcome.LEG || q.outcome == Outcome.MATCH) return q
        return q.copy(current = (q.current + 1) % q.players.size, visit = emptyList(), visitScore = 0, visitDone = false, outcome = Outcome.NONE, winner = null, before = null)
    }

    // ---- Checkout-Vorschlag ----

    private val ALL: List<Segment> = buildList {
        for (m in intArrayOf(3, 1, 2)) for (n in 20 downTo 1) add(Segment(n, m))
        add(Segment(25, 1)); add(Segment.BULL)
    }
    private val PREF = listOf(20, 16, 18, 12, 10, 8, 4, 2, 14, 6, 19, 17, 15, 13, 11, 9, 7, 5, 3, 1)
    private val FINISH_DOUBLE = PREF.map { Segment(it, 2) } + Segment.BULL
    private val FINISH_ANY = (20 downTo 1).map { Segment(it, 1) } + ALL

    /** Üblicher Weg, [rest] mit höchstens [darts] Darts zu beenden, oder null. */
    fun checkout(rest: Int, darts: Int, doubleOut: Boolean): List<Segment>? {
        if (rest <= 0 || rest > 180 || darts <= 0) return null
        val fin = if (doubleOut) FINISH_DOUBLE else FINISH_ANY
        fin.firstOrNull { it.score == rest }?.let { return listOf(it) }
        if (darts == 1) return null
        // zwei Darts: möglichst einfaches Feld zuerst, dann Lieblingsdoppel; Doppel zum Stellen nur im Notfall
        val order = ALL.sortedBy { if (it.number == 25) 60 else if (it.mult == 1) 0 else if (it.mult == 3) 20 - it.number else 100 }
        fun two(r: Int, dbl: Boolean = true): List<Segment>? = fin.firstNotNullOfOrNull { f ->
            order.firstOrNull { it.score + f.score == r && (dbl || !it.isDouble) }?.let { listOf(it, f) }
        }
        two(rest)?.let { return it }
        if (darts == 2) return null
        for (dbl in listOf(false, true)) for (a in ALL) if (rest - a.score >= 2 && (dbl || !a.isDouble)) two(rest - a.score, dbl)?.let { return listOf(a) + it }
        return null
    }
}

/** Laufendes Spiel mit Rückgängig und Korrektur. */
class Match(val config: GameConfig, events: List<GameEvent> = emptyList()) {
    private val log = ArrayList(events)
    val events: List<GameEvent> get() = log
    var state: GameState = replay(); private set

    private fun replay() = log.fold(Rules.start(config)) { s, e -> Rules.apply(s, e) }

    fun add(e: GameEvent) {
        if (state.outcome == Outcome.MATCH) return
        log += e; state = Rules.apply(state, e)
    }

    fun undo(): Boolean {
        if (log.isEmpty()) return false
        log.removeAt(log.size - 1); state = replay(); return true
    }

    /** Ersetzt den [index]-ten Dart der angezeigten Aufnahme. */
    fun correct(index: Int, seg: Segment) {
        val darts = log.indices.filter { log[it] is GameEvent.Dart }
        // Darts der aktuellen Aufnahme stehen am Ende des Protokolls
        val n = state.visit.size
        if (index !in 0 until n || darts.size < n) return
        val at = darts[darts.size - n + index]
        log[at] = GameEvent.Dart(Throw(seg, null, 1.0))
        val tail = log.subList(at + 1, log.size)
        // Darts, die nach der Korrektur nicht mehr zur Aufnahme gehören (Leg schon beendet oder überworfen), entfernen
        var s = log.subList(0, at + 1).fold(Rules.start(config)) { a, e -> Rules.apply(a, e) }
        var keep = 0
        for (e in tail) { if (s.visitDone && e is GameEvent.Dart) break; s = Rules.apply(s, e); keep++ }
        while (log.size > at + 1 + keep) log.removeAt(log.size - 1)
        state = replay()
    }

    fun encode() = config.encode() + "|" + log.joinToString(";") {
        when (it) {
            GameEvent.Next -> "N"
            is GameEvent.Dart -> it.t.run { segment.code + (pos?.let { p -> ":%.1f:%.1f:%.2f".format(java.util.Locale.US, p.x, p.y, confidence) } ?: "") }
        }
    }

    companion object {
        private const val MAX_EVENTS = 20_000
        private fun num(s: String) = s.toDouble().also { require(it.isFinite() && kotlin.math.abs(it) <= 400) }

        fun decode(s: String): Match {
            val (c, l) = s.split("|", limit = 2)
            require(l.count { it == ';' } < MAX_EVENTS) { "Zu viele Ereignisse" }
            return Match(GameConfig.decode(c), l.split(";").filter { it.isNotEmpty() }.map {
                if (it == "N") GameEvent.Next else {
                    val q = it.split(":")
                    GameEvent.Dart(Throw(Segment.parse(q[0]), if (q.size > 3) Pt(num(q[1]), num(q[2])) else null, q.getOrNull(3)?.let(::num) ?: 1.0))
                }
            })
        }
    }
}
