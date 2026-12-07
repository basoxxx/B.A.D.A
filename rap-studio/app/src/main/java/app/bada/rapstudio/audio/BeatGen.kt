package app.bada.rapstudio.audio

import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Generatore di basi: trap, drill, boom bap, reggaeton, lo-fi, afro. Tutto sintetizzato (808 o basso,
 * batteria, melodia, accordi), con struttura intro / ritornello / strofa / outro. Le basi create sono
 * dell'utente: nessun problema di licenza.
 */
object BeatGen {
    enum class Instrument(val label: String, val emoji: String) {
        BELL("Campane", "🔔"), PIANO("Piano", "🎹"), RHODES("Rhodes", "🎷"), PLUCK("Pluck", "🎸"), SYNTH("Synth", "⚡"),
        MARIMBA("Marimba", "🪵"), PAD("Pad", "🌫"), FLUTE("Flauto", "🪈")
    }

    /** Famiglia ritmica: decide batteria, basso e "suono" del mix. */
    enum class Groove { TRAP, BOOMBAP, DEMBOW, AFRO, JERSEY }

    enum class Style(val label: String, val emoji: String, val bpm: Int, val groove: Groove, val instrument: Instrument, val desc: String) {
        TRAP("Trap", "🔥", 140, Groove.TRAP, Instrument.BELL, "808, hi-hat veloci, clap pesante"),
        DARK("Dark", "🌑", 150, Groove.TRAP, Instrument.FLUTE, "Trap cupa, scala armonica"),
        MELODIC("Melodico", "🌙", 130, Groove.TRAP, Instrument.PIANO, "Trap morbida per i ritornelli cantati"),
        DRILL("Drill NY", "🥶", 142, Groove.TRAP, Instrument.PLUCK, "Hi-hat saltellanti, 808 che scivola"),
        UKDRILL("Drill UK", "🇬🇧", 142, Groove.TRAP, Instrument.PIANO, "Charleston in terzina, rullanti spezzati, 808 lungo e scivolato"),
        JERSEY("Jersey club", "🛏", 145, Groove.JERSEY, Instrument.SYNTH, "Cassa in terzina sul 4, chop e cigolii, da ballare"),
        BOOMBAP("Boom bap", "📼", 90, Groove.BOOMBAP, Instrument.PIANO, "Rap anni '90: swing, rullante secco, vinile"),
        LOFI("Lo-fi", "☕", 84, Groove.BOOMBAP, Instrument.RHODES, "Accordi jazz, suono caldo e rilassato"),
        REGGAETON("Reggaeton", "💃", 96, Groove.DEMBOW, Instrument.SYNTH, "Ritmo dembow, si balla"),
        AFRO("Afro", "🌴", 106, Groove.AFRO, Instrument.MARIMBA, "Afrobeats: clave, shaker e marimba"),
    }

    enum class Section { INTRO, HOOK, VERSE, OUTRO }

    enum class Length(val label: String, val parts: List<Pair<Section, Int>>) {
        SHORT("Corta", listOf(Section.INTRO to 4, Section.HOOK to 8, Section.VERSE to 8, Section.HOOK to 8, Section.OUTRO to 4)),
        MEDIUM("Media", listOf(Section.INTRO to 4, Section.HOOK to 8, Section.VERSE to 16, Section.HOOK to 8, Section.OUTRO to 4)),
        LONG("Lunga", listOf(Section.INTRO to 4, Section.HOOK to 8, Section.VERSE to 16, Section.HOOK to 8, Section.VERSE to 16, Section.HOOK to 8, Section.OUTRO to 4));

        val bars: Int get() = parts.sumOf { it.second }
    }

    data class Settings(
        val style: Style = Style.TRAP,
        val instrument: Instrument = style.instrument,
        val bpm: Int = style.bpm,
        val key: Int = 9,              // 0..11, Do..Si
        val minor: Boolean = true,
        val length: Length = Length.MEDIUM,
        val hatRolls: Float = 0.6f,    // 0..1
        val slides: Boolean = true,
        val seed: Long = System.nanoTime(),
    )

    fun title(s: Settings): String =
        "${s.style.label} ${s.instrument.label.lowercase()} in ${KeyDetect.NOTE_NAMES[s.key]}${if (s.minor) "m" else ""} ${s.bpm} BPM #${abs(s.seed % 1000)}"

    /** Durata in secondi (senza la coda finale). */
    fun seconds(s: Settings): Double = s.length.bars * 4 * 60.0 / s.bpm

    fun generate(s: Settings, rate: Int, onProgress: (Float) -> Unit = {}): Pcm = Renderer(s, rate, onProgress).render()

    // ------------------------------------------------------------------------------------------

    private const val TABLE = 4096
    private val SINE = FloatArray(TABLE + 1) { sin(2 * PI * it / TABLE).toFloat() }

    /** Seno da tabella; [cycles] = fase in giri. */
    private fun sinT(cycles: Double): Float {
        val f = cycles - floor(cycles)
        val x = f * TABLE
        val i = x.toInt()
        val fr = (x - i).toFloat()
        return SINE[i] + (SINE[i + 1] - SINE[i]) * fr
    }

    private fun mtof(m: Double) = 440.0 * 2.0.pow((m - 69) / 12)

    private class Biquad {
        private var b0 = 1.0; private var b1 = 0.0; private var b2 = 0.0; private var a1 = 0.0; private var a2 = 0.0
        private var x1 = 0.0; private var x2 = 0.0; private var y1 = 0.0; private var y2 = 0.0

        // frequenza sempre sotto Nyquist, se no il filtro diventa instabile a frequenze di campionamento basse
        private fun w(rate: Int, f: Double) = 2 * PI * minOf(f, rate * 0.45) / rate
        fun hp(rate: Int, f: Double, q: Double = 0.707) = apply {
            val w = w(rate, f); val c = kotlin.math.cos(w); val a = sin(w) / (2 * q)
            set((1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + a, -2 * c, 1 - a)
        }
        fun lp(rate: Int, f: Double, q: Double = 0.707) = apply {
            val w = w(rate, f); val c = kotlin.math.cos(w); val a = sin(w) / (2 * q)
            set((1 - c) / 2, 1 - c, (1 - c) / 2, 1 + a, -2 * c, 1 - a)
        }
        fun bp(rate: Int, f: Double, q: Double) = apply {
            val w = w(rate, f); val c = kotlin.math.cos(w); val a = sin(w) / (2 * q)
            set(a, 0.0, -a, 1 + a, -2 * c, 1 - a)
        }
        private fun set(nb0: Double, nb1: Double, nb2: Double, na0: Double, na1: Double, na2: Double) {
            b0 = nb0 / na0; b1 = nb1 / na0; b2 = nb2 / na0; a1 = na1 / na0; a2 = na2 / na0
        }
        fun process(x: Float): Float {
            val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1; x1 = x.toDouble(); y2 = y1; y1 = y
            return y.toFloat()
        }
    }

    private val MINOR = intArrayOf(0, 2, 3, 5, 7, 8, 10)
    private val HARMONIC_MINOR = intArrayOf(0, 2, 3, 5, 7, 8, 11)
    private val MAJOR = intArrayOf(0, 2, 4, 5, 7, 9, 11)

    // Progressioni in gradi della scala (0 = tonica), le più usate nella trap.
    private val PROG_MINOR = listOf(
        intArrayOf(0, 5, 2, 6), intArrayOf(0, 3, 5, 4), intArrayOf(0, 5, 3, 4),
        intArrayOf(0, 6, 5, 6), intArrayOf(0, 2, 5, 4), intArrayOf(0, 0, 5, 3),
    )
    private val PROG_MAJOR = listOf(intArrayOf(0, 4, 5, 3), intArrayOf(0, 5, 3, 4), intArrayOf(5, 3, 0, 4), intArrayOf(0, 3, 5, 4))
    // Giri "jazz" per boom bap e lo-fi (con le settime): ii-V-i, i-iv-VII-III…
    private val PROG_JAZZ_MINOR = listOf(intArrayOf(0, 3, 6, 2), intArrayOf(1, 4, 0, 0), intArrayOf(0, 5, 1, 4), intArrayOf(3, 6, 2, 5))
    private val PROG_JAZZ_MAJOR = listOf(intArrayOf(1, 4, 0, 5), intArrayOf(0, 5, 1, 4), intArrayOf(3, 2, 1, 0), intArrayOf(0, 2, 3, 4))

    private class Note(val step: Double, val midi: Int, val len: Double, val vel: Float)
    private class Bass(val sample: Int, val midi: Int, val glide: Boolean, val vel: Float)

    private class Renderer(val s: Settings, val rate: Int, val onProgress: (Float) -> Unit) {
        val rnd = Random(s.seed)
        val stepLen = rate * 60.0 / s.bpm / 4  // un sedicesimo, in campioni
        val bars: List<Section>
        val dropBar: BooleanArray  // ultima battuta prima di un ritornello: break
        init {
            val list = ArrayList<Section>()
            s.length.parts.forEach { (sec, n) -> repeat(n) { list.add(sec) } }
            bars = list
            dropBar = BooleanArray(list.size) { i -> i + 1 < list.size && list[i] != Section.HOOK && list[i + 1] == Section.HOOK }
        }
        val total = (bars.size * 16 * stepLen).toInt()
        val n = total + 2 * rate
        val drumL = FloatArray(n); val drumR = FloatArray(n)
        val bass = FloatArray(n)
        val mel = FloatArray(n)
        val pad = FloatArray(n)
        val duck = FloatArray(n) { 1f }

        val groove = s.style.groove
        val trap = groove == Groove.TRAP
        val jazzy = groove == Groove.BOOMBAP
        val scale = when {
            !s.minor -> MAJOR
            s.style == Style.DARK || s.style == Style.DRILL || s.style == Style.UKDRILL -> HARMONIC_MINOR
            else -> MINOR
        }
        val prog = when {
            jazzy -> if (s.minor) PROG_JAZZ_MINOR else PROG_JAZZ_MAJOR
            else -> if (s.minor) PROG_MINOR else PROG_MAJOR
        }.let { it[rnd.nextInt(it.size)] }
        val chordBars = if (s.style == Style.MELODIC || s.style == Style.LOFI) 2 else 1
        /** Swing: i sedicesimi "in levare" arrivano un po' in ritardo (groove alla MPC). */
        val swing = when (s.style) { Style.BOOMBAP -> 0.22; Style.LOFI -> 0.28; Style.AFRO -> 0.12; else -> 0.0 }

        fun at(step: Double): Int {
            val i = floor(step)
            val sw = if (swing > 0 && step == i && i.toLong() % 2 == 1L) swing else 0.0
            return ((step + sw) * stepLen).toInt()
        }
        fun degreeAt(bar: Int) = prog[(bar / chordBars) % prog.size]
        /** Nota MIDI del grado [deg] della scala (anche fuori ottava) sopra la tonica [base]. */
        fun noteOf(deg: Int, base: Int): Int {
            val oct = Math.floorDiv(deg, 7); val d = Math.floorMod(deg, 7)
            return base + s.key + scale[d] + 12 * oct
        }

        fun render(): Pcm {
            drums(); onProgress(0.15f)
            bass808(); onProgress(0.3f)
            melody(); onProgress(0.6f)
            pads(); onProgress(0.7f)
            return mix().also { onProgress(1f) }
        }

        // --- batteria -------------------------------------------------------------------------

        fun drums() {
            when (groove) {
                Groove.TRAP -> trapDrums()
                Groove.BOOMBAP -> boomBapDrums()
                Groove.DEMBOW -> dembowDrums()
                Groove.AFRO -> afroDrums()
                Groove.JERSEY -> jerseyDrums()
            }
            // piatto all'ingresso di ogni ritornello
            for (b in bars.indices) if (bars[b] == Section.HOOK && (b == 0 || bars[b - 1] != Section.HOOK)) crash(at(b * 16.0), 0.7f)
        }

        /** Parti comuni a tutti i generi: intro/outro e break prima del ritornello. Ritorna il limite di step della battuta (o -1 = salta). */
        fun barLimit(b: Int, sec: Section, base: Double): Int {
            if (sec == Section.OUTRO) return -1
            if (sec == Section.INTRO) {
                if (b == bars.indexOfFirst { it == Section.INTRO } + 3 || dropBar[b]) riser(base, 16.0)
                return -1
            }
            if (dropBar[b]) { riser(base + 8, 8.0); return 8 }
            return 16
        }
        /** Ultima battuta di una frase da 4 (e non un break): ci va un fill. */
        fun fillBar(b: Int) = b % 4 == 3 && !dropBar[b] && b + 1 < bars.size && bars[b + 1] != Section.OUTRO

        fun boomBapDrums() {
            val lofi = s.style == Style.LOFI
            val kickVar = listOf(intArrayOf(0, 10), intArrayOf(0, 7, 10), intArrayOf(0, 3, 10), intArrayOf(0, 10, 11), intArrayOf(0, 6, 9))
            val myKicks = List(4) { kickVar[rnd.nextInt(kickVar.size)] }
            for ((b, sec) in bars.withIndex()) {
                val base = b * 16.0
                val limit = barLimit(b, sec, base)
                if (limit < 0) continue
                val v = if (lofi) 0.75f else 1f
                for (k in myKicks[b % 4]) if (k < limit) kick(at(base + k), if (k == 0) v else v * 0.8f)
                // rullante sul 2 e sul 4 (tempo pieno), con qualche colpo fantasma
                for (sn in intArrayOf(4, 12)) if (sn < limit) snare(at(base + sn), v)
                if (rnd.nextFloat() < 0.35f && 7 < limit) snare(at(base + 7), v * 0.25f)
                if (fillBar(b) && rnd.nextFloat() < 0.6f) { snare(at(base + 14), v * 0.5f); snare(at(base + 15), v * 0.7f) }
                // charleston in ottavi, con sedicesimi fantasma (lo swing fa il resto)
                for (st in 0 until limit) {
                    if (st % 2 == 0) hat(at(base + st), if (st % 4 == 0) 0.75f else 0.55f, b + st)
                    else if (rnd.nextFloat() < s.hatRolls * 0.35f) hat(at(base + st), 0.25f, b + st)
                }
                if (!lofi && b % 2 == 1 && 14 < limit && rnd.nextFloat() < 0.5f) openHat(at(base + 14), 0.4f)
            }
        }

        fun dembowDrums() {
            for ((b, sec) in bars.withIndex()) {
                val base = b * 16.0
                val limit = barLimit(b, sec, base)
                if (limit < 0) continue
                val verseLight = sec == Section.VERSE && b % 8 < 2  // inizio strofa più leggero
                for (k in intArrayOf(0, 4, 8, 12)) if (k < limit) kick(at(base + k), if (k == 0) 1f else 0.85f)
                // il "dembow": rullante sul 4°, 7°, 12° e 15° sedicesimo
                if (!verseLight) for (sn in intArrayOf(3, 6, 11, 14)) if (sn < limit) snare(at(base + sn), 0.85f)
                for (st in 2 until limit step 4) hat(at(base + st), 0.7f, b + st)
                for (st in 0 until limit step 4) if (rnd.nextFloat() < s.hatRolls * 0.5f) hat(at(base + st + 1), 0.35f, b + st)
                if (sec == Section.HOOK && b % 2 == 1 && 14 < limit) openHat(at(base + 10), 0.45f)
                // timbales nel fill
                if (fillBar(b)) for ((i, st) in intArrayOf(12, 13, 14, 15).withIndex()) tom(at(base + st), 0.6f + 0.1f * i, 220.0 - 30 * i)
            }
        }

        fun afroDrums() {
            val clave = intArrayOf(0, 3, 6, 10, 12)  // clave 3-2
            for ((b, sec) in bars.withIndex()) {
                val base = b * 16.0
                val limit = barLimit(b, sec, base)
                if (limit < 0) continue
                val kicks = if (b % 2 == 0) intArrayOf(0, 7, 8) else intArrayOf(0, 8, 14)
                for (k in kicks) if (k < limit) kick(at(base + k), if (k == 0) 1f else 0.8f)
                for (c in intArrayOf(4, 12)) if (c < limit) clap(at(base + c), 0.55f)
                for (c in clave) if (c < limit) rim(at(base + c), 0.6f)
                // shaker: tutti i sedicesimi, accento in levare
                for (st in 0 until limit) hat(at(base + st), if (st % 2 == 1) 0.5f else 0.28f, b + st, shaker = true)
                if (fillBar(b)) for ((i, st) in intArrayOf(12, 13, 14, 15).withIndex()) tom(at(base + st), 0.55f + 0.1f * i, 200.0 - 25 * i)
            }
        }

        fun jerseyDrums() {
            for ((b, sec) in bars.withIndex()) {
                val base = b * 16.0
                val limit = barLimit(b, sec, base)
                if (limit < 0) continue
                // la cassa jersey: 1, 2, 3 e poi la terzina sul 4 ("boom boom boom ba-ba-boom")
                val kicks = if (b % 2 == 0) doubleArrayOf(0.0, 4.0, 8.0, 12.0, 12.0 + 4.0 / 3, 12.0 + 8.0 / 3)
                            else doubleArrayOf(0.0, 4.0, 6.0, 8.0, 12.0, 14.0)
                for (k in kicks) if (k < limit) kick(at(base + k), if (k % 4 == 0.0) 1f else 0.8f)
                for (c in intArrayOf(4, 12)) if (c < limit) clap(at(base + c), 0.8f)
                for (st in 2 until limit step 4) hat(at(base + st), 0.6f, b + st)
                if (rnd.nextFloat() < s.hatRolls && 14 < limit) roll(base + 14, 2.0, 3, b)
                // cigolii / chop: brevi "vocali" acute in levare, sulle note dell'accordo
                if (sec == Section.HOOK || rnd.nextFloat() < 0.5f) {
                    for (st in intArrayOf(3, 7, 10, 15)) if (st < limit && rnd.nextFloat() < 0.6f) {
                        chop(at(base + st), noteOf(degreeAt(b) + intArrayOf(0, 2, 4, 7)[rnd.nextInt(4)], 72), 0.5f)
                    }
                }
            }
        }

        /** Chop vocale sintetico: impulso filtrato da due formanti ("ah"/"eh"), cortissimo. */
        fun chop(p: Int, midi: Int, vel: Float) {
            val f = mtof(midi.toDouble())
            val vowel = if (rnd.nextBoolean()) doubleArrayOf(800.0, 1200.0) else doubleArrayOf(500.0, 1900.0)
            val f1 = Biquad().bp(rate, vowel[0], 4.0); val f2 = Biquad().bp(rate, vowel[1], 5.0)
            val len = (rate * 0.11).toInt()
            var ph = 0.0
            for (i in 0 until len) {
                val t = i.toDouble() / rate
                ph += f * (1 + 0.04 * exp(-t * 40)) / rate
                val src = (2 * (ph - floor(ph)) - 1).toFloat()
                val v = (f1.process(src) + f2.process(src) * 0.7f) * exp(-t * 18).toFloat() * minOf(1f, (t / 0.004).toFloat()) * vel * 0.9f
                add(drumL, drumR, p + i, v, if (i % 2 == 0) 0.2f else -0.2f)
            }
        }

        fun ukDrillDrums() {
            // charleston su griglia di terzine (24 per battuta): il "rotolare" tipico della drill inglese
            val tripHats = intArrayOf(0, 3, 5, 6, 9, 11, 12, 15, 17, 18, 21, 23)
            for ((b, sec) in bars.withIndex()) {
                val base = b * 16.0
                val limit = barLimit(b, sec, base)
                if (limit < 0) continue
                val kicks = if (b % 2 == 0) doubleArrayOf(0.0, 11.0) else doubleArrayOf(0.0, 3.0, 10.0)
                for (k in kicks) if (k < limit) kick(at(base + k), if (k == 0.0) 1f else 0.75f)
                // rullante sul 3 e colpi spezzati (sul "4 e" o anticipati) che cambiano ogni battuta
                if (8 < limit || dropBar[b]) clap(at(base + 8), 1f)
                val extra = when (b % 4) { 1 -> 14.0; 3 -> 13.0; else -> if (rnd.nextFloat() < 0.4f) 15.0 else -1.0 }
                if (extra in 0.0..(limit - 1.0)) clap(at(base + extra), 0.75f)
                for (h in tripHats) {
                    val st = h * 16.0 / 24
                    if (st < limit && (h % 3 == 0 || rnd.nextFloat() < 0.75f)) hat(at(base + st), if (h % 6 == 0) 0.8f else 0.5f, b + h)
                }
                if (rnd.nextFloat() < s.hatRolls * 0.45f && 12 < limit) roll(base + 12, 4.0, 6, b)
            }
        }

        fun trapDrums() {
            if (s.style == Style.UKDRILL) { ukDrillDrums(); return }
            val kickVar = listOf(intArrayOf(0, 10), intArrayOf(0, 7, 10), intArrayOf(0, 11), intArrayOf(0, 3, 10), intArrayOf(0, 10, 14), intArrayOf(0, 6, 11))
            val myKicks = List(4) { kickVar[rnd.nextInt(kickVar.size)] }
            for ((b, sec) in bars.withIndex()) {
                val base = b * 16.0
                val drop = dropBar[b]
                val limit = barLimit(b, sec, base)
                if (limit < 0) continue
                // kick (in trap lo fa soprattutto l'808: qui dà il colpo)
                val kicks = if (s.style == Style.DRILL) intArrayOf(0, if (b % 2 == 0) 10 else 6) else myKicks[b % 4]
                for (k in kicks) if (k < limit) { kick(at(base + k), if (k == 0) 1f else 0.8f) }
                // clap + snare sul terzo battito (metà tempo)
                if (8 < limit || drop) clap(at(base + 8), 1f)
                if (s.style == Style.DRILL && b % 2 == 1 && 14 < limit) clap(at(base + 14), 0.85f)
                if (s.style != Style.DRILL && rnd.nextFloat() < 0.25f && 15 < limit) clap(at(base + 15), 0.35f)
                hats(b, base, limit, sec)
                if ((s.style == Style.TRAP || s.style == Style.DARK) && sec == Section.HOOK && b % 4 == 3 && 14 < limit) openHat(at(base + 14), 0.6f)
            }
        }

        fun hats(b: Int, base: Double, limit: Int, sec: Section) {
            val dense = sec == Section.VERSE && s.style != Style.MELODIC
            if (s.style == Style.DRILL) {
                // charleston "saltellante" della drill, ottavi in terzine sfalsati
                val pat = doubleArrayOf(0.0, 2.0, 3.0, 5.0, 6.0, 8.0, 10.0, 11.0, 13.0, 14.0)
                for (p in pat) if (p < limit) hat(at(base + p), if (p % 4 == 0.0) 0.9f else 0.6f, b + p.toInt())
                if (rnd.nextFloat() < s.hatRolls * 0.4f && 12 < limit) roll(base + 12, 4.0, 6, b)
                return
            }
            var step = 0
            while (step < limit) {
                val beatStart = step % 4 == 0
                val rollHere = beatStart && step >= 4 && step + 4 <= limit && (step == 12 || step == 4 && b % 2 == 1) &&
                    rnd.nextFloat() < s.hatRolls * (if (sec == Section.HOOK) 0.8f else 0.55f)
                if (rollHere) {
                    // rullata: sedicesimi in terzina o trentaduesimi, sul battito intero o sulla seconda metà
                    val kind = rnd.nextInt(3)
                    when (kind) {
                        0 -> roll(base + step, 4.0, 8, b)           // 1/32
                        1 -> roll(base + step, 4.0, 6, b)           // terzine di 1/16
                        else -> { hat(at(base + step), 0.8f, b); hat(at(base + step + 1), 0.5f, b); roll(base + step + 2, 2.0, 6, b) }
                    }
                    step += 4
                    continue
                }
                val every = if (dense || s.style == Style.DARK) 1 else 2
                if (step % every == 0) hat(at(base + step), if (step % 4 == 0) 0.9f else if (step % 2 == 0) 0.65f else 0.45f, b + step)
                step++
            }
        }

        fun roll(start: Double, steps: Double, hits: Int, seed: Int) {
            for (i in 0 until hits) {
                val v = 0.4f + 0.5f * i / hits  // crescendo
                hat(at(start + steps * i / hits), v, seed + i)
            }
        }

        fun kick(p: Int, vel: Float) {
            val len = (rate * 0.35).toInt()
            var ph = 0.0
            // trap: cassa lunga (l'808 fa il resto); boom bap: secca e "di legno"; dembow/afro: tonda e corta
            val (fLow, fSweep, decay, drive) = when (groove) {
                Groove.TRAP -> listOf(45.0, 120.0, 10.0, 1.6)
                Groove.BOOMBAP -> listOf(52.0, 150.0, 15.0, 2.2)
                Groove.DEMBOW -> listOf(50.0, 110.0, 12.0, 1.8)
                Groove.AFRO -> listOf(55.0, 100.0, 13.0, 1.5)
                Groove.JERSEY -> listOf(50.0, 130.0, 13.0, 2.0)
            }
            for (i in 0 until len) {
                val t = i.toDouble() / rate
                ph += (fLow + fSweep * exp(-t * 32)) / rate
                val v = tanh(drive * sinT(ph)) * exp(-t * decay) + (rnd.nextFloat() - 0.5) * exp(-t * 500) * (if (groove == Groove.BOOMBAP) 0.7 else 0.4)
                add(drumL, drumR, p + i, (v * vel * 0.55).toFloat(), 0f)
            }
            duckAt(p, 0.25f)
        }

        fun clap(p: Int, vel: Float) {
            val bpf = Biquad().bp(rate, 1400.0, 0.9)
            val hpf = Biquad().hp(rate, 900.0)
            val len = (rate * 0.32).toInt()
            var ph = 0.0
            for (i in 0 until len) {
                val t = i.toDouble() / rate
                // tre colpi ravvicinati (le mani) e poi la coda
                val burst = listOf(0.0, 0.009, 0.018).sumOf { o -> if (t >= o) exp(-(t - o) * 140) else 0.0 } + exp(-t * 16) * 0.55
                val noise = rnd.nextFloat() * 2 - 1
                val clapV = bpf.process((noise * burst).toFloat())
                ph += 185.0 / rate
                val snare = hpf.process(noise) * exp(-t * 22) * 0.35 + sinT(ph) * exp(-t * 28) * 0.4
                val v = (clapV * 1.7 + snare) * vel * 0.5
                add(drumL, drumR, p + i, v.toFloat(), 0f)
            }
        }

        fun hat(p: Int, vel: Float, seed: Int, open: Boolean = false, shaker: Boolean = false) {
            val hpf = Biquad().hp(rate, if (shaker) 5500.0 else 7500.0, 0.9)
            val len = (rate * if (open) 0.3 else if (shaker) 0.08 else 0.06).toInt()
            val decay = if (open) 11.0 else if (shaker) 45.0 else 70.0
            val pan = if (seed % 2 == 0) -0.25f else 0.25f  // un po' a destra e a sinistra
            // rumore + onde quadre "metalliche" come nell'808 originale
            val freqs = doubleArrayOf(205.3, 304.4, 369.6, 522.7, 540.0, 800.0)
            val phs = DoubleArray(6)
            for (i in 0 until len) {
                val t = i.toDouble() / rate
                var metal = 0.0
                for (k in 0 until 6) { phs[k] += freqs[k] * 2.0 / rate; metal += if (phs[k] % 1.0 < 0.5) 1.0 else -1.0 }
                val raw = (rnd.nextFloat() * 2 - 1) * 0.6 + (if (shaker) 0.0 else metal / 6 * 0.5)
                // lo shaker ha un piccolo attacco (i granelli che partono)
                val att = if (shaker) minOf(1.0, t / 0.008) else 1.0
                val v = hpf.process(raw.toFloat()) * exp(-t * decay) * att * vel * 0.3
                add(drumL, drumR, p + i, v.toFloat(), pan)
            }
        }

        fun openHat(p: Int, vel: Float) = hat(p, vel, 0, open = true)

        /** Rullante acustico (boom bap) o secco e alto (reggaeton). */
        fun snare(p: Int, vel: Float) {
            val dembow = groove == Groove.DEMBOW
            val bpf = Biquad().bp(rate, if (dembow) 3200.0 else 2200.0, 0.7)
            val lpf = Biquad().lp(rate, 9000.0)
            val len = (rate * (if (dembow) 0.16 else 0.28)).toInt()
            val f1 = if (dembow) 260.0 else 185.0
            var p1 = 0.0; var p2 = 0.0
            val noiseDecay = if (dembow) 34.0 else 17.0
            for (i in 0 until len) {
                val t = i.toDouble() / rate
                p1 += f1 * (1 + 0.5 * exp(-t * 60)) / rate; p2 += f1 * 1.72 / rate
                val noise = rnd.nextFloat() * 2 - 1
                val body = (sinT(p1) * 0.7 + sinT(p2) * 0.3) * exp(-t * 30)
                val wires = lpf.process(bpf.process(noise) * 1.6f + noise * 0.25f) * exp(-t * noiseDecay)
                val v = tanh(1.4 * (body * 0.6 + wires)) * vel * 0.5
                add(drumL, drumR, p + i, v.toFloat(), 0f)
            }
        }

        /** Rimshot / legnetto della clave. */
        fun rim(p: Int, vel: Float) {
            val bpf = Biquad().bp(rate, 1700.0, 5.0)
            val len = (rate * 0.06).toInt()
            var ph = 0.0
            for (i in 0 until len) {
                val t = i.toDouble() / rate
                ph += 820.0 / rate
                val v = (bpf.process(rnd.nextFloat() * 2 - 1) * 2.5 + sinT(ph) * 0.5) * exp(-t * 70) * vel * 0.35
                add(drumL, drumR, p + i, v.toFloat(), 0.35f)
            }
        }

        fun tom(p: Int, vel: Float, f: Double) {
            val len = (rate * 0.3).toInt()
            var ph = 0.0
            for (i in 0 until len) {
                val t = i.toDouble() / rate
                ph += f * (1 + 0.3 * exp(-t * 25)) / rate
                val v = sinT(ph) * exp(-t * 11) * vel * 0.4
                add(drumL, drumR, p + i, v.toFloat(), -0.2f)
            }
        }

        /** Piatto: rumore "metallico" lungo, aperto in stereo. */
        fun crash(p: Int, vel: Float) {
            val hpl = Biquad().hp(rate, 5000.0); val hpr = Biquad().hp(rate, 5200.0)
            val len = (rate * 2.2).toInt()
            for (i in 0 until len) {
                val t = i.toDouble() / rate
                val env = exp(-t * 2.2) * minOf(1.0, t / 0.002) * vel * 0.16
                val l = hpl.process(rnd.nextFloat() * 2 - 1) * env
                val r = hpr.process(rnd.nextFloat() * 2 - 1) * env
                if (p + i < n) { drumL[p + i] += l.toFloat(); drumR[p + i] += r.toFloat() }
            }
        }

        /** Rumore che sale prima del ritornello. */
        fun riser(startStep: Double, steps: Double) {
            val p = at(startStep)
            val len = at(steps)
            val hpf = Biquad().hp(rate, 2000.0)
            for (i in 0 until len) {
                val x = i.toDouble() / len
                val v = hpf.process(rnd.nextFloat() * 2 - 1) * x * x * 0.12
                add(drumL, drumR, p + i, v.toFloat(), if (i % 2 == 0) 0.3f else -0.3f)
            }
        }

        fun add(l: FloatArray, r: FloatArray, i: Int, v: Float, pan: Float) {
            if (i < 0 || i >= l.size) return
            l[i] += v * (1 - pan); r[i] += v * (1 + pan)
        }

        fun duckAt(p: Int, depth: Float) {
            val len = (rate * 0.25).toInt()
            for (i in 0 until len) {
                if (p + i >= duck.size) break
                val g = 1f - depth * exp(-i.toDouble() / rate * 12).toFloat()
                if (g < duck[p + i]) duck[p + i] = g
            }
        }

        // --- 808 ------------------------------------------------------------------------------

        fun bass808() {
            val notes = ArrayList<Bass>()
            val patterns = listOf(intArrayOf(0, 10), intArrayOf(0, 7, 10), intArrayOf(0, 11, 14), intArrayOf(0, 3, 10), intArrayOf(0, 6, 10, 14))
            val myPat = List(4) { patterns[rnd.nextInt(patterns.size)] }
            val boomPats = listOf(intArrayOf(0, 7, 10), intArrayOf(0, 3, 10), intArrayOf(0, 10, 11), intArrayOf(0, 6, 9, 12))
            val boomBass = List(4) { boomPats[rnd.nextInt(boomPats.size)] }
            for ((b, sec) in bars.withIndex()) {
                if (sec == Section.INTRO || sec == Section.OUTRO) continue
                val base = b * 16.0
                val root = noteOf(degreeAt(b), 24).let { if (it < 28) it + 12 else it }  // tra Mi1 e Re#2
                val pat = when {
                    s.style == Style.DRILL -> intArrayOf(0, 3, 6, 10, 14).filter { it == 0 || rnd.nextFloat() < 0.6f }.toIntArray()
                    groove == Groove.BOOMBAP -> boomBass[b % 4]
                    groove == Groove.DEMBOW -> intArrayOf(0, 6, 8, 14)
                    groove == Groove.AFRO -> if (b % 2 == 0) intArrayOf(0, 3, 6, 10) else intArrayOf(0, 6, 10, 12)
                    groove == Groove.JERSEY -> intArrayOf(0, 8, 14)
                    s.style == Style.UKDRILL -> if (b % 2 == 0) intArrayOf(0, 6, 11) else intArrayOf(0, 3, 10, 14)
                    else -> myPat[b % 4]
                }
                val limit = if (dropBar[b]) 8 else 16
                for ((i, st) in pat.withIndex()) {
                    if (st >= limit) continue
                    var m = root
                    // ogni tanto la quinta o l'ottava sopra, tipico dei giri di 808
                    if (i > 0 && rnd.nextFloat() < 0.35f) m = if (rnd.nextBoolean()) root + 7 else root + 12
                    val glideP = when { s.style == Style.DRILL -> 0.8f; s.style == Style.UKDRILL -> 0.9f; groove == Groove.BOOMBAP -> 0f; groove == Groove.TRAP -> 0.45f; else -> 0.25f }
                    val glide = s.slides && i == pat.size - 1 && rnd.nextFloat() < glideP
                    notes.add(Bass(at(base + st), m, glide, if (i == 0) 1f else 0.85f))
                    duckAt(at(base + st), 0.3f)
                }
                if (dropBar[b]) notes.add(Bass(at(base + 8), -1, false, 0f))  // silenzio nel break
            }
            notes.add(Bass(total, -1, false, 0f))
            val decay = when (s.style) {
                Style.DARK -> 0.7; Style.MELODIC -> 1.1
                Style.BOOMBAP -> 0.32; Style.LOFI -> 0.45; Style.REGGAETON -> 0.38; Style.AFRO -> 0.3
                else -> 0.9
            }
            // l'808 della trap è saturo; il basso del boom bap/lo-fi è più tondo
            val drive = when (groove) { Groove.TRAP -> 2.4; Groove.BOOMBAP -> 1.2; else -> 1.8 }
            val punch = if (trap) 0.45 else 0.15
            var phase = 0.0
            for (k in 0 until notes.size - 1) {
                val nt = notes[k]
                if (nt.midi < 0) continue
                val next = notes[k + 1]
                val end = minOf(next.sample, nt.sample + (rate * 2.5).toInt(), bass.size)
                val f0 = mtof(nt.midi.toDouble())
                val f1 = if (nt.glide && next.midi >= 0) mtof(next.midi.toDouble()) else f0
                val glideLen = (rate * if (s.style == Style.UKDRILL) 0.2 else 0.09).toInt()  // la drill UK scivola lenta
                val len = end - nt.sample
                val prevGlide = k > 0 && notes[k - 1].glide && notes[k - 1].midi >= 0
                for (i in 0 until len) {
                    val t = i.toDouble() / rate
                    val fromEnd = len - i
                    var f = if (nt.glide && fromEnd < glideLen) f0 * (f1 / f0).pow(1.0 - fromEnd.toDouble() / glideLen) else f0
                    if (!prevGlide) f *= 1 + punch * exp(-t * 55)  // "punch" iniziale
                    phase += f / rate
                    val attack = if (prevGlide) 1.0 else minOf(1.0, t / 0.003)
                    val release = if (nt.glide) 1.0 else minOf(1.0, fromEnd / (rate * 0.008))
                    val env = attack * release * exp(-t / decay) * nt.vel
                    // saturazione: armoniche che fanno sentire l'808 anche su casse piccole
                    val y = tanh(drive * sinT(phase)) / tanh(drive) * env * 0.62
                    bass[nt.sample + i] += y.toFloat()
                }
            }
        }

        // --- melodia --------------------------------------------------------------------------

        fun melody() {
            val density = when (s.style) {
                Style.MELODIC -> 0.5f; Style.TRAP -> 0.38f; Style.DARK -> 0.3f; Style.DRILL -> 0.34f; Style.UKDRILL -> 0.3f; Style.JERSEY -> 0.4f
                Style.BOOMBAP -> 0.3f; Style.LOFI -> 0.28f; Style.REGGAETON -> 0.42f; Style.AFRO -> 0.46f
            }
            val base = when (s.instrument) {
                Instrument.PIANO, Instrument.PAD, Instrument.RHODES -> 60; Instrument.FLUTE, Instrument.SYNTH, Instrument.MARIMBA -> 67; else -> 72
            }
            // motivo di 2 battute: ritmo e "forma" (indici sugli accordi), poi adattato ad ogni accordo
            data class M(val step: Int, val idx: Int, val len: Int)
            val motif = ArrayList<M>()
            var idx = 2
            var step = 0
            while (step < 32) {
                val onBeat = step % 4 == 0
                if (step == 0 || rnd.nextFloat() < density * (if (onBeat) 1.6f else 1f)) {
                    idx = (idx + rnd.nextInt(5) - 2).coerceIn(0, 6)
                    val len = listOf(1, 2, 2, 3, 4).let { it[rnd.nextInt(it.size)] }
                    motif.add(M(step, idx, len))
                    step += if (s.instrument == Instrument.FLUTE || s.instrument == Instrument.PAD) maxOf(len, 2) else 1
                    // reggaeton e afro: le note cadono volentieri sul ritmo della clave/dembow
                    if (!trap && !jazzy && step % 2 == 1 && rnd.nextFloat() < 0.5f) step++
                } else step++
            }
            val notes = ArrayList<Note>()
            for ((b, sec) in bars.withIndex()) {
                if (b % 2 != 0) continue
                val vel = when (sec) { Section.HOOK -> 0.9f; Section.VERSE -> 0.6f; else -> 0.75f }
                for (m in motif) {
                    val bar = b + m.step / 16
                    if (bar >= bars.size) continue
                    if (sec == Section.VERSE && rnd.nextFloat() < 0.3f) continue  // strofa più vuota: spazio alla voce
                    // indice 0..6 sui toni dell'accordo su due ottave (1,3,5,8,10,12,15)
                    val chordDeg = degreeAt(bar)
                    val deg = chordDeg + intArrayOf(0, 2, 4, 7, 9, 11, 14)[m.idx]
                    val midi = noteOf(deg, base)
                    notes.add(Note(b * 16.0 + m.step, midi, m.len.toDouble(), vel))
                    if (sec == Section.HOOK && s.instrument == Instrument.BELL) notes.add(Note(b * 16.0 + m.step, midi + 12, m.len.toDouble(), vel * 0.3f))
                }
            }
            for ((i, nt) in notes.withIndex()) {
                renderNote(at(nt.step), (nt.len * stepLen).toInt(), nt.midi, nt.vel)
                if (i % 50 == 0) onProgress(0.3f + 0.3f * i / notes.size)
            }
        }

        fun renderNote(p: Int, dur: Int, midi: Int, vel: Float) {
            val f = mtof(midi.toDouble())
            when (s.instrument) {
                Instrument.BELL -> {
                    val len = (rate * 1.8).toInt()
                    var pc = 0.0; var pm = 0.0
                    for (i in 0 until len) {
                        if (p + i >= mel.size) break
                        val t = i.toDouble() / rate
                        pc += f / rate; pm += f * 2.0 / rate
                        val index = 2.2 * exp(-t * 6) + 0.25
                        val y = sinT(pc + index * sinT(pm) / (2 * PI)) * exp(-t * 2.4) + sinT(pc * 4.01) * 0.12 * exp(-t * 9)
                        mel[p + i] += (y * vel * 0.22 * minOf(1.0, t / 0.002)).toFloat()
                    }
                }
                Instrument.PIANO -> {
                    val len = minOf(dur + (rate * 0.6).toInt(), (rate * 2.2).toInt())
                    val ph = DoubleArray(6)
                    for (i in 0 until len) {
                        if (p + i >= mel.size) break
                        val t = i.toDouble() / rate
                        var y = 0.0
                        for (h in 1..6) {
                            ph[h - 1] += f * h * sqrt(1 + 0.0004 * h * h) / rate
                            y += sinT(ph[h - 1]) / h.toDouble().pow(1.3) * exp(-t * (1.0 + 0.9 * h))
                        }
                        val release = if (i > dur) exp(-(i - dur).toDouble() / rate * 8) else 1.0
                        mel[p + i] += (y * vel * 0.2 * release * minOf(1.0, t / 0.003)).toFloat()
                    }
                }
                Instrument.PLUCK -> {
                    // Karplus-Strong: corda pizzicata
                    val period = maxOf(2, (rate / f).toInt())
                    val buf = FloatArray(period) { rnd.nextFloat() * 2 - 1 }
                    var prev = 0f
                    for (k in buf.indices) { buf[k] = (buf[k] + prev) * 0.5f; prev = buf[k] }  // attacco meno ruvido
                    val len = (rate * 1.4).toInt()
                    var j = 0
                    for (i in 0 until len) {
                        if (p + i >= mel.size) break
                        val a = buf[j]; val b2 = buf[(j + 1) % period]
                        buf[j] = (a + b2) * 0.5f * 0.995f
                        mel[p + i] += a * vel * 0.32f
                        j = (j + 1) % period
                    }
                }
                Instrument.PAD -> synthPad(mel, p, dur + (rate * 0.15).toInt(), listOf(midi), vel * 0.5f, attack = 0.05, cutoff = 2400.0)
                Instrument.RHODES -> {
                    // piano elettrico: FM 1:1 con "campanella" sull'attacco e tremolo leggero
                    val len = minOf(dur + (rate * 0.5).toInt(), (rate * 2.5).toInt())
                    var pc = 0.0; var pm = 0.0; var pb = 0.0
                    for (i in 0 until len) {
                        if (p + i >= mel.size) break
                        val t = i.toDouble() / rate
                        pc += f / rate; pm += f / rate; pb += f * 14.0 / rate
                        val index = 0.9 * exp(-t * 4) + 0.15
                        val trem = 1 + 0.12 * sinT(t * 4.5)
                        val release = if (i > dur) exp(-(i - dur).toDouble() / rate * 7) else 1.0
                        val y = (sinT(pc + index * sinT(pm) / (2 * PI)) + sinT(pb) * 0.08 * exp(-t * 40)) * exp(-t * 1.3) * trem * release
                        mel[p + i] += (y * vel * 0.24 * minOf(1.0, t / 0.002)).toFloat()
                    }
                }
                Instrument.SYNTH -> {
                    // synth "pluck" del reggaeton: due seghe stonate con filtro che si chiude
                    val len = minOf(dur + (rate * 0.2).toInt(), (rate * 1.2).toInt())
                    var p1 = 0.0; var p2 = 0.0; var lp = 0.0
                    for (i in 0 until len) {
                        if (p + i >= mel.size) break
                        val t = i.toDouble() / rate
                        p1 += f * 0.996 / rate; p2 += f * 1.004 / rate
                        val saw = (2 * (p1 - floor(p1)) - 1) + (2 * (p2 - floor(p2)) - 1)
                        val cut = 600 + 5000 * exp(-t * 9)
                        lp += (saw - lp) * (1 - exp(-2 * PI * cut / rate))
                        val release = if (i > dur) exp(-(i - dur).toDouble() / rate * 20) else 1.0
                        mel[p + i] += (lp * exp(-t * 2.5) * release * vel * 0.16 * minOf(1.0, t / 0.002)).toFloat()
                    }
                }
                Instrument.MARIMBA -> {
                    val len = (rate * 0.8).toInt()
                    var p1 = 0.0; var p2 = 0.0
                    for (i in 0 until len) {
                        if (p + i >= mel.size) break
                        val t = i.toDouble() / rate
                        p1 += f / rate; p2 += f * 3.93 / rate
                        val y = sinT(p1) * exp(-t * 5.5) + sinT(p2) * 0.35 * exp(-t * 30)
                        mel[p + i] += (y * vel * 0.3 * minOf(1.0, t / 0.001)).toFloat()
                    }
                }
                Instrument.FLUTE -> {
                    val len = dur + (rate * 0.08).toInt()
                    var ph = 0.0
                    val lpf = Biquad().lp(rate, 2500.0)
                    for (i in 0 until len) {
                        if (p + i >= mel.size) break
                        val t = i.toDouble() / rate
                        val vib = if (t > 0.18) 1 + 0.006 * sinT(t * 5.2) else 1.0
                        ph += f * vib / rate
                        val env = minOf(1.0, t / 0.06) * (if (i > dur) exp(-(i - dur).toDouble() / rate * 30) else 1.0)
                        val breath = lpf.process(rnd.nextFloat() * 2 - 1) * 0.08
                        val y = (sinT(ph) + 0.18 * sinT(ph * 2) + 0.06 * sinT(ph * 3) + breath) * env
                        mel[p + i] += (y * vel * 0.2).toFloat()
                    }
                }
            }
        }

        fun pads() {
            // tappeto di accordi nei ritornelli (e nella intro/outro, dove c'è solo melodia)
            for ((b, sec) in bars.withIndex()) {
                if (b % chordBars != 0) continue
                if (sec == Section.VERSE && !jazzy) continue  // lo-fi e boom bap: gli accordi ci sono sempre
                val deg = degreeAt(b)
                val chord = mutableListOf(noteOf(deg, 48), noteOf(deg + 2, 48), noteOf(deg + 4, 48))
                if (jazzy) chord.add(noteOf(deg + 6, 48))  // settima
                val vel = (if (sec == Section.HOOK) 0.32f else 0.42f) * (if (jazzy && sec == Section.VERSE) 0.7f else 1f)
                synthPad(pad, at(b * 16.0), at(16.0 * chordBars), chord, vel, attack = 0.35, cutoff = if (jazzy) 900.0 else 1300.0)
            }
        }

        fun synthPad(out: FloatArray, p: Int, dur: Int, notes: List<Int>, vel: Float, attack: Double, cutoff: Double) {
            val lpf = Biquad().lp(rate, cutoff)
            val ph = DoubleArray(notes.size * 3)
            val detune = doubleArrayOf(0.996, 1.0, 1.004)
            val len = dur + (rate * 0.3).toInt()
            for (i in 0 until len) {
                if (p + i >= out.size) break
                val t = i.toDouble() / rate
                var y = 0.0
                for ((k, m) in notes.withIndex()) {
                    val f = mtof(m.toDouble())
                    for (d in 0 until 3) {
                        val idx = k * 3 + d
                        ph[idx] += f * detune[d] / rate
                        y += 2 * (ph[idx] - floor(ph[idx])) - 1  // dente di sega
                    }
                }
                val env = minOf(1.0, t / attack) * (if (i > dur) exp(-(i - dur).toDouble() / rate * 10) else 1.0)
                out[p + i] += lpf.process((y / (notes.size * 3) * env * vel).toFloat())
            }
        }

        // --- mix ------------------------------------------------------------------------------

        fun mix(): Pcm {
            // filtro che si apre nella intro, si richiude nell'outro
            val introEnd = at(16.0 * bars.indexOfFirst { it != Section.INTRO }.coerceAtLeast(1))
            val outroStart = at(16.0 * bars.indexOfFirst { it == Section.OUTRO }.let { if (it < 0) bars.size else it })
            var lpState = 0f
            for (i in mel.indices) {
                val cutoff = when {
                    i < introEnd -> 500.0 + 6000.0 * (i.toDouble() / introEnd).pow(2)
                    i >= outroStart -> 6500.0 * exp(-(i - outroStart).toDouble() / rate * 0.6) + 400
                    else -> -1.0
                }
                val x = mel[i] + pad[i]
                if (cutoff > 0) {
                    val a = (1 - exp(-2 * PI * cutoff / rate)).toFloat()
                    lpState += (x - lpState) * a
                    mel[i] = lpState
                } else { lpState = x; mel[i] = x }
            }
            // riverbero stereo e delay a 3/16 sulla melodia
            val wetL = FloatArray(n); val wetR = FloatArray(n)
            val revMix = when (s.style) { Style.MELODIC, Style.LOFI -> 0.38f; Style.BOOMBAP -> 0.2f; else -> 0.26f }
            reverb(mel, wetL, 0); reverb(mel, wetR, 23)
            val d = at(3.0)
            val outL = FloatArray(n); val outR = FloatArray(n)
            for (i in 0 until n) {
                val dl = if (i >= d) mel[i - d] * 0.22f else 0f
                val dr = if (i >= 2 * d) mel[i - 2 * d] * 0.14f else 0f
                val m = mel[i] * duck[i]
                val l = drumL[i] + bass[i] + m + (wetL[i] * revMix + dl) * duck[i]
                val r = drumR[i] + bass[i] + m + (wetR[i] * revMix + dr) * duck[i]
                outL[i] = l; outR[i] = r
            }
            if (jazzy) dust(outL, outR)
            // dissolvenza finale e "colla" sul master
            val fadeStart = outroStart + at(16.0 * 2)
            var peak = 1e-6f
            for (i in 0 until n) {
                val g = if (i > fadeStart) maxOf(0.0, 1 - (i - fadeStart).toDouble() / (n - fadeStart)).toFloat() else 1f
                outL[i] = tanh(outL[i] * 1.2f) * g; outR[i] = tanh(outR[i] * 1.2f) * g
                peak = maxOf(peak, abs(outL[i]), abs(outR[i]))
            }
            val gain = 0.89f / peak
            val data = ShortArray(n * 2)
            for (i in 0 until n) {
                data[2 * i] = (outL[i] * gain * 32767).toInt().toShort()
                data[2 * i + 1] = (outR[i] * gain * 32767).toInt().toShort()
            }
            return Pcm(data, rate)
        }

        /** Suono "da campionatore": fruscio e crepitio del vinile, alti smussati (più nel lo-fi). */
        fun dust(l: FloatArray, r: FloatArray) {
            val lofi = s.style == Style.LOFI
            val cut = if (lofi) 4200.0 else 10000.0
            val fl = Biquad().lp(rate, cut); val fr = Biquad().lp(rate, cut)
            val hiss = Biquad().bp(rate, 4000.0, 0.5)
            var crackle = 0f
            for (i in 0 until n) {
                if (rnd.nextFloat() < 6f / rate) crackle = (rnd.nextFloat() - 0.5f) * (if (lofi) 0.12f else 0.07f)
                crackle *= 0.86f
                val h = hiss.process(rnd.nextFloat() * 2 - 1) * (if (lofi) 0.012f else 0.006f)
                l[i] = fl.process(l[i]) + crackle + h
                r[i] = fr.process(r[i]) + crackle + h
            }
        }

        fun reverb(input: FloatArray, out: FloatArray, spread: Int) {
            val k = rate / 44100.0
            val combs = intArrayOf(1116, 1188, 1277, 1356, 1422, 1491).map { FloatArray(((it + spread) * k).toInt()) }
            val aps = intArrayOf(556, 441, 341).map { FloatArray(((it + spread) * k).toInt()) }
            val ci = IntArray(combs.size); val store = FloatArray(combs.size); val ai = IntArray(aps.size)
            for (i in input.indices) {
                val x = input[i] * 0.05f
                var y = 0f
                for (c in combs.indices) {
                    val b = combs[c]; val v = b[ci[c]]
                    store[c] = v * 0.7f + store[c] * 0.3f
                    b[ci[c]] = x + store[c] * 0.86f
                    ci[c] = (ci[c] + 1) % b.size
                    y += v
                }
                for (a in aps.indices) {
                    val b = aps[a]; val v = b[ai[a]]
                    val o = -y + v
                    b[ai[a]] = y + v * 0.5f
                    ai[a] = (ai[a] + 1) % b.size
                    y = o
                }
                out[i] = y
            }
        }
    }
}
