package app.bada.rapstudio

import app.bada.rapstudio.audio.BeatGen
import app.bada.rapstudio.audio.KeyDetect
import app.bada.rapstudio.audio.Tempo
import app.bada.rapstudio.audio.WavWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

class BeatGenTest {
    private val rate = 22050

    @Test fun lengthLevelAndDeterminism() {
        val s = BeatGen.Settings(length = BeatGen.Length.SHORT, bpm = 140, seed = 42)
        val a = BeatGen.generate(s, rate)
        val expected = (BeatGen.seconds(s) * rate).toInt() + 2 * rate
        assertEquals(expected.toDouble(), a.frames.toDouble(), rate * 0.01)
        val peak = a.data.maxOf { abs(it.toInt()) }
        assertTrue("picco $peak", peak in 25000..32767)
        assertTrue("la base non deve essere quasi muta", rms(a.data) > 2500)
        val b = BeatGen.generate(s, rate)
        assertTrue("stesso seme = stessa base", a.data.contentEquals(b.data))
        val c = BeatGen.generate(s.copy(seed = 43), rate)
        assertTrue("altro seme = altra base", !a.data.contentEquals(c.data))
    }

    @Test fun everyStyleAndInstrumentRenders() {
        for (st in BeatGen.Style.entries) for (ins in BeatGen.Instrument.entries) {
            val p = BeatGen.generate(BeatGen.Settings(st, ins, length = BeatGen.Length.SHORT, seed = 7), 16000)
            assertTrue("$st/$ins", rms(p.data) > 1500)
        }
    }

    @Test fun tempoAndKeyAreRecognisable() {
        // il rilevatore di BPM dell'app deve ritrovare il tempo scelto
        for ((bpm, seed) in listOf(140 to 1L, 128 to 2L, 150 to 3L)) {
            val p = BeatGen.generate(BeatGen.Settings(BeatGen.Style.TRAP, bpm = bpm, length = BeatGen.Length.SHORT, seed = seed), rate)
            assertEquals("bpm $bpm", bpm.toFloat(), Tempo.detect(p)!!, 2f)
        }
        // e la tonalità: una base in Re minore deve suonare in Re minore (o nella relativa Fa maggiore)
        var ok = 0
        for (seed in 1L..6L) {
            val key = 2
            val p = BeatGen.generate(BeatGen.Settings(BeatGen.Style.MELODIC, BeatGen.Instrument.PIANO, key = key, minor = true, length = BeatGen.Length.SHORT, seed = seed), rate)
            val k = KeyDetect.detect(p)!!
            if ((k.tonic == key && k.minor) || (k.tonic == (key + 3) % 12 && !k.minor)) ok++
        }
        assertTrue("tonalità riconosciuta in $ok/6 basi", ok >= 4)
    }

    /** BEAT_DEMO_DIR=/cartella gradle test --tests '*BeatGenTest*' scrive basi d'esempio da ascoltare. */
    @Test fun writeDemos() {
        val dir = System.getenv("BEAT_DEMO_DIR") ?: return
        val demos = listOf(
            BeatGen.Settings(BeatGen.Style.TRAP, BeatGen.Instrument.BELL, 140, 9, true, BeatGen.Length.SHORT, 0.7f, true, 11),
            BeatGen.Settings(BeatGen.Style.MELODIC, BeatGen.Instrument.PIANO, 130, 2, true, BeatGen.Length.SHORT, 0.5f, true, 12),
            BeatGen.Settings(BeatGen.Style.DARK, BeatGen.Instrument.FLUTE, 150, 4, true, BeatGen.Length.SHORT, 0.8f, true, 13),
            BeatGen.Settings(BeatGen.Style.DRILL, BeatGen.Instrument.PLUCK, 142, 7, true, BeatGen.Length.SHORT, 0.5f, true, 14),
        )
        for ((i, s) in demos.withIndex()) {
            val p = BeatGen.generate(s, 44100)
            val l = FloatArray(p.frames) { p.data[2 * it] / 32768f }
            val r = FloatArray(p.frames) { p.data[2 * it + 1] / 32768f }
            WavWriter.writeStereo(File(dir, "${i + 1}_${s.style.name.lowercase()}_${s.instrument.name.lowercase()}.wav"), l, r, 44100)
        }
    }

    private fun rms(d: ShortArray): Double = Math.sqrt(d.sumOf { it.toDouble() * it } / d.size)
}
