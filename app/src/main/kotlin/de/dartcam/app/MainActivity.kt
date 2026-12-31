package de.dartcam.app

import android.Manifest
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.unit.*
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.currentStateAsState
import de.dartcam.core.*

class MainActivity : ComponentActivity() {
    private val c by lazy { (application as DartApplication).controller }
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> granted = ok; if (ok) c.startCamera(this) }
    private var granted by mutableStateOf(false)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        volumeControlStream = android.media.AudioManager.STREAM_MUSIC
        granted = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (granted) c.startCamera(this) else if (b == null) permission.launch(Manifest.permission.CAMERA)
        if (b == null) c.autoCheck()
        setContent { DartTheme { Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) { App() } } }
    }

    override fun onStart() {
        super.onStart()
        // Nach einer Pause kann das Handy bewegt worden sein: Ausgangsbild neu aufnehmen
        if (c.screen == Screen.GAME) c.resetBoard(false)
        if (!granted && ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) { granted = true; c.startCamera(this) }
    }

    override fun onDestroy() { c.stopCamera(); if (isFinishing) c.stopLink(); super.onDestroy() }

    @Composable private fun App() {
        // Während des Spiels bleibt die Ausrichtung fest, sonst passt die Kalibrierung nicht mehr
        LaunchedEffect(c.screen) { requestedOrientation = if (c.screen == Screen.GAME) ActivityInfo.SCREEN_ORIENTATION_LOCKED else ActivityInfo.SCREEN_ORIENTATION_FULL_USER }
        BackHandler(c.screen != Screen.HOME) { c.go(if (c.screen == Screen.PROFILE) Screen.PROFILES else Screen.HOME) }
        c.cameraRevision
        when (c.screen) {
            Screen.HOME -> HomeScreen(c.book.profiles, c.seats, PlayerActions(c::toggleSeat, c::addGuest, c::removeSeat, c::addProfile), c.config, { c.config = it }, when {
                !granted -> "Kamera-Freigabe fehlt. Antippen, um sie zu erteilen."
                c.camera.error != null -> c.camera.error!!
                c.calibrationSaved -> "Ausgerichtet"
                else -> "Noch nicht ausgerichtet"
            }, granted && c.calibrationSaved, when (c.role) {
                Role.SOLO -> "Nicht verbunden (optional)"
                Role.HOST -> c.remoteName?.let { "Verbunden: $it" } ?: "Warte auf Verbindung, Code ${c.code}"
                Role.CLIENT -> statusText(c.clientStatus)
            }, c.callerSource.title, if (c.update != null) "Version ${c.update!!.version} ist da" else "Version ${BuildConfig.VERSION_NAME}", c.update != null, c.resumable && c.role != Role.CLIENT, c.notice, c::dismissNotice, { s -> if (s == Screen.CALIBRATE && !granted) askCamera() else c.go(s) },
                { if (c.role == Role.CLIENT) c.go(Screen.GAME) else c.startGame() }, c::resumeGame)
            Screen.CALIBRATE -> CalibrateScreen(c.preview, c.calibration, c.calibrationScore, c.calibrationSaved, c.calibrating, c.camera.lenses, c.camera.lensId, c.camera.zoom, c.camera.zoomRange, c.camera.error, c.notice, c::dismissNotice,
                c::selectLens, c::selectZoom, c::moveCalPoint, { c.autoCalibrate(false) }, { c.autoCalibrate(true) }, c::saveCalibration) { c.go(Screen.HOME) }
            Screen.LINK -> LinkScreen(c.role, c.code, c.hostPort, remember(c.role) { Discovery.localAddresses() }, c.remoteName, c.remoteCamera?.calibrated == true, c.clientStatus, c.foundHosts, c.split, c.swapped, c.seats.map { it.name }, c.notice, c::dismissNotice,
                c::startHost, c::searchHosts, c::connect, c::changeSplit, c::changeSwapped, c::stopLink) { c.go(Screen.HOME) }
            Screen.PROFILES -> ProfilesPage(c.book, c.notice, c::dismissNotice, c::addProfile, c::showProfile) { c.go(Screen.HOME) }
            Screen.PROFILE -> c.book.profiles.firstOrNull { it.id == c.openProfile }?.let { p -> ProfilePage(p, c.book.matches, { c.renameProfile(p.id, it) }, { c.deleteProfile(p.id) }) { c.go(Screen.PROFILES) } }
            Screen.UPDATE -> {
                val resumed by androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle.currentStateAsState()
                UpdateScreen(BuildConfig.VERSION_NAME, c.updater.configured, c.update, c.updateText, c.updateBusy, c.autoUpdate, remember(resumed) { c.updater.mayInstall }, c::changeAutoUpdate, { c.checkUpdate() }, c::installUpdate,
                    { startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.fromParts("package", packageName, null))) }) { c.go(Screen.HOME) }
            }
            Screen.CALLER -> CallerScreen(c.callerSource, c.volume, c::changeVolume, c.everyDart, c.folderUri, c.folderInfo, c::changeCaller, c::changeEveryDart, c::chooseFolder, c::copyExample, { c.folderUri?.let(c::readFolder) },
                { c.caller.say(listOf("t20", "180", "gameshot"), true) }) { c.go(Screen.HOME) }
            Screen.GAME -> {
                val s = c.game
                val client = c.role == Role.CLIENT
                val cams = buildList {
                    add(camStatus(if (c.role == Role.SOLO) "Kamera" else "Dieses Handy", c.calibrationSaved, c.visionState))
                    if (client && c.clientStatus != LinkClient.Status.CONNECTED) add(CamStatus("Haupthandy", "nicht erreichbar", false))
                    if (c.role == Role.HOST) add(c.remoteCamera?.takeIf { c.remoteName != null }?.let { camStatus("2. Handy", it.calibrated, it.state) } ?: CamStatus("2. Handy", "nicht verbunden", false))
                }
                if (s == null) Page("2. Kamera", c.notice, c::dismissNotice, { c.go(Screen.HOME) }) {
                    Heading(statusText(c.clientStatus)); Note("Starte das Spiel auf dem Haupthandy.")
                    for (m in cams) Note("${m.label}: ${m.text}", Modifier.padding(top = 12.dp), if (m.ok) C.greenText else C.amber)
                } else GameScreen(s, c.shownPlayer?.takeIf { it < s.players.size }, cams, c.notice, c::dismissNotice,
                    GameActions(c::next, c::undo, c::setDart, { c.resetBoard() }, { c.go(Screen.HOME) }, if (client) null else c::startGame), { c.diagnosis }) { if (!client && c.callerSource != CallerSource.OFF) VolumeControl(c.volume, c::changeVolume, c::testVolume) }
            }
        }
    }

    private fun askCamera() {
        if (shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) || !asked) { asked = true; permission.launch(Manifest.permission.CAMERA) }
        else startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", packageName, null)))
    }
    private var asked = false
}
