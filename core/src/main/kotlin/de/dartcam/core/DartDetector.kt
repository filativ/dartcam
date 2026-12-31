package de.dartcam.core

import kotlin.math.*

sealed interface VisionEvent {
    data class Dart(val tip: Tip) : VisionEvent
    /** Alle Darts wurden gezogen. [byHand]: eine Hand war im Bild (sonst ist ein Dart evtl. herausgefallen). */
    data class Takeout(val byHand: Boolean) : VisionEvent
}

enum class VisionState { WARMUP, READY, MOTION, BLOCKED }

/**
 * Verarbeitet den Kamerastrom: wartet nach jeder Bewegung auf ein ruhiges Bild und vergleicht es
 * mit dem letzten ruhigen Bild (neuer Dart?) und mit dem leeren Board (Darts gezogen?).
 */
class DartDetector(private val cal: Calibration) {
    private var rect: Rectifier? = null
    private var prev: IntArray? = null
    private var ref: Reference? = null
    private var empty: Reference? = null
    private var refSmall: IntArray? = null
    private var stableSince = -1L
    private var stableFrames = 0
    private var lastEval = -1L
    private var oddSince = -1L
    private var handSeen = false
    private var noise = 3.0
    private val recent = ArrayDeque<Frame>()
    private val motion = ArrayDeque<Int>()

    /** Veränderte Bildpunkte zum vorigen Bild und die aktuelle Grenze (Diagnose). */
    @Volatile var motionNow = 0; private set
    @Volatile var motionLimit = MOTION_PX; private set

    var dartsInBoard = 0; private set
    var state = VisionState.WARMUP; private set
    /** Letztes Differenzbild, für die Diagnoseansicht und Tests. */
    var lastDiff: DiffImage? = null; private set

    /** Aktuelles Bild wird neue Ausgangslage mit leerem Board. */
    fun reset() {
        ref = null; empty = null; prev = null; refSmall = null
        stableSince = -1; stableFrames = 0; dartsInBoard = 0; handSeen = false; oddSince = -1
        recent.clear(); motion.clear(); motionLimit = MOTION_PX
        state = VisionState.WARMUP
    }

    fun process(f: Frame, tMs: Long): VisionEvent? {
        val r = rect?.takeIf { it.matches(f) } ?: Rectifier(cal, f.sw, f.sh, f.rotation).also { rect = it; reset() }
        val sm = smooth(r.small(f))
        val p = prev; prev = sm
        if (p == null) return null

        motionNow = changed(sm, p, max(16.0, noise * 5), true)
        // Dauernde Unruhe (Flackern, Rauschen) hebt die Grenze; eine Hand im Bild liegt weit darüber
        motion += motionNow; if (motion.size > 40) motion.removeFirst()
        motionLimit = if (motion.size < 8) MOTION_PX else (motion.sorted()[motion.size / 4] * 2).coerceIn(MOTION_PX, MOTION_MAX)
        val moving = motionNow > motionLimit
        refSmall?.let { if (changed(sm, it, 38.0, false) > HAND_PX) handSeen = true }
        if (moving) { recent.clear(); stableSince = -1; stableFrames = 0; if (state != VisionState.WARMUP) state = VisionState.MOTION; return null }
        if (stableSince < 0) { stableSince = tMs; lastEval = -1 }
        stableFrames++
        recent += f; if (recent.size > STACK) recent.removeFirst()
        if (tMs - stableSince < SETTLE_MS || stableFrames < 3) return null
        if (lastEval >= 0 && tMs - lastEval < RECHECK_MS) return null
        lastEval = tMs
        val imgs = recent.map(r::full)
        return evaluate(r, DartFinder.stack(imgs, ref?.img ?: imgs.last(), r.valid), sm, tMs)
    }

    private fun evaluate(r: Rectifier, cur: RectImage, sm: IntArray, t: Long): VisionEvent? {
        val rf = ref
        if (rf == null) { setRef(cur, sm, true); state = VisionState.READY; return null }
        val d = DartFinder.diff(cur, rf, r.valid)
        lastDiff = d
        if (d.area < MIN_AREA) {
            state = VisionState.READY; oddSince = -1
            // Referenz langsam nachführen, solange nichts steckt (Tageslicht, Kamerarauschen)
            if (dartsInBoard == 0) { setRef(cur, sm, true); handSeen = false }
            return null
        }
        if (dartsInBoard > 0) {
            val e = DartFinder.diff(cur, empty!!, r.valid)
            if (e.area < MIN_AREA) {
                val ev = VisionEvent.Takeout(handSeen)
                dartsInBoard = 0; handSeen = false; setRef(cur, sm, true); state = VisionState.READY; oddSince = -1
                return ev
            }
            if (d.area < MAX_DART_AREA * 3 && DartFinder.removedFraction(d, e) > 0.65) {
                // nur ein Teil der Darts wurde gezogen
                setRef(cur, sm, false); state = VisionState.READY; oddSince = -1
                return null
            }
        }
        if (d.area <= MAX_DART_AREA) {
            val tip = DartFinder.find(d, cal.cameraFoot, if (dartsInBoard > 0) DartFinder.diff(rf.img, empty!!, r.valid) else null)
            if (tip != null) {
                dartsInBoard++; handSeen = false; setRef(cur, sm, false); state = VisionState.READY; oddSince = -1
                return VisionEvent.Dart(tip)
            }
        }
        // Unklares Bild: Person/Hand steht still davor oder das Licht hat sich geändert
        state = VisionState.BLOCKED
        if (oddSince < 0) oddSince = t
        if (t - oddSince > (if (d.area > MAX_DART_AREA) ABSORB_LONG_MS else ABSORB_MS)) {
            setRef(cur, sm, dartsInBoard == 0); oddSince = -1; state = VisionState.READY
        }
        return null
    }

    private fun setRef(cur: RectImage, sm: IntArray, isEmpty: Boolean) {
        ref = Reference(cur); refSmall = sm
        if (isEmpty) empty = ref
    }

    private fun smooth(a: IntArray): IntArray {
        val o = a.copyOf()
        for (j in 1 until S - 1) for (i in 1 until S - 1) { val k = j * S + i
            o[k] = (a[k - S - 1] + a[k - S] + a[k - S + 1] + a[k - 1] + a[k] + a[k + 1] + a[k + S - 1] + a[k + S] + a[k + S + 1]) / 9 }
        return o
    }

    /**
     * Zahl der Bildpunkte auf dem Board (Kreis 21 cm), die sich gegenüber [b] geändert haben. Helligkeit wird
     * je Bildbereich ausgeglichen, Verschiebungen bis 2 mm bleiben unberücksichtigt.
     */
    private fun changed(a: IntArray, b: IntArray, thr: Double, track: Boolean): Int {
        val g = S / CELL
        val sa = IntArray(g * g); val sb = IntArray(g * g)
        for (j in 0 until S) for (i in 0 until S) { val q = j / CELL * g + i / CELL; sa[q] += a[j * S + i]; sb[q] += b[j * S + i] }
        val gain = IntArray(g * g) { q ->
            var x = 0L; var y = 0L
            for (v in max(0, q / g - 1)..min(g - 1, q / g + 1)) for (u in max(0, q % g - 1)..min(g - 1, q % g + 1)) { x += sa[v * g + u]; y += sb[v * g + u] }
            if (y > 0) (x * 256 / y).toInt().coerceIn(218, 294) else 256
        }
        val t = thr.toInt(); var n = 0; var sum = 0L; var cnt = 0
        for (j in 1 until S - 1) for (i in 1 until S - 1) {
            val dx = i - S / 2; val dy = j - S / 2
            if (dx * dx + dy * dy > 106 * 106) continue
            val k = j * S + i; val f = gain[j / CELL * g + i / CELL]
            var lo = 999; var hi = 0
            for (y in -S..S step S) for (x in -1..1) { val v = b[k + y + x]; if (v < lo) lo = v; if (v > hi) hi = v }
            val c = a[k]; val e = max(c - (hi * f shr 8), (lo * f shr 8) - c)
            if (e > t) n++ else { sum += abs(c - (b[k] * f shr 8)); cnt++ }
        }
        if (track && cnt > 0) noise = noise * 0.9 + 0.1 * (sum.toDouble() / cnt * 1.25)
        return n
    }

    companion object {
        private const val S = Rectifier.S
        private const val CELL = 25
        const val STACK = 4
        const val MOTION_MAX = 700
        const val MOTION_PX = 45              // von 225 x 225
        const val HAND_PX = 225 * 225 / 14    // ~7 % der Fläche
        const val SETTLE_MS = 260L
        const val RECHECK_MS = 1000L
        const val MIN_AREA = 260              // Pixel zu 0,25 mm²
        const val MAX_DART_AREA = 32000       // 80 cm²
        const val ABSORB_MS = 2500L
        const val ABSORB_LONG_MS = 12000L
    }
}
