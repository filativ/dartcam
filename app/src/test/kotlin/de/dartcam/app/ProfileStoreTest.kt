package de.dartcam.app

import de.dartcam.core.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ProfileStoreTest {
    private fun rec(id: String, vararg p: String?) = MatchRecord(id, 1000L + id.length, GameType.X01, "501", p.map { PlayerResult(it ?: "Gast 1", it, false, 1, 30, 501, 140, 2, 0, 3, 1, 40, 0, 10, listOf("D16", "BULL")) })
    private val a = Book(listOf(Profile("a1", "Vera"), Profile("a2", "Jörg Ü.")), listOf(rec("m1", "a1", "a2"), rec("m22", "a1", null)))

    @Test fun roundTrip() = assertEquals(a, ProfileStore.decode(ProfileStore.encode(a)))

    @Test fun rejectsBadFiles() {
        val ok = ProfileStore.encode(a)
        for (x in listOf("", "{}", "[]", "x", ok.replace("DartCam", "Andere"), ok.replace("\"format\":1", "\"format\":2"), ok.replace("\"a1\"", "\"../x\""), ok.replace("Vera", " "), ok.replace("\"darts\":30", "\"darts\":-5"), ok.replace("X01", "BOESE"), ok.replace("D16", "T20"), ok.replace("\"a2\"", "\"a1\"")))
            assertTrue(x.take(50), runCatching { ProfileStore.decode(x) }.isFailure)
        val many = Book((1..11).map { Profile("p$it", "P$it") }); assertTrue(runCatching { ProfileStore.decode(ProfileStore.encode(many)) }.isFailure)
    }

    @Test fun damagedFileIsKept() {
        val d = File(System.getProperty("java.io.tmpdir"), "dc${System.nanoTime()}").apply { mkdirs() }; File(d, "profile.json").writeText("kaputt")
        val s = ProfileStore(d); assertEquals(Book(), s.load()); assertTrue(s.damaged); assertEquals("kaputt", File(d, "profile-defekt.json").readText())
        s.save(a); s.flush(); assertEquals(a, ProfileStore(d).load()); d.deleteRecursively()
    }
}
