package de.dartcam.core

import java.io.*
import java.net.*
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Nachrichten zwischen Haupthandy (Host) und zweitem Handy; je eine Textzeile. */
sealed interface LinkMsg {
    /** Zweithandy -> Host */
    data class Hello(val code: String, val name: String) : LinkMsg
    data class Dart(val tip: Tip) : LinkMsg
    data class Takeout(val byHand: Boolean) : LinkMsg
    data class Camera(val calibrated: Boolean, val state: VisionState) : LinkMsg
    data class Command(val name: String) : LinkMsg       // "next", "undo"
    /** Host -> Zweithandy */
    data class Welcome(val ok: Boolean) : LinkMsg
    data class State(val match: String?, val showPlayer: Int) : LinkMsg
    data object ResetBoard : LinkMsg
    data object Ping : LinkMsg

    fun encode(): String = when (this) {
        is Hello -> "HELLO ${enc(code)} ${enc(name)}"
        is Dart -> "DART %.2f %.2f %.4f %.4f %.3f %b".format(Locale.US, tip.pos.x, tip.pos.y, tip.dir.x, tip.dir.y, tip.confidence, tip.tipVisible)
        is Takeout -> "TAKEOUT $byHand"
        is Camera -> "CAMERA $calibrated $state"
        is Command -> "CMD $name"
        is Welcome -> "WELCOME $ok"
        is State -> "STATE $showPlayer ${match ?: "-"}"
        ResetBoard -> "RESET"
        Ping -> "PING"
    }

    companion object {
        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").ifEmpty { "-" }
        /** Zahl im Bereich ±[max]; NaN, unendlich und Unsinn werden verworfen. */
        private fun num(s: String, max: Double) = s.toDouble().also { require(it.isFinite() && kotlin.math.abs(it) <= max) }
        private fun dec(s: String) = if (s == "-") "" else URLDecoder.decode(s, "UTF-8")
        fun decode(line: String): LinkMsg? = runCatching {
            val p = line.split(" ")
            when (p[0]) {
                "HELLO" -> Hello(dec(p[1]), dec(p[2]))
                "DART" -> Dart(Tip(Pt(num(p[1], 400.0), num(p[2], 400.0)), Pt(num(p[3], 1.01), num(p[4], 1.01)), num(p[5], 1.0), p[6].toBoolean()))
                "TAKEOUT" -> Takeout(p[1].toBoolean())
                "CAMERA" -> Camera(p[1].toBoolean(), VisionState.valueOf(p[2]))
                "CMD" -> Command(p[1])
                "WELCOME" -> Welcome(p[1].toBoolean())
                "STATE" -> State(p.drop(2).joinToString(" ").takeIf { it != "-" }, p[1].toInt())
                "RESET" -> ResetBoard
                "PING" -> Ping
                else -> null
            }
        }.getOrNull()
    }
}

/** Eine Verbindung mit Sende-Warteschlange und Lebenszeichen. */
class LinkPeer(private val socket: Socket, private val onMsg: (LinkMsg) -> Unit, private val onClose: () -> Unit) {
    private val out = LinkedBlockingQueue<String>(500)
    @Volatile private var closed = false

    fun start() {
        socket.tcpNoDelay = true; socket.soTimeout = TIMEOUT_MS
        thread(isDaemon = true, name = "link-out") {
            try {
                val w = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8))
                while (!closed) { w.write((out.poll(PING_MS, TimeUnit.MILLISECONDS) ?: LinkMsg.Ping.encode()) + "\n"); if (out.isEmpty()) w.flush() }
            } catch (_: Exception) { }
            close()
        }
        thread(isDaemon = true, name = "link-in") {
            try {
                val r = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                while (!closed) { val l = readLine(r) ?: break; LinkMsg.decode(l)?.let { if (it != LinkMsg.Ping) onMsg(it) } }
            } catch (_: Exception) { }
            close()
        }
    }

    /** Zeilenlänge begrenzt, damit eine fremde Gegenstelle den Speicher nicht füllen kann. */
    private fun readLine(r: BufferedReader): String? {
        val sb = StringBuilder()
        while (true) {
            val c = r.read()
            if (c < 0) return null
            if (c == '\n'.code) return sb.toString()
            sb.append(c.toChar())
            if (sb.length > 200_000) throw IOException("Zeile zu lang")
        }
    }

    fun send(m: LinkMsg) { out.offer(m.encode()) }

    fun close() {
        synchronized(this) { if (closed) return; closed = true }
        runCatching { socket.close() }
        onClose()
    }

    companion object { const val PING_MS = 1500L; const val TIMEOUT_MS = 6000 }
}

/** Haupthandy: nimmt genau ein zweites Handy an, das den angezeigten Code kennt. */
class LinkHost(private val code: String, private val onMsg: (LinkMsg) -> Unit, private val onConnected: (name: String?) -> Unit) {
    private val server = ServerSocket()
    @Volatile private var peer: LinkPeer? = null
    private val failures = java.util.concurrent.atomic.AtomicInteger()
    private val open = java.util.concurrent.atomic.AtomicInteger()
    val port get() = server.localPort

    fun start(wanted: Int = PORT) {
        server.reuseAddress = true
        try { server.bind(InetSocketAddress(wanted)) } catch (e: BindException) { server.bind(InetSocketAddress(0)) }
        thread(isDaemon = true, name = "link-accept") {
            while (!server.isClosed) try { accept(server.accept()) } catch (_: Exception) { if (server.isClosed) break }
        }
    }

    /** Zu viele falsche Codes: Kopplung bleibt gesperrt, bis sie mit neuem Code neu gestartet wird. */
    val locked get() = failures.get() >= MAX_FAILURES

    private fun accept(s: Socket) {
        val from = s.inetAddress
        // nur Geräte aus dem eigenen Netz, höchstens vier Verbindungen gleichzeitig
        if (!(from.isSiteLocalAddress || from.isLoopbackAddress || from.isLinkLocalAddress || isUniqueLocal(from))) { runCatching { s.close() }; return }
        if (open.incrementAndGet() > MAX_OPEN) { open.decrementAndGet(); runCatching { s.close() }; return }
        var self: LinkPeer? = null
        val auth = java.util.concurrent.atomic.AtomicBoolean()
        val p = LinkPeer(s, { m ->
            if (!auth.get()) {
                val ok = m is LinkMsg.Hello && !locked && java.security.MessageDigest.isEqual(m.code.toByteArray(), code.toByteArray())
                self!!.send(LinkMsg.Welcome(ok))
                if (ok) {
                    auth.set(true); failures.set(0)
                    val old = peer; peer = self; old?.close()
                    onConnected((m as LinkMsg.Hello).name.filter { !it.isISOControl() }.take(40))
                } else { failures.incrementAndGet(); Thread.sleep(400); self!!.close() }
            } else onMsg(m)
        }, { open.decrementAndGet(); if (peer === self) { peer = null; onConnected(null) } })
        self = p; p.start()
        // wer sich nicht binnen 5 s ausweist, fliegt raus
        thread(isDaemon = true, name = "link-auth") { Thread.sleep(5000); if (!auth.get()) p.close() }
    }

    private fun isUniqueLocal(a: InetAddress) = a is Inet6Address && (a.address[0].toInt() and 0xfe) == 0xfc

    fun send(m: LinkMsg) { peer?.send(m) }
    fun stop() { runCatching { server.close() }; peer?.close() }

    companion object { const val PORT = 47180; const val MAX_FAILURES = 10; const val MAX_OPEN = 4 }
}

/** Zweithandy: verbindet sich und versucht es nach einem Abbruch selbst wieder. */
class LinkClient(private val host: String, private val port: Int, private val code: String, private val name: String,
                 private val onMsg: (LinkMsg) -> Unit, private val onStatus: (Status) -> Unit) {
    enum class Status { CONNECTING, CONNECTED, WRONG_CODE, LOST }
    @Volatile private var peer: LinkPeer? = null
    @Volatile private var stopped = false

    fun start() = thread(isDaemon = true, name = "link-client") {
        while (!stopped) {
            onStatus(Status.CONNECTING)
            val done = java.util.concurrent.CountDownLatch(1)
            try {
                val s = Socket(); s.connect(InetSocketAddress(host, port), 4000)
                val p = LinkPeer(s, { m ->
                    if (m is LinkMsg.Welcome) { if (m.ok) onStatus(Status.CONNECTED) else { stopped = true; onStatus(Status.WRONG_CODE) } } else onMsg(m)
                }, { done.countDown() })
                peer = p; p.start(); p.send(LinkMsg.Hello(code, name))
                done.await()
            } catch (_: Exception) { }
            peer = null
            if (!stopped) { onStatus(Status.LOST); Thread.sleep(1500) }
        }
    }

    fun send(m: LinkMsg) { peer?.send(m) }
    fun stop() { stopped = true; peer?.close() }
}
