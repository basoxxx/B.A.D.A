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

    /** Base già decodificata: 16 bit stereo interleaved al sample rate del motore. */
    external fun loadBeat(data: ShortArray)
    external fun clearBeat()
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
    const val COUNT = 14
}
