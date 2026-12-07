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

        // autocorrelazione fino a 4 battiti al tempo più lento (una battuta intera)
        val minLag = 60.0 * fps / 180
        val maxLag = 60.0 * fps / 70
        val ac = DoubleArray(minOf(frames / 2, (maxLag * 4).toInt() + 3))
        for (lag in 1 until ac.size) {
            var s = 0.0
            for (f in 0 until frames - lag) s += onset[f] * onset[f + lag]
            ac[lag] = s / (frames - lag)
        }
        fun acAt(x: Double): Double {
            val i = x.toInt()
            if (i + 1 >= ac.size || i < 1) return 0.0
            val fr = x - i
            return ac[i] * (1 - fr) + ac[i + 1] * fr
        }
        // punteggio "metrico": il battito vero si ripete anche a 2 e 4 battiti (la battuta) e si divide
        // bene in ottavi e sedicesimi. Così i ritmi sincopati (cassa puntata della trap) non ingannano.
        fun score(lag: Double) = acAt(lag) + 0.5 * acAt(2 * lag) + 0.7 * acAt(4 * lag) + 0.35 * acAt(lag / 2) + 0.25 * acAt(lag / 4)
        var bestLag = 0.0
        var bestScore = Double.NEGATIVE_INFINITY
        var lag = minLag
        while (lag <= maxLag) {
            val sc = score(lag)
            if (sc > bestScore) { bestScore = sc; bestLag = lag }
            lag += 0.1
        }
        if (bestLag <= 0) return null
        // affinamento: il picco più vicino dell'autocorrelazione (a 4 battiti, dove l'errore conta un quarto)
        var refined = bestLag
        var best4 = Double.NEGATIVE_INFINITY
        var x = bestLag * 4 - 3
        while (x <= bestLag * 4 + 3) {
            val v = acAt(x)
            if (v > best4) { best4 = v; refined = x / 4 }
            x += 0.05
        }
        var bpm = 60.0 * fps / refined
        if (bpm < 75) bpm *= 2  // trap a 70 "dimezzato" -> 140
        return (Math.round(bpm * 2) / 2.0).toFloat()
    }

    /** Eco a 1/4 di battuta: il classico delay "a tempo" delle voci trap. */
    fun echoMs(bpm: Float): Float {
        var ms = 60000f / bpm
        while (ms > 700f) ms /= 2
        return ms
    }
}
