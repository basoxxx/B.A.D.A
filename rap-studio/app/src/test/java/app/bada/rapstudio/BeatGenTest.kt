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
        for ((st, bpm) in listOf(BeatGen.Style.TRAP to 140, BeatGen.Style.TRAP to 128, BeatGen.Style.DARK to 150,
                BeatGen.Style.BOOMBAP to 92, BeatGen.Style.REGGAETON to 96, BeatGen.Style.AFRO to 106)) {
            val p = BeatGen.generate(BeatGen.Settings(st, bpm = bpm, length = BeatGen.Length.SHORT, seed = bpm.toLong()), rate)
            assertEquals("$st bpm $bpm", bpm.toFloat(), Tempo.detect(p)!!, 2f)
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
            BeatGen.Settings(BeatGen.Style.BOOMBAP, BeatGen.Instrument.PIANO, 90, 2, true, BeatGen.Length.SHORT, 0.5f, false, 15),
            BeatGen.Settings(BeatGen.Style.REGGAETON, BeatGen.Instrument.SYNTH, 96, 9, true, BeatGen.Length.SHORT, 0.5f, true, 16),
            BeatGen.Settings(BeatGen.Style.LOFI, BeatGen.Instrument.RHODES, 84, 5, false, BeatGen.Length.SHORT, 0.4f, false, 17),
            BeatGen.Settings(BeatGen.Style.AFRO, BeatGen.Instrument.MARIMBA, 106, 7, false, BeatGen.Length.SHORT, 0.5f, true, 18),
            BeatGen.Settings(BeatGen.Style.UKDRILL, BeatGen.Instrument.PIANO, 142, 6, true, BeatGen.Length.SHORT, 0.5f, true, 19),
            BeatGen.Settings(BeatGen.Style.JERSEY, BeatGen.Instrument.SYNTH, 145, 9, true, BeatGen.Length.SHORT, 0.6f, true, 20),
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
