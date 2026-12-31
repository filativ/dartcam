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
            rule.onNodeWithText("Caller").performScrollTo().performClick(); rule.onNodeWithText("Eigener Caller").assertExists(); rule.onNodeWithText("‹ Zurück").performClick()

            // Zweites Handy: echte Verbindung über das Netzwerk
            rule.onNodeWithText("Zweites Handy").performScrollTo().performClick(); rule.onNodeWithText("Dies ist das Haupthandy").performClick()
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

    @Test fun profilesSelectPlayAndKeepStats() {
        val app = ApplicationProvider.getApplicationContext<DartApplication>(); val c = app.controller
        ActivityScenario.launch(MainActivity::class.java).use {
            for (g in c.seats.toList()) c.removeSeat(g)
            rule.onNodeWithText("Spieler wählen").assertIsNotEnabled()
            for (n in listOf("Vera", "Jonas")) { rule.onNodeWithText("Neu").performScrollTo().performClick(); rule.onNodeWithText("Name").performTextInput(n); rule.onNodeWithText("Anlegen").performScrollTo().performClick() }
            // doppelter Name: Meldung bleibt stehen, Abbrechen schließt
            rule.onNodeWithText("Neu").performScrollTo().performClick(); rule.onNodeWithText("Name").performTextInput("vera"); rule.onNodeWithText("Anlegen").performScrollTo().performClick()
            rule.onNodeWithText("Diesen Namen gibt es schon.").assertExists(); rule.onNodeWithText("Abbrechen").performScrollTo().performClick(); rule.onNodeWithText("Anlegen").assertDoesNotExist()
            assertEquals(listOf("Vera", "Jonas"), c.seats.map { it.name })
            assertEquals("Diesen Namen gibt es schon.", c.addProfile(" vera ")); assertEquals("Bitte einen Namen eingeben.", c.addProfile("  "))
            // Vera ab- und wieder anwählen: Jonas beginnt
            rule.onNodeWithText("Vera").performClick(); rule.onNodeWithText("Vera").performClick(); assertEquals(listOf("Jonas", "Vera"), c.seats.map { it.name })
            rule.onNodeWithText("301").performScrollTo().performClick(); c.config = c.config.copy(start = 101, legsToWin = 1)
            rule.onNodeWithText("Spiel starten").performClick()
            for ((i, d) in listOf("T20", "S1", "D20").withIndex()) c.setDart(i, Segment.parse(d))
            assertEquals(Outcome.MATCH, c.game!!.outcome); assertEquals(1, c.book.matches.size)
            c.undo(); assertEquals("zurückgenommenes Ende zählt nicht", 0, c.book.matches.size)
            c.setDart(2, Segment.parse("D20")); assertEquals(1, c.book.matches.size)
            val jonas = c.book.profiles.first { it.name == "Jonas" }; val s = Stats.summary(c.book.matches, jonas.id)
            assertEquals(1, s.wins); assertEquals(101.0, s.average!!, 0.01); assertEquals(101, s.checkoutHigh); assertEquals("D20" to 1, s.favoriteDouble)
            c.go(Screen.PROFILES); rule.onNodeWithText("Jonas").performClick(); rule.onNodeWithText("Umbenennen").performScrollTo().performClick(); rule.onNodeWithText("Name").performTextReplacement("Jonny"); rule.onNodeWithText("Speichern").performScrollTo().performClick()
            assertEquals("Jonny", c.seats[0].name); rule.onNodeWithText("‹ Zurück").performClick(); rule.onNodeWithText("Jonny").performClick(); rule.onNodeWithText("Höchster Checkout").assertExists()
            // vier Spieler sind die Obergrenze, zehn Profile ebenso
            for (k in 1..8) assertNull(c.addProfile("P$k")); assertEquals(4, c.seats.size); assertTrue(c.addProfile("zu viel")!!.contains("10"))
            // dauerhaft gespeichert
            val f = java.io.File(app.filesDir, "profile.json"); wait("gespeichert") { runCatching { ProfileStore(app.filesDir).load() == c.book }.getOrDefault(false) }; assertTrue(f.exists())
            rule.onNodeWithText("Löschen").performScrollTo().performClick(); rule.onAllNodesWithText("Löschen").onLast().performClick(); assertTrue(c.seats.none { it.profile == jonas.id }); assertEquals(1, c.book.matches.size)
        }
    }

    @Test fun namesFromOldVersionBecomeProfiles() {
        val app = ApplicationProvider.getApplicationContext<DartApplication>()
        app.getSharedPreferences("dartcam", 0).edit().putString("config", GameConfig(players = listOf("Vera", "Spieler 2")).encode()).commit()
        val c = Controller(app)
        assertEquals(listOf("Vera"), c.book.profiles.map { it.name }); assertEquals(listOf("Vera", "Spieler 2"), c.seats.map { it.name })
        assertEquals(c.book.profiles[0].id, c.seats[0].profile); assertNull(c.seats[1].profile)
    }
}
