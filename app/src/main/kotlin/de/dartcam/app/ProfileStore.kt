package de.dartcam.app

import android.util.AtomicFile
import de.dartcam.core.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/** Alles, was dauerhaft gespeichert wird: Profile und beendete Spiele. */
data class Book(val profiles: List<Profile> = emptyList(), val matches: List<MatchRecord> = emptyList())

/** Speichert Profile und Statistik nur auf diesem Handy, in einer JSON-Datei im privaten App-Speicher. */
class ProfileStore(dir: File) {
    private val file = AtomicFile(File(dir, "profile.json"))
    private val io = Executors.newSingleThreadExecutor()
    /** true: die Datei war unlesbar und wurde beiseitegelegt. */
    var damaged = false; private set

    fun load(): Book {
        if (!file.baseFile.exists()) return Book()
        return try { decode(String(file.readFully(), Charsets.UTF_8)) } catch (e: Exception) {
            damaged = true
            runCatching { file.baseFile.copyTo(File(file.baseFile.parentFile, "profile-defekt.json"), true) }
            Book()
        }
    }

    fun save(b: Book) = io.execute {
        val o = file.startWrite()
        try { o.write(encode(b).toByteArray(Charsets.UTF_8)); file.finishWrite(o) } catch (e: Exception) { file.failWrite(o); android.util.Log.e("DartCam", "Speichern", e) }
    }

    /** Wartet, bis alles geschrieben ist (Tests). */
    fun flush() { io.submit {}.get() }

    companion object {
        const val MAX_MATCHES = 5000
        private val ID = Regex("[A-Za-z0-9-]{1,40}")

        fun encode(b: Book): String = JSONObject().put("app", "DartCam").put("format", 1)
            .put("profiles", JSONArray(b.profiles.map { JSONObject().put("id", it.id).put("name", it.name) }))
            .put("matches", JSONArray(b.matches.map { m ->
                JSONObject().put("id", m.id).put("time", m.time).put("type", m.type.name).put("title", m.title).put("players", JSONArray(m.players.map { p ->
                    JSONObject().put("name", p.name).put("profile", p.profile ?: JSONObject.NULL).put("won", p.won).put("legs", p.legs).put("darts", p.darts).put("points", p.points).put("high", p.high)
                        .put("c100", p.count100).put("c180", p.count180).put("tries", p.checkoutTries).put("hits", p.checkoutHits).put("coHigh", p.checkoutHigh).put("marks", p.marks).put("visits", p.visits).put("doubles", JSONArray(p.doubles))
                }))
            })).toString()

        /** Liest streng und wirft bei allem, was nicht passt. */
        fun decode(s: String): Book {
            val o = JSONObject(s)
            require(o.getString("app") == "DartCam" && o.getInt("format") == 1) { "Unbekanntes Format" }
            fun id(x: String) = x.also { require(ID.matches(it)) }
            fun name(x: String) = requireNotNull(Stats.cleanName(x))
            fun JSONObject.num(k: String) = getInt(k).also { require(it in 0..10_000_000) }
            fun JSONArray.objects() = (0 until length()).map(::getJSONObject)
            val pa = o.getJSONArray("profiles"); val ma = o.getJSONArray("matches")
            require(pa.length() <= Stats.MAX_PROFILES && ma.length() <= MAX_MATCHES) { "Zu viele Einträge" }
            val profiles = pa.objects().map { Profile(id(it.getString("id")), name(it.getString("name"))) }
            require(profiles.distinctBy { it.id }.size == profiles.size)
            return Book(profiles, ma.objects().map { m ->
                val pl = m.getJSONArray("players"); require(pl.length() in 1..Stats.MAX_PLAYERS)
                MatchRecord(id(m.getString("id")), m.getLong("time"), GameType.valueOf(m.getString("type")), name(m.getString("title")), pl.objects().map { p ->
                    PlayerResult(name(p.getString("name")), if (p.isNull("profile")) null else id(p.getString("profile")), p.getBoolean("won"), p.num("legs"), p.num("darts"), p.num("points"), p.num("high"),
                        p.num("c100"), p.num("c180"), p.num("tries"), p.num("hits"), p.num("coHigh"), p.num("marks"), p.num("visits"),
                        p.getJSONArray("doubles").let { d -> require(d.length() <= 100); (0 until d.length()).map { k -> d.getString(k).also { c -> require(Segment.parse(c).isDouble) } } })
                })
            })
        }
    }
}
