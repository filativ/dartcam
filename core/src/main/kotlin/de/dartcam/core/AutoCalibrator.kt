package de.dartcam.core

import kotlin.math.*

/**
 * Findet das Board selbst bzw. verfeinert eine grobe Ausrichtung. Verglichen wird das bekannte
 * Farbmuster eines Turnierboards (rot/grün in den Ringen, schwarz/creme in den Feldern) mit dem Bild.
 */
object AutoCalibrator {
    class Result(val calibration: Calibration, /** 0..1, ab ~0.6 vertrauenswürdig */ val score: Double)

    const val GOOD = 0.6

    private class Sample(val p: Pt, val expect: Double)
    private val ringSamples = ArrayList<Sample>()   // rot = +1, grün = -1
    private val fieldSamples = ArrayList<Sample>()  // hell = +1, dunkel = -1

    init {
        for (s in 0 until 20) {
            val dark = s % 2 == 0
            for (da in listOf(-7.0, -3.5, 0.0, 3.5, 7.0)) {
                val a = s * 18.0 + da
                for (r in listOf(100.5, 105.5, 163.5, 168.5)) ringSamples += Sample(Board.polar(a, r), if (dark) 1.0 else -1.0)
                for (r in listOf(40.0, 70.0, 96.0, 110.0, 135.0, 159.0)) fieldSamples += Sample(Board.polar(a, r), if (dark) -1.0 else 1.0)
                fieldSamples += Sample(Board.polar(a, 174.0), -1.0)
            }
        }
        for (a in 0 until 360 step 45) ringSamples += Sample(Board.polar(a.toDouble(), 11.0), -1.0)
        repeat(4) { ringSamples += Sample(Board.polar(it * 90.0, 3.0), 1.0) }
    }

    /** Verkleinertes, gemitteltes Bild: Helligkeit und Rot-Grün. */
    private class Level(val w: Int, val h: Int, val step: Int, val l: FloatArray, val c: FloatArray) {
        fun half(): Level {
            val nw = w / 2; val nh = h / 2
            fun red(s: FloatArray) = FloatArray(nw * nh) { val x = it % nw * 2; val y = it / nw * 2; (s[y * w + x] + s[y * w + x + 1] + s[(y + 1) * w + x] + s[(y + 1) * w + x + 1]) / 4 }
            return Level(nw, nh, step * 2, red(l), red(c))
        }
    }

    private fun base(f: Frame): Level {
        val w = f.width / 2; val h = f.height / 2
        val l = FloatArray(w * h); val c = FloatArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            l[y * w + x] = (f.lum(2 * x, 2 * y) + f.lum(2 * x + 1, 2 * y + 1)) / 2f
            c[y * w + x] = f.cr(2 * x, 2 * y) - 128f
        }
        return Level(w, h, 2, l, c)
    }

    private fun corr(lv: Level, img: FloatArray, h: Homography, ss: List<Sample>): Double {
        var n = 0; var se = 0.0; var sv = 0.0; var see = 0.0; var svv = 0.0; var sev = 0.0
        for (s in ss) {
            val p = h.map(s.p)
            val x = (p.x + 0.5) / lv.step - 0.5; val y = (p.y + 0.5) / lv.step - 0.5
            if (!(x >= 0 && y >= 0 && x < lv.w - 1 && y < lv.h - 1)) continue
            val ix = x.toInt(); val iy = y.toInt(); val fx = x - ix; val fy = y - iy
            val k = iy * lv.w + ix
            val v = (img[k] * (1 - fx) + img[k + 1] * fx) * (1 - fy) + (img[k + lv.w] * (1 - fx) + img[k + lv.w + 1] * fx) * fy
            n++; se += s.expect; sv += v; see += s.expect * s.expect; svv += v * v; sev += s.expect * v
        }
        if (n < ss.size * 0.6) return -1.0
        val d = sqrt(max(1e-9, (see - se * se / n) * (svv - sv * sv / n)))
        return (sev - se * sv / n) / max(d, n * 1.0) * (n.toDouble() / ss.size)
    }

    private fun score(lv: Level, pts: List<Pt>): Double {
        val c = Calibration(1, 1, pts)
        if (!c.isValid) return -1.0
        val h = c.toImage!!
        return 0.5 * corr(lv, lv.c, h, ringSamples) + 0.5 * corr(lv, lv.l, h, fieldSamples)
    }

    private fun optimize(lv: Level, start: List<Pt>, from: Double, to: Double): Pair<List<Pt>, Double> {
        var best = start; var bs = score(lv, start)
        var step = from
        while (step >= to) {
            var improved = false
            fun tryIt(q: List<Pt>) { val s = score(lv, q); if (s > bs + 1e-6) { bs = s; best = q; improved = true } }
            for (sg in listOf(1.0, -1.0)) {
                val d = step * sg
                fun affine(f: (Pt) -> Pt) {
                    val c = best.reduce(Pt::plus) * 0.25
                    val r = max(20.0, best.maxOf { (it - c).len })
                    tryIt(best.map { c + it.let { p -> (p - c) + f((p - c) * (1 / r)) * d } })
                }
                affine { Pt(1.0, 0.0) }; affine { Pt(0.0, 1.0) }
                affine { it }; affine { Pt(it.x, 0.0) }; affine { Pt(0.0, it.y) }
                affine { Pt(-it.y, it.x) }; affine { Pt(it.y, 0.0) }; affine { Pt(0.0, it.x) }
                for (i in 0 until 4) for (ax in 0..1)
                    tryIt(best.mapIndexed { k, p -> if (k != i) p else if (ax == 0) Pt(p.x + d, p.y) else Pt(p.x, p.y + d) })
            }
            if (!improved) step *= 0.6
        }
        return best to bs
    }

    /** Grobe Lage aus der Verteilung der kräftig roten/grünen Pixel. */
    private fun moments(lv: Level): List<List<Pt>> {
        val out = ArrayList<List<Pt>>()
        for (thr in listOf(28f, 18f)) for (greenOnly in listOf(false, true)) {
            var cx = lv.w / 2.0; var cy = lv.h / 2.0; var lim = 1e9
            var sxx = 0.0; var syy = 0.0; var sxy = 0.0
            repeat(6) {
                var n = 0; var mx = 0.0; var my = 0.0; var xx = 0.0; var yy = 0.0; var xy = 0.0
                for (y in 0 until lv.h) for (x in 0 until lv.w) {
                    val c = lv.c[y * lv.w + x]
                    if (if (greenOnly) c > -thr * 0.6f else abs(c) < thr) continue
                    if (hypot(x - cx, y - cy) > lim) continue
                    n++; mx += x; my += y; xx += x.toDouble() * x; yy += y.toDouble() * y; xy += x.toDouble() * y
                }
                if (n < 30) return@repeat
                cx = mx / n; cy = my / n; sxx = xx / n - cx * cx; syy = yy / n - cy * cy; sxy = xy / n - cx * cy
                lim = 2.0 * sqrt(sxx + syy)
            }
            if (sxx < 4 || syy < 4) continue
            // Ringpixel: Varianz je Achse = E[r²]/2, E[r²] flächengewichtet über beide Ringe
            val er = sqrt((103.0.pow(3) + 166.0.pow(3)) / (103.0 + 166.0) / 2)
            // symmetrische Wurzel der Kovarianz -> affine Abbildung ohne Drehung
            val det = sqrt(max(1e-6, sxx * syy - sxy * sxy)); val t = sqrt(sxx + syy + 2 * det)
            val a = (sxx + det) / t / er; val b = sxy / t / er; val d = (syy + det) / t / er
            for (rot in listOf(0.0, -6.0, 6.0, -12.0, 12.0)) out += listOf(9.0, 99.0, 189.0, 279.0).map {
                val p = Board.polar(it + rot, Board.R_DOUBLE_OUT)
                Pt((cx + a * p.x + b * p.y + 0.5) * lv.step, (cy + b * p.x + d * p.y + 0.5) * lv.step)
            }
        }
        return out
    }

    private fun finish(f: Frame, levels: List<Level>, start: List<Pt>): Result {
        var p = start; var s = 0.0
        for ((i, lv) in levels.withIndex().reversed()) {
            val r = optimize(lv, p, lv.step * 1.5, if (i == 0) 0.08 else lv.step * 0.2)
            p = r.first; s = r.second
        }
        return Result(Calibration(f.width, f.height, p), s.coerceIn(0.0, 1.0))
    }

    private fun pyramid(f: Frame): List<Level> {
        val l = ArrayList<Level>(); l += base(f)
        while (max(l.last().w, l.last().h) > 200) l += l.last().half()
        return l
    }

    /** Verfeinert eine von Hand gesetzte Ausrichtung. */
    fun refine(f: Frame, start: Calibration): Result {
        val lv = pyramid(f)
        val coarse = optimize(lv.last(), start.points, max(f.width, f.height) * 0.02, lv.last().step * 0.5)
        val a = finish(f, lv, coarse.first)
        val b = finish(f, lv.take(2), start.points)
        return if (a.score >= b.score) a else b
    }

    /** Sucht das Board ohne Vorgabe. 20 muss ungefähr oben sein. */
    fun detect(f: Frame): Result {
        val lv = pyramid(f)
        val m = max(f.width, f.height)
        val starts = moments(lv.last()) + listOf(Calibration.default(f.width, f.height).points)
        // vom Groben ins Feine, dabei jeweils nur die besten Kandidaten weiterverfolgen
        var cand = starts.map { optimize(lv.last(), it, m * 0.03, lv.last().step * 0.5) }.sortedByDescending { it.second }.take(8)
        val mid = lv[max(0, lv.size - 2)]
        cand = cand.map { optimize(mid, it.first, m * 0.012, mid.step * 0.3) }.sortedByDescending { it.second }.take(2)
        val r = cand.map { finish(f, lv.take(max(1, lv.size - 1)), it.first) }.maxBy { it.score }
        return Result(upright(r.calibration), r.score)
    }

    /** Das Farbmuster wiederholt sich alle 36°: die Lage wählen, bei der die 20 oben im Bild ist. */
    private fun upright(c: Calibration): Calibration {
        val h = c.toImage!!; val mid = h.map(0.0, 0.0)
        val rot = (0 until 10).maxBy { val d = h.map(Board.polar(it * 36.0, 170.0)) - mid; -d.y / d.len }
        return c.copy(points = listOf(9.0, 99.0, 189.0, 279.0).map { h.map(Board.polar(it + rot * 36.0, Board.R_DOUBLE_OUT)) })
    }
}
