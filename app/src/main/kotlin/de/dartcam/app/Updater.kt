package de.dartcam.app

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.content.pm.PackageInfoCompat
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

/** Eine auf GitHub veröffentlichte Version. */
data class Release(val version: String, val notes: String, val url: String, val size: Long, val sha256: String)

class UpdateException(message: String) : Exception(message)

/**
 * Holt neue Versionen ausschließlich aus den Releases des eigenen GitHub-Repos.
 *
 * Die App führt dabei nie selbst fremden Code aus. Sie lädt eine APK in ihren privaten Speicher, prüft sie
 * und übergibt sie dem Paketinstaller von Android, der den Nutzer fragt. Geprüft wird:
 *  1. nur HTTPS, nur GitHub-Adressen, auch bei Weiterleitungen
 *  2. Größe und SHA-256-Prüfsumme wie von GitHub angegeben
 *  3. gleiche App-Kennung, höhere Versionsnummer, nicht debugfähig
 *  4. gleicher Signaturschlüssel wie die installierte App (prüft Android bei der Installation noch einmal)
 */
class Updater(private val context: Context, private val repo: String = BuildConfig.UPDATE_REPO) {
    val configured get() = REPO.matches(repo)
    val page get() = "https://github.com/$repo/releases"

    /** Neueste Version oder null, wenn die installierte aktuell ist. Netzwerk: nicht im Hauptthread aufrufen. */
    fun check(current: String = BuildConfig.VERSION_NAME): Release? {
        if (!configured) throw UpdateException("In dieser Version ist keine Update-Quelle hinterlegt.")
        val c = open("https://api.github.com/repos/$repo/releases/latest", "application/vnd.github+json")
        try {
            when (c.responseCode) {
                200 -> {}
                404 -> throw UpdateException("Es ist noch keine Version veröffentlicht.")
                403, 429 -> throw UpdateException("GitHub nimmt gerade keine Anfragen mehr an. Bitte in einer Stunde noch einmal versuchen.")
                else -> throw UpdateException("GitHub antwortet nicht wie erwartet (Fehler ${c.responseCode}).")
            }
            return parse(String(c.inputStream.use { readLimited(it, MAX_JSON) }, Charsets.UTF_8), current, repo)
        } finally { c.disconnect() }
    }

    fun download(r: Release, progress: (Int) -> Unit): File {
        val dir = File(context.cacheDir, "update").apply { deleteRecursively(); mkdirs() }
        val f = File(dir, "DartCam.apk")
        val c = open(r.url, "application/octet-stream")
        try {
            if (c.responseCode != 200) throw UpdateException("Download fehlgeschlagen (Fehler ${c.responseCode}).")
            val md = MessageDigest.getInstance("SHA-256"); var n = 0L; var last = -1
            c.inputStream.use { i -> f.outputStream().use { o ->
                val b = ByteArray(64 * 1024)
                while (true) {
                    val k = i.read(b); if (k < 0) break
                    n += k; if (n > r.size) throw UpdateException("Der Download ist größer als angekündigt und wurde abgebrochen.")
                    o.write(b, 0, k); md.update(b, 0, k)
                    val p = (n * 100 / r.size).toInt(); if (p != last) { last = p; progress(p) }
                }
            } }
            if (n != r.size || hex(md.digest()) != r.sha256) throw UpdateException("Der Download ist beschädigt oder verändert. Er wurde gelöscht.")
            verify(f)
            return f
        } catch (e: Exception) { dir.deleteRecursively(); throw e } finally { c.disconnect() }
    }

    /** Wirft, wenn die APK nicht genau unsere App in neuerer Version ist. */
    fun verify(apk: File) {
        val pm = context.packageManager
        val flag = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
        val new = pm.getPackageArchiveInfo(apk.path, flag) ?: throw UpdateException("Die geladene Datei ist keine gültige App.")
        val own = pm.getPackageInfo(context.packageName, flag)
        if (new.packageName != context.packageName) throw UpdateException("Die geladene Datei ist eine andere App.")
        if (PackageInfoCompat.getLongVersionCode(new) <= PackageInfoCompat.getLongVersionCode(own)) throw UpdateException("Die geladene Version ist nicht neuer.")
        val a = certs(own); val b = certs(new)
        if (a.isEmpty() || a != b) throw UpdateException("Die Signatur stimmt nicht. Das Update stammt nicht vom selben Herausgeber und wird nicht installiert.")
    }

    private fun certs(p: PackageInfo): Set<String> {
        val s = if (Build.VERSION.SDK_INT >= 28) p.signingInfo?.apkContentsSigners else @Suppress("DEPRECATION") p.signatures
        return s.orEmpty().map { hex(MessageDigest.getInstance("SHA-256").digest(it.toByteArray())) }.toSet()
    }

    val mayInstall get() = context.packageManager.canRequestPackageInstalls()

    /** Übergibt die geprüfte APK an Android. Der Nutzer muss dort noch bestätigen. */
    fun install(apk: File, onResult: (String?) -> Unit) {
        verify(apk)     // direkt vor der Übergabe noch einmal
        val inst = context.packageManager.packageInstaller
        val action = "${context.packageName}.UPDATE_STATUS"
        val rec = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                    PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                        val ask = IntentCompat.getParcelableExtra(i, Intent.EXTRA_INTENT, Intent::class.java)
                        if (ask != null) context.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) else onResult("Android konnte die Installation nicht starten.")
                        return
                    }
                    PackageInstaller.STATUS_SUCCESS -> onResult(null)
                    PackageInstaller.STATUS_FAILURE_ABORTED -> onResult("Installation abgebrochen.")
                    else -> onResult("Installation fehlgeschlagen: ${i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "unbekannter Grund"}")
                }
                runCatching { context.unregisterReceiver(this) }
            }
        }
        ContextCompat.registerReceiver(context, rec, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
        val p = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply { setAppPackageName(context.packageName); setSize(apk.length()) }
        val id = inst.createSession(p)
        try {
            inst.openSession(id).use { s ->
                s.openWrite("DartCam", 0, apk.length()).use { o -> apk.inputStream().use { it.copyTo(o) }; s.fsync(o) }
                // Android trägt das Ergebnis in den Intent ein, darum veränderbar – aber fest an diese App gebunden
                val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                s.commit(PendingIntent.getBroadcast(context, id, Intent(action).setPackage(context.packageName), PendingIntent.FLAG_UPDATE_CURRENT or mutable).intentSender)
            }
        } catch (e: Exception) { runCatching { inst.abandonSession(id) }; runCatching { context.unregisterReceiver(rec) }; throw e }
    }

    fun cleanUp() { File(context.cacheDir, "update").deleteRecursively() }

    private fun open(start: String, accept: String): HttpsURLConnection {
        var u = start
        repeat(5) {
            val c = URL(allowed(u)).openConnection() as HttpsURLConnection
            c.instanceFollowRedirects = false; c.connectTimeout = 10_000; c.readTimeout = 20_000
            c.setRequestProperty("Accept", accept); c.setRequestProperty("User-Agent", "DartCam")
            if (c.responseCode !in setOf(301, 302, 303, 307, 308)) return c
            u = URL(URL(u), c.getHeaderField("Location") ?: throw IOException("Weiterleitung ohne Ziel")).toString()
            c.disconnect()
        }
        throw UpdateException("Zu viele Weiterleitungen.")
    }

    companion object {
        private val REPO = Regex("[A-Za-z0-9][A-Za-z0-9-]{0,38}/[A-Za-z0-9._-]{1,100}")
        private val HOSTS = setOf("api.github.com", "github.com", "objects.githubusercontent.com", "release-assets.githubusercontent.com")
        const val MAX_JSON = 1_000_000
        const val MAX_APK = 100_000_000L

        /** Nur verschlüsselte GitHub-Adressen. */
        fun allowed(u: String): String {
            val x = URL(u)
            if (x.protocol != "https" || x.host.lowercase() !in HOSTS || x.port !in setOf(-1, 443) || x.userInfo != null) throw UpdateException("Unerlaubte Download-Adresse blockiert.")
            return u
        }

        fun parse(json: String, current: String, repo: String): Release? {
            try {
                val o = JSONObject(json)
                if (o.optBoolean("draft") || o.optBoolean("prerelease")) return null
                val v = o.getString("tag_name").removePrefix("v")
                if (!newer(v, current)) return null
                val l = o.getJSONArray("assets")
                val a = (0 until l.length()).map(l::getJSONObject).firstOrNull { it.getString("name") == "DartCam.apk" } ?: throw UpdateException("Zu Version $v fehlt die App-Datei.")
                val url = allowed(a.getString("browser_download_url"))
                if (!url.startsWith("https://github.com/$repo/releases/download/", true)) throw UpdateException("Unerlaubte Download-Adresse blockiert.")
                val size = a.getLong("size"); val sha = a.optString("digest").removePrefix("sha256:").lowercase()
                if (size !in 1..MAX_APK) throw UpdateException("Die App-Datei hat eine unzulässige Größe.")
                if (!sha.matches(Regex("[0-9a-f]{64}"))) throw UpdateException("Zu Version $v fehlt die Prüfsumme.")
                return Release(v, o.optString("body").takeIf { it != "null" }.orEmpty().take(2000), url, size, sha)
            } catch (e: org.json.JSONException) { throw UpdateException("Die Antwort von GitHub ist nicht lesbar.") }
        }

        /** Vergleicht Versionen wie 1.10 und 1.9; alles andere gilt nicht als neuer. */
        fun newer(a: String, b: String): Boolean {
            val f = Regex("\\d{1,5}(\\.\\d{1,5}){0,3}")
            if (!f.matches(a) || !f.matches(b)) return false
            val x = a.split(".").map(String::toInt); val y = b.split(".").map(String::toInt)
            for (i in 0 until maxOf(x.size, y.size)) { val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }; if (d != 0) return d > 0 }
            return false
        }

        fun readLimited(i: InputStream, max: Int): ByteArray {
            val o = ByteArrayOutputStream(); val b = ByteArray(16 * 1024)
            while (true) { val n = i.read(b); if (n < 0) return o.toByteArray(); if (o.size() + n > max) throw UpdateException("Die Antwort ist zu groß."); o.write(b, 0, n) }
        }

        fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    }
}
