package app.bada.rapstudio.audio

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Calibrazione automatica cassa + microfono (prima registrazione, o da Impostazioni).
 *
 * 1. Suono di prova: un attimo di silenzio (rumore della stanza), un soffio (la cancellazione d'eco si
 *    assesta) e un fischio che sale da 150 Hz a 8 kHz. Dal microfono si vede quanto della cassa rientra,
 *    frequenza per frequenza: il punto peggiore decide quanta voce si può rimandare in cassa senza fischio,
 *    la media decide quanto alta può stare la base senza sporcare la voce registrata.
 * 2. Prova voce: rappi qualche secondo; si misura quanto forte arriva la voce e quanto la alza la catena effetti.
 *
 * Pura (niente Android): si prova sul PC.
 */
object Calibration {
    const val PROBE_AMP = 0.3f
    const val SILENCE_S = 0.8
    const val NOISE_S = 1.2
    const val SWEEP_S = 4.0
    const val VOICE_S = 5.0
    private const val WIN = 1024

    /** Margine contro il fischio: il giro cassa -> microfono -> cassa resta sotto 0,35 (circa -9 dB). */
    const val LOOP_MAX = 0.35f
    /** La base che rientra nel microfono deve stare circa 15 dB sotto la voce. */
    const val BLEED_MAX = 0.18f
    /** Livello tipico (RMS) di una base a volume 100%. */
    const val BEAT_RMS = 0.25f

    fun sweepStart(rate: Int) = ((SILENCE_S + NOISE_S) * rate).toInt()
    fun sweepEnd(rate: Int) = sweepStart(rate) + (SWEEP_S * rate).toInt()

    /** Il suono di prova. */
    fun probe(rate: Int): FloatArray {
        val sil = (SILENCE_S * rate).toInt()
        val noise = (NOISE_S * rate).toInt()
        val sweep = (SWEEP_S * rate).toInt()
        val out = FloatArray(sil + noise + sweep + rate / 4)
        val rnd = Random(7)
        val fade = rate / 50
        for (i in 0 until noise) {
            val env = min(1f, min(i, noise - i).toFloat() / fade)
            out[sil + i] = (rnd.nextFloat() * 2 - 1) * PROBE_AMP * 0.5f * env
        }
        // sweep logaritmico: ogni ottava dura lo stesso tempo
        val f0 = 150.0; val f1 = 8000.0
        val k = ln(f1 / f0)
        for (i in 0 until sweep) {
            val t = i.toDouble() / rate
            val phase = 2 * PI * f0 * SWEEP_S / k * (exp(t / SWEEP_S * k) - 1)
            val env = min(1f, min(i, sweep - i).toFloat() / fade)
            out[sil + noise + i] = (sin(phase) * PROBE_AMP * env).toFloat()
        }
        return out
    }

    fun rms(a: FloatArray, from: Int, to: Int): Float {
        val f = from.coerceIn(0, a.size); val t = to.coerceIn(f, a.size)
        if (t <= f) return 0f
        var s = 0.0
        for (i in f until t) s += a[i] * a[i]
        return sqrt(s / (t - f)).toFloat()
    }

    private fun windows(a: FloatArray, from: Int, to: Int): FloatArray {
        val n = max(0, (min(to, a.size) - from) / WIN)
        return FloatArray(n) { rms(a, from + it * WIN, from + (it + 1) * WIN) }
    }

    private fun percentile(v: FloatArray, p: Float): Float {
        if (v.isEmpty()) return 0f
        val s = v.sorted()
        return s[((s.size - 1) * p).toInt().coerceIn(0, s.size - 1)]
    }

    data class Room(
        /** Rientro nel punto peggiore (1 = il microfono sente la cassa forte quanto esce). */
        val peak: Float,
        /** Rientro medio su tutte le frequenze. */
        val avg: Float,
        /** Rumore di fondo della stanza (RMS). */
        val noise: Float,
    )

    /** Dalla registrazione del microfono durante [probe]. */
    fun room(mic: FloatArray, rate: Int): Room {
        // rumore: dal decimo di secondo (il microfono si è aperto) a fine silenzio
        val noise = percentile(windows(mic, rate / 10, (SILENCE_S * rate).toInt() - WIN), 0.5f)
        val w = windows(mic, sweepStart(rate) + rate / 4, sweepEnd(rate))
        val ref = PROBE_AMP / sqrt(2f)
        val c = FloatArray(w.size) { sqrt(max(0f, w[it] * w[it] - noise * noise)) / ref }
        // il picco su 3 finestre: un colpo isolato (una porta, un tasto) non conta
        var peak = 0f
        for (i in 1 until c.size - 1) peak = max(peak, (c[i - 1] + c[i] + c[i + 1]) / 3f)
        var p = 0.0
        c.forEach { p += it * it }
        val avg = if (c.isEmpty()) 0f else sqrt(p / c.size).toFloat()
        return Room(peak, avg, noise)
    }

    data class Voice(val level: Float, val fxGain: Float)

    /** Dalla prova voce: [dry] microfono, [wet] dopo gli effetti. */
    fun voice(dry: FloatArray, wet: FloatArray): Voice {
        val d = windows(dry, 0, dry.size)
        val w = windows(wet, 0, wet.size)
        val level = percentile(d, 0.9f)
        val ratios = d.indices.filter { it < w.size && d[it] > level * 0.3f && d[it] > 1e-4f }.map { w[it] / d[it] }.toFloatArray()
        val gain = if (ratios.isEmpty()) 1f else percentile(ratios, 0.75f)
        return Voice(level, gain)
    }

    data class Result(
        val beatGain: Float,
        val voiceGain: Float,
        val monitorOn: Boolean,
        /** Consigli da mostrare (già in italiano). */
        val notes: List<String>,
        val loudVoice: Boolean,
    )

    fun recommend(room: Room, voice: Voice, speakerFactor: Float): Result {
        val notes = ArrayList<String>()
        val loudVoice = voice.level > room.noise * 4 && voice.level > 0.01f
        // voce in cassa: più alta possibile finché il giro resta sotto LOOP_MAX
        val loop = room.peak * max(0.3f, voice.fxGain) * speakerFactor
        var vg = if (loop < 1e-4f) 1.2f else (LOOP_MAX / loop).coerceAtMost(1.2f)
        var mon = true
        if (vg < 0.2f) {
            mon = false; vg = 0.2f
            notes += "La cassa rientra troppo nel microfono: la voce in cassa resta spenta. Allontana il microfono dalla cassa, giralo dall'altra parte o usa le cuffie."
        } else if (vg < 0.6f) {
            notes += "Voce in cassa bassa per evitare il fischio. Per sentirti di più allontana il microfono dalla cassa."
        }
        // base: più alta possibile finché nella voce registrata resta sotto BLEED_MAX
        val level = if (loudVoice) voice.level else 0.1f
        var bg = if (room.avg < 1e-4f) 1f else (level * BLEED_MAX / (BEAT_RMS * room.avg)).coerceAtMost(1f)
        if (bg < 0.3f) {
            bg = 0.3f
            notes += "La base rientra molto nel microfono: abbassa un po' il volume della cassa o avvicinati al microfono quando rappi."
        }
        if (!loudVoice) notes += "Non ti ho sentito bene nella prova voce: per una misura migliore rifalla parlando forte come quando registri."
        if (notes.isEmpty()) notes += "Tutto a posto: puoi tenere la cassa alta e sentirti bene."
        return Result(bg, vg, mon, notes, loudVoice)
    }
}
