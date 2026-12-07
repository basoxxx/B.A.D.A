package app.bada.rapstudio

import app.bada.rapstudio.audio.KeyDetect
import app.bada.rapstudio.audio.Mixer
import app.bada.rapstudio.audio.Pcm
import app.bada.rapstudio.audio.PcmCodec
import app.bada.rapstudio.data.Beat
import app.bada.rapstudio.data.Source
import app.bada.rapstudio.data.Take
import app.bada.rapstudio.audio.Param
import app.bada.rapstudio.audio.Style
import app.bada.rapstudio.audio.Tempo
import app.bada.rapstudio.net.WebDownload
import app.bada.rapstudio.net.YouTube
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class LogicTest {
    @Test fun updaterIgnoresOfftrackReleases() {
        assertNull(Updater.releaseCode("v1.0.20"))
        assertEquals(57, Updater.releaseCode("studio-v1.0.57"))
        val json = """[
          {"tag_name":"v1.0.30","name":"Offtrack 1.0.30","assets":[{"name":"offtrack.apk","browser_download_url":"x"}]},
          {"tag_name":"studio-v1.0.4","name":"Rap Studio 1.0.4","body":"note","assets":[{"name":"rapstudio.apk","browser_download_url":"https://e/4.apk"}]},
          {"tag_name":"studio-v1.0.9","name":"Rap Studio 1.0.9","draft":true,"assets":[{"name":"rapstudio.apk","browser_download_url":"https://e/9.apk"}]},
          {"tag_name":"studio-v1.0.6","name":"Rap Studio 1.0.6","assets":[{"name":"rapstudio.apk","browser_download_url":"https://e/6.apk"}]},
          {"tag_name":"studio-v1.0.7","name":"senza apk","assets":[]}
        ]"""
        val r = Updater.newest(json)!!
        assertEquals(6, r.code)
        assertEquals("https://e/6.apk", r.apkUrl)
    }

    @Test fun youtubeLinks() {
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", YouTube.extractLink("guarda https://youtu.be/dQw4w9WgXcQ?si=abc"))
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", YouTube.extractLink("https://m.youtube.com/watch?v=dQw4w9WgXcQ&t=3"))
        assertEquals("https://www.youtube.com/watch?v=abcdefghijk", YouTube.extractLink("https://youtube.com/shorts/abcdefghijk"))
        assertNull(YouTube.extractLink("https://ncs.io/track"))
    }

    @Test fun descriptionLinksPutDownloadsFirst() {
        val d = """Follow me <a href="https://instagram.com/x">ig</a> Shop https://shop.example.com
            Free download: <a href="https://ncs.io/Heroes?a=1&amp;b=2">ncs.io/Heroes</a>. Also https://www.youtube.com/watch?v=abc"""
        val links = YouTube.linksIn(d)
        assertEquals("https://ncs.io/Heroes?a=1&b=2", links.first())
        assertTrue("https://shop.example.com" in links)
        assertFalse(links.any { "instagram" in it || "youtube" in it })
    }

    @Test fun sourcesAndCredits() {
        assertEquals(Source.NCS, Source.fromUrl("https://ncs.io/Heroes"))
        assertEquals(Source.PIXABAY, Source.fromUrl("https://cdn.pixabay.com/audio/x.mp3"))
        assertEquals(Source.YOUTUBE, Source.fromUrl("https://youtu.be/x"))
        assertFalse(Source.YOUTUBE.verified)
        val b = Beat("1", "Heroes", "Alan Walker", Source.NCS, "https://ncs.io/Heroes", "1.mp3")
        assertEquals("Base: Heroes – Alan Walker [NCS Release]\nhttps://ncs.io/Heroes", b.credit())
        assertEquals(b, Beat.fromJson(b.toJson()))
    }

    @Test fun fileNames() {
        assertEquals("Song (Remix).mp3", WebDownload.fileName("attachment; filename=\"Song (Remix).mp3\"", "https://x/y"))
        assertEquals("brano è.mp3", WebDownload.fileName("attachment; filename*=UTF-8''brano%20%C3%A8.mp3", "https://x/y"))
        assertEquals("track 1.mp3", WebDownload.fileName(null, "https://x/a/track%201.mp3?token=1"))
        assertEquals("NCS - Artist - Song", WebDownload.titleFrom("NCS - Artist - Song [NCS Release].mp3"))
        assertEquals("Artist" to "Song", WebDownload.splitArtist("NCS - Artist - Song"))
        assertEquals("" to "Beat", WebDownload.splitArtist("Beat"))
    }

    @Test fun resampleKeepsDuration() {
        val src = ShortArray(44100 * 2) { (it / 2 % 100).toShort() }
        val out = PcmCodec.resample(src, 44100, 48000)
        assertEquals(48000 * 2, out.size)
        assertTrue(PcmCodec.resample(src, 48000, 48000) === src)
    }

    @Test fun keyFromChroma() {
        // accordi di La minore: La, Do, Mi forti, poi Re, Sol, Fa
        val c = DoubleArray(12)
        c[9] = 10.0; c[0] = 8.0; c[4] = 8.0; c[2] = 4.0; c[7] = 5.0; c[5] = 4.0; c[11] = 3.0
        val k = KeyDetect.fromChroma(c)
        assertEquals(9, k.tonic)
        assertTrue(k.minor)
    }

    @Test fun keyFromAudio() {
        // triade di Do maggiore sintetica (Do4, Mi4, Sol4) + basso Do2
        val rate = 22050
        val n = rate * 3
        val data = ShortArray(n * 2)
        for (i in 0 until n) {
            val t = i.toDouble() / rate
            val v = listOf(261.63, 329.63, 392.0, 65.41).sumOf { sin(2 * PI * it * t) } * 6000
            data[2 * i] = v.toInt().toShort(); data[2 * i + 1] = v.toInt().toShort()
        }
        val k = KeyDetect.detect(Pcm(data, rate))!!
        assertEquals(0, k.tonic)
        assertFalse(k.minor)
        assertEquals("La4", KeyDetect.noteName(440f))
        assertEquals("Do4", KeyDetect.noteName(261.6f))
    }

    @Test fun mixAlignsVoiceWithLatency() {
        // la base ha un click al frame 1000; la voce lo "sente" e lo ripete, ma arriva 300 frame in ritardo
        val beatData = ShortArray(5000 * 2)
        beatData[2000] = 16000; beatData[2001] = 16000
        val beat = Pcm(beatData, 48000)
        val vocal = FloatArray(3000)
        vocal[1000 - 500 + 300] = 0.5f   // registrazione partita al frame 500 della base
        val m = Mixer.mix(vocal, beat, beatStart = 500, latency = 300, beatGain = 1f, voiceGain = 1f, tail = 10)
        // click della base e voce cadono sullo stesso campione (500 nel risultato)
        val peakAt = m.left.indices.maxBy { abs(m.left[it]) }
        assertEquals(500, peakAt)
        assertEquals(0.89f, m.left[500], 0.001f)
        assertEquals(3000 - 300 + 10, m.left.size)
    }

    @Test fun tempoOfTrapBeat() {
        // 140 BPM: cassa sul battere, hi-hat in ottavi, un po' di rumore
        val rate = 22050
        val secs = 30
        val n = rate * secs
        val data = ShortArray(n * 2)
        val rnd = java.util.Random(1)
        val beat = rate * 60.0 / 140
        for (i in 0 until n) {
            val inBeat = (i % beat) / rate
            val inHalf = (i % (beat / 2)) / rate
            var v = 0.0
            if (inBeat < 0.12) v += sin(2 * PI * 55 * inBeat) * Math.exp(-inBeat * 30) * 12000
            if (inHalf < 0.03) v += (rnd.nextDouble() - 0.5) * Math.exp(-inHalf * 120) * 6000
            v += (rnd.nextDouble() - 0.5) * 200
            data[2 * i] = v.toInt().toShort(); data[2 * i + 1] = v.toInt().toShort()
        }
        val bpm = Tempo.detect(Pcm(data, rate))!!
        assertEquals(140f, bpm, 1.5f)
        assertEquals(428.6f, Tempo.echoMs(140f), 0.5f)
        assertEquals(500f, Tempo.echoMs(60f), 0.5f)  // 1000 ms dimezzato
    }

    @Test fun stylesKeepKeyAndVolumes() {
        assertEquals(Param.COUNT, Param.DEFAULTS.size)
        val p = Param.DEFAULTS.copyOf()
        p[Param.KEY] = 9f; p[Param.MODE] = 1f; p[Param.BEAT_GAIN] = 1.2f; p[Param.INPUT_GAIN] = 6f
        p[Param.HARMONY] = 1f
        val rap = Style.byId("rap")!!.applyTo(p)
        assertEquals(9f, rap[Param.KEY]); assertEquals(1f, rap[Param.MODE])
        assertEquals(1.2f, rap[Param.BEAT_GAIN]); assertEquals(6f, rap[Param.INPUT_GAIN])
        assertEquals(0f, rap[Param.AUTOTUNE_ON])
        assertEquals(0f, rap[Param.HARMONY])  // ogni stile azzera ciò che non usa
        assertEquals(1f, Style.byId("trap")!!.applyTo(p)[Param.SPEED])
        assertEquals(Style.ALL.size, Style.ALL.map { it.id }.toSet().size)
    }

    @Test fun takeKeepsEffectsSnapshot() {
        val t = Take("a", "Take", "b", 48000, 100, 2000, 48000, chainLatency = 1613,
            recParams = Param.DEFAULTS.toList(), fx = Style.ALL[0].applyTo(Param.DEFAULTS).toList(), fxName = "Trap Auto-Tune")
        val back = Take.fromJson(t.toJson())
        assertEquals(t, back)
        val old = Take.fromJson(Take("a", "x", null, 48000, 0, 0, 10).toJson())
        assertNull(old.fx); assertNull(old.recParams); assertEquals(0, old.chainLatency)
    }
}
