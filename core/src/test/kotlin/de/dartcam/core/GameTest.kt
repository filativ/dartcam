package de.dartcam.core

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

private fun Match.t(vararg c: String) = apply { c.forEach { if (it == "N") add(GameEvent.Next) else add(GameEvent.Dart(Throw(Segment.parse(it)))) } }

class GameTest {
    private val x = GameConfig(start = 501, legsToWin = 2)

    @Test fun x01ScoresAndSwitches() {
        val m = Match(x).t("T20", "T20", "T20")
        assertEquals(321, m.state.players[0].score); assertEquals(180, m.state.visitScore); assertTrue(m.state.visitDone); assertEquals(0, m.state.current)
        m.t("N"); assertEquals(1, m.state.current)
        m.t("S20", "N"); assertEquals(481, m.state.players[1].score); assertEquals(3, m.state.players[1].darts); assertEquals(0, m.state.current)
        assertEquals(180.0, m.state.players[0].average, 0.01)
    }

    @Test fun bustRestoresScore() {
        val m = Match(x.copy(start = 101, legsToWin = 1)).t("T20", "S1", "S20", "N", "MISS", "MISS", "MISS", "N")   // Rest 20
        assertEquals(20, m.state.players[0].score)
        m.t("S10", "S9"); assertEquals(Outcome.BUST, m.state.outcome); assertEquals(20, m.state.players[0].score)  // Rest 1
        m.t("N", "N", "S20"); assertEquals("20 ohne Doppel", Outcome.BUST, m.state.outcome)
        m.t("N", "N", "D10"); assertEquals(Outcome.MATCH, m.state.outcome); assertEquals(0, m.state.winner)
    }

    @Test fun legsAlternateStarter() {
        val m = Match(x.copy(start = 40.let { 101 })).t("T20", "S1", "D20"); assertEquals(Outcome.LEG, m.state.outcome)
        m.t("N"); assertEquals(1, m.state.current); assertEquals(2, m.state.legNo); assertEquals(101, m.state.players[0].score); assertEquals(1, m.state.players[0].legs)
    }

    @Test fun doubleIn() { val m = Match(x.copy(doubleIn = true)).t("T20", "D20", "S5"); assertEquals(456, m.state.players[0].score) }

    @Test fun cricketStandard() {
        val c = GameConfig(GameType.CRICKET, legsToWin = 1)
        val m = Match(c).t("T20", "T20", "S5"); assertEquals(60, m.state.players[0].score)
        m.t("N", "T20", "S19", "D19", "N", "S20"); assertEquals("20 beidseitig zu", 60, m.state.players[0].score)
        assertEquals(3, m.state.players[1].marks[19])
        val w = Match(c).t("T20", "T19", "T18", "N", "N", "T17", "T16", "T15", "N", "N", "BULL", "25")
        assertEquals(Outcome.MATCH, w.state.outcome)
        val behind = Match(c).t("MISS", "N", "T20", "S20", "N", "T19", "T18", "T17", "N", "N", "T16", "T15", "BULL", "N", "N", "T20", "25")
        assertNotEquals("zu, aber nach Punkten hinten", Outcome.MATCH, behind.state.outcome)
        behind.t("BULL", "N", "N"); assertEquals(Outcome.MATCH, behind.state.outcome.takeIf { it == Outcome.MATCH } ?: behind.t("N").state.outcome)
    }

    @Test fun cutthroat() { val m = Match(GameConfig(GameType.CRICKET, cricket = CricketMode.CUTTHROAT)).t("T20", "S20"); assertEquals(0, m.state.players[0].score); assertEquals(20, m.state.players[1].score) }

    @Test fun clockAndHighscore() {
        val m = Match(GameConfig(GameType.CLOCK, legsToWin = 1, players = listOf("A")))
        for (i in 1..20) m.t("S$i"); assertEquals(25, m.state.player.target); m.t("25"); assertEquals(Outcome.MATCH, m.state.outcome)
        val h = Match(GameConfig(GameType.HIGHSCORE, legsToWin = 1, rounds = 1)).t("T20", "T20", "T20", "N", "S1", "S1", "S1")
        assertEquals(Outcome.MATCH, h.state.outcome); assertEquals(0, h.state.winner)
    }

    @Test fun undoCorrectEncode() {
        val m = Match(x).t("T20", "S5", "T19")
        m.correct(1, Segment.parse("T20")); assertEquals(177, m.state.visitScore); assertEquals(324, m.state.players[0].score)
        m.undo(); assertEquals(2, m.state.visit.size); assertFalse(m.state.visitDone)
        m.add(GameEvent.Dart(Throw(Segment.parse("D3"), Pt(1.5, -2.0), 0.9)))
        val d = Match.decode(m.encode()); assertEquals(m.state, d.state); assertEquals(m.events, d.events)
        val b = Match(x.copy(start = 101)).t("T20", "S1", "S20"); b.correct(2, Segment.parse("D20")); assertEquals(Outcome.LEG, b.state.outcome)
        b.t("N"); b.correct(0, Segment.BULL); assertEquals("nichts in der neuen Aufnahme", 101, b.state.player.score)
    }

    @Test fun correctionEndingVisitDropsLaterDarts() {
        val m = Match(x.copy(start = 101)).t("T20", "S1", "S20", "N", "N", "S4", "S2"); m.correct(0, Segment.parse("D10"))
        assertEquals(Outcome.LEG, m.state.outcome); assertEquals(1, m.state.visit.size)
    }

    @Test fun checkouts() {
        fun c(r: Int, n: Int = 3) = Rules.checkout(r, n, true)?.joinToString(" ") { it.code }
        assertEquals("T20 T20 BULL", c(170)); assertEquals("D20", c(40)); assertEquals("BULL", c(50, 1))
        for (r in listOf(169, 168, 166, 165, 163, 162, 159, 1)) assertNull("$r", c(r))
        for (r in 2..158) { val p = Rules.checkout(r, 3, true)!!; assertEquals(r, p.sumOf { it.score }); assertTrue(p.last().isDouble) }
        println((listOf(32, 60, 81, 100, 121, 132, 141, 158)).joinToString { "$it: ${c(it)}" })
    }

    @Test fun callerFiles() {
        val m = Match(x).t("T20", "T20"); val o = m.state; m.t("T20")
        assertEquals(listOf("180"), CallerLogic.onDart(o, m.state, false))
        assertEquals(listOf("require", "40"), CallerLogic.onTurn(Match(x.copy(start = 101)).t("T20", "S1", "MISS", "N", "N").state))
        for (d in listOf("beispiel-englisch", "beispiel-deutsch")) {
            val f = java.io.File("../caller/$d").list()!!.map { it.substringBeforeLast('.') }.toSet()
            assertEquals(emptySet<String>(), CallerLogic.NAMES.toSet() - f)
        }
    }
}

class LinkSecurityTest {
    @Test fun rejectsMalformedMessages() {
        for (l in listOf("DART NaN 0 1 0 0.5 true", "DART 1e9 0 1 0 0.5 true", "DART 0 0 Infinity 0 0.5 true", "DART", "", "STATE", "CAMERA true X", "EXEC rm", "HELLO", "CMD")) assertNull(l, LinkMsg.decode(l))
        val ok = Match(GameConfig()).t("T20").encode(); Match.decode(ok)
        for (b in listOf(ok.replace("501", "-5"), ok.substringBefore(",Spieler") + "|", ok.replace("T20", "T99"), ok + ";T20:NaN:0:1", "X", ok + ";N".repeat(30000), ok.replaceFirst("|", ",A,B,C|")))
            assertTrue(b.take(60), runCatching { Match.decode(b) }.isFailure)
    }

    @Test fun locksAfterWrongCodes() {
        val host = LinkHost("471108", {}, {}); host.start(0)
        fun hello(code: String): String? = java.net.Socket("127.0.0.1", host.port).use { s ->
            s.soTimeout = 4000; s.getOutputStream().write((LinkMsg.Hello(code, "x").encode() + "\n").toByteArray()); s.getInputStream().bufferedReader().readLine() }
        repeat(LinkHost.MAX_FAILURES) { assertEquals("WELCOME false", hello("000000")); Thread.sleep(450) }
        assertTrue(host.locked); assertEquals("auch der richtige Code ist jetzt gesperrt", "WELCOME false", hello("471108")); host.stop()
    }

    @Test fun limitsAndExpiresUnauthenticated() {
        val host = LinkHost("471108", {}, {}); host.start(0)
        val l = List(LinkHost.MAX_OPEN) { java.net.Socket("127.0.0.1", host.port) }; Thread.sleep(300)
        val extra = java.net.Socket("127.0.0.1", host.port); extra.soTimeout = 1500
        assertEquals("fünfte Verbindung wird sofort geschlossen", -1, runCatching { extra.getInputStream().read() }.getOrDefault(-1))
        l[0].soTimeout = 9000; val t = System.nanoTime(); while (l[0].getInputStream().read() >= 0) { }
        assertTrue((System.nanoTime() - t) / 1e9 < 7); l.forEach { it.close() }; host.stop()
    }
}

class LinkTest {
    @Test fun pairSendReconnect() {
        val atHost = LinkedBlockingQueue<Any>(); val atClient = LinkedBlockingQueue<Any>()
        val host = LinkHost("4711", { atHost += it }, { atHost += it ?: "weg" }); host.start(0)
        val bad = LinkClient("127.0.0.1", host.port, "0000", "X", {}, { atClient += it }); bad.start()
        fun await(q: LinkedBlockingQueue<Any>, v: Any) { val end = System.nanoTime() + 9e9.toLong(); while (System.nanoTime() < end) if (q.poll(200, TimeUnit.MILLISECONDS) == v) return; fail("fehlt: $v") }
        await(atClient, LinkClient.Status.WRONG_CODE)
        val cl = LinkClient("127.0.0.1", host.port, "4711", "Handy zwei ü", { atClient += it }, { atClient += it }); cl.start()
        await(atClient, LinkClient.Status.CONNECTED); await(atHost, "Handy zwei ü")
        val tip = LinkMsg.Dart(Tip(Pt(12.25, -3.5), Pt(0.6, 0.8), 0.75, false)); cl.send(tip); await(atHost, tip)
        val st = LinkMsg.State(Match(GameConfig(players = listOf("Ä b|c", "D;e,"))).t("T20").encode(), 1); host.send(st); await(atClient, st)
        assertEquals("Ä b|c", Match.decode(st.match!!).config.players[0])
        cl.stop(); await(atHost, "weg"); host.stop()
    }
}
