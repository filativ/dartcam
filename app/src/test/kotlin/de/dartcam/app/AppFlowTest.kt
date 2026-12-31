package de.dartcam.app

import android.Manifest
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import de.dartcam.core.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.*

/** Startet die echte App (ohne Kamera) und spielt sie über die Oberfläche durch. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w384dp-h800dp-port-xhdpi")
class AppFlowTest {
    @get:Rule val rule = createEmptyComposeRule()

    private fun wait(what: String, c: () -> Boolean) { val end = System.nanoTime() + 10e9.toLong(); while (!c()) { if (System.nanoTime() > end) fail(what); Thread.sleep(30); Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); rule.waitForIdle() } }

    @Test fun playUndoAndLinkSecondPhone() {
        val app = ApplicationProvider.getApplicationContext<DartApplication>(); val c = app.controller
        ActivityScenario.launch(MainActivity::class.java).use {
            rule.onNodeWithText("Caller").performClick(); rule.onNodeWithText("Eigener Caller").assertExists(); rule.onNodeWithText("‹ Zurück").performClick()

            // Zweites Handy: echte Verbindung über das Netzwerk
            rule.onNodeWithText("Zweites Handy").performClick(); rule.onNodeWithText("Dies ist das Haupthandy").performClick()
            wait("Code") { c.code.length == 6 }
            val got = java.util.concurrent.LinkedBlockingQueue<LinkMsg>()
            val phone2 = LinkClient("127.0.0.1", c.hostPort, c.code, "Handy B", { got += it }, {}); phone2.start()
            wait("verbunden") { c.remoteName == "Handy B" }
            rule.onNodeWithText("‹ Zurück").performClick()

            rule.onNodeWithText("Spiel starten").performClick(); rule.onNodeWithText("Weiter").assertExists()
            assertEquals("dieses Handy zeigt Spieler 2", 1, c.shownPlayer)
            // Dart von der zweiten Kamera
            phone2.send(LinkMsg.Camera(true, VisionState.READY)); phone2.send(LinkMsg.Dart(Tip(Pt(0.0, -103.0), Pt(1.0, 0.0), 0.9)))
            wait("T20 gezählt") { c.game!!.players[0].score == 441 }
            // zweiter Dart von Hand
            rule.onAllNodesWithText("+").onFirst().performClick(); rule.onNodeWithText("Bull").performClick()
            wait("Bull gezählt") { c.game!!.players[0].score == 391 }
            wait("Stand auf Handy 2") { got.any { m -> m is LinkMsg.State && m.showPlayer == 0 && m.match != null && Match.decode(m.match!!).state.players[0].score == 391 } }
            // Korrektur vom zweiten Handy: Bull -> T19; Unsinn wird ignoriert
            for (x in listOf("set:9:T20", "set:1:T99", "set:1", "rm:1:T20")) phone2.send(LinkMsg.Command(x))
            phone2.send(LinkMsg.Command("set:1:T19")); wait("korrigiert") { c.game!!.players[0].score == 384 }
            rule.onNodeWithText("Rückgängig").performClick(); assertEquals(441, c.game!!.players[0].score)
            phone2.send(LinkMsg.Takeout(true)); wait("Spielerwechsel") { c.game!!.current == 1 }
            phone2.stop(); wait("getrennt") { c.remoteName == null }; assertNull(c.shownPlayer)
            c.stopLink()
        }
    }
}
