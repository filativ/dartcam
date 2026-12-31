package de.dartcam.app

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.*
import androidx.lifecycle.LifecycleOwner
import de.dartcam.core.*

class DartApplication : Application() {
    val controller by lazy { Controller(this) }
}

enum class Screen { HOME, CALIBRATE, LINK, CALLER, UPDATE, PROFILES, PROFILE, GAME }
/** Ein Platz im nächsten Spiel: Profil oder Gast. */
data class Seat(val profile: String?, val name: String)

enum class Role { SOLO, HOST, CLIENT }

/** Hält den gesamten App-Zustand. Alles außer [onFrame] läuft im Hauptthread. */
class Controller(private val app: Context) {
    private val prefs = app.getSharedPreferences("dartcam", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())

    var screen by mutableStateOf(Screen.HOME); private set
    var config by mutableStateOf(prefs.getString("config", null)?.let { runCatching { GameConfig.decode(it) }.getOrNull() } ?: GameConfig())
    var role by mutableStateOf(Role.SOLO); private set
    var game by mutableStateOf<GameState?>(null); private set
    var notice by mutableStateOf<String?>(null); private set
    private var match: Match? = null

    // ---- Kamera ----
    val camera = CameraEngine(app, ::onFrame) { cameraRevision++ }
    var cameraRevision by mutableIntStateOf(0); private set
    var cameraRunning = false; private set
    var visionState by mutableStateOf(VisionState.WARMUP); private set
    var preview by mutableStateOf<Bitmap?>(null); private set
    var frameSize by mutableStateOf<Pair<Int, Int>?>(null); private set
    var calibration by mutableStateOf<Calibration?>(null); private set
    var calibrationSaved by mutableStateOf(false); private set
    var calibrationScore by mutableStateOf<Double?>(null); private set
    var calibrating by mutableStateOf(false); private set
    @Volatile private var detector: DartDetector? = null
    @Volatile private var detecting = false
    @Volatile private var wantPreview = false
    @Volatile private var resetRequested = false
    @Volatile private var lastFrame: Frame? = null
    @Volatile private var quietUntil = 0L
    private var lastPreview = 0L
    private var warmupSince = 0L
    private var lastDiag = 0L
    /** Messwerte für die Fehlersuche, im Spielmenü sichtbar. */
    var diagnosis by mutableStateOf("Noch kein Kamerabild"); private set

    fun startCamera(o: LifecycleOwner) {
        if (cameraRunning) return
        cameraRunning = true
        camera.start(o, prefs.getString("lens", null), prefs.getFloat("zoom", 1f))
    }
    fun stopCamera() { if (cameraRunning) { cameraRunning = false; camera.stop(); frameSize = null } }

    private fun calKey(w: Int, h: Int) = "cal|${camera.lensId}|${"%.2f".format(java.util.Locale.US, camera.zoom)}|$w|$h"

    private fun loadCalibration() {
        val (w, h) = frameSize ?: return
        val c = prefs.getString(calKey(w, h), null)?.let(Calibration::decode)?.takeIf { it.isValid }
        calibration = c; calibrationSaved = c != null; calibrationScore = null
        detector = c?.let { DartDetector(it) }
        publishCamera()
    }

    /** Läuft im Kamerathread. */
    private fun onFrame(f: Frame, t: Long) {
        lastFrame = f
        if (frameSize != f.width to f.height) main.post { if (frameSize != f.width to f.height) { frameSize = f.width to f.height; loadCalibration() } }
        if (wantPreview && t - lastPreview > 120) {
            lastPreview = t
            val step = 2
            val b = Bitmap.createBitmap(f.toArgb(step), f.width / step, f.height / step, Bitmap.Config.ARGB_8888)
            main.post { preview = b }
        }
        val d = detector ?: return
        if (!detecting) return
        if (resetRequested) { resetRequested = false; d.reset() }
        if (t < quietUntil) { warmupSince = t; return }
        val t0 = System.nanoTime()
        val e = try { d.process(f, t) } catch (x: Exception) {
            android.util.Log.e("DartCam", "Bildauswertung", x)
            main.post { diagnosis = "Fehler in der Bildauswertung: $x"; notice = "Fehler in der Bildauswertung. Details stehen im Menü unter Diagnose." }
            return
        }
        val s = d.state
        if (s != VisionState.WARMUP) warmupSince = 0L
        else if (warmupSince in 1..(t - 10_000)) {
            warmupSince = t + 20_000
            main.post { if (visionState == VisionState.WARMUP) notice = "Das Kamerabild kommt nicht zur Ruhe. Steht das Stativ fest und bewegt sich nichts vor dem Board?" }
        }
        if (t - lastDiag > 1000) {
            lastDiag = t
            val txt = "Bild ${f.width}×${f.height}, Bewegung ${d.motionNow} (Grenze ${d.motionLimit}), Änderung ${d.lastDiff?.area ?: 0}, Darts im Board ${d.dartsInBoard}, Rechenzeit ${(System.nanoTime() - t0) / 1_000_000} ms, Zustand $s"
            main.post { diagnosis = txt }
        }
        main.post {
            if (visionState != s) { visionState = s; publishCamera() }
            if (e != null) onVision(e)
        }
    }

    fun selectLens(id: String) { camera.selectLens(id); prefs.edit().putString("lens", id).putFloat("zoom", 1f).apply(); loadCalibration() }
    fun selectZoom(z: Float) { camera.setZoom(z); prefs.edit().putFloat("zoom", camera.zoom).apply(); loadCalibration() }

    fun moveCalPoint(i: Int, p: Pt) {
        val c = calibration ?: return
        calibration = c.copy(points = c.points.mapIndexed { k, o -> if (k == i) p else o }); calibrationSaved = false; calibrationScore = null
    }
    fun manualCalibration() { val (w, h) = frameSize ?: return; if (calibration == null) calibration = Calibration.default(w, h); calibrationSaved = false }

    /** Board suchen; mit [fromCurrent] nur die gesetzten Punkte verfeinern. */
    fun autoCalibrate(fromCurrent: Boolean) {
        val f = lastFrame ?: return
        if (calibrating) return
        calibrating = true
        val start = calibration
        kotlin.concurrent.thread {
            val r = runCatching { if (fromCurrent && start != null) AutoCalibrator.refine(f, start) else AutoCalibrator.detect(f) }.getOrNull()
            main.post {
                calibrating = false
                if (r != null && r.score >= AutoCalibrator.GOOD) { calibration = r.calibration; calibrationScore = r.score; calibrationSaved = false; notice = null }
                else { if (calibration == null) manualCalibration(); notice = "Board nicht sicher erkannt. Ziehe die vier Punkte auf die Drahtkreuzungen und tippe dann auf „Verfeinern“." }
            }
        }
    }

    fun saveCalibration() {
        val c = calibration ?: return
        if (!c.isValid) { notice = "Die Punkte liegen nicht richtig. Reihenfolge im Uhrzeigersinn: 20|1, 6|10, 3|19, 11|14."; return }
        prefs.edit().putString(calKey(c.width, c.height), c.encode()).apply()
        calibrationSaved = true; detector = DartDetector(c); publishCamera()
        go(if (role == Role.CLIENT) Screen.GAME else Screen.HOME)
    }

    // ---- Navigation ----
    fun go(s: Screen) {
        notice = null
        screen = s
        wantPreview = s == Screen.CALIBRATE
        val was = detecting
        detecting = s == Screen.GAME
        camera.busy = detecting || wantPreview
        if (detecting && !was) resetBoard(false)
        if (s != Screen.LINK) discovery.stopSearch()
        if (s == Screen.HOME) caller.stop()
    }

    fun dismissNotice() { notice = null }

    /** Kamera neu einmessen; das Board muss dabei leer sein. */
    fun resetBoard(alsoRemote: Boolean = true) {
        camera.relock()
        quietUntil = System.nanoTime() / 1_000_000 + CameraEngine.LOCK_MS + 400
        resetRequested = true; visionState = VisionState.WARMUP
        hub.clear()
        if (alsoRemote && role == Role.HOST) host?.send(LinkMsg.ResetBoard)
    }

    // ---- Spiel ----
    val resumable: Boolean get() = match?.let { it.events.isNotEmpty() && it.state.outcome != Outcome.MATCH } == true || (match == null && prefs.contains("match"))

    fun startGame() {
        if (seats.isEmpty()) { notice = "Wähle zuerst, wer spielt."; return }
        val c = config.copy(players = seats.map { it.name })
        config = c
        matchId = "${System.currentTimeMillis()}-${newId()}"; matchProfiles = seats.map { it.profile }
        prefs.edit().putString("config", c.encode()).putString("matchId", matchId).putString("matchProfiles", matchProfiles.joinToString(",") { it ?: "" }).apply()
        match = Match(c); publish()
        caller.say(listOf("gameon"), true)
        go(Screen.GAME); if (role == Role.HOST) host?.send(LinkMsg.ResetBoard)
    }

    fun resumeGame() {
        if (match == null) {
            matchId = prefs.getString("matchId", null) ?: "${System.currentTimeMillis()}-${newId()}"
            matchProfiles = prefs.getString("matchProfiles", "")!!.split(",").map { it.ifEmpty { null } }
        }
        if (match == null) match = prefs.getString("match", null)?.let { runCatching { Match.decode(it) }.getOrNull() } ?: return startGame()
        publish(); go(Screen.GAME)
    }

    private fun publish() {
        val m = match ?: return
        game = m.state
        val e = m.encode()
        prefs.edit().apply { if (m.state.outcome == Outcome.MATCH) remove("match") else putString("match", e) }.apply()
        if (role == Role.HOST) host?.send(LinkMsg.State(e, remotePlayer))
        record(m)
    }

    // ---- Profile und Statistik ----
    private val store = ProfileStore(app.filesDir)
    var book by mutableStateOf(store.load()); private set
    var seats by mutableStateOf(loadSeats()); private set
    var openProfile by mutableStateOf<String?>(null); private set
    private var matchId = ""
    private var matchProfiles: List<String?> = emptyList()

    init { if (store.damaged) notice = "Die gespeicherten Profile waren nicht lesbar. Eine Kopie wurde aufgehoben, bitte lege die Profile neu an." }

    private fun newId() = java.util.UUID.randomUUID().toString().take(8)
    private fun change(b: Book) { book = b; store.save(b) }

    private fun loadSeats(): List<Seat> {
        val raw = prefs.getString("seats", null)
        if (raw != null) return runCatching {
            val a = org.json.JSONArray(raw)
            (0 until a.length()).map { val o = a.getJSONObject(it); Seat(o.optString("p").ifEmpty { null }, o.getString("n")) }.filter { s -> s.profile == null || book.profiles.any { it.id == s.profile } }.take(Stats.MAX_PLAYERS)
        }.getOrDefault(emptyList())
        // Erster Start von 1.5: selbst eingetragene Namen aus der alten Version werden zu Profilen
        val names = config.players.mapNotNull(Stats::cleanName).distinctBy { it.lowercase() }
        val out = names.map { n -> if (Regex("Spieler \\d+").matches(n)) Seat(null, n) else Profile(newId(), n).let { p -> change(book.copy(profiles = book.profiles + p)); Seat(p.id, n) } }
        return out.also(::saveSeats)
    }

    private fun saveSeats(l: List<Seat>) = prefs.edit().putString("seats", org.json.JSONArray(l.map { org.json.JSONObject().put("p", it.profile ?: "").put("n", it.name) }).toString()).apply()
    private fun updateSeats(l: List<Seat>) { seats = l; saveSeats(l) }

    /** Spieler an- oder abwählen; die Reihenfolge des Antippens ist die Wurfreihenfolge. */
    fun toggleSeat(p: Profile) {
        if (seats.any { it.profile == p.id }) updateSeats(seats.filter { it.profile != p.id })
        else if (seats.size < Stats.MAX_PLAYERS) updateSeats(seats + Seat(p.id, p.name)) else notice = "Höchstens ${Stats.MAX_PLAYERS} Spieler. Tippe zuerst einen anderen ab."
    }
    fun addGuest() {
        if (seats.size >= Stats.MAX_PLAYERS) { notice = "Höchstens ${Stats.MAX_PLAYERS} Spieler. Tippe zuerst einen anderen ab."; return }
        updateSeats(seats + Seat(null, (1..9).map { "Gast $it" }.first { n -> seats.none { it.name == n } }))
    }
    fun removeSeat(s: Seat) = updateSeats(seats - s)

    /** Legt ein Profil an und wählt es, falls Platz ist, gleich aus. Liefert eine Meldung, wenn es nicht geht. */
    fun addProfile(input: String): String? {
        val n = Stats.cleanName(input) ?: return "Bitte einen Namen eingeben."
        if (book.profiles.size >= Stats.MAX_PROFILES) return "Es sind schon ${Stats.MAX_PROFILES} Profile angelegt. Lösche zuerst eines."
        if (nameTaken(n, null)) return "Diesen Namen gibt es schon."
        val p = Profile(newId(), n); change(book.copy(profiles = book.profiles + p))
        if (seats.size < Stats.MAX_PLAYERS) updateSeats(seats + Seat(p.id, n))
        return null
    }
    fun renameProfile(id: String, input: String): String? {
        val n = Stats.cleanName(input) ?: return "Bitte einen Namen eingeben."
        if (nameTaken(n, id)) return "Diesen Namen gibt es schon."
        change(book.copy(profiles = book.profiles.map { if (it.id == id) it.copy(name = n) else it }))
        updateSeats(seats.map { if (it.profile == id) it.copy(name = n) else it })
        return null
    }
    private fun nameTaken(n: String, except: String?) = book.profiles.any { it.id != except && it.name.equals(n, true) } || seats.any { it.profile == null && it.name.equals(n, true) }

    /** Löscht das Profil. Die Spiele bleiben für die Mitspieler im Verlauf. */
    fun deleteProfile(id: String) {
        change(book.copy(profiles = book.profiles.filter { it.id != id }))
        updateSeats(seats.filter { it.profile != id })
        go(Screen.PROFILES)
    }
    fun showProfile(id: String) { go(Screen.PROFILE); openProfile = id }

    /** Beendetes Match eintragen; wird der letzte Dart zurückgenommen, auch wieder austragen. */
    private fun record(m: Match) {
        if (matchId.isEmpty()) return
        val r = Stats.record(m, matchId, matchId.substringBefore('-').toLongOrNull() ?: System.currentTimeMillis(), matchProfiles)
        val old = book.matches.lastOrNull { it.id == matchId }
        if (r != old) change(book.copy(matches = (book.matches.filter { it.id != matchId } + listOfNotNull(r)).takeLast(ProfileStore.MAX_MATCHES)))
    }

    private fun play(t: Throw) {
        val m = match ?: return
        val old = m.state
        m.add(GameEvent.Dart(t)); notice = null; publish()
        caller.say(CallerLogic.onDart(old, m.state, everyDart), true)
    }

    fun next() {
        if (role == Role.CLIENT) { client?.send(LinkMsg.Command("next")); return }
        val m = match ?: return
        if (m.state.outcome == Outcome.MATCH) return
        hub.clear()
        m.add(GameEvent.Next); notice = null; publish()
        if (m.state.outcome == Outcome.MATCH) caller.say(listOf("match"), true) else caller.say(CallerLogic.onTurn(m.state))
    }

    fun undo() {
        if (role == Role.CLIENT) { client?.send(LinkMsg.Command("undo")); return }
        if (match?.undo() == true) { notice = null; caller.stop(); publish() }
    }

    /** Dart in Fach [i] der Aufnahme ändern oder, wenn das Fach leer ist, von Hand eintragen. */
    fun setDart(i: Int, s: Segment) {
        if (role == Role.CLIENT) { client?.send(LinkMsg.Command("set:$i:${s.code}")); return }
        val m = match ?: return
        if (i < m.state.visit.size) { m.correct(i, s); notice = null; publish() }
        else if (!m.state.visitDone) play(Throw(s))
    }

    private fun onVision(e: VisionEvent) {
        if (role == Role.CLIENT) {
            client?.send(when (e) { is VisionEvent.Dart -> LinkMsg.Dart(e.tip); is VisionEvent.Takeout -> LinkMsg.Takeout(e.byHand) })
            return
        }
        hub.active[0] = true
        when (e) { is VisionEvent.Dart -> hub.dart(0, e.tip, now()); is VisionEvent.Takeout -> hub.takeout(e.byHand, now()) }
    }

    private fun now() = SystemClock.elapsedRealtime()

    private val hub: CameraHub = CameraHub(
        onDart = { tip, _ ->
            val s = match?.state
            if (screen == Screen.GAME && s != null && !s.visitDone) play(Throw(Board.segmentAt(tip.pos), tip.pos, tip.confidence))
        },
        onTakeout = { byHand ->
            val s = match?.state
            if (screen == Screen.GAME && s != null && s.visit.isNotEmpty() && s.outcome != Outcome.MATCH) {
                if (s.visitDone || byHand) next() else notice = "Dart herausgefallen? Ein gefallener Dart zählt 0 – bei Bedarf antippen und korrigieren."
            }
        })

    private val ticker = object : Runnable { override fun run() { hub.tick(now()); main.postDelayed(this, 100) } }
    init { main.post(ticker) }

    // ---- Zweites Handy ----
    val discovery = Discovery(app)
    private var host: LinkHost? = null
    private var client: LinkClient? = null
    var code by mutableStateOf(""); private set
    var hostPort by mutableIntStateOf(0); private set
    var remoteName by mutableStateOf<String?>(null); private set
    var remoteCamera by mutableStateOf<LinkMsg.Camera?>(null); private set
    var clientStatus by mutableStateOf<LinkClient.Status?>(null); private set
    var foundHosts by mutableStateOf<List<FoundHost>>(emptyList()); private set
    /** Jedes Handy zeigt nur einen Spieler; sonst beide das Versus-Board. */
    var split by mutableStateOf(prefs.getBoolean("split", true)); private set
    /** false: dieses Handy zeigt Spieler 2, das zweite Spieler 1. */
    var swapped by mutableStateOf(prefs.getBoolean("swapped", false)); private set
    private var clientShow by mutableIntStateOf(-1)

    private val remotePlayer: Int get() = if (!split || (match?.config?.players?.size ?: seats.size) != 2) -1 else if (swapped) 1 else 0

    /** Spieler, den dieses Handy groß zeigt; null = beide. */
    val shownPlayer: Int?
        get() = when (role) {
            Role.CLIENT -> clientShow.takeIf { it >= 0 }
            Role.HOST -> if (remoteName == null || remotePlayer < 0) null else 1 - remotePlayer
            Role.SOLO -> null
        }

    fun changeSplit(v: Boolean) { split = v; prefs.edit().putBoolean("split", v).apply(); publish() }
    fun changeSwapped(v: Boolean) { swapped = v; prefs.edit().putBoolean("swapped", v).apply(); publish() }

    fun startHost() {
        stopLink()
        code = "%06d".format(java.security.SecureRandom().nextInt(1_000_000))
        val h = LinkHost(code, { m -> main.post { onRemote(m) } }, { n -> main.post {
            remoteName = n; if (n == null) { remoteCamera = null; hub.active[1] = false } else publish()
        } })
        try { h.start(); host = h; hostPort = h.port; role = Role.HOST; discovery.announce(h.port) }
        catch (e: Exception) { notice = "Verbindung konnte nicht geöffnet werden: ${e.message}" }
    }

    /** Korrektur vom zweiten Handy, z. B. "set:1:T20". Unbekanntes wird verworfen. */
    private fun remoteCorrection(cmd: String) {
        val p = cmd.split(":")
        if (p.size != 3 || p[0] != "set") return
        val i = p[1].toIntOrNull()?.takeIf { it in 0..2 } ?: return
        setDart(i, runCatching { Segment.parse(p[2]) }.getOrNull() ?: return)
    }

    private fun onRemote(m: LinkMsg) {
        when (m) {
            is LinkMsg.Dart -> { hub.active[1] = true; hub.dart(1, m.tip, now()) }
            is LinkMsg.Takeout -> hub.takeout(m.byHand, now())
            is LinkMsg.Camera -> { remoteCamera = m; hub.active[1] = m.calibrated && m.state != VisionState.WARMUP }
            is LinkMsg.Command -> when (m.name) { "next" -> next(); "undo" -> undo(); else -> remoteCorrection(m.name) }
            else -> {}
        }
    }

    fun searchHosts() { foundHosts = emptyList(); discovery.search { h -> foundHosts = foundHosts.filter { it.address != h.address } + h } }

    fun connect(address: String, port: Int, code: String) {
        stopLink()
        role = Role.CLIENT
        val c = LinkClient(address, port, code, Build.MODEL ?: "Handy 2", { m -> main.post { onHost(m) } }, { s -> main.post {
            clientStatus = s
            if (s == LinkClient.Status.CONNECTED) { publishCamera(); if (screen == Screen.LINK) go(if (calibrationSaved) Screen.GAME else Screen.CALIBRATE) }
            if (s == LinkClient.Status.WRONG_CODE) { client = null; role = Role.SOLO }
        } })
        client = c; c.start()
    }

    private fun onHost(m: LinkMsg) {
        when (m) {
            is LinkMsg.State -> { clientShow = m.showPlayer; game = m.match?.let { runCatching { Match.decode(it).state }.getOrNull() } }
            LinkMsg.ResetBoard -> resetBoard(false)
            else -> {}
        }
    }

    private fun publishCamera() {
        hub.active[0] = calibrationSaved && cameraRunning && visionState != VisionState.WARMUP
        if (role == Role.CLIENT) client?.send(LinkMsg.Camera(calibrationSaved, visionState))
    }

    fun stopLink() {
        host?.stop(); client?.stop(); host = null; client = null; discovery.stop()
        if (role == Role.CLIENT) game = match?.state
        role = Role.SOLO; remoteName = null; remoteCamera = null; clientStatus = null; hub.active[1] = false
    }

    // ---- Updates ----
    val updater = Updater(app)
    var update by mutableStateOf<Release?>(null); private set
    var updateText by mutableStateOf<String?>(null); private set
    var updateBusy by mutableStateOf(false); private set
    var autoUpdate by mutableStateOf(prefs.getBoolean("autoUpdate", true)); private set

    fun changeAutoUpdate(v: Boolean) { autoUpdate = v; prefs.edit().putBoolean("autoUpdate", v).apply() }

    /** Höchstens einmal am Tag still nachsehen; geladen und installiert wird nur auf Knopfdruck. */
    fun autoCheck() {
        val now = System.currentTimeMillis()
        if (!autoUpdate || !updater.configured || now - prefs.getLong("updateChecked", 0) in 0..86_400_000L) return
        checkUpdate(true)
    }

    fun checkUpdate(silent: Boolean = false) {
        if (updateBusy) return
        updateBusy = true; if (!silent) updateText = "Suche nach Updates …"
        kotlin.concurrent.thread {
            val r = runCatching { updater.check() }
            main.post {
                updateBusy = false
                r.onSuccess { update = it; prefs.edit().putLong("updateChecked", System.currentTimeMillis()).apply(); updateText = if (it == null) "Du hast die neueste Version." else null }
                    .onFailure { if (!silent) updateText = updateError(it) }
            }
        }
    }

    private fun updateError(e: Throwable) = if (e is UpdateException) e.message else "Keine Verbindung zu GitHub. Bitte Internetverbindung prüfen."

    fun installUpdate() {
        val r = update ?: return
        if (updateBusy) return
        updateBusy = true; updateText = "Lade Version ${r.version} …"
        kotlin.concurrent.thread {
            val f = runCatching { updater.download(r) { p -> main.post { updateText = "Lade Version ${r.version} … $p %" } } }
            main.post {
                f.onSuccess { apk ->
                    updateText = "Geprüft. Bitte die Installation bestätigen."
                    runCatching { updater.install(apk) { msg -> updateBusy = false; updateText = msg; updater.cleanUp() } }
                        .onFailure { updateBusy = false; updateText = (it as? UpdateException)?.message ?: "Android hat die Installation nicht angenommen." }
                }.onFailure { updateBusy = false; updateText = updateError(it) }
            }
        }
    }

    // ---- Caller ----
    val caller = CallerPlayer(app)
    var callerSource by mutableStateOf(runCatching { CallerSource.valueOf(prefs.getString("caller", "ENGLISH")!!) }.getOrDefault(CallerSource.ENGLISH)); private set
    var everyDart by mutableStateOf(prefs.getBoolean("everyDart", false)); private set
    var folderInfo by mutableStateOf<String?>(null); private set
    var folderUri by mutableStateOf(prefs.getString("folder", null)?.let(Uri::parse)); private set

    var volume by mutableIntStateOf(prefs.getInt("volume", 100)); private set
    fun changeVolume(v: Int) { volume = v; caller.volume = v; prefs.edit().putInt("volume", v).apply() }
    fun testVolume() = caller.say(listOf("180"), true)

    init { caller.volume = volume; caller.source = callerSource; folderUri?.let(::readFolder) }

    fun changeCaller(s: CallerSource) { callerSource = s; caller.source = s; prefs.edit().putString("caller", s.name).apply(); if (s != CallerSource.OFF) caller.say(listOf("180"), true) else caller.stop() }
    fun changeEveryDart(v: Boolean) { everyDart = v; prefs.edit().putBoolean("everyDart", v).apply() }

    fun chooseFolder(u: Uri) {
        runCatching { app.contentResolver.takePersistableUriPermission(u, CallerPlayer.FLAGS) }
        folderUri = u; prefs.edit().putString("folder", u.toString()).apply()
        callerSource = CallerSource.FOLDER; caller.source = CallerSource.FOLDER; prefs.edit().putString("caller", "FOLDER").apply()
        readFolder(u)
    }

    fun readFolder(u: Uri) {
        folderInfo = "Ordner wird gelesen …"
        caller.loadFolder(u) { n -> folderInfo = if (n < 0) "Ordner nicht lesbar. Bitte neu wählen." else "$n von ${CallerLogic.NAMES.size} Ansagen gefunden. Fehlende spricht der Beispiel-Caller." }
    }

    fun copyExample(s: CallerSource) {
        val u = folderUri ?: return
        folderInfo = "Beispiel wird kopiert …"
        caller.copyExample(u, s) { n -> if (n < 0) folderInfo = "Kopieren fehlgeschlagen. Bitte Ordner neu wählen." else readFolder(u) }
    }
}
