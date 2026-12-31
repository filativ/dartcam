package de.dartcam.app

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.*
import androidx.core.view.drawToBitmap
import de.dartcam.core.*
import org.junit.Assert.*
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.*
import java.io.File
import java.nio.ByteBuffer

private const val LAND = "w800dp-h360dp-land-xhdpi"
private const val PORT = "w384dp-h800dp-port-xhdpi"

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = LAND)
class ScreenshotTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val none = GameActions({}, {}, { _, _ -> }, {}, {}, {})
    private val cams = listOf(CamStatus("Dieses Handy", "bereit", true), CamStatus("2. Handy", "Sicht verdeckt", false))

    private fun shot(name: String, ui: @Composable () -> Unit) { rule.setContent { DartTheme(ui) }; save(name) }
    private fun save(name: String) {
        rule.waitForIdle()
        val f = File(System.getProperty("shots")!!, "$name.png"); f.parentFile!!.mkdirs()
        f.outputStream().use { rule.activity.window.decorView.drawToBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun game(c: GameConfig, s: String) = Match(c).apply { for (x in s.split(" ")) add(if (x == "N") GameEvent.Next else GameEvent.Dart(x.split("@").let { p -> Throw(Segment.parse(p[0]), p.getOrNull(1)?.split(",")?.let { Pt(it[0].toDouble(), it[1].toDouble()) }, 0.9) })) }.state

    private val x01 = game(GameConfig(players = listOf("Vera", "Jonas")), "T20 T20 S20 N T19 S19 S7 N T20 S5 S1 N S20 T20 S20 N T20@-6,-103 S20@11,-104.5")
    private val cricket = game(GameConfig(GameType.CRICKET, players = listOf("Vera", "Jonas")), "T20 S20 S19 N T19 S18 MISS N T18 S17 S17 N T20 D17 BULL N T16@-95,30 S15")

    @Test fun x01Versus() = shot("x01-versus") { GameScreen(x01, null, cams.take(1), null, {}, none) }
    private val finish = game(GameConfig(start = 301, players = listOf("Vera", "Jonas")), "T20 S20 S51 N T20 T20 T20 N".replace("S51", "T17"))
    @Test fun checkout170() = shot("checkout") { GameScreen(finish, null, cams.take(1), null, {}, none) }
    @Test @Config(qualifiers = PORT) fun checkoutPortrait() = shot("checkout-hochkant") { GameScreen(finish, null, cams, null, {}, none) }
    @Test fun checkoutSolo() = shot("checkout-ein-spieler") { GameScreen(finish, 0, cams, null, {}, none) }
    private val ok = listOf(CamStatus("Kamera", "bereit", true)); private val warm = listOf(CamStatus("Kamera", "misst Board ein", false))
    @Test @Config(qualifiers = PORT) fun signalThrow() = shot("signal-wirf") { GameScreen(finish, null, ok, null, {}, none) }
    @Test @Config(qualifiers = PORT) fun signalPull() = shot("signal-ziehen") { GameScreen(game(GameConfig(), "T20 T20 T20"), null, listOf(CamStatus("Kamera", "Sicht verdeckt", false)), null, {}, none) }
    @Test @Config(qualifiers = PORT) fun signalBust() = shot("signal-ueberworfen") { GameScreen(game(GameConfig(start = 101), "T20 T20"), null, ok, null, {}, none) }
    @Test @Config(qualifiers = PORT) fun signalCamera() = shot("signal-kamera") { GameScreen(game(GameConfig(), "N"), null, warm, null, {}, none) }
    @Test fun signals() {
        val c = GameConfig(start = 101, players = listOf("A", "B")); val bad = CamStatus("K", "Sicht verdeckt", false); val good = ok[0]
        fun t(e: String, shown: Int?, vararg cam: CamStatus) = signalFor(if (e.isEmpty()) Match(c).state else game(c, e), shown, cam.toList()).text
        assertEquals("Wirf!", t("", null, good)); assertEquals("Kamera prüfen", t("", null, bad)); assertEquals("Kurz warten", t("", null, warm[0])); assertEquals("eine Kamera genügt", "Wirf!", t("", null, good, bad))
        assertEquals("Überworfen", t("T20 T20", null, bad)); assertEquals("Darts ziehen", t("S1 S1 S1", null, bad)); assertEquals("Treffer prüfen", t("T20@0,-99.5", null, good))
        assertEquals("A wirft", t("", 1, good)); assertEquals("Leg gewonnen", t("T20 S1 D20", 1, good))
    }
    @Test @Config(qualifiers = PORT) fun picker() = shotDialog("korrigieren")
    @Test fun pickerLandscape() = shotDialog("korrigieren-quer")
    private fun shotDialog(name: String) {
        rule.setContent { DartTheme { GameScreen(x01, null, cams.take(1), null, {}, none) } }
        rule.onNodeWithText("T20").performClick(); rule.onNodeWithText("Double").performClick(); rule.waitForIdle()
        for (n in listOf("D1", "D20", "Daneben", "25", "Bull")) rule.onNodeWithText(n).assertIsDisplayed()
        val v = org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.decorView
        File(System.getProperty("shots")!!, "$name.png").outputStream().use { v.drawToBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    @Test @Config(qualifiers = PORT) fun volumeInMenu() {
        var v = 100; var done = false
        rule.setContent { DartTheme { GameScreen(x01, null, cams, null, {}, none, { "ok" }) { VolumeControl(v, { v = it }, { done = true }) } } }
        rule.onNodeWithText("Menü").performClick()
        rule.onNode(SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.ProgressBarRangeInfo)).performTouchInput { swipe(center, centerRight, 200) }
        rule.waitForIdle(); assertTrue("$v", v > 150); assertTrue(done)
    }

    @Test fun cricketVersus() = shot("cricket-versus") { GameScreen(cricket, null, cams.take(1), null, {}, none) }
    @Test fun splitPlayer() = shot("ein-spieler") { GameScreen(x01, 1, cams, "Dart herausgefallen? Ein gefallener Dart zählt 0.", {}, none) }
    @Test fun splitCricket() = shot("ein-spieler-cricket") { GameScreen(cricket, 0, cams, null, {}, none) }
    @Test @Config(qualifiers = PORT) fun x01Portrait() = shot("x01-hochkant") { GameScreen(x01, null, cams, null, {}, none) }
    @Test @Config(qualifiers = PORT) fun cricketPortrait() = shot("cricket-hochkant") { GameScreen(cricket, null, cams, null, {}, none) }
    private val names = listOf("Vera", "Jonas", "Mehmet", "Anna", "Tom", "Lisa").mapIndexed { i, n -> Profile("p$i", n) }
    private val four = listOf("Vera", "Jonas", "Mehmet", "Alexandra")
    private val x4 = game(GameConfig(players = four), "T20 T20 S20 N T19 S19 S7 N S20 S5 S1 N T20 T20 T20 N T20 T20 T20 N S20 S20 S20 N T20 S1 S5 N S3 S3 S3 N T20")
    private val c4 = game(GameConfig(GameType.CRICKET, players = four), "T20 S20 S19 N T19 S18 S16 N T18 S17 S17 N T20 D17 BULL N T16 S15")
    @Test @Config(qualifiers = PORT) fun fourPlayers() = shot("vier-spieler") { GameScreen(x4, null, ok, null, {}, none) }
    @Test fun fourPlayersLand() = shot("vier-spieler-quer") { GameScreen(x4, null, ok, null, {}, none) }
    @Test @Config(qualifiers = PORT) fun fourCricket() = shot("vier-cricket") { GameScreen(c4, null, ok, null, {}, none) }
    @Test fun fourCricketLand() = shot("vier-cricket-quer") { GameScreen(c4, null, ok, null, {}, none) }
    private val history = (1..6).map { k ->
        val m = Match(GameConfig(start = 101, legsToWin = 1, players = listOf("Vera", "Jonas")))
        for (x in (if (k % 3 == 0) "S1 S1 S1 N T20 S1 D20" else "T20 S1 S20 N S5 S5 S5 N D10").split(" ")) m.add(if (x == "N") GameEvent.Next else GameEvent.Dart(Throw(Segment.parse(x))))
        Stats.record(m, "$k-a", 1_798_700_000_000 + k * 86_400_000L, listOf("p0", "p1"))!!
    }
    @Test @Config(qualifiers = PORT) fun newPlayer() {
        rule.setContent { DartTheme { HomeScreen(names.take(2), listOf(Seat("p0", "Vera")), PlayerActions({}, {}, {}, { null }), GameConfig(), {}, "Ausgerichtet", true, "", "", "", false, false, null, {}, {}, {}, {}) } }
        rule.onNodeWithText("Neu").performClick(); rule.onNodeWithText("Name").performTextInput("Mehmet"); save("neuer-spieler")
    }
    @Test @Config(qualifiers = PORT) fun profiles() = shot("profile") { ProfilesPage(Book(names.take(4), history), null, {}, { null }, {}, {}) }
    @Test @Config(qualifiers = PORT) fun profile() = shot("statistik") { ProfilePage(names[0], history, { null }, {}, {}) }
    @Test @Config(qualifiers = PORT) fun home() = shot("start") { HomeScreen(names.take(5), listOf(Seat("p0", "Vera"), Seat("p2", "Mehmet"), Seat(null, "Gast 1")), PlayerActions({}, {}, {}, { null }), GameConfig(), {}, "Ausgerichtet", true, "Nicht verbunden (optional)", "Beispiel Englisch", "Version 1.4 ist da", true, true, null, {}, {}, {}, {}) }
    @Test @Config(qualifiers = PORT) fun link() = shot("zweites-handy") { LinkScreen(Role.HOST, "471108", LinkHost.PORT, listOf("192.168.178.20"), "SM-S921B", true, null, emptyList(), true, false, listOf("Vera", "Jonas"), null, {}, {}, {}, { _, _, _ -> }, {}, {}, {}, {}) }
    @Test @Config(qualifiers = PORT) fun update() = shot("update") { UpdateScreen("1.3", true, Release("1.4", "• Lautstärke je Spieler\n• Fehler beim Cricket behoben", "", 12_000_000, ""), null, false, true, true, {}, {}, {}, {}, {}) }
    @Test @Config(qualifiers = PORT) fun caller() = shot("caller") { CallerPage(CallerSource.FOLDER, 140, {}, false, true, "12 von 250 Ansagen gefunden. Fehlende spricht der Beispiel-Caller.", {}, {}, {}, {}, {}, {}, {}) }

    /** Mit -DrealBoard=/pfad/foto.png wird das Board im Foto gesucht und das Ergebnis gezeichnet. */
    @Test fun calibrate() {
        val b = System.getProperty("realBoard")?.let { android.graphics.BitmapFactory.decodeFile(it) } ?: return
        val big = Bitmap.createScaledBitmap(b, b.width * 2, b.height * 2, true)
        val px = IntArray(big.width * big.height).also { big.getPixels(it, 0, big.width, 0, 0, big.width, big.height) }
        val r = AutoCalibrator.detect(Frame.fromRgb(big.width, big.height, px))
        assertTrue(r.score > AutoCalibrator.GOOD)
        shot("ausrichten") { CalibrateScreen(b, r.calibration, r.score, false, false, listOf(Lens("0", "Haupt 24 mm"), Lens("2", "Ultraweit 13 mm")), "0", 1f, 0.6f..8f, null, null, {}, {}, {}, { _, _ -> }, {}, {}, {}, {}) }
    }

    @Test @Config(qualifiers = PORT) fun correctDartWithPicker() {
        var got: Pair<Int, Segment>? = null
        rule.setContent { DartTheme { GameScreen(x01, null, cams, null, {}, GameActions({}, {}, { i, s -> got = i to s }, {}, {}, {})) } }
        rule.onNodeWithText("T20").performClick(); rule.onNodeWithText("Triple").performClick(); rule.onNodeWithText("Dart 1 korrigieren").assertExists()
        for (n in 1..20) rule.onAllNodesWithText("T$n").onLast().assertExists()
        rule.onNodeWithText("T19").performClick()
        assertEquals(0 to Segment(19, 3), got)
    }

    @Test fun planesWithStride() {
        val src = ByteArray(8 * 3 - 1) { it.toByte() }   // 2 Zeilen à 3 Pixel, pixelStride 2, rowStride 8
        assertArrayEquals(byteArrayOf(0, 2, 4, 8, 10, 12), CameraEngine.plane(ByteBuffer.wrap(src), 8, 2, 3, 2))
        assertArrayEquals(byteArrayOf(0, 1, 2, 8, 9, 10), CameraEngine.plane(ByteBuffer.wrap(src), 8, 1, 3, 2))
    }
}
