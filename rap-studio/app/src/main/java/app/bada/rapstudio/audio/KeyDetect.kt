package app.bada.rapstudio.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * Tonalità della base: energia delle 12 note (Goertzel su 4 ottave) confrontata con i profili
 * di Krumhansl-Kessler. Serve a impostare l'autotune nella scala giusta con un tocco.
 */
object KeyDetect {
    private val MAJOR = doubleArrayOf(6.35, 2.23, 3.48, 2.33, 4.38, 4.09, 2.52, 5.19, 2.39, 3.66, 2.29, 2.88)
    private val MINOR = doubleArrayOf(6.33, 2.68, 3.52, 5.38, 2.60, 3.53, 2.54, 4.75, 3.98, 2.69, 3.34, 3.17)

    data class Key(val tonic: Int, val minor: Boolean, val score: Double)

    fun chroma(pcm: Pcm): DoubleArray {
        val chroma = DoubleArray(12)
        val win = 8192
        val frames = pcm.frames
        if (frames < win) return chroma
        // al massimo ~60 finestre distribuite su tutta la base
        val hop = maxOf(win, (frames - win) / 60)
        val mono = FloatArray(win)
        var start = 0
        while (start + win <= frames) {
            for (i in 0 until win) mono[i] = (pcm.data[2 * (start + i)] + pcm.data[2 * (start + i) + 1]) / 65536f
            for (midi in 36 until 84) {  // Do2..Si5
                val f = 440.0 * Math.pow(2.0, (midi - 69) / 12.0)
                chroma[midi % 12] += goertzel(mono, f, pcm.rate)
            }
            start += hop
        }
        return chroma
    }

    fun detect(pcm: Pcm): Key? {
        val c = chroma(pcm)
        if (c.sum() <= 0.0) return null
        return fromChroma(c)
    }

    fun fromChroma(c: DoubleArray): Key {
        var best = Key(0, false, -2.0)
        for (tonic in 0 until 12) {
            for (minor in listOf(false, true)) {
                val prof = if (minor) MINOR else MAJOR
                val r = correlation(DoubleArray(12) { c[(it + tonic) % 12] }, prof)
                if (r > best.score) best = Key(tonic, minor, r)
            }
        }
        return best
    }

    private fun goertzel(x: FloatArray, f: Double, rate: Int): Double {
        val coeff = 2 * cos(2 * PI * f / rate)
        var s1 = 0.0; var s2 = 0.0
        for (v in x) { val s = v + coeff * s1 - s2; s2 = s1; s1 = s }
        return sqrt((s1 * s1 + s2 * s2 - coeff * s1 * s2).coerceAtLeast(0.0))
    }

    private fun correlation(a: DoubleArray, b: DoubleArray): Double {
        val ma = a.average(); val mb = b.average()
        var num = 0.0; var da = 0.0; var db = 0.0
        for (i in a.indices) { num += (a[i] - ma) * (b[i] - mb); da += (a[i] - ma) * (a[i] - ma); db += (b[i] - mb) * (b[i] - mb) }
        return if (da == 0.0 || db == 0.0) 0.0 else num / sqrt(da * db)
    }

    val NOTE_NAMES = listOf("Do", "Do#", "Re", "Mib", "Mi", "Fa", "Fa#", "Sol", "Lab", "La", "Sib", "Si")

    fun noteName(hz: Float): String {
        if (hz <= 0f) return "—"
        val midi = Math.round(69 + 12 * (Math.log(hz / 440.0) / Math.log(2.0))).toInt()
        return NOTE_NAMES[((midi % 12) + 12) % 12] + (midi / 12 - 1)
    }
}
