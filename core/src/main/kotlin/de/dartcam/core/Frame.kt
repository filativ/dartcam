package de.dartcam.core

/**
 * Kamerabild als YUV 4:2:0 (dicht gepackt) in Sensorlage. [rotation] = Grad im Uhrzeigersinn,
 * um die das Bild gedreht werden muss, damit es aufrecht steht. Alle Zugriffe über x/y sind aufrecht.
 */
class Frame(val sw: Int, val sh: Int, val y: ByteArray, val u: ByteArray, val v: ByteArray, val rotation: Int = 0) {
    val width get() = if (rotation % 180 == 0) sw else sh
    val height get() = if (rotation % 180 == 0) sh else sw
    val cw get() = (sw + 1) / 2
    val ch get() = (sh + 1) / 2

    fun sx(ux: Int, uy: Int, w: Int = sw) = when (rotation) { 0 -> ux; 90 -> uy; 180 -> w - 1 - ux; else -> w - 1 - uy }
    fun sy(ux: Int, uy: Int, h: Int = sh) = when (rotation) { 0 -> uy; 90 -> h - 1 - ux; 180 -> h - 1 - uy; else -> ux }

    fun lum(ux: Int, uy: Int) = y[sy(ux, uy) * sw + sx(ux, uy)].toInt() and 255
    private fun ci(ux: Int, uy: Int) = (sy(ux, uy) / 2) * cw + sx(ux, uy) / 2
    fun cb(ux: Int, uy: Int) = u[ci(ux, uy)].toInt() and 255
    fun cr(ux: Int, uy: Int) = v[ci(ux, uy)].toInt() and 255

    /** Aufrechtes ARGB-Bild, um [step] verkleinert (für die Anzeige). */
    fun toArgb(step: Int): IntArray {
        val w = width / step; val h = height / step
        val out = IntArray(w * h)
        for (j in 0 until h) for (i in 0 until w) {
            val yy = lum(i * step, j * step)
            val cb = cb(i * step, j * step) - 128; val cr = cr(i * step, j * step) - 128
            val r = (yy + 1.402f * cr).toInt().coerceIn(0, 255)
            val g = (yy - 0.344f * cb - 0.714f * cr).toInt().coerceIn(0, 255)
            val b = (yy + 1.772f * cb).toInt().coerceIn(0, 255)
            out[j * w + i] = (255 shl 24) or (r shl 16) or (g shl 8) or b
        }
        return out
    }

    companion object {
        fun fromRgb(w: Int, h: Int, rgb: IntArray): Frame {
            val cw = (w + 1) / 2; val ch = (h + 1) / 2
            val y = ByteArray(w * h); val u = ByteArray(cw * ch); val v = ByteArray(cw * ch)
            for (i in rgb.indices) {
                val r = rgb[i] shr 16 and 255; val g = rgb[i] shr 8 and 255; val b = rgb[i] and 255
                y[i] = (0.299 * r + 0.587 * g + 0.114 * b).toInt().coerceIn(0, 255).toByte()
            }
            for (j in 0 until ch) for (i in 0 until cw) {
                val c = rgb[(j * 2) * w + i * 2]
                val r = c shr 16 and 255; val g = c shr 8 and 255; val b = c and 255
                u[j * cw + i] = (128 - 0.169 * r - 0.331 * g + 0.5 * b).toInt().coerceIn(0, 255).toByte()
                v[j * cw + i] = (128 + 0.5 * r - 0.419 * g - 0.081 * b).toInt().coerceIn(0, 255).toByte()
            }
            return Frame(w, h, y, u, v)
        }
    }
}

/** Entzerrtes Board: Draufsicht, N x N Pixel bei 2 px/mm; Farbkanäle in halber Auflösung. */
class RectImage(val y: ByteArray, val u: ByteArray, val v: ByteArray) {
    companion object {
        const val N = 900
        const val C = N / 2
        const val PX_PER_MM = 2.0
        fun mm(px: Double) = (px - C) / PX_PER_MM
    }
}

/** Tastet Kamerabilder über vorberechnete Tabellen schnell in die Draufsicht ab. */
class Rectifier(cal: Calibration, private val sw: Int, private val sh: Int, private val rotation: Int) {
    private val n = RectImage.N
    private val idx = IntArray(n * n)
    private val fr = ByteArray(n * n)
    private val cidx = IntArray(n * n / 4)
    val valid = BooleanArray(n * n)

    init {
        val h = cal.toImage!!
        val probe = Frame(sw, sh, EMPTY, EMPTY, EMPTY, rotation)
        val uw = probe.width; val uh = probe.height
        for (j in 0 until n) for (i in 0 until n) {
            val p = h.map(RectImage.mm(i.toDouble()), RectImage.mm(j.toDouble()))
            // aufrecht -> Sensor, mit Nachkommaanteil
            val fx: Double; val fy: Double
            when (rotation) {
                0 -> { fx = p.x; fy = p.y }
                90 -> { fx = p.y; fy = sh - 1 - p.x }
                180 -> { fx = sw - 1 - p.x; fy = sh - 1 - p.y }
                else -> { fx = sw - 1 - p.y; fy = p.x }
            }
            val k = j * n + i
            val ok = p.x >= 0 && p.y >= 0 && p.x < uw - 1 && p.y < uh - 1 && fx >= 0 && fy >= 0 && fx < sw - 1 && fy < sh - 1
            valid[k] = ok
            if (ok) {
                val ix = fx.toInt(); val iy = fy.toInt()
                idx[k] = iy * sw + ix
                fr[k] = ((((fx - ix) * 16).toInt() shl 4) or ((fy - iy) * 16).toInt()).toByte()
                if (i and 1 == 0 && j and 1 == 0) cidx[(j / 2) * (n / 2) + i / 2] = (iy / 2) * ((sw + 1) / 2) + ix / 2
            } else {
                idx[k] = -1
                if (i and 1 == 0 && j and 1 == 0) cidx[(j / 2) * (n / 2) + i / 2] = -1
            }
        }
    }

    fun matches(f: Frame) = f.sw == sw && f.sh == sh && f.rotation == rotation

    private fun lum(y: ByteArray, k: Int): Int {
        val a = idx[k]
        if (a < 0) return 0
        val f = fr[k].toInt() and 255; val fx = f shr 4; val fy = f and 15
        val p = (y[a].toInt() and 255) * (16 - fx) + (y[a + 1].toInt() and 255) * fx
        val q = (y[a + sw].toInt() and 255) * (16 - fx) + (y[a + sw + 1].toInt() and 255) * fx
        return (p * (16 - fy) + q * fy + 128) shr 8
    }

    fun full(f: Frame): RectImage {
        val y = ByteArray(n * n) { lum(f.y, it).toByte() }
        val u = ByteArray(n * n / 4) { val c = cidx[it]; if (c < 0) -128 else f.u[c] }
        val v = ByteArray(n * n / 4) { val c = cidx[it]; if (c < 0) -128 else f.v[c] }
        return RectImage(y, u, v)
    }

    /** Kleines Graubild (S x S) für die Bewegungserkennung. */
    fun small(f: Frame): IntArray {
        val out = IntArray(S * S)
        for (j in 0 until S) for (i in 0 until S) {
            val k = (j * 4 + 1) * n + i * 4 + 1
            out[j * S + i] = (lum(f.y, k) + lum(f.y, k + 2) + lum(f.y, k + 2 * n) + lum(f.y, k + 2 * n + 2)) shr 2
        }
        return out
    }

    companion object {
        const val S = RectImage.N / 4
        private val EMPTY = ByteArray(0)
    }
}
