package de.dartcam.core

/** Entscheidet, welche Ansagen (Dateinamen ohne Endung) zu einem Spielschritt gehören. */
object CallerLogic {
    /** Alle Namen, die ein Caller-Ordner enthalten kann. */
    val NAMES: List<String> = (0..180).map { it.toString() } + listOf("bust", "gameshot", "match", "gameon", "require", "miss", "bull", "s25", "closed") +
        (1..20).flatMap { listOf("s$it", "d$it", "t$it") }

    fun dartName(s: Segment) = when (s.code) { "MISS" -> "miss"; "BULL" -> "bull"; "25" -> "s25"; else -> s.code.lowercase() }

    fun onDart(old: GameState, new: GameState, everyDart: Boolean): List<String> {
        val out = ArrayList<String>()
        val t = new.visit.lastOrNull() ?: return out
        if (new.outcome == Outcome.MATCH) return listOf("match")
        if (new.outcome == Outcome.LEG) return listOf("gameshot")
        if (new.outcome == Outcome.BUST) return listOf("bust")
        if (everyDart || new.config.type == GameType.CRICKET || new.config.type == GameType.CLOCK) out += dartName(t.segment)
        if (new.config.type == GameType.CRICKET && t.segment.number in CRICKET_NUMBERS) {
            val was = old.players.getOrNull(new.current)?.marks?.get(t.segment.number) ?: 0
            if (was < 3 && (new.player.marks[t.segment.number] ?: 0) >= 3) out += "closed"
        }
        if (new.visitDone && (new.config.type == GameType.X01 || new.config.type == GameType.HIGHSCORE)) out += new.visitScore.toString()
        return out
    }

    /** Nach dem Spielerwechsel: "You require ..." bei stellbarem Rest. */
    fun onTurn(s: GameState): List<String> {
        if (s.config.type != GameType.X01) return emptyList()
        val r = s.player.score
        return if (r <= 170 && Rules.checkout(r, 3, s.config.doubleOut) != null) listOf("require", r.toString()) else emptyList()
    }
}
