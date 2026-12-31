package de.dartcam.core

import org.junit.Assert.*
import org.junit.Test
import java.util.Random
import kotlin.math.*

/** Störungen echter Kameras: LED-Flackern (wandernde Streifen), Rauschen bei wenig Licht, wackelndes Stativ, Unruhe neben dem Board. */
private fun disturb(f: Frame, i: Int, band: Double, side: Boolean): Frame {
    val y = f.y.copyOf()
    for (r in 0 until f.sh) {
        val g = 1 + band * sin(2 * PI * (r / 520.0 + i * 0.37))
        for (c in 0 until f.sw) { val k = r * f.sw + c; y[k] = ((y[k].toInt() and 255) * g).toInt().coerceIn(0, 255).toByte() }
    }
    if (side) for (r in 0 until 150) for (c in 0 until 260) y[r * f.sw + c] = (if ((c + i * 23) / 40 % 2 == 0) 210 else 40).toByte()
    return Frame(f.sw, f.sh, y, f.u, f.v, f.rotation)
}

private fun play(name: String, band: Double, noise: Double, wobble: Double, side: Boolean) {
    val cam = CAM_L; val det = DartDetector(cam.calibration()); val r = Random(8); var t = 0L; var i = 0
    val ev = ArrayList<VisionEvent>()
    val d = listOf(Pt(3.0, -103.0), Pt(-54.0, 63.0), Pt(100.0, -60.0)).map { SceneDart(it, 2.0, -6.0, 30.0, 0x787878, 0xE0E0E0) }
    fun show(x: List<SceneDart>, n: Int, hand: Boolean = false) = repeat(n) {
        val j = Pt((r.nextInt(3) - 1) * wobble, (r.nextInt(3) - 1) * wobble)
        det.process(disturb(Scene.render(cam, x, r.nextLong(), 1.0, noise, true, j, hand), i++, band, side), t)?.let { ev += it }; t += 100
    }
    show(emptyList(), 25); println("$name: ${det.state}")
    assertEquals("$name: Einmessen", VisionState.READY, det.state); assertTrue("$name $ev", ev.isEmpty())
    for (k in 1..3) show(d.take(k), 14)
    println("$name: " + ev.map { if (it is VisionEvent.Dart) Board.segmentAt(it.tip.pos).code + " %.1fmm".format((it.tip.pos - d[ev.indexOf(it)].tip).len) else "$it" })
    assertEquals(name, 3, ev.size)
    ev.forEachIndexed { k, e -> assertTrue("$name $e", e is VisionEvent.Dart && Board.segmentAt(e.tip.pos) == Board.segmentAt(d[k].tip) && (e.tip.pos - d[k].tip).len < if (e.tip.tipVisible) 3 else 10) }
    ev.clear(); show(d, 4, true); show(emptyList(), 14); assertEquals(name, listOf<VisionEvent>(VisionEvent.Takeout(true)), ev)
}

class RealFlickerTest { @Test fun flicker() = play("LED-Flackern", 0.10, 3.0, 0.0, false) }
class RealNoiseTest { @Test fun noise() = play("Rauschen", 0.0, 9.0, 0.0, false) }
class RealWobbleTest { @Test fun wobble() = play("Wackeln", 0.0, 3.0, 1.0, false) }
class RealAllTest { @Test fun all() = play("Alles zusammen", 0.05, 5.0, 0.6, true) }

class RealHiddenTipTest {
    /** Der Flight des ersten Darts verdeckt die Spitze des zweiten: eine Kamera muss das als unsicher melden. */
    @Test fun hiddenTipIsFlagged() {
        val det = DartDetector(CAM_L.calibration()); val r = Random(2); var t = 0L; val ev = ArrayList<VisionEvent>()
        val d = listOf(Pt(-54.0, 63.0), Pt(100.0, 30.0)).map { SceneDart(it, 2.0, -6.0, 30.0, 0x787878, 0xE0E0E0) }
        for (k in 0..2) repeat(8) { det.process(Scene.render(CAM_L, d.take(k), r.nextLong()), t)?.let { ev += it }; t += 100 }
        val tip = (ev[1] as VisionEvent.Dart).tip
        println("Verdeckt: ${Board.segmentAt(tip.pos).code} statt ${Board.segmentAt(d[1].tip).code}, sichtbar=${tip.tipVisible}")
        assertFalse(tip.tipVisible)
    }
}
