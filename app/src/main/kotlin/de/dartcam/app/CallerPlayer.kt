package de.dartcam.app

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.provider.DocumentsContract
import kotlin.concurrent.thread

enum class CallerSource(val title: String, val asset: String) {
    ENGLISH("Beispiel Englisch", "beispiel-englisch"), GERMAN("Beispiel Deutsch", "beispiel-deutsch"),
    FOLDER("Eigener Ordner", "beispiel-englisch"), OFF("Aus", ""),
}

/** Spielt Ansagen nacheinander ab. Fehlt im eigenen Ordner eine Datei, springt das Beispiel ein. */
class CallerPlayer(private val context: Context) {
    var source = CallerSource.ENGLISH
    private var folder: Map<String, Uri> = emptyMap()
    private val queue = ArrayDeque<String>()
    private var player: MediaPlayer? = null
    private var booster: LoudnessEnhancer? = null

    /** Lautstärke in Prozent, 0..200. Über 100 verstärkt Android das Signal zusätzlich (bis +12 dB). */
    var volume = 100
        set(v) { field = v.coerceIn(0, MAX_VOLUME); player?.let(::applyVolume) }

    private fun applyVolume(mp: MediaPlayer) {
        val v = (volume / 100f).coerceAtMost(1f)
        mp.setVolume(v * v, v * v)      // quadratisch: klingt gleichmäßig abgestuft
        val boost = ((volume - 100).coerceAtLeast(0) * BOOST_MB / (MAX_VOLUME - 100))
        // Manche Geräte bieten den Effekt nicht an; dann bleibt es bei 100 %
        runCatching {
            if (boost > 0 && booster == null) booster = LoudnessEnhancer(mp.audioSessionId)
            booster?.setTargetGain(boost); booster?.enabled = boost > 0
        }
    }

    private fun release() { runCatching { booster?.release() }; booster = null; player?.release(); player = null }

    fun say(names: List<String>, interrupt: Boolean = false) {
        if (source == CallerSource.OFF || names.isEmpty()) return
        if (interrupt) stop()
        queue += names
        if (player == null) playNext()
    }

    fun stop() { queue.clear(); release() }

    private fun playNext() {
        release()
        val n = queue.removeFirstOrNull() ?: return
        val mp = MediaPlayer()
        try {
            mp.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            val own = if (source == CallerSource.FOLDER) folder[n] else null
            if (own != null) mp.setDataSource(context, own)
            else context.assets.openFd("${source.asset}/$n.ogg").use { mp.setDataSource(it.fileDescriptor, it.startOffset, it.length) }
            mp.setOnPreparedListener { it.start() }
            mp.setOnCompletionListener { playNext() }
            mp.setOnErrorListener { _, _, _ -> playNext(); true }
            player = mp; applyVolume(mp)
            mp.prepareAsync()
        } catch (e: Exception) { if (player == null) mp.release(); release(); playNext() }
    }

    /** Liest den gewählten Ordner ein; Ergebnis = Anzahl passender Dateien, -1 wenn nicht lesbar. */
    fun loadFolder(tree: Uri, done: (Int) -> Unit) = thread {
        val found = runCatching { list(tree) }.getOrNull()
        context.mainExecutor.execute { folder = found ?: emptyMap(); done(found?.keys?.count { it in de.dartcam.core.CallerLogic.NAMES } ?: -1) }
    }

    private fun list(tree: Uri): Map<String, Uri> {
        val kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val out = HashMap<String, Uri>()
        context.contentResolver.query(kids, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)!!.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1) ?: continue
                if (name.substringAfterLast('.', "").lowercase() in EXT) out[name.substringBeforeLast('.').lowercase()] = DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
            }
        }
        return out
    }

    /** Legt die Beispieldateien in den Ordner; vorhandene Dateien bleiben unangetastet. */
    fun copyExample(tree: Uri, example: CallerSource, done: (Int) -> Unit) = thread {
        var n = 0
        val ok = runCatching {
            val have = list(tree)
            val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            for (f in context.assets.list(example.asset)!!) {
                if (f.substringBeforeLast('.') in have) continue
                val u = DocumentsContract.createDocument(context.contentResolver, root, "audio/ogg", f) ?: continue
                context.contentResolver.openOutputStream(u)!!.use { o -> context.assets.open("${example.asset}/$f").use { it.copyTo(o) } }
                n++
            }
        }.isSuccess
        context.mainExecutor.execute { done(if (ok) n else -1) }
    }

    companion object {
        const val MAX_VOLUME = 200
        private const val BOOST_MB = 1200
        val EXT = setOf("ogg", "mp3", "wav", "m4a", "aac", "flac", "opus")
        const val FLAGS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    }
}
