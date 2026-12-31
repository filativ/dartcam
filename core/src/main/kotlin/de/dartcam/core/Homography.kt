package de.dartcam.core

import kotlin.math.*

/** Projektive Abbildung der Ebene, zeilenweise 3x3. */
class Homography(val m: DoubleArray) {
    fun map(x: Double, y: Double): Pt {
        val w = m[6] * x + m[7] * y + m[8]
        return Pt((m[0] * x + m[1] * y + m[2]) / w, (m[3] * x + m[4] * y + m[5]) / w)
    }
    fun map(p: Pt) = map(p.x, p.y)

    fun inverse(): Homography {
        val (a, b, c) = m; val d = m[3]; val e = m[4]; val f = m[5]; val g = m[6]; val h = m[7]; val i = m[8]
        val r = doubleArrayOf(
            e * i - f * h, c * h - b * i, b * f - c * e,
            f * g - d * i, a * i - c * g, c * d - a * f,
            d * h - e * g, b * g - a * h, a * e - b * d)
        val s = if (r[8] != 0.0) r[8] else 1.0
        return Homography(DoubleArray(9) { r[it] / s })
    }

    companion object {
        /** Exakte Abbildung aus vier Punktpaaren; null bei entarteter Lage. */
        fun fromPoints(src: List<Pt>, dst: List<Pt>): Homography? {
            val a = Array(8) { DoubleArray(9) }
            for (i in 0 until 4) {
                val (x, y) = src[i]; val (u, v) = dst[i]
                a[2 * i] = doubleArrayOf(x, y, 1.0, 0.0, 0.0, 0.0, -u * x, -u * y, u)
                a[2 * i + 1] = doubleArrayOf(0.0, 0.0, 0.0, x, y, 1.0, -v * x, -v * y, v)
            }
            for (c in 0 until 8) {
                val p = (c until 8).maxBy { abs(a[it][c]) }
                if (abs(a[p][c]) < 1e-9) return null
                val t = a[c]; a[c] = a[p]; a[p] = t
                for (r in 0 until 8) if (r != c) {
                    val f = a[r][c] / a[c][c]
                    if (f != 0.0) for (k in c..8) a[r][k] -= f * a[c][k]
                }
            }
            return Homography(DoubleArray(9) { if (it == 8) 1.0 else a[it][8] / a[it][it] })
        }
    }
}

/**
 * Kalibrierung einer Kamera: Lage der vier Board.CAL_POINTS im aufrechten Bild der Größe width x height.
 */
data class Calibration(val width: Int, val height: Int, val points: List<Pt>) {
    val toImage: Homography? by lazy { Homography.fromPoints(Board.CAL_POINTS, points) }
    val isValid: Boolean
        get() {
            val s = (0 until 4).map { i ->
                val a = points[i]; val b = points[(i + 1) % 4]; val c = points[(i + 2) % 4]
                (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)
            }
            return toImage != null && s.all { it > 100.0 }
        }

    /**
     * Fußpunkt der Kamera auf der Boardebene (mm). Teile, die aus dem Board ragen, erscheinen
     * im entzerrten Bild von diesem Punkt weg verschoben – daher zeigt die Dartspitze immer zu ihm hin.
     */
    val cameraFoot: Pt by lazy {
        val h = toImage!!.m
        val f = 0.8 * max(width, height)
        val cx = width / 2.0; val cy = height / 2.0
        fun col(i: Int) = doubleArrayOf((h[i] - cx * h[6 + i]) / f, (h[3 + i] - cy * h[6 + i]) / f, h[6 + i])
        val a = col(0); val b = col(1); val t = col(2)
        fun d(p: DoubleArray, q: DoubleArray) = p[0] * q[0] + p[1] * q[1] + p[2] * q[2]
        val s = sqrt(sqrt(d(a, a) * d(b, b)))
        Pt(-d(a, t) / (s * s), -d(b, t) / (s * s))
    }

    /** Mittlere Auflösung des Boards in Pixel pro Millimeter. */
    val pxPerMm: Double get() = ((points[0] - points[2]).len + (points[1] - points[3]).len) / (4 * Board.R_DOUBLE_OUT)

    fun encode() = "$width;$height;" + points.joinToString(";") { "${it.x};${it.y}" }

    companion object {
        fun decode(s: String): Calibration? = runCatching {
            val p = s.split(";")
            Calibration(p[0].toInt(), p[1].toInt(), (0 until 4).map { Pt(p[2 + 2 * it].toDouble(), p[3 + 2 * it].toDouble()) })
        }.getOrNull()

        /** Startvorschlag: Board mittig im Bild. */
        fun default(w: Int, h: Int): Calibration {
            val s = min(w, h) * 0.38 / Board.R_DOUBLE_OUT
            return Calibration(w, h, Board.CAL_POINTS.map { Pt(w / 2.0 + it.x * s, h / 2.0 + it.y * s) })
        }
    }
}
