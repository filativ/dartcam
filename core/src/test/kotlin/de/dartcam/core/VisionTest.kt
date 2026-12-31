package de.dartcam.core

import org.junit.Assert.*
import org.junit.Test
import java.util.Random
import kotlin.math.*

/** Zwei Stative links und rechts, je ~40° seitlich, 1920x1080 quer. */
val CAM_L = SceneCam(V3(-520.0, 120.0, 620.0), 1920, 1080, 1450.0)
val CAM_R = SceneCam(V3(520.0, 120.0, 620.0), 1920, 1080, 1450.0)
/** Rechtes Handy deutlich höher als das linke. */
val CAM_R_HIGH = SceneCam(V3(420.0, -480.0, 620.0), 1920, 1080, 1450.0)

private class Accuracy(val name: String) {
    var n = 0; var found = 0; var ok = 0; var okClear = 0; var clear = 0; val err = ArrayList<Double>()
    fun add(truth: Pt, got: Pt?) {
        n++; val far = Board.distToWire(truth) > 2.0; if (far) clear++
        if (got == null) return
        found++; err += (got - truth).len
        if (Board.segmentAt(got) == Board.segmentAt(truth)) { ok++; if (far) okClear++ }
    }
    fun pct(a: Int, b: Int) = 100.0 * a / max(1, b)
    override fun toString() = "%-22s n=%d erkannt=%.1f%% Feld richtig=%.1f%% (>2mm vom Draht: %.1f%%) Fehler Median=%.2fmm p90=%.2fmm".format(
        name, n, pct(found, n), pct(ok, n), pct(okClear, clear), err.sorted().getOrElse(err.size / 2) { -1.0 }, err.sorted().getOrElse(err.size * 9 / 10) { -1.0 })
}

private fun dump(im: RectImage, d: DiffImage, t: Pt, q: Tip?, n: String) {
    val b = java.awt.image.BufferedImage(1800, 900, 1)
    for (y in 0 until 900) for (x in 0 until 900) { val a = im.y[y * 900 + x].toInt() and 255; val c = min(255, (d.d[y * 900 + x].toInt() and 255) * 4); b.setRGB(x, y, a * 65793); b.setRGB(900 + x, y, c * 65793) }
    val g = b.createGraphics()
    fun m(p: Pt, c: java.awt.Color) { g.color = c; for (o in listOf(0, 900)) g.drawOval((p.x * 2 + 450).toInt() - 8 + o, (p.y * 2 + 450).toInt() - 8, 16, 16) }
    m(t, java.awt.Color.GREEN); if (q != null) { m(q.pos, java.awt.Color.RED); val e = q.pos - q.dir * 60.0; g.drawLine((q.pos.x * 2 + 1350).toInt(), (q.pos.y * 2 + 450).toInt(), (e.x * 2 + 1350).toInt(), (e.y * 2 + 450).toInt()) }
    javax.imageio.ImageIO.write(b, "png", java.io.File(System.getProperty("debugVision"), "$n.png"))
}

private fun visits(name: String, count: Int, seed: Long, grouped: Boolean, camR: SceneCam = CAM_R, body: (List<Accuracy>) -> Unit) {
    val stats = listOf("links", "rechts", "fusioniert").map { Accuracy("$name $it") }
    val cams = listOf(CAM_L, camR)
    val rect = cams.map { Rectifier(it.calibration(), it.w, it.h, 0) }
    val results = java.util.stream.IntStream.range(0, count).parallel().mapToObj { v ->
        val rnd = Random(seed * 1000 + v)
        val near = if (grouped) Board.centerOf(listOf(Segment(20, 3), Segment(19, 3), Segment(18, 3), Segment.BULL)[rnd.nextInt(4)]) else null
        val darts = ArrayList<SceneDart>()
        fun shot(i: Int, g: Double) = rect[i].full(Scene.render(cams[i], darts, rnd.nextLong(), g, 3.0, true, Pt((rnd.nextInt(3) - 1) * 0.25, (rnd.nextInt(3) - 1) * 0.25)))
        var prev = cams.indices.map { Reference(shot(it, 1.0)) }; val empty = prev
        List(3) {
            darts += Scene.randomDart(rnd, near)
            val gain = 1 + rnd.nextGaussian() * 0.03
            val imgs = cams.indices.map { shot(it, gain) }
            val tips = imgs.mapIndexed { i, im -> DartFinder.find(DartFinder.diff(im, prev[i], rect[i].valid), cams[i].calibration().cameraFoot, if (darts.size > 1) DartFinder.diff(prev[i].img, empty[i], rect[i].valid) else null) }
            val old = prev; prev = imgs.map { Reference(it) }
            val t = darts.last().tip
            if (System.getProperty("debugVision") != null) tips.forEachIndexed { i, q ->
                val e = q?.let { it.pos - t }
                if (e == null || e.len > 25) dump(imgs[i], DartFinder.diff(imgs[i], old[i], rect[i].valid), t, q, "${name.filter { it.isLetter() }}_v${v}d${darts.size}c$i")
                if (e == null || e.len > 3) println("  v$v d${darts.size} cam$i wahr=%.0f,%.0f %s".format(t.x, t.y, if (e == null) "nichts" else "längs=%.1f quer=%.1f conf=%.2f".format(e.dot(q.dir), e.x * -q.dir.y + e.y * q.dir.x, q.confidence)))
            }
            Triple(t, tips, Fusion.fuse(tips[0], tips[1]))
        }
    }.toList().flatten()
    for ((t, tips, f) in results) { stats[0].add(t, tips[0]?.pos); stats[1].add(t, tips[1]?.pos); stats[2].add(t, f?.pos) }
    stats.forEach(::println)
    body(stats)
}

class SpreadAccuracyTest {
    @Test fun spread() = visits("verstreut", 30, 11, false) { (l, _, f) ->
        assertTrue(l.pct(l.okClear, l.clear) > 90); assertTrue(f.pct(f.okClear, f.clear) > 95)
    }
}
class GroupedAccuracyTest {
    @Test fun grouped() = visits("enge Gruppe", 30, 12, true) { (l, _, f) ->
        assertTrue(l.pct(l.okClear, l.clear) > 80); assertTrue(f.pct(f.okClear, f.clear) > 90)
    }
}

class HighCamAccuracyTest {
    @Test fun differentHeights() = visits("enge Gruppe, versetzt", 30, 13, true, CAM_R_HIGH) { (_, _, f) -> assertTrue(f.pct(f.okClear, f.clear) > 95) }
}

class StreamTest {
    /** Ganzer Ablauf im Bildstrom: leeres Board, 3 Darts, Hand zieht, nächste Aufnahme. */
    @Test fun fullVisit() {
        val cam = CAM_L
        val det = DartDetector(cam.calibration())
        val r = Random(3); var t = 0L; var worst = 0.0
        val ev = ArrayList<VisionEvent>()
        fun show(d: List<SceneDart>, n: Int, hand: Boolean = false, gain: Double = 1.0) = repeat(n) { val f = Scene.render(cam, d, r.nextLong(), gain, 2.5, true, hand = hand); val t0 = System.nanoTime(); val e = det.process(f, t); worst = max(worst, (System.nanoTime() - t0) / 1e6); if (e != null) ev += e; t += 100 }
        val d = listOf(Pt(3.0, -103.0), Pt(-54.0, 63.0), Pt(100.0, -60.0)).map { SceneDart(it, 2.0, -6.0, 30.0, 0x787878, 0xE0E0E0) }
        show(emptyList(), 6)
        assertEquals(VisionState.READY, det.state)
        for (i in 1..3) show(d.take(i), 7, gain = 1 + 0.01 * i)
        assertEquals(listOf("T20", "S7", "S4"), ev.map { Board.segmentAt((it as VisionEvent.Dart).tip.pos).code })
        ev.clear()
        show(d, 2, hand = true); show(d.take(1), 7); assertTrue("Teilweises Ziehen ist kein Wurf: $ev", ev.isEmpty())
        show(d.take(1), 2, hand = true); show(emptyList(), 7)
        assertEquals(listOf(VisionEvent.Takeout(true)), ev)
        ev.clear()
        show(d.take(1), 7); assertEquals("T20", Board.segmentAt((ev.single() as VisionEvent.Dart).tip.pos).code)
        ev.clear()
        show(emptyList(), 7); assertEquals("Herausgefallen", listOf(VisionEvent.Takeout(false)), ev)
        println("Längste Auswertung eines Bildes: %.0f ms".format(worst))
    }

}

class StreamNoiseTest {
    @Test fun noFalseDarts() {
        val cam = SceneCam(V3(-520.0, 120.0, 620.0), 1280, 720, 960.0)
        val det = DartDetector(cam.calibration()); val r = Random(4)
        for (i in 0 until 60) {
            val f = Scene.render(cam, emptyList(), r.nextLong(), 1 + 0.06 * sin(i / 9.0), 5.0, true, Pt((i / 5 % 3) * 0.2, 0.0))
            val e = det.process(f, i * 100L)
            if (e is VisionEvent.Dart && System.getProperty("debugVision") != null) { println("thr=${det.lastDiff!!.threshold} area=${det.lastDiff!!.area} low=${det.lastDiff!!.low}")
                dump(Rectifier(cam.calibration(), 1280, 720, 0).full(f), det.lastDiff!!, Pt(0.0, 0.0), e.tip, "rauschen") }
            assertNull("Bild $i", e)
        }
    }

}

class RotationTest {
    @Test fun rotatedSensorGivesSameResult() {
        val cam = SceneCam(V3(-450.0, 100.0, 600.0), 720, 960, 900.0)
        val d = SceneDart(Pt(60.0, -100.0), 0.0, -5.0, 20.0, 0x787878, 0xE0E0E0)
        fun rot(f: Frame): Frame { // aufrecht -> Sensorlage mit rotation=90
            val w = f.height; val h = f.width
            val rgb = IntArray(w * h); val a = f.toArgb(1)
            for (uy in 0 until f.height) for (ux in 0 until f.width) rgb[(h - 1 - ux) * w + uy] = a[uy * f.width + ux]
            val g = Frame.fromRgb(w, h, rgb); return Frame(w, h, g.y, g.u, g.v, 90)
        }
        val f0 = Scene.render(cam, emptyList(), 1); val f1 = Scene.render(cam, listOf(d), 2)
        val r = Rectifier(cam.calibration(), 960, 720, 90)
        val tip = DartFinder.find(DartFinder.diff(r.full(rot(f1)), Reference(r.full(rot(f0))), r.valid), cam.calibration().cameraFoot)!!
        assertTrue("${tip.pos}", (tip.pos - d.tip).len < 3)
    }
}

class CalibrationTest {
    @Test fun autoDetect() {
        val r = Random(9)
        val cams = listOf(CAM_L, CAM_R, SceneCam(V3(0.0, 100.0, 900.0), 1280, 720, 1000.0), SceneCam(V3(-500.0, 350.0, 700.0), 720, 1280, 1100.0),
            SceneCam(V3(-350.0, -200.0, 800.0), 1920, 1080, 1500.0, V3(-60.0, 40.0, 0.0)))
        for ((i, c) in cams.withIndex()) {
            val res = AutoCalibrator.detect(Scene.render(c, emptyList(), r.nextLong()))
            val truth = c.calibration()
            val inv = truth.toImage!!.inverse()
            val e = res.calibration.points.mapIndexed { k, p -> (inv.map(p) - Board.CAL_POINTS[k]).len }
            println("Auto-Ausrichtung $i: Güte %.2f, größter Fehler %.2f mm".format(res.score, e.max()))
            assertTrue("$i: $e", e.max() < 1.5 && res.score > AutoCalibrator.GOOD)
        }
    }

}

class RealPhotoTest {
    /** Optional mit echten Fotos: -DrealImages=/pfad */
    @Test fun realPhotos() {
        val dir = System.getProperty("realImages") ?: return
        for (p in java.io.File(dir).listFiles()!!.filter { it.extension == "jpg" }.sorted()) {
            val im = javax.imageio.ImageIO.read(p); val w = im.width / 2 * 2; val h = im.height / 2 * 2
            val f = Frame.fromRgb(w, h, im.getRGB(0, 0, w, h, null, 0, w))
            val t = System.nanoTime(); val res = AutoCalibrator.detect(f)
            println("${p.name}: Güte %.2f  %d ms".format(res.score, (System.nanoTime() - t) / 1000000))
            val g = im.createGraphics(); g.color = java.awt.Color.CYAN
            val q = res.calibration.toImage!!
            for (rad in listOf(Board.R_OUTER_BULL, 99.0, 107.0, 162.0, 170.0)) for (a in 0 until 360 step 3) { val u = q.map(Board.polar(a.toDouble(), rad)); val v = q.map(Board.polar(a + 3.0, rad)); g.drawLine(u.x.toInt(), u.y.toInt(), v.x.toInt(), v.y.toInt()) }
            g.color = java.awt.Color.MAGENTA; val u = q.map(Board.polar(9.0, 170.0)); g.fillOval(u.x.toInt() - 5, u.y.toInt() - 5, 10, 10)
            javax.imageio.ImageIO.write(im, "png", java.io.File(dir, "out_${p.nameWithoutExtension}.png"))
        }
    }

}

class GeometryTest {
    @Test fun boardGeometry() {
        for (c in listOf("T20", "D16", "S5", "25", "BULL", "MISS", "T3", "D11")) assertEquals(c, Board.segmentAt(Board.centerOf(Segment.parse(c))).code)
        val h = CAM_L.calibration().toImage!!; val p = Pt(33.0, -80.0)
        assertEquals(0.0, (h.inverse().map(h.map(p)) - p).len, 1e-6)
        assertTrue((CAM_L.calibration().cameraFoot - Pt(-520.0, 120.0)).len < 150)
    }
}

class FusionTest {
    @Test fun occludedTipUsesIntersection() {
        val s = Math.sqrt(0.5)
        val a = Tip(Pt(-20.0, 20.0), Pt(s, -s), 0.7); val b = Tip(Pt(25.0, 25.0), Pt(-s, -s), 0.7)
        assertTrue((Fusion.fuse(a, b)!!.pos - Pt(0.0, 0.0)).len < 0.01)
    }

    @Test fun hubPairsAndDeduplicates() {
        val got = ArrayList<Int>(); var out = 0
        val hub = CameraHub({ _, n -> got += n }, { out++ })
        val t = Tip(Pt(0.0, 0.0), Pt(1.0, 0.0), 0.8)
        hub.active[0] = true; hub.dart(0, t, 0); assertEquals(listOf(1), got)
        hub.active[1] = true
        hub.dart(0, t, 5000); assertEquals(1, got.size); hub.dart(1, t, 5300); assertEquals(listOf(1, 2), got)
        hub.dart(1, t, 9000); hub.tick(9500); assertEquals(2, got.size); hub.tick(9950); assertEquals(listOf(1, 2, 1), got)
        hub.dart(0, t, 10300); hub.tick(12000); assertEquals("Nachzügler zählt nicht doppelt", 3, got.size)
        hub.takeout(true, 15000); hub.takeout(true, 16000); assertEquals(1, out)
    }
}
