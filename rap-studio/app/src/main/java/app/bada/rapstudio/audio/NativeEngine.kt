package app.bada.rapstudio.audio

/** Ponte verso il motore C++ (engine.cpp). Un solo motore per tutta l'app. */
object NativeEngine {
    init { System.loadLibrary("rapstudio") }

    /** Apre microfono e uscita; ritorna il sample rate effettivo o un numero negativo se fallisce. */
    external fun start(rate: Int): Int
    external fun stop()
    external fun isRunning(): Boolean
    external fun sampleRate(): Int
    external fun outputDeviceId(): Int
    /** Altoparlante del telefono: microfono con cancellazione d'eco e niente voce in cassa. */
    external fun setSpeakerMode(on: Boolean)
    external fun speakerMode(): Boolean
    /** Buchi del microfono dall'ultima chiamata. */
    external fun takeUnderruns(): Int

    /** Base già decodificata: 16 bit stereo interleaved al sample rate del motore. */
    external fun loadBeat(data: ShortArray)
    external fun clearBeat()
    /** Riascolto: voce della take che suona con la base; [wet]=false = voce pulita che ripassa negli effetti in diretta. */
    external fun loadVocal(data: FloatArray, startFrame: Long, wet: Boolean)
    external fun clearVocal()
    /** Layer già registrati che suonano con la base (anche mentre registri una nuova voce). */
    external fun loadBed(data: FloatArray, startFrame: Long)
    external fun clearBed()
    external fun setReviewGain(g: Float)
    /** L'anti-fischio è intervenuto dall'ultima chiamata. */
    external fun takeFeedback(): Boolean
    /** Calibrazione: suona [signal] e registra il microfono (leggi con readRecordedDry / readRecorded). */
    external fun calibStart(signal: FloatArray)
    external fun calibStop()
    external fun calibRunning(): Boolean
    external fun setBeatPlaying(on: Boolean)
    external fun seekBeat(frame: Long)
    external fun beatPosition(): Long
    external fun isBeatPlaying(): Boolean
    external fun takeBeatEnded(): Boolean

    external fun startRecording()
    external fun stopRecording()
    external fun isRecording(): Boolean
    external fun recordStartBeatPosition(): Long
    external fun readRecorded(out: FloatArray): Int
    /** Voce pulita (senza effetti) registrata in parallelo: serve a cambiare stile dopo. */
    external fun readRecordedDry(out: FloatArray): Int
    /** Ritardo della catena voce in campioni (l'autotune PSOLA guarda ~30 ms avanti). */
    external fun chainLatency(): Int
    /** Applica la catena voce a una registrazione intera; ritardo già tolto, [tail] campioni di coda aggiunti. */
    external fun processOffline(input: FloatArray, params: FloatArray, rate: Int, tail: Int): FloatArray
    external fun takeOverflow(): Boolean
    external fun latencyFrames(): Int

    external fun setParam(id: Int, value: Float)
    external fun inputPeak(): Float
    external fun pitchHz(): Float
    external fun correction(): Float
}

/** Indici dei parametri: devono coincidere con l'enum Param di dsp.h. */
object Param {
    const val INPUT_GAIN = 0
    const val AUTOTUNE_ON = 1
    const val KEY = 2
    const val MODE = 3
    const val SPEED = 4
    const val AMOUNT = 5
    const val EQ_LOW = 6
    const val EQ_MID = 7
    const val EQ_HIGH = 8
    const val COMP = 9
    const val REVERB = 10
    const val BEAT_GAIN = 11
    const val VOICE_GAIN = 12
    const val MONITOR = 13
    const val GATE = 14
    const val DEESS = 15
    const val WARMTH = 16
    const val DOUBLE = 17
    const val ECHO = 18
    const val ECHO_MS = 19
    const val HARMONY = 20
    const val HARMONY_MIX = 21
    const val CLEAN = 22
    const val COUNT = 23

    /** Valori iniziali: identici a defaultParams() di dsp.h. */
    val DEFAULTS = floatArrayOf(
        0f, 1f, 0f, 1f, 0.8f, 1f, 0f, 2f, 3f, 0.5f, 0.15f, 0.8f, 1f, 1f,
        0.3f, 0.4f, 0.2f, 0f, 0f, 375f, 0f, 0.5f, 0.5f,
    )

    /** Parametri di effetto (quelli che uno stile imposta): non volumi, ascolto, tonalità né guadagno mic. */
    val FX = listOf(AUTOTUNE_ON, SPEED, AMOUNT, EQ_LOW, EQ_MID, EQ_HIGH, COMP, REVERB, GATE, DEESS, WARMTH, DOUBLE, ECHO, HARMONY, HARMONY_MIX, CLEAN)
}
