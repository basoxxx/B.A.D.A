package app.bada.rapstudio.audio

import kotlin.math.ln

/**
 * BPM della base: inviluppo degli attacchi (cassa, rullante, hi-hat) e autocorrelazione.
 * Serve a mettere l'eco a tempo da solo.
 */
object Tempo {
    fun detect(pcm: Pcm): Float? {
        val fps = 100
        val hop = pcm.rate / fps
        val frames = minOf(pcm.frames, pcm.rate * 90) / hop  // il primo minuto e mezzo basta
        if (frames < fps * 8) return null
        // energia per frame (log), poi solo gli aumenti: picchi sugli attacchi
        val energy = DoubleArray(frames)
        for (f in 0 until frames) {
            var e = 0.0
            val start = f * hop
            for (i in start until start + hop) {
                val v = (pcm.data[2 * i] + pcm.data[2 * i + 1]) / 65536.0
                e += v * v
            }
            energy[f] = ln(1e-6 + e / hop)
        }
        val onset = DoubleArray(frames)
        for (f in 1 until frames) onset[f] = (energy[f] - energy[f - 1]).coerceAtLeast(0.0)
        val mean = onset.average()
        for (f in onset.indices) onset[f] -= mean

        // autocorrelazione tra 70 e 180 BPM, sommando anche il doppio del periodo (battuta più lunga)
        val minLag = 60.0 * fps / 180
        val maxLag = 60.0 * fps / 70
        var bestLag = 0.0
        var bestScore = Double.NEGATIVE_INFINITY
        val ac = DoubleArray((maxLag * 2).toInt() + 3)
        for (lag in 1 until ac.size) {
            var s = 0.0
            for (f in 0 until frames - lag) s += onset[f] * onset[f + lag]
            ac[lag] = s / (frames - lag)
        }
        for (lag in minLag.toInt()..maxLag.toInt() + 1) {
            if (lag + 1 >= ac.size / 2) break
            val score = ac[lag] + 0.5 * ac[2 * lag]
            if (score > bestScore) { bestScore = score; bestLag = lag.toDouble() }
        }
        if (bestLag <= 0) return null
        // interpolazione parabolica per avere i decimali
        val l = bestLag.toInt()
        val a = ac[l - 1]; val b = ac[l]; val c = ac[l + 1]
        val den = a - 2 * b + c
        val refined = if (den != 0.0) l + 0.5 * (a - c) / den else bestLag
        var bpm = 60.0 * fps / refined
        if (bpm < 85) bpm *= 2  // trap a 70 "dimezzato" -> 140
        return (Math.round(bpm * 2) / 2.0).toFloat()
    }

    /** Eco a 1/4 di battuta: il classico delay "a tempo" delle voci trap. */
    fun echoMs(bpm: Float): Float {
        var ms = 60000f / bpm
        while (ms > 700f) ms /= 2
        return ms
    }
}
