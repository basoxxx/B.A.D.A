package app.bada.rapstudio

import app.bada.rapstudio.audio.Punch
import org.junit.Assert.assertEquals
import org.junit.Test

class PunchTest {
    @Test fun replacesOnlyRecordedPart() {
        val old = FloatArray(1000) { 1f }
        val new = FloatArray(200) { -1f }
        val out = Punch.splice(old, new, 300, 10)
        assertEquals(1000, out.size)
        assertEquals(1f, out[299], 0f)
        assertEquals(-1f, out[400], 0f)
        assertEquals(1f, out[500], 0f)
        assertEquals(1f, out[999], 0f)
        // dissolvenza: a metà entrata è un misto
        assert(out[304] > -1f && out[304] < 1f)
    }

    @Test fun extendsPastEnd() {
        val out = Punch.splice(FloatArray(100) { 1f }, FloatArray(100) { 0.5f }, 80, 4)
        assertEquals(180, out.size)
        assertEquals(0.5f, out[179], 0f)
        assertEquals(1f, out[79], 0f)
    }

    @Test fun offsetUsesLatency() {
        assertEquals(48000, Punch.offset(0, 600, 48000, 600))
        assertEquals(48100, Punch.offset(0, 700, 48000, 600))
    }
}
