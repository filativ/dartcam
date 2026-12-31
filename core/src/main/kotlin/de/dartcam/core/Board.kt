package de.dartcam.core

import kotlin.math.*

/** Punkt in Board-Koordinaten: Millimeter, Ursprung = Bull, x nach rechts, y nach unten. */
data class Pt(val x: Double, val y: Double) {
    operator fun plus(o: Pt) = Pt(x + o.x, y + o.y)
    operator fun minus(o: Pt) = Pt(x - o.x, y - o.y)
    operator fun times(s: Double) = Pt(x * s, y * s)
    fun dot(o: Pt) = x * o.x + y * o.y
    val len get() = hypot(x, y)
}

/** Ein Feld: number 1..20, 25 (Bull) oder 0 (daneben); mult 0..3. */
data class Segment(val number: Int, val mult: Int) {
    val score get() = number * mult
    val isDouble get() = mult == 2
    /** Kurzname wie T20, D16, S5, 25, BULL, MISS. */
    val code: String
        get() = when {
            number == 0 || mult == 0 -> "MISS"
            number == 25 -> if (mult == 2) "BULL" else "25"
            else -> "${" SDT"[mult]}$number"
        }

    companion object {
        val MISS = Segment(0, 0)
        val BULL = Segment(25, 2)
        fun parse(s: String): Segment = when (s) {
            "MISS" -> MISS
            "BULL" -> BULL
            "25" -> Segment(25, 1)
            else -> {
                val m = " SDT".indexOf(s[0])
                val n = s.substring(1).toInt()
                require(m in 1..3 && n in 1..20) { "Ungültiges Feld: $s" }
                Segment(n, m)
            }
        }
    }
}

object Board {
    val ORDER = intArrayOf(20, 1, 18, 4, 13, 6, 10, 15, 2, 17, 3, 19, 7, 16, 8, 11, 14, 9, 12, 5)
    const val R_BULL = 6.35
    const val R_OUTER_BULL = 15.9
    const val R_TRIPLE_IN = 99.0
    const val R_TRIPLE_OUT = 107.0
    const val R_DOUBLE_IN = 162.0
    const val R_DOUBLE_OUT = 170.0

    /** Punkt zu Winkel (Grad im Uhrzeigersinn ab 12 Uhr) und Radius. */
    fun polar(deg: Double, r: Double): Pt {
        val a = Math.toRadians(deg)
        return Pt(sin(a) * r, -cos(a) * r)
    }

    fun segmentAt(p: Pt): Segment {
        val r = p.len
        if (r <= R_BULL) return Segment.BULL
        if (r <= R_OUTER_BULL) return Segment(25, 1)
        if (r > R_DOUBLE_OUT) return Segment.MISS
        val deg = (Math.toDegrees(atan2(p.x, -p.y)) + 369.0) % 360.0
        val n = ORDER[(deg / 18.0).toInt() % 20]
        val m = when {
            r in R_TRIPLE_IN..R_TRIPLE_OUT -> 3
            r >= R_DOUBLE_IN -> 2
            else -> 1
        }
        return Segment(n, m)
    }

    /** Mittelpunkt eines Feldes (für Anzeige manuell eingegebener Darts). */
    fun centerOf(s: Segment): Pt = when {
        s.number == 0 -> Pt(0.0, 195.0)
        s.number == 25 -> if (s.mult == 2) Pt(0.0, 0.0) else Pt(0.0, -11.0)
        else -> polar(ORDER.indexOf(s.number) * 18.0, when (s.mult) { 3 -> 103.0; 2 -> 166.0; else -> 134.0 })
    }

    /** Abstand in mm zur nächsten Feldgrenze; klein = unsicherer Treffer. */
    fun distToWire(p: Pt): Double {
        val r = p.len
        var d = listOf(R_BULL, R_OUTER_BULL, R_TRIPLE_IN, R_TRIPLE_OUT, R_DOUBLE_IN, R_DOUBLE_OUT).minOf { abs(r - it) }
        if (r > R_OUTER_BULL && r < R_DOUBLE_OUT) {
            val deg = (Math.toDegrees(atan2(p.x, -p.y)) + 369.0) % 18.0
            d = min(d, r * sin(Math.toRadians(min(deg, 18.0 - deg))))
        }
        return d
    }

    /**
     * Die vier Kalibrierpunkte: Drahtkreuzungen auf dem äußeren Doppelring
     * 20|1, 6|10, 3|19 und 11|14 – im Uhrzeigersinn.
     */
    val CAL_POINTS = listOf(9.0, 99.0, 189.0, 279.0).map { polar(it, R_DOUBLE_OUT) }
    val CAL_NAMES = listOf("20 | 1", "6 | 10", "3 | 19", "11 | 14")
}
