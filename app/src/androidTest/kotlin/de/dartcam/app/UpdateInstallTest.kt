package de.dartcam.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Prüfung auf echtem Android. Testdateien vorher nach /data/local/tmp/dartcam legen:
 * neu.apk (höhere Version, gleicher Schlüssel), fremd.apk (anderer Schlüssel), gleich.apk (gleiche Version).
 */
@RunWith(AndroidJUnit4::class)
class UpdateInstallTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File("/data/local/tmp/dartcam")
    private fun file(n: String): File { val s = File(dir, n); assumeTrue(s.exists()); return File(ctx.cacheDir, n).also { s.copyTo(it, true) } }
    private fun reason(n: String) = assertThrows(UpdateException::class.java) { Updater(ctx).verify(file(n)) }.message!!

    @Test fun a_acceptsOwnNewerVersion() = Updater(ctx).verify(file("neu.apk"))
    @Test fun b_rejectsForeignSignature() = assertTrue(reason("fremd.apk").startsWith("Die Signatur"))
    @Test fun c_rejectsSameVersion() = assertTrue(reason("gleich.apk").contains("nicht neuer"))
    @Test fun d_rejectsGarbage() { val f = File(ctx.cacheDir, "x.apk"); f.writeText("Müll"); assertThrows(UpdateException::class.java) { Updater(ctx).verify(f) } }
}

/** Startet die echte Installation; der Bestätigungsdialog muss von Hand oder per adb bedient werden. */
@RunWith(AndroidJUnit4::class)
class UpdateHandoverManualTest {
    @Test fun handover() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("handover") == "ja")
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val f = File(ctx.cacheDir, "neu.apk"); File("/data/local/tmp/dartcam/neu.apk").copyTo(f, true)
        ctx.startActivity(android.content.Intent(ctx, MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        Thread.sleep(45_000)     // Emulatoren ohne Beschleunigung brauchen lange
        Updater(ctx).install(f) { android.util.Log.i("DartCam", "Ergebnis: $it") }
        Thread.sleep(240_000)
    }
}
