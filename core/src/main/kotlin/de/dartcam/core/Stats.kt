package de.dartcam.core

/** Ein angelegter Spieler. Der Name darf sich ändern, die Kennung bleibt. */
data class Profile(val id: String, val name: String)

/** Ergebnis eines Spielers in einem beendeten Match. [profile] = null bei Gästen. */
data class PlayerResult(
    val name: String,
    val profile: String?,
    val won: Boolean,
    val legs: Int,
    val darts: Int,
    val points: Int,
    /** Beste Aufnahme (X01, Highscore). */
    val high: Int = 0,
    val count100: Int = 0,
    val count180: Int = 0,
    /** Darts, mit denen das Leg hätte beendet werden können, und davon getroffene. */
    val checkoutTries: Int = 0,
    val checkoutHits: Int = 0,
    val checkoutHigh: Int = 0,
    /** Cricket: gewertete Treffer (Single 1, Double 2, Triple 3). */
    val marks: Int = 0,
    val visits: Int = 0,
    /** Doppel, mit denen Legs beendet wurden, in Reihenfolge, z. B. D16 oder BULL. */
    val doubles: List<String> = emptyList(),
)

data class MatchRecord(val id: String, val time: Long, val type: GameType, val title: String, val players: List<PlayerResult>)

/** Zusammenfassung für ein Profil. */
data class Summary(
    val games: Int = 0,
    /** Nur Spiele gegen andere. */
    val versus: Int = 0,
    val wins: Int = 0,
    val x01Games: Int = 0,
    val x01Wins: Int = 0,
    val average: Double? = null,
    val high: Int = 0,
    val count100: Int = 0,
    val count180: Int = 0,
    val checkoutHigh: Int = 0,
    val checkoutTries: Int = 0,
    val checkoutHits: Int = 0,
    /** Häufigstes Doppel beim Auschecken und wie oft; bei Gleichstand das zuletzt getroffene. */
    val favoriteDouble: Pair<String, Int>? = null,
    val cricketGames: Int = 0,
    val cricketWins: Int = 0,
    val marksPerRound: Double? = null,
    val highscoreBest: Int? = null,
    val clockBest: Int? = null,
)

object Stats {
    const val MAX_PROFILES = 10
    const val MAX_PLAYERS = 4
    const val MAX_NAME = 20

    fun title(c: GameConfig) = when (c.type) {
        GameType.X01 -> "${c.start}"
        GameType.CRICKET -> if (c.cricket == CricketMode.STANDARD) "Cricket" else "Cricket ${c.cricket.title}"
        else -> c.type.title
    }

    /** Wertet ein beendetes Match aus, indem es Dart für Dart nachgespielt wird. */
    fun record(m: Match, id: String, time: Long, profiles: List<String?>): MatchRecord? {
        if (m.state.outcome != Outcome.MATCH) return null
        val n = m.config.players.size
        val high = IntArray(n); val c100 = IntArray(n); val c180 = IntArray(n)
        val tries = IntArray(n); val hits = IntArray(n); val cHigh = IntArray(n); val marks = IntArray(n); val visits = IntArray(n)
        val doubles = List(n) { ArrayList<String>() }
        var s = Rules.start(m.config)
        val x01 = m.config.type == GameType.X01

        fun step(e: GameEvent) {
            if (e is GameEvent.Dart) {
                val i = s.current; val p = s.player; val seg = e.t.segment
                val canFinish = x01 && p.opened && Rules.checkout(p.score, 1, m.config.doubleOut) != null
                if (canFinish) tries[i]++
                if (m.config.type == GameType.CRICKET && seg.number in CRICKET_NUMBERS) {
                    val own = p.marks[seg.number] ?: 0
                    val open = s.players.indices.any { it != i && (s.players[it].marks[seg.number] ?: 0) < 3 }
                    marks[i] += if (open) seg.mult else minOf(seg.mult, 3 - own)
                }
                s = Rules.apply(s, e)
                if (s.visitDone) {
                    visits[i]++
                    if (x01 || m.config.type == GameType.HIGHSCORE) {
                        high[i] = maxOf(high[i], s.visitScore)
                        if (s.visitScore >= 100) c100[i]++
                        if (s.visitScore == 180) c180[i]++
                    }
                    if (x01 && s.winner == i) { hits[i]++; cHigh[i] = maxOf(cHigh[i], s.visitScore); if (seg.isDouble) doubles[i] += seg.code }
                }
            } else s = Rules.apply(s, e)
        }
        // Übersprungene Darts und fehlende "Weiter" ausschreiben, damit jeder Dart einzeln sichtbar ist
        for (e in m.events) {
            if (e is GameEvent.Dart && s.visitDone) step(GameEvent.Next)
            if (e == GameEvent.Next) while (!s.visitDone) step(GameEvent.Dart(Throw(Segment.MISS)))
            if (s.outcome != Outcome.MATCH) step(e)
        }
        return MatchRecord(id, time, m.config.type, title(m.config), m.state.players.mapIndexed { i, p ->
            PlayerResult(p.name, profiles.getOrNull(i), m.state.winner == i, p.legs, p.darts, p.points, high[i], c100[i], c180[i], tries[i], hits[i], cHigh[i], marks[i], visits[i], doubles[i])
        })
    }

    fun summary(all: List<MatchRecord>, profile: String): Summary {
        val mine = all.mapNotNull { m -> m.players.firstOrNull { it.profile == profile }?.let { m to it } }
        if (mine.isEmpty()) return Summary()
        val versus = mine.filter { it.first.players.size > 1 }
        val x = mine.filter { it.first.type == GameType.X01 }.map { it.second }
        val c = mine.filter { it.first.type == GameType.CRICKET }.map { it.second }
        val hit = x.flatMap { it.doubles }
        val xd = x.sumOf { it.darts }; val cv = c.sumOf { it.visits }
        return Summary(
            games = mine.size, versus = versus.size, wins = versus.count { it.second.won },
            x01Wins = versus.count { it.first.type == GameType.X01 && it.second.won }, cricketWins = versus.count { it.first.type == GameType.CRICKET && it.second.won },
            x01Games = x.size, average = if (xd > 0) x.sumOf { it.points } * 3.0 / xd else null,
            high = x.maxOfOrNull { it.high } ?: 0, count100 = x.sumOf { it.count100 }, count180 = x.sumOf { it.count180 },
            checkoutHigh = x.maxOfOrNull { it.checkoutHigh } ?: 0, checkoutTries = x.sumOf { it.checkoutTries }, checkoutHits = x.sumOf { it.checkoutHits },
            favoriteDouble = hit.reversed().groupingBy { it }.eachCount().maxByOrNull { it.value }?.toPair(),
            cricketGames = c.size, marksPerRound = if (cv > 0) c.sumOf { it.marks }.toDouble() / cv else null,
            highscoreBest = mine.filter { it.first.type == GameType.HIGHSCORE }.maxOfOrNull { it.second.points },
            clockBest = mine.filter { it.first.type == GameType.CLOCK && it.second.won }.minOfOrNull { it.second.darts },
        )
    }

    /** Bereinigter Name oder null, wenn nichts übrig bleibt. */
    fun cleanName(s: String): String? = s.filter { !it.isISOControl() }.trim().replace(Regex("\\s+"), " ").take(MAX_NAME).trim().ifEmpty { null }
}
