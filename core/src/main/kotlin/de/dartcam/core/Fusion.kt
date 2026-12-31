package de.dartcam.core

import kotlin.math.*

/** Kombiniert die Messungen zweier Kameras zu einem Einstichpunkt. */
object Fusion {
    fun fuse(a: Tip?, b: Tip?): Tip? {
        if (a == null) return b
        if (b == null) return a
        val sep = (a.pos - b.pos).len
        val sin = abs(a.dir.x * b.dir.y - a.dir.y * b.dir.x)
        val hi = if (a.confidence >= b.confidence) a else b
        if (sep > 12) {
            // Eine Kamera sieht die Spitze nicht (verdeckt). Der Einstich liegt trotzdem auf beiden
            // Dartachsen – also im Schnittpunkt, falls er plausibel vor beiden sichtbaren Enden liegt.
            if (sin > 0.35) {
                val s = cross(b.pos - a.pos, b.dir) / cross(a.dir, b.dir)
                val x = a.pos + a.dir * s
                val sb = (x - b.pos).dot(b.dir)
                if (s in -6.0..70.0 && sb in -6.0..70.0) return Tip(x, hi.dir, min(a.confidence, b.confidence) * 0.8)
            }
            val seen = listOf(a, b).filter { it.tipVisible }
            return (seen.singleOrNull() ?: hi).let { it.copy(confidence = it.confidence * 0.5) }
        }
        // Gewichtete Mittelung: quer zur Achse genau, längs ungenauer
        var ixx = 0.0; var ixy = 0.0; var iyy = 0.0; var vx = 0.0; var vy = 0.0
        for (t in listOf(a, b)) {
            val long = if (t.tipVisible) LONG else LONG * 4
            val wa = 1 / (long * long) * t.confidence; val wc = 1 / (CROSS * CROSS) * t.confidence
            val d = t.dir
            val xx = wa * d.x * d.x + wc * d.y * d.y
            val yy = wa * d.y * d.y + wc * d.x * d.x
            val xy = (wa - wc) * d.x * d.y
            ixx += xx; iyy += yy; ixy += xy
            vx += xx * t.pos.x + xy * t.pos.y; vy += xy * t.pos.x + yy * t.pos.y
        }
        val det = ixx * iyy - ixy * ixy
        return Tip(Pt((iyy * vx - ixy * vy) / det, (ixx * vy - ixy * vx) / det), hi.dir, 1 - (1 - a.confidence) * (1 - b.confidence))
    }

    private fun cross(a: Pt, b: Pt) = a.x * b.y - a.y * b.x
    private const val CROSS = 0.8
    private const val LONG = 4.0
}

/**
 * Sammelt Ereignisse beider Kameras. Meldet ein Handy einen Dart, wird kurz auf das andere gewartet.
 * Nicht threadsicher; alle Aufrufe aus einem Thread.
 */
class CameraHub(private val onDart: (Tip, sources: Int) -> Unit, private val onTakeout: (byHand: Boolean) -> Unit) {
    private val pending = arrayOfNulls<Tip>(2)
    private var deadline = -1L
    private val closedFor = LongArray(2) { -1L }
    /** Kamera i nimmt teil (verbunden und ausgerichtet). */
    val active = booleanArrayOf(false, false)
    private var lastTakeout = -100000L

    fun dart(cam: Int, tip: Tip, now: Long) {
        if (now < closedFor[cam]) { closedFor[cam] = -1; return }   // Nachzügler eines schon gewerteten Darts
        if (pending[cam] != null) flush(now)                        // nächster Dart derselben Kamera
        pending[cam] = tip
        if (deadline < 0) deadline = now + WAIT_MS
        if (!active[1 - cam] || pending[1 - cam] != null) flush(now)
    }

    fun takeout(byHand: Boolean, now: Long) {
        flush(now)
        if (now - lastTakeout < 2500) return
        lastTakeout = now
        onTakeout(byHand)
    }

    /** Regelmäßig aufrufen. */
    fun tick(now: Long) { if (deadline in 0..now) flush(now) }

    fun clear() { pending.fill(null); deadline = -1; closedFor.fill(-1) }

    private fun flush(now: Long) {
        val a = pending[0]; val b = pending[1]
        pending.fill(null); deadline = -1
        val t = Fusion.fuse(a, b) ?: return
        val n = (if (a != null) 1 else 0) + (if (b != null) 1 else 0)
        if (n == 1) { val other = if (a == null) 0 else 1; if (active[other]) closedFor[other] = now + LATE_MS }
        onDart(t, n)
    }

    companion object { const val WAIT_MS = 900L; const val LATE_MS = 700L }
}
