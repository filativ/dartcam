package de.dartcam.core

import kotlin.math.*

/**
 * Ein von einer Kamera gemessener Einstichpunkt.
 * [dir] = Richtung des Darts im entzerrten Bild (vom Flight zur Spitze, Einheitsvektor).
 * Quer dazu ist die Messung sehr genau, längs weniger – das nutzt [Fusion].
 */
data class Tip(val pos: Pt, val dir: Pt, val confidence: Double, /** false: Spitze ist vermutlich von einem anderen Dart verdeckt */ val tipVisible: Boolean = true)

/** Unterschied zwischen Referenz- und aktuellem Bild. */
class DiffImage(val d: ByteArray, /** ohne Schattenunterdrückung */ val raw: ByteArray, val area: Int, val threshold: Int, val low: Int)

/** Referenzbild mit vorberechneter Umgebung (±0,5 mm): kleine Verschiebungen (Vibration) erzeugen so keine Differenz. */
class Reference(val img: RectImage) {
    val lo: ByteArray; val hi: ByteArray
    /** ±1 mm: nur für die Frage, ob sich überhaupt etwas geändert hat. */
    val loWide: ByteArray; val hiWide: ByteArray
    val uLo: ByteArray; val uHi: ByteArray
    val vLo: ByteArray; val vHi: ByteArray
    init {
        val n = RectImage.N
        fun pass(s: ByteArray, stride: Int, sign: Int): ByteArray {
            val o = s.copyOf()
            for (k in stride until s.size - stride) {
                val a = (s[k - stride].toInt() and 255) * sign; val b = (s[k].toInt() and 255) * sign; val c = (s[k + stride].toInt() and 255) * sign
                o[k] = (maxOf(a, b, c) * sign).toByte()
            }
            return o
        }
        hi = pass(pass(img.y, 1, 1), n, 1)
        lo = pass(pass(img.y, 1, -1), n, -1)
        hiWide = pass(pass(hi, 1, 1), n, 1)
        loWide = pass(pass(lo, 1, -1), n, -1)
        uHi = pass(pass(img.u, 1, 1), n / 2, 1); uLo = pass(pass(img.u, 1, -1), n / 2, -1)
        vHi = pass(pass(img.v, 1, 1), n / 2, 1); vLo = pass(pass(img.v, 1, -1), n / 2, -1)
    }
}

object DartFinder {
    private const val N = RectImage.N
    private const val H = N / 2

    /** Helligkeitsverhältnis zweier Bilder (Belichtungsausgleich), als Median über Stichproben. */
    fun gain(cur: RectImage, ref: RectImage, valid: BooleanArray): Double {
        val hist = IntArray(400); var n = 0
        var k = 0
        while (k < N * N) {
            if (valid[k]) {
                val r = ref.y[k].toInt() and 255; val c = cur.y[k].toInt() and 255
                if (r in 40..235 && c < 250) { hist[min(399, c * 100 / r)]++; n++ }
            }
            k += 53
        }
        if (n < 200) return 1.0
        var s = 0
        for (i in hist.indices) { s += hist[i]; if (s * 2 >= n) return ((i + 0.5) / 100).coerceIn(0.6, 1.6) }
        return 1.0
    }

    private const val CELL = 100
    private const val CELLS = N / CELL

    /**
     * Örtlicher Belichtungsausgleich: Median des Verhältnisses je 15-cm-Fenster, höchstens ±15 % neben dem
     * Gesamtwert. Gleicht Streifen aus, die LED-Lampen über das Kamerabild wandern lassen.
     */
    private fun gainMap(cur: RectImage, ref: RectImage, valid: BooleanArray): DoubleArray {
        val global = gain(cur, ref, valid)
        val hist = Array(CELLS * CELLS) { IntArray(200) }
        for (j in 3 until N step 6) for (i in 3 until N step 6) {
            val k = j * N + i
            if (!valid[k]) continue
            val r = ref.y[k].toInt() and 255; val c = cur.y[k].toInt() and 255
            if (r in 40..235 && c < 250) hist[j / CELL * CELLS + i / CELL][min(199, c * 100 / r)]++
        }
        return DoubleArray(CELLS * CELLS) { q ->
            val sum = IntArray(200); var n = 0
            for (y in max(0, q / CELLS - 1)..min(CELLS - 1, q / CELLS + 1)) for (x in max(0, q % CELLS - 1)..min(CELLS - 1, q % CELLS + 1))
                for ((b, v) in hist[y * CELLS + x].withIndex()) { sum[b] += v; n += v }
            if (n < 60) return@DoubleArray global
            var a = 0; var b = 0
            while (b < 199 && (a + sum[b]) * 2 < n) a += sum[b++]
            val g = b / 100.0 + 0.01 * ((n / 2.0 - a) / max(1, sum[b]))
            g.coerceIn(global * 0.85, global * 1.15)
        }
    }

    /** [cur] mit der Helligkeit von [ref]. */
    private fun equalized(cur: RectImage, ref: RectImage, valid: BooleanArray): ByteArray {
        val g = gainMap(cur, ref, valid)
        val out = ByteArray(N * N); val row = DoubleArray(CELLS)
        for (j in 0 until N) {
            val fy = ((j + 0.5) / CELL - 0.5).coerceIn(0.0, CELLS - 1.0); val y0 = min(CELLS - 2, fy.toInt()); val wy = fy - y0
            for (x in 0 until CELLS) row[x] = g[y0 * CELLS + x] * (1 - wy) + g[(y0 + 1) * CELLS + x] * wy
            for (i in 0 until N) {
                val fx = ((i + 0.5) / CELL - 0.5).coerceIn(0.0, CELLS - 1.0); val x0 = min(CELLS - 2, fx.toInt()); val wx = fx - x0
                val k = j * N + i
                out[k] = min(255, ((cur.y[k].toInt() and 255) / (row[x0] * (1 - wx) + row[x0 + 1] * wx)).roundToInt()).toByte()
            }
        }
        return out
    }

    /**
     * Mittelt mehrere Aufnahmen und schiebt sie dabei deckungsgleich auf [base] (bis 2 mm):
     * das Board wackelt beim Einschlag, das Stativ beim Gehen.
     */
    fun stack(imgs: List<RectImage>, base: RectImage, valid: BooleanArray): RectImage {
        val y = IntArray(N * N); val u = IntArray(H * H); val v = IntArray(H * H)
        for (im in imgs) {
            val (dx, dy) = shift(im, base, valid)
            for (j in 0 until N) for (i in 0 until N) {
                val k = j * N + i; val x = i + dx; val z = j + dy
                y[k] += (if (x < 0 || z < 0 || x >= N || z >= N || !valid[z * N + x]) base.y[k] else im.y[z * N + x]).toInt() and 255
            }
            val cx = (dx / 2.0).roundToInt(); val cy = (dy / 2.0).roundToInt()
            for (j in 0 until H) for (i in 0 until H) {
                val q = j * H + i; val s = (j + cy).coerceIn(0, H - 1) * H + (i + cx).coerceIn(0, H - 1)
                u[q] += im.u[s].toInt() and 255; v[q] += im.v[s].toInt() and 255
            }
        }
        val n = imgs.size
        fun avg(a: IntArray) = ByteArray(a.size) { ((a[it] + n / 2) / n).toByte() }
        return RectImage(avg(y), avg(u), avg(v))
    }

    private fun shift(im: RectImage, base: RectImage, valid: BooleanArray): Pair<Int, Int> {
        if (im === base) return 0 to 0
        fun cost(dx: Int, dy: Int): Double {
            var s = 0L; var n = 0
            var j = 60
            while (j < N - 60) {
                var i = 60 + j % 7
                while (i < N - 60) {
                    val k = j * N + i; val q = (j + dy) * N + i + dx
                    // gekappt: ein neuer Dart oder Schatten soll die Lage nicht verziehen
                    if (valid[k] && valid[q]) { s += min(40, abs((im.y[q].toInt() and 255) - (base.y[k].toInt() and 255))); n++ }
                    i += 7
                }
                j += 5
            }
            return if (n == 0) 1e9 else s.toDouble() / n
        }
        val zero = cost(0, 0)
        var best = 0 to 0; var bc = zero * 0.97
        for (dy in -4..4) for (dx in -4..4) if (dx != 0 || dy != 0) { val c = cost(dx, dy); if (c < bc) { bc = c; best = dx to dy } }
        return best
    }

    fun diff(cur: RectImage, ref: Reference, valid: BooleanArray, minThreshold: Int = 24): DiffImage {
        val cy = equalized(cur, ref.img, valid)
        // Rauschpegel aus dem Median der Unterschiede; das meiste im Bild ist immer unverändert
        val hist = IntArray(256); var cnt = 0; var kk = 0
        while (kk < N * N) { if (valid[kk]) { hist[abs((cy[kk].toInt() and 255) - (ref.img.y[kk].toInt() and 255))]++; cnt++ }; kk += 37 }
        var med = 0; var acc = 0
        while (med < 255 && (acc + hist[med]) * 2 < cnt) acc += hist[med++]
        val sigma = (med + 0.5) * 1.48
        val threshold = max(minThreshold, (sigma * 5.5).toInt())
        val low = max(10, (sigma * 3.2).toInt())
        val dead = max(6, (sigma * 1.2).toInt())
        val out = ByteArray(N * N); val raw = ByteArray(N * N); var area = 0
        for (j in 0 until N) for (i in 0 until N) {
            val k = j * N + i
            if (!valid[k]) continue
            val c = cy[k].toInt() and 255
            val hi = ref.hi[k].toInt() and 255; val lo = ref.lo[k].toInt() and 255
            val dy = if (c > hi) c - hi else if (c < lo) lo - c else 0
            val q = (j / 2) * H + i / 2
            val dc = outside(cur.u[q], ref.uLo[q], ref.uHi[q]) + outside(cur.v[q], ref.vLo[q], ref.vHi[q])
            var e = dy + max(0, dc - dead)
            raw[k] = min(255, e).toByte()
            // weicher Schatten: etwas dunkler, gleiche Farbe
            if (c < lo && dc < 10 && c > lo * 0.6) e = (e * 0.2).toInt()
            if (e > 255) e = 255
            out[k] = e.toByte()
            if (e > threshold && (dc - dead > threshold || c - (ref.hiWide[k].toInt() and 255) > threshold || (ref.loWide[k].toInt() and 255) - c > threshold)) area++
        }
        return DiffImage(out, raw, area, threshold, low)
    }

    private fun outside(c: Byte, lo: Byte, hi: Byte): Int {
        val a = c.toInt() and 255; val h = hi.toInt() and 255; val l = lo.toInt() and 255
        return if (a > h) a - h else if (a < l) l - a else 0
    }

    /** Anteil der veränderten Pixel, die jetzt wieder wie das leere Board aussehen (Dart wurde entfernt). */
    fun removedFraction(vsRef: DiffImage, vsEmpty: DiffImage): Double {
        var n = 0; var e = 0
        for (k in vsRef.d.indices) if ((vsRef.d[k].toInt() and 255) > vsRef.threshold) {
            n++; if ((vsEmpty.d[k].toInt() and 255) <= vsEmpty.threshold) e++
        }
        return if (n == 0) 0.0 else e.toDouble() / n
    }

    /**
     * Sucht im Differenzbild einen neuen Dart und bestimmt dessen Spitze.
     * [before]: Unterschied des vorigen Bildes zum leeren Board, also die schon steckenden Darts.
     */
    fun find(diff: DiffImage, foot: Pt, before: DiffImage? = null): Tip? {
        val d = diff.d; val t = diff.threshold
        // 1. Stärke in 1-mm-Auflösung
        val lvl = IntArray(H * H)
        for (j in 0 until H) for (i in 0 until H) {
            val k = j * 2 * N + i * 2
            lvl[j * H + i] = maxOf(d[k].toInt() and 255, d[k + 1].toInt() and 255, d[k + N].toInt() and 255, d[k + N + 1].toInt() and 255)
        }
        // 2. zusammenhängende Teile (Lücken bis 3 mm); schwache Pixel (dunkler Barrel vor schwarzem Feld)
        //    zählen nur zusammen mit kräftigen
        val comp = components(lvl, diff.low, t)
        val px = comp.sumOf { it.size }
        if (px < MIN_MM2) return null
        // Barrel oder Flight sind massiv (>= 3x3 mm); verschobene Drähte geben nur dünne Linien
        var solid = 0
        for (l in comp) for (q in l) {
            val x = q % H; val y = q / H
            if (x < 1 || y < 1 || x >= H - 1 || y >= H - 1) continue
            var full = true
            for (j in -1..1) for (i in -1..1) if (lvl[q + j * H + i] <= t) full = false
            if (full) solid++
        }
        if (solid < MIN_SOLID) return null
        val xs = DoubleArray(px); val ys = DoubleArray(px)
        val starts = IntArray(comp.size); var acc = 0
        for (i in comp.indices) { starts[i] = acc; acc += comp[i].size }
        var c = 0
        for (l in comp) for (q in l) { xs[c] = q % H + 0.5 - H / 2; ys[c] = q / H + 0.5 - H / 2; c++ }

        // 3. RANSAC: Gerade mit der längsten durchgehenden Belegung = Dartachse
        val rnd = java.util.Random(7)
        val step = max(1, px / 1200)
        var bestScore = -1.0; var bo = Pt(0.0, 0.0); var bd = Pt(1.0, 0.0)
        val bins = IntArray(BINS); val flank = IntArray(BINS)
        for (it in 0 until 600) {
            // Hälfte der Paare gleichmäßig über die Teilstücke, damit kleine Barrel-Stücke neben dem großen Flight zählen
            fun pick(): Int { if (it and 1 == 0) return rnd.nextInt(px); val k = rnd.nextInt(comp.size); return starts[k] + rnd.nextInt(comp[k].size) }
            val a = pick(); val b = pick()
            val v = Pt(xs[b] - xs[a], ys[b] - ys[a]); val len = v.len
            if (len < 12) continue
            val u = v * (1 / len); val o = Pt(xs[a], ys[a])
            bins.fill(0); flank.fill(0); var close = 0
            var i = rnd.nextInt(step)
            while (i < px) {
                val dx = xs[i] - o.x; val dy = ys[i] - o.y
                val p = abs(dx * -u.y + dy * u.x)
                if (p < 2.5) { bins[bin(dx * u.x + dy * u.y)]++; close++ } else if (p < 11) flank[bin(dx * u.x + dy * u.y)]++
                i += step
            }
            val run = longestRun(bins, GAP)
            // schmale Abschnitte (Barrel, Spitze) zählen mehr als Flight
            var slim = 0; for (q in run.first..run.second) if (bins[q] > 0 && flank[q] <= bins[q] / 2) slim++
            // Darts zeigen im Bild grob zum Kamerafußpunkt; quer liegende Linien (z. B. durch den Flight) abwerten
            val tf = foot - o
            val align = if (tf.len < 80) 1.0 else abs(u.dot(tf)) / tf.len
            val s = (run.third + 1.5 * slim + 0.02 * close) * (0.35 + 0.65 * min(1.0, align / 0.75))
            if (s > bestScore) { bestScore = s; bo = o; bd = u }
        }
        if (bestScore < 0) return null

        // 4. Breitenprofil längs der Achse: Flight breit, Barrel und Spitze schmal
        var o = bo; var u = bd
        var run = Triple(0, 0, 0); var shaft = BooleanArray(BINS)
        for (round in 0 until 3) {
            bins.fill(0); val wide = IntArray(BINS)
            for (i in 0 until px) {
                val dx = xs[i] - o.x; val dy = ys[i] - o.y
                val p = abs(dx * -u.y + dy * u.x); val q = bin(dx * u.x + dy * u.y)
                if (p < 3) bins[q]++
                if (p < 24) wide[q]++
            }
            run = longestRun(bins, GAP)
            shaft = BooleanArray(BINS) { it in run.first..run.second && bins[it] > 0 && wide[it] < 13 * BIN }
            val use = if (shaft.count { it } * BIN >= 20) shaft else BooleanArray(BINS) { it in run.first..run.second }
            // gewichtete Ausgleichsgerade
            var sw = 0.0; var mx = 0.0; var my = 0.0; var sxx = 0.0; var syy = 0.0; var sxy = 0.0
            for (i in 0 until px) {
                val dx = xs[i] - o.x; val dy = ys[i] - o.y
                val p = dx * -u.y + dy * u.x
                if (abs(p) > 5 || !use[bin(dx * u.x + dy * u.y)]) continue
                val w = 1 / (1 + p * p / 4)
                sw += w; mx += w * xs[i]; my += w * ys[i]; sxx += w * xs[i] * xs[i]; syy += w * ys[i] * ys[i]; sxy += w * xs[i] * ys[i]
            }
            if (sw < 5) break
            mx /= sw; my /= sw
            val th = 0.5 * atan2(2 * (sxy / sw - mx * my), (sxx / sw - mx * mx) - (syy / sw - my * my))
            var nu = Pt(cos(th), sin(th)); if (nu.dot(u) < 0) nu = nu * -1.0
            // Koordinatenursprung entlang der Achse beibehalten
            o = Pt(mx, my) + nu * (o - Pt(mx, my)).dot(nu); u = nu
        }
        // Profil auf die endgültige Achse beziehen
        bins.fill(0); val wide = IntArray(BINS)
        for (i in 0 until px) {
            val dx = xs[i] - o.x; val dy = ys[i] - o.y
            val p = abs(dx * -u.y + dy * u.x); val q = bin(dx * u.x + dy * u.y)
            if (p < 3) bins[q]++
            if (p < 24) wide[q]++
        }
        run = longestRun(bins, GAP)
        val length = (run.second - run.first + 1) * BIN
        if (length < 14) return null

        // 5. Welches Ende ist die Spitze? Kamerageometrie + Flight-Breite
        fun at(b: Int) = (b - BINS / 2 + 0.5) * BIN
        val e0 = o + u * at(run.first); val e1 = o + u * at(run.second)
        val mid = (e0 + e1) * 0.5
        val toFoot = foot - mid
        val geo = (u.dot(toFoot) / max(40.0, toFoot.len)).coerceIn(-1.0, 1.0)
        val third = max(1, (run.second - run.first + 1) / 3)
        val w0 = (run.first until run.first + third).sumOf { wide[it] }.toDouble()
        val w1 = (run.second - third + 1..run.second).sumOf { wide[it] }.toDouble()
        val shape = (w0 - w1) / max(1.0, w0 + w1)       // > 0: Flight am Anfang, Spitze am Ende
        val vote = 0.8 * geo + 1.2 * shape
        val sign = if (vote >= 0) 1.0 else -1.0
        val dir = u * sign
        val front = if (sign > 0) at(run.second) else -at(run.first)

        // 6. Achse in voller Auflösung über den vorderen, schmalen Teil nachmessen
        var org = o; var ax = dir
        for (round in 0 until 2) {
            var sw = 0.0; var ss = 0.0; var sp = 0.0; var sss = 0.0; var ssp = 0.0
            var s = front - min(75.0, length * 0.65)
            while (s <= front) {
                val b = bin(s * sign)
                if (b in 0 until BINS && shaft[b.coerceIn(0, BINS - 1)] || length < 45) {
                    var w = 0.0; var wp = 0.0
                    var p = -4.5
                    while (p <= 4.5) {
                        val v = sample(d, org + ax * s + Pt(-ax.y, ax.x) * p)
                        if (v > t * 0.6) { w += min(v, 90); wp += min(v, 90) * p }
                        p += 0.5
                    }
                    if (w > 0) { val c0 = wp / w; val ww = min(w, 400.0); sw += ww; ss += ww * s; sp += ww * c0; sss += ww * s * s; ssp += ww * s * c0 }
                }
                s += 0.5
            }
            if (sw <= 0) break
            val den = sw * sss - ss * ss
            if (den < 1e-6) break
            val m = ((sw * ssp - ss * sp) / den).coerceIn(-0.12, 0.12); val q = (sp - m * ss) / sw
            val nrm = Pt(-ax.y, ax.x)
            org = org + nrm * q
            val na = ax + nrm * m
            ax = na * (1 / na.len)
        }

        // 7. Der dünnen Stahlspitze bis zum Einstich folgen: auf der Achse muss sich mehr geändert haben als daneben
        val nrm = Pt(-ax.y, ax.x)
        fun avg(s: Double, p: Double): Double { var v = 0; for (q in 0..3) v += sample(diff.raw, org + ax * (s + q * 0.5 - 0.75) + nrm * p); return v / 4.0 }
        val low = max(7.0, diff.low * 0.8)
        val from = front - 14.0
        var last = from; var s = from
        while (s < front + 60 && s - last < 3.5) {
            val on = max(avg(s, 0.0), max(avg(s, -0.5), avg(s, 0.5)))
            val side = min(avg(s, -3.0), avg(s, 3.0))
            if (on - side * 0.8 > low) last = s
            s += 0.25
        }
        if (last == from) last = front - 1.0
        val pos = org + ax * (last + 0.25)

        // Liegt direkt vor dem sichtbaren Ende ein älterer Dart, ist die Spitze wahrscheinlich verdeckt
        var hidden = 0
        if (before != null) for (q in 0..12) if (sample(before.raw, pos + ax * (0.5 + q * 0.5)) > before.threshold) hidden++
        val visible = hidden < 5

        val shaftLen = shaft.count { it } * BIN
        val conf = (0.35 + 0.35 * min(1.0, shaftLen / 45.0) + 0.3 * min(1.0, abs(vote))) * (if (length < 30) 0.6 else 1.0)
        return Tip(pos, ax, (if (visible) conf else conf * 0.6).coerceIn(0.05, 1.0), visible)
    }

    private const val BIN = 2.0
    private const val BINS = 360
    private const val GAP = 22          // bis 46 mm Lücke: Schaft von anderem Dart verdeckt
    private fun bin(s: Double) = (floor(s / BIN).toInt() + BINS / 2).coerceIn(0, BINS - 1)

    /** Längste belegte Strecke mit höchstens [gap] leeren Fächern in Folge: Anfang, Ende, belegte Fächer. */
    private fun longestRun(b: IntArray, gap: Int): Triple<Int, Int, Int> {
        var best = Triple(0, 0, 0); var st = -1; var last = -1; var n = 0
        for (i in b.indices) if (b[i] > 0) {
            if (st < 0 || i - last > gap + 1) { st = i; n = 0 }
            last = i; n++
            if (n > best.third) best = Triple(st, i, n)
        }
        return best
    }

    private fun sample(d: ByteArray, p: Pt): Int {
        val x = (p.x * 2 + RectImage.C).roundToInt(); val y = (p.y * 2 + RectImage.C).roundToInt()
        return if (x < 0 || y < 0 || x >= N || y >= N) 0 else d[y * N + x].toInt() and 255
    }

    private fun components(lvl: IntArray, low: Int, high: Int): List<IntArray> {
        val seen = BooleanArray(lvl.size); val out = ArrayList<IntArray>()
        val st = IntArray(lvl.size)
        for (s in lvl.indices) if (lvl[s] > high && !seen[s]) {
            var n = 0; var r = 0; var strong = 0
            st[n++] = s; seen[s] = true
            while (r < n) {
                val q = st[r++]; val x = q % H; val y = q / H
                if (lvl[q] > high) strong++
                for (j in max(0, y - 3)..min(H - 1, y + 3)) for (i in max(0, x - 3)..min(H - 1, x + 3)) {
                    val k = j * H + i
                    if (lvl[k] > low && !seen[k]) { seen[k] = true; st[n++] = k }
                }
            }
            if (n >= 7 && strong >= 4) out += st.copyOf(n)
        }
        return out
    }

    private const val MIN_MM2 = 110
    private const val MIN_SOLID = 10
}
