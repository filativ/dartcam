package de.dartcam.app

import android.content.pm.PackageManager
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class UpdateSecurityTest {
    private val repo = "freund/dartcam"; private val sha = "a".repeat(64)
    private fun json(tag: String = "v1.4", url: String = "https://github.com/$repo/releases/download/v1.4/DartCam.apk", size: Long = 12_000_000L, digest: String = "sha256:$sha", name: String = "DartCam.apk"): String {
        val asset = org.json.JSONObject().put("name", name).put("size", size).put("browser_download_url", url)
        if (digest.isNotEmpty()) asset.put("digest", digest)
        return org.json.JSONObject().put("tag_name", tag).put("body", "Neu").put("draft", false).put("prerelease", false).put("assets", org.json.JSONArray().put(asset)).toString()
    }
    private fun fails(j: String) { assertThrows(UpdateException::class.java) { Updater.parse(j, "1.3", repo) } }

    @Test fun findsNewVersion() { assertEquals(Release("1.4", "Neu", "https://github.com/$repo/releases/download/v1.4/DartCam.apk", 12_000_000, sha), Updater.parse(json(), "1.3", repo)) }

    @Test fun ignoresOldOrOddVersions() {
        for (t in listOf("v1.3", "v1.2", "v0.9", "beta", "v1.4-rc1", "v99999999999", "")) assertNull(t, Updater.parse(json(t), "1.3", repo))
        assertTrue(Updater.newer("1.10", "1.9")); assertFalse(Updater.newer("1.3.0", "1.3")); assertTrue(Updater.newer("2", "1.9.9"))
    }

    @Test fun rejectsForeignSources() {
        for (u in listOf("http://github.com/$repo/releases/download/v1.4/DartCam.apk", "https://evil.example/DartCam.apk", "https://github.com.evil.example/x", "https://github.com/anderer/dartcam/releases/download/v1.4/DartCam.apk",
            "https://github.com@evil.example/x", "https://user@github.com/$repo/releases/download/x", "https://github.com:8443/$repo/releases/download/x", "https://raw.githubusercontent.com/$repo/main/DartCam.apk")) fails(json(url = u))
        fails(json(size = 0L)); fails(json(size = 5_000_000_000L)); fails(json(digest = "")); fails(json(digest = "sha256:123")); fails(json(name = "Andere.apk")); fails("kein json"); fails("{}")
    }

    @Test fun limitsResponseSize() { assertThrows(UpdateException::class.java) { Updater.readLimited(ByteArrayInputStream(ByteArray(2000)), 1000) }; Unit }

    /** Der Rechteumfang darf nicht unbemerkt wachsen. */
    @Test fun permissionsAndExportedParts() {
        val c = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val p = c.packageManager.getPackageInfo(c.packageName, PackageManager.GET_PERMISSIONS or PackageManager.GET_ACTIVITIES or PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS or PackageManager.GET_PROVIDERS)
        assertEquals(setOf("android.permission.CAMERA", "android.permission.INTERNET", "android.permission.REQUEST_INSTALL_PACKAGES", "${c.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"), p.requestedPermissions!!.toSet())
        val parts = ArrayList<android.content.pm.ComponentInfo>()
        p.activities?.let(parts::addAll); p.services?.let(parts::addAll); p.receivers?.let(parts::addAll); p.providers?.let(parts::addAll)
        val open = parts.filter { it.exported }.map { it.name }.filter { !it.startsWith("androidx.activity.") && !it.startsWith("androidx.compose.") && !it.startsWith("androidx.test.") }
        assertEquals(listOf("de.dartcam.app.MainActivity"), open)
    }

    /** Kein Nachladen oder Ausführen von Code, keine Webansicht, keine Shell. */
    @Test fun noDynamicCode() {
        val bad = Regex("Runtime\\.getRuntime|ProcessBuilder|DexClassLoader|PathClassLoader|InMemoryDex|System\\.load|WebView|Class\\.forName|ObjectInputStream|ScriptEngine|loadClass\\(|HostnameVerifier|TrustManager")
        val src = listOf(File("src/main"), File("../core/src/main")).flatMap { it.walkTopDown().filter { f -> f.extension == "kt" } }
        assertTrue(src.size > 10)
        for (f in src) assertNull(f.name, bad.find(f.readText()))
    }
}
