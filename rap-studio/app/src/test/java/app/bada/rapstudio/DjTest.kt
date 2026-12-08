package app.bada.rapstudio

import app.bada.rapstudio.music.Dj
import app.bada.rapstudio.music.Music
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DjTest {
    @Test fun cleansYouTubeTitles() {
        assertEquals("Bottiglie Privè" to "Sfera Ebbasta", Dj.cleanTitle("Sfera Ebbasta - Bottiglie Privè (Official Video)", "Sfera Ebbasta"))
        assertEquals("Bottiglie Privè" to "Sfera Ebbasta", Dj.cleanTitle("Bottiglie Privè", "Sfera Ebbasta - Topic"))
        assertEquals("Neon" to "Lazza", Dj.cleanTitle("Lazza - Neon [Lyrics] | Testo", "Lyrics Music"))
        assertEquals("Pezzo" to "Geolier", Dj.cleanTitle("Geolier - Pezzo ft. Ultimo", "GeolierVEVO"))
    }

    @Test fun linesSayWhatAndWhy() {
        val t = Music.Track("k", "Lazza - Neon (Official Video)", "LazzaVEVO")
        val first = Dj.line(t, Dj.Why.FIRST, null, 21, 0)
        assertTrue(first, first.startsWith("Buonasera, sono DJ Baso") && first.contains("Neon, di Lazza"))
        val sim = Dj.line(t, Dj.Why.SIMILAR, "Geolier", 10, 0)
        assertTrue(sim, sim.contains("Geolier") && sim.contains("Neon"))
        assertTrue(Dj.line(t, Dj.Why.FAVORITE, null, 10, 1).contains("Neon"))
    }
}

class DjVoiceTest {
    @Test fun prefersMaleNaturalVoice() {
        val names = listOf("it-it-x-itb-local", "it-it-x-itc-network", "it-it-x-iee-network", "it-it-x-itd-local")
        val best = names.maxByOrNull { app.bada.rapstudio.music.Dj.voiceScore(it, 400, it.endsWith("network")) }
        org.junit.Assert.assertEquals("it-it-x-itc-network", best)
    }
}

class QueueMoveTest {
    private val m = app.bada.rapstudio.music.Queue
    @Test fun currentFollowsPositionNotTrack() {
        // coda [A, B, A*] con A* che suona (indice 2): B va in fondo -> A* ora è all'indice 1
        org.junit.Assert.assertEquals(1, m.shiftedIndex(2, 1, 2))
        org.junit.Assert.assertEquals(0, m.shiftedIndex(2, 2, 0))   // trascino quello che suona in cima
        org.junit.Assert.assertEquals(1, m.shiftedIndex(2, 0, 3))   // uno prima va dopo: quello che suona sale di uno
        org.junit.Assert.assertEquals(3, m.shiftedIndex(2, 4, 1))   // uno dopo va prima
        org.junit.Assert.assertEquals(2, m.shiftedIndex(2, 3, 4))   // movimento tutto dopo
    }
}
