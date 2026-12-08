package app.bada.rapstudio

import app.bada.rapstudio.audio.Calibration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class CalibrationTest {
    private val rate = 48000

    /** Microfono finto: la cassa rientra con [c] (e [boost] volte di più in un tratto) dopo 100 ms, più un po' di rumore. */
    private fun mic(c: Float, boost: Float = 1f): FloatArray {
        val p = Calibration.probe(rate)
        val rnd = Random(1)
        val d = rate / 10
        val mid = Calibration.sweepStart(rate) + rate * 2
        return FloatArray(p.size + d) { i ->
            val src = if (i >= d) p[i - d] else 0f
            val g = if (i in mid until mid + rate / 5) c * boost else c
            src * g + (rnd.nextFloat() * 2 - 1) * 0.002f
        }
    }

    @Test fun measuresCoupling() {
        val r = Calibration.room(mic(0.1f), rate)
        assertEquals(0.1f, r.avg, 0.01f)
        assertEquals(0.1f, r.peak, 0.015f)
        assertTrue(r.noise < 0.003f)
    }

    @Test fun findsTheWorstFrequency() {
        val r = Calibration.room(mic(0.05f, boost = 6f), rate)
        assertTrue("picco ${r.peak}", r.peak > 0.25f)
        assertTrue("media ${r.avg}", r.avg < 0.12f)
    }

    @Test fun loudSpeakerTurnsMonitorDown() {
        val voice = Calibration.Voice(level = 0.2f, fxGain = 1.5f)
        val quiet = Calibration.recommend(Calibration.Room(0.02f, 0.01f, 0.001f), voice, 1f)
        val loud = Calibration.recommend(Calibration.Room(0.6f, 0.3f, 0.001f), voice, 1f)
        val crazy = Calibration.recommend(Calibration.Room(3f, 2f, 0.001f), voice, 1f)
        assertTrue(quiet.monitorOn && quiet.voiceGain >= 1f && quiet.beatGain >= 0.99f)
        assertTrue(loud.monitorOn && loud.voiceGain < 0.6f)
        // il giro cassa-microfono resta sotto il limite
        assertTrue(0.6f * 1.5f * loud.voiceGain <= Calibration.LOOP_MAX + 1e-4f)
        assertFalse(crazy.monitorOn)
        assertTrue(loud.beatGain < quiet.beatGain)
    }

    @Test fun voiceLevelAndEffectGain() {
        val rnd = Random(3)
        val dry = FloatArray(rate * 2) { i -> if (i in rate / 2 until rate * 3 / 2) (rnd.nextFloat() * 2 - 1) * 0.3f else 0.001f }
        val wet = FloatArray(dry.size) { dry[it] * 2f }
        val v = Calibration.voice(dry, wet)
        assertEquals(0.17f, v.level, 0.02f)
        assertEquals(2f, v.fxGain, 0.05f)
    }
}
