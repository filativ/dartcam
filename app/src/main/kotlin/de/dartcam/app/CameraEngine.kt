package de.dartcam.app

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.util.Size
import android.view.Display
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.*
import androidx.camera.core.*
import androidx.camera.core.resolutionselector.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import de.dartcam.core.Frame
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Eine wählbare Rückkamera. */
data class Lens(val id: String, val label: String)

/** Liefert Kamerabilder als [Frame] auf einem eigenen Thread. */
@OptIn(ExperimentalCamera2Interop::class)
class CameraEngine(private val context: Context, private val onFrame: (Frame, Long) -> Unit, private val onChange: () -> Unit) {
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var provider: ProcessCameraProvider? = null
    private var analysis: ImageAnalysis? = null
    private var camera: Camera? = null
    private var lastFrameAt = 0L
    /** true beim Ausrichten und Spielen; im Menü reicht ein Bild pro Sekunde. */
    @Volatile var busy = false
    private var owner: LifecycleOwner? = null

    var lenses: List<Lens> = emptyList(); private set
    var lensId: String? = null; private set
    var zoom = 1f; private set
    var zoomRange = 1f..1f; private set
    var error: String? = null; private set

    private val displays = context.getSystemService(DisplayManager::class.java)
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayChanged(id: Int) { analysis?.targetRotation = rotation() }
        override fun onDisplayAdded(id: Int) {}
        override fun onDisplayRemoved(id: Int) {}
    }
    private fun rotation() = displays.getDisplay(Display.DEFAULT_DISPLAY).rotation

    fun start(o: LifecycleOwner, wantedLens: String?, wantedZoom: Float) {
        owner = o; lensId = wantedLens; zoom = wantedZoom
        displays.registerDisplayListener(displayListener, main)
        val f = ProcessCameraProvider.getInstance(context)
        f.addListener({
            try { provider = f.get(); listLenses(); bind() } catch (e: Exception) { fail(e) }
        }, ContextCompat.getMainExecutor(context))
    }

    private fun fail(e: Exception) { error = "Kamera nicht verfügbar: ${e.message ?: e.javaClass.simpleName}"; onChange() }

    private fun listLenses() {
        val back = provider!!.availableCameraInfos.filter { it.lensFacing == CameraSelector.LENS_FACING_BACK }.ifEmpty { provider!!.availableCameraInfos }
        lenses = back.mapIndexed { i, info ->
            val c = Camera2CameraInfo.from(info)
            val f = c.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
            val s = c.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
            val mm = if (f != null && s != null) (f * 43.27 / sqrt(s.width * s.width + s.height * s.height)).roundToInt() else null
            val kind = when { mm == null -> "Kamera ${i + 1}"; mm < 20 -> "Ultraweit"; mm < 40 -> "Haupt"; else -> "Tele" }
            Lens(c.cameraId, if (mm != null) "$kind $mm mm" else kind)
        }
        if (lenses.none { it.id == lensId }) lensId = lenses.firstOrNull()?.id
    }

    @SuppressLint("RestrictedApi")
    private fun bind() {
        val p = provider ?: return; val o = owner ?: return
        error = null
        val b = ImageAnalysis.Builder()
            .setResolutionSelector(ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(ResolutionStrategy(Size(1920, 1080), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)).build())
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setTargetRotation(rotation())
        // Auf dem Stativ verschiebt Bildstabilisierung nur das Bild gegen die Ausrichtung.
        Camera2Interop.Extender(b)
            .setCaptureRequestOption(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
            .setCaptureRequestOption(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_OFF)
            // 50-Hz-Netz: weniger Flackern durch LED-Licht
            .setCaptureRequestOption(CaptureRequest.CONTROL_AE_ANTIBANDING_MODE, CaptureRequest.CONTROL_AE_ANTIBANDING_MODE_50HZ)
        val a = b.build()
        a.setAnalyzer(worker) { img ->
            // rund 14 Bilder/s genügen und schonen Akku und Speicher
            val t = System.nanoTime() / 1_000_000
            if (t - lastFrameAt < if (busy) 65 else 1000) { img.close(); return@setAnalyzer }
            lastFrameAt = t
            val f = try { convert(img) } catch (e: Exception) { null } finally { img.close() }
            if (f != null) try { onFrame(f, t) } catch (e: Exception) { android.util.Log.e("DartCam", "Bildauswertung", e) }
        }
        try {
            p.unbindAll()
            val sel = CameraSelector.Builder().addCameraFilter { l -> l.filter { Camera2CameraInfo.from(it).cameraId == lensId }.ifEmpty { l } }.build()
            val cam = p.bindToLifecycle(o, sel, a)
            analysis = a; camera = cam
            cam.cameraInfo.zoomState.value?.let { zoomRange = it.minZoomRatio..it.maxZoomRatio }
            setZoom(zoom)
        } catch (e: Exception) { fail(e) }
        onChange()
    }

    fun selectLens(id: String) { if (id != lensId) { lensId = id; zoom = 1f; bind() } }

    fun setZoom(z: Float) { zoom = z.coerceIn(zoomRange); camera?.cameraControl?.setZoomRatio(zoom); onChange() }

    /** Belichtung, Weißabgleich und Fokus neu einregeln und dann festhalten. */
    fun relock() {
        val c = camera ?: return
        val c2 = Camera2CameraControl.from(c.cameraControl)
        fun opts(lock: Boolean) = CaptureRequestOptions.Builder()
            .setCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK, lock)
            .setCaptureRequestOption(CaptureRequest.CONTROL_AWB_LOCK, lock).build()
        c2.setCaptureRequestOptions(opts(false))
        runCatching {
            val pt = SurfaceOrientedMeteringPointFactory(1f, 1f).createPoint(0.5f, 0.5f)
            c.cameraControl.startFocusAndMetering(FocusMeteringAction.Builder(pt, FocusMeteringAction.FLAG_AF).disableAutoCancel().build())
        }
        main.removeCallbacksAndMessages(LOCK)
        main.postAtTime({ if (camera === c) c2.setCaptureRequestOptions(opts(true)) }, LOCK, android.os.SystemClock.uptimeMillis() + LOCK_MS)
    }

    fun stop() { displays.unregisterDisplayListener(displayListener); main.removeCallbacksAndMessages(LOCK); provider?.unbindAll(); camera = null; analysis = null }

    companion object {
        private val LOCK = Any()
        const val LOCK_MS = 1200L

        private fun convert(i: ImageProxy): Frame {
            val w = i.width and 1.inv(); val h = i.height and 1.inv()
            val (y, u, v) = i.planes
            return Frame(w, h, plane(y.buffer, y.rowStride, y.pixelStride, w, h), plane(u.buffer, u.rowStride, u.pixelStride, w / 2, h / 2),
                plane(v.buffer, v.rowStride, v.pixelStride, w / 2, h / 2), i.imageInfo.rotationDegrees)
        }

        /** Entfernt Zeilen- und Pixelabstände der Kamera-Ebenen. */
        fun plane(b: ByteBuffer, rowStride: Int, pixelStride: Int, w: Int, h: Int): ByteArray {
            val out = ByteArray(w * h)
            if (pixelStride == 1) { for (r in 0 until h) { b.position(r * rowStride); b.get(out, r * w, w) }; return out }
            val row = ByteArray((w - 1) * pixelStride + 1)
            for (r in 0 until h) { b.position(r * rowStride); b.get(row); for (c in 0 until w) out[r * w + c] = row[c * pixelStride] }
            return out
        }
    }
}
