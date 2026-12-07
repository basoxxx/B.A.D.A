package app.bada.rapstudio.audio

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Audio in memoria: 16 bit stereo interleaved. */
class Pcm(val data: ShortArray, val rate: Int) {
    val frames: Int get() = data.size / 2
    val seconds: Double get() = frames.toDouble() / rate
}

object PcmCodec {
    /** Qualsiasi file audio che Android sa leggere (mp3, m4a, ogg, opus, wav, flac...) -> Pcm al [targetRate]. */
    fun decode(file: File, targetRate: Int, onProgress: (Float) -> Unit = {}): Pcm {
        val ex = MediaExtractor()
        ex.setDataSource(file.absolutePath)
        val track = (0 until ex.trackCount).firstOrNull {
            ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: run { ex.release(); error("Nessuna traccia audio nel file") }
        ex.selectTrack(track)
        val fmt = ex.getTrackFormat(track)
        val durationUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else 0L
        val codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(fmt, null, null, 0)
        codec.start()

        var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var floatPcm = false
        val out = ShortBuilder(((durationUs / 1e6) * rate * 2).toInt().coerceIn(1 shl 16, 1 shl 26))
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var outputDone = false
        try {
            while (!outputDone) {
                if (!inputDone) {
                    val i = codec.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val buf = codec.getInputBuffer(i)!!
                        val n = ex.readSampleData(buf, 0)
                        if (n < 0) {
                            codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0)
                            if (durationUs > 0) onProgress((ex.sampleTime.toFloat() / durationUs).coerceIn(0f, 1f))
                            ex.advance()
                        }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val f = codec.outputFormat
                        rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        floatPcm = f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            f.getInteger(MediaFormat.KEY_PCM_ENCODING) == android.media.AudioFormat.ENCODING_PCM_FLOAT
                    }
                    o >= 0 -> {
                        val buf = codec.getOutputBuffer(o)!!.order(ByteOrder.LITTLE_ENDIAN)
                        buf.position(info.offset); buf.limit(info.offset + info.size)
                        appendStereo(buf, channels, floatPcm, out)
                        codec.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            }
        } finally {
            codec.stop(); codec.release(); ex.release()
        }
        onProgress(1f)
        return Pcm(resample(out.toArray(), rate, targetRate), targetRate)
    }

    private fun appendStereo(buf: ByteBuffer, channels: Int, isFloat: Boolean, out: ShortBuilder) {
        if (isFloat) {
            val f = buf.asFloatBuffer()
            while (f.remaining() >= channels) {
                val l = f.get(); val r = if (channels > 1) f.get() else l
                repeat(channels - 2) { f.get() }
                out.add((l.coerceIn(-1f, 1f) * 32767).toInt().toShort())
                out.add((r.coerceIn(-1f, 1f) * 32767).toInt().toShort())
            }
        } else {
            val s = buf.asShortBuffer()
            while (s.remaining() >= channels) {
                val l = s.get(); val r = if (channels > 1) s.get() else l
                repeat(channels - 2) { s.get() }
                out.add(l); out.add(r)
            }
        }
    }

    /** Ricampionamento lineare stereo: per una base va benissimo e costa niente. */
    fun resample(stereo: ShortArray, from: Int, to: Int): ShortArray {
        if (from == to || stereo.isEmpty()) return stereo
        val inFrames = stereo.size / 2
        val outFrames = (inFrames.toLong() * to / from).toInt()
        val out = ShortArray(outFrames * 2)
        val step = from.toDouble() / to
        for (i in 0 until outFrames) {
            val p = i * step
            val j = p.toInt().coerceAtMost(inFrames - 1)
            val k = (j + 1).coerceAtMost(inFrames - 1)
            val t = p - j
            out[2 * i] = (stereo[2 * j] * (1 - t) + stereo[2 * k] * t).toInt().toShort()
            out[2 * i + 1] = (stereo[2 * j + 1] * (1 - t) + stereo[2 * k + 1] * t).toInt().toShort()
        }
        return out
    }

    /** Cache della base decodificata (raw little endian): la seconda volta si carica in un attimo. */
    fun save(pcm: Pcm, file: File) {
        val bb = ByteBuffer.allocate(pcm.data.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        bb.asShortBuffer().put(pcm.data)
        file.writeBytes(bb.array())
    }

    fun load(file: File, rate: Int): Pcm {
        val bytes = file.readBytes()
        val data = ShortArray(bytes.size / 2)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(data)
        return Pcm(data, rate)
    }
}

/** ArrayList<Short> senza boxing. */
class ShortBuilder(initial: Int) {
    private var a = ShortArray(initial)
    var size = 0; private set
    fun add(v: Short) {
        if (size == a.size) a = a.copyOf(a.size * 2)
        a[size++] = v
    }
    fun toArray(): ShortArray = a.copyOf(size)
}
