package de.dartcam.core

import java.util.Random
import kotlin.math.*

/** Kleiner Raytracer: Dartboard mit Drähten, Darts, Schatten, Rauschen – Testbilder mit bekannter Wahrheit. */
class V3(val x: Double, val y: Double, val z: Double) {
    operator fun plus(o: V3) = V3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: V3) = V3(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Double) = V3(x * s, y * s, z * s)
    fun dot(o: V3) = x * o.x + y * o.y + z * o.z
    fun cross(o: V3) = V3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    fun norm() = this * (1 / sqrt(dot(this)))
}

/** Dart: Einstich in mm, Neigung gegen die Boardnormale (Grad), Drehung, Farben. */
class SceneDart(val tip: Pt, tiltX: Double, tiltY: Double, val roll: Double, val barrel: Int, val flight: Int) {
    val dir = V3(tan(Math.toRadians(tiltX)), tan(Math.toRadians(tiltY)), 1.0).norm()   // aus dem Board heraus (+z)
    val o = V3(tip.x, tip.y, 0.0)
}

class SceneCam(val eye: V3, val w: Int, val h: Int, val f: Double, lookAt: V3 = V3(0.0, 0.0, 0.0)) {
    val fw = (lookAt - eye).norm()
    val right = fw.cross(V3(0.0, 1.0, 0.0)).norm()       // y zeigt nach unten
    val down = right.cross(fw)
    fun ray(px: Double, py: Double) = (fw * f + right * (px - w / 2.0) + down * (py - h / 2.0)).norm()
    fun project(p: V3): Pt { val d = p - eye; val z = d.dot(fw); return Pt(w / 2.0 + f * d.dot(right) / z, h / 2.0 + f * d.dot(down) / z) }
    fun calibration() = Calibration(w, h, Board.CAL_POINTS.map { project(V3(it.x, it.y, 0.0)) })
}

object Scene {
    private fun rgb(r: Int, g: Int, b: Int) = (r shl 16) or (g shl 8) or b
    private val sisal = FloatArray(256 * 256).also { val r = Random(5); for (i in it.indices) it[i] = (r.nextGaussian() * 0.05).toFloat() }

    private fun board(x: Double, y: Double): Int {
        val r = hypot(x, y)
        if (r > 225) return if (r < 345) rgb(28, 28, 30) else rgb(120, 85, 55)
        val p = Pt(x, y)
        if (r < 171.5 && Board.distToWire(p) < 0.7) return rgb(150, 150, 150)
        val s = Board.segmentAt(p)
        val c = when {
            s.number == 0 -> {
                val deg = (Math.toDegrees(atan2(x, -y)) + 369.0) % 18.0
                if (r in 185.0..205.0 && abs(deg - 9) < 2.2 && (r * 0.4).toInt() % 3 != 0) rgb(205, 205, 205) else rgb(22, 22, 22)
            }
            s.number == 25 -> if (s.mult == 2) rgb(185, 35, 35) else rgb(20, 115, 60)
            else -> { val dark = Board.ORDER.indexOf(s.number) % 2 == 0
                if (s.mult > 1) (if (dark) rgb(185, 35, 35) else rgb(20, 115, 60)) else if (dark) rgb(30, 28, 28) else rgb(215, 200, 165) }
        }
        val k = 1 + sisal[((x * 1.3).toInt() and 255) * 256 + ((y * 1.3).toInt() and 255)]
        return rgb(((c shr 16 and 255) * k).toInt().coerceIn(0, 255), ((c shr 8 and 255) * k).toInt().coerceIn(0, 255), ((c and 255) * k).toInt().coerceIn(0, 255))
    }

    private val light = V3(-350.0, -900.0, 700.0)

    /** Trifft der Strahl den Dart? Liefert Entfernung und Farbe. */
    private fun hit(eye: V3, d: V3, dart: SceneDart): Pair<Double, Int>? {
        // Achse: Punkt o + s*dir
        val w = eye - dart.o
        val b = d.dot(dart.dir); val dd = d.dot(w); val e = dart.dir.dot(w)
        val den = 1 - b * b
        var best: Pair<Double, Int>? = null
        if (den > 1e-9) {
            val t = (b * e - dd) / den; val s = (e - b * dd) / den
            val dist = ((eye + d * t) - (dart.o + dart.dir * s)).let { sqrt(it.dot(it)) }
            val rad = when { s < 0 -> 0.0; s < 26 -> 1.15; s < 76 -> 3.4; s < 115 -> 2.4; else -> 0.0 }
            if (t > 0 && dist < rad) {
                val shade = 0.55 + 0.45 * sqrt(1 - (dist / rad).pow(2))
                val c = when { s < 26 -> rgb(135, 135, 140); s < 76 -> dart.barrel; else -> rgb(25, 25, 25) }
                best = t to rgb(((c shr 16 and 255) * shade).toInt(), ((c shr 8 and 255) * shade).toInt(), ((c and 255) * shade).toInt())
            }
        }
        // Flights: zwei gekreuzte Flächen
        val u = dart.dir.cross(V3(1.0, 0.0, 0.0)).norm(); val v = dart.dir.cross(u)
        for (q in 0..1) {
            val a = Math.toRadians(dart.roll + 90 * q)
            val side = u * cos(a) + v * sin(a)
            val n = dart.dir.cross(side)
            val nd = n.dot(d); if (abs(nd) < 1e-6) continue
            val t = -n.dot(w) / nd
            val p = eye + d * t - dart.o
            val s = p.dot(dart.dir); val r = abs(p.dot(side))
            val ext = when { s < 108 -> 0.0; s < 118 -> (s - 108) * 1.8; s < 150 -> 18.0; else -> 0.0 }
            if (t > 0 && r < ext && (best == null || t < best!!.first)) best = t to dart.flight
        }
        return best
    }

    fun render(cam: SceneCam, darts: List<SceneDart>, seed: Long, gain: Double = 1.0, noise: Double = 2.5, shadows: Boolean = true,
               jitter: Pt = Pt(0.0, 0.0), hand: Boolean = false): Frame {
        val w = cam.w; val h = cam.h
        val acc = IntArray(w * h * 3)
        val base = cached("${cam.eye.x},${cam.eye.y},${cam.eye.z},$w,$h,${cam.f},$jitter") {
            IntArray(w * h).also { out -> for (j in 0 until h) for (i in 0 until w) {
                var r = 0; var g = 0; var b = 0
                for (q in 0 until 4) {
                    val d = cam.ray(i + 0.25 + 0.5 * (q and 1) - 0.5 + jitter.x, j + 0.25 + 0.5 * (q shr 1) - 0.5 + jitter.y)
                    val c = if (abs(d.z) < 1e-6) 0 else { val t = -cam.eye.z / d.z; if (t < 0) 0 else board(cam.eye.x + d.x * t, cam.eye.y + d.y * t) }
                    r += c shr 16 and 255; g += c shr 8 and 255; b += c and 255
                }
                out[j * w + i] = rgb(r / 4, g / 4, b / 4)
            } }
        }
        for (i in base.indices) { acc[3 * i] = base[i] shr 16 and 255; acc[3 * i + 1] = base[i] shr 8 and 255; acc[3 * i + 2] = base[i] and 255 }
        if (shadows) for (dt in darts) {
            val a = cam.project(dt.o); val end = dt.o + dt.dir * 150.0
            val lt = light; val tt = lt.z / (lt.z - end.z); val se = lt + (end - lt) * tt; val sp = cam.project(se)
            box(a, sp, 45, w, h) { i, j ->
                val d = cam.ray(i.toDouble(), j.toDouble()); val t = -cam.eye.z / d.z; val g = cam.eye + d * t
                if (hit(g + V3(0.0, 0.0, 0.01), (lt - g).norm(), dt) != null) { val k = 3 * (j * w + i); for (c in 0..2) acc[k + c] = (acc[k + c] * 0.72).toInt() }
            }
        }
        for (dt in darts.sortedBy { val e = cam.eye - it.o; -e.dot(e) }) {
            box(cam.project(dt.o), cam.project(dt.o + dt.dir * 150.0), 60, w, h) { i, j ->
                var n = 0; var r = 0; var g = 0; var b = 0
                for (q in 0 until 4) { val x = hit(cam.eye, cam.ray(i + 0.5 * (q and 1) - 0.25 + jitter.x, j + 0.5 * (q shr 1) - 0.25 + jitter.y), dt) ?: continue
                    n++; r += x.second shr 16 and 255; g += x.second shr 8 and 255; b += x.second and 255 }
                if (n > 0) { val k = 3 * (j * w + i)
                    acc[k] = (acc[k] * (4 - n) + r) / 4; acc[k + 1] = (acc[k + 1] * (4 - n) + g) / 4; acc[k + 2] = (acc[k + 2] * (4 - n) + b) / 4 }
            }
        }
        if (hand) for (j in h / 3 until h) for (i in w / 3 until w * 3 / 4) { val k = 3 * (j * w + i); acc[k] = 205; acc[k + 1] = 150; acc[k + 2] = 125 }
        val rnd = Random(seed)
        val rgb = IntArray(w * h) { val e = rnd.nextGaussian() * noise
            fun c(o: Int) = (acc[3 * it + o] * gain + e).toInt().coerceIn(0, 255)
            rgb(c(0), c(1), c(2)) }
        return Frame.fromRgb(w, h, rgb)
    }

    private val baseCache = object : LinkedHashMap<String, IntArray>() { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, IntArray>?) = size > 26 }
    private fun cached(k: String, f: () -> IntArray): IntArray { synchronized(baseCache) { baseCache[k]?.let { return it } }; val v = f(); synchronized(baseCache) { baseCache[k] = v }; return v }

    private inline fun box(a: Pt, b: Pt, m: Int, w: Int, h: Int, f: (Int, Int) -> Unit) {
        for (j in max(0, (min(a.y, b.y) - m).toInt())..min(h - 1, (max(a.y, b.y) + m).toInt()))
            for (i in max(0, (min(a.x, b.x) - m).toInt())..min(w - 1, (max(a.x, b.x) + m).toInt())) f(i, j)
    }

    fun randomDart(r: Random, near: Pt? = null): SceneDart {
        val p = near?.let { Pt(it.x + r.nextGaussian() * 12, it.y + r.nextGaussian() * 12) }
            ?: Board.polar(r.nextDouble() * 360, sqrt(r.nextDouble()) * 172)
        val barrels = intArrayOf(rgb(120, 120, 125), rgb(60, 60, 65), rgb(170, 150, 90), rgb(150, 150, 155))
        val flights = intArrayOf(rgb(235, 235, 235), rgb(20, 20, 25), rgb(30, 70, 190), rgb(200, 30, 40), rgb(240, 200, 30))
        return SceneDart(p, r.nextGaussian() * 5, -6 + r.nextGaussian() * 6, r.nextDouble() * 90, barrels[r.nextInt(4)], flights[r.nextInt(5)])
    }

    fun save(f: Frame, path: String) {
        val im = java.awt.image.BufferedImage(f.width, f.height, 1); im.setRGB(0, 0, f.width, f.height, f.toArgb(1), 0, f.width)
        javax.imageio.ImageIO.write(im, "png", java.io.File(path))
    }
}
