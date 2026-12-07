package app.bada.rapstudio.audio

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/** Mix finale voce + base e codifica in M4A (AAC), il formato che WhatsApp e Instagram accettano senza storie. */
object Mixer {
    class Stereo(val left: FloatArray, val right: FloatArray)

    /**
     * La voce registrata parte quando la base era al frame [beatStart]; il campione i della voce
     * corrisponde al frame beatStart + i - [latency] (il tempo che il suono impiega ad andare e tornare).
     * Il risultato inizia a beatStart e finisce [tail] frame dopo la fine della voce.
     */
    fun mix(vocal: FloatArray, beat: Pcm?, beatStart: Long, latency: Int, beatGain: Float, voiceGain: Float, tail: Int): Stereo {
        val n = maxOf(0, vocal.size - latency) + tail
        val l = FloatArray(n)
        val r = FloatArray(n)
        if (beat != null) {
            for (i in 0 until n) {
                val f = beatStart + i
                if (f >= beat.frames) break
                l[i] = beat.data[(2 * f).toInt()] / 32768f * beatGain
                r[i] = beat.data[(2 * f + 1).toInt()] / 32768f * beatGain
            }
        }
        for (i in 0 until n) {
            val j = i + latency
            if (j >= vocal.size) break
            if (j < 0) continue
            val v = vocal[j] * voiceGain
            l[i] += v; r[i] += v
        }
        normalize(l, r, 0.89f)  // circa -1 dBFS: volume pieno senza saturare
        return Stereo(l, r)
    }

    fun normalize(l: FloatArray, r: FloatArray, target: Float) {
        var peak = 0f
        for (i in l.indices) peak = maxOf(peak, abs(l[i]), abs(r[i]))
        if (peak < 1e-4f) return
        val g = target / peak
        for (i in l.indices) { l[i] *= g; r[i] *= g }
    }

    fun encodeM4a(mix: Stereo, rate: Int, out: File, onProgress: (Float) -> Unit = {}) {
        val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 2).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 192_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        out.delete()
        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var track = -1
        val info = MediaCodec.BufferInfo()
        val total = mix.left.size
        var pos = 0
        var inputDone = false
        try {
            while (true) {
                if (!inputDone) {
                    val i = codec.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val buf = codec.getInputBuffer(i)!!.order(ByteOrder.LITTLE_ENDIAN)
                        buf.clear()
                        val frames = minOf(buf.capacity() / 4, 2048, total - pos)
                        if (frames <= 0) {
                            codec.queueInputBuffer(i, 0, 0, presentationUs(pos, rate), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            for (k in 0 until frames) {
                                buf.putShort((mix.left[pos + k].coerceIn(-1f, 1f) * 32767f).toInt().toShort())
                                buf.putShort((mix.right[pos + k].coerceIn(-1f, 1f) * 32767f).toInt().toShort())
                            }
                            codec.queueInputBuffer(i, 0, frames * 4, presentationUs(pos, rate), 0)
                            pos += frames
                            onProgress(pos.toFloat() / total)
                        }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 10_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = muxer.addTrack(codec.outputFormat)
                    muxer.start()
                } else if (o >= 0) {
                    val data: ByteBuffer = codec.getOutputBuffer(o)!!
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                    if (info.size > 0 && track >= 0) {
                        data.position(info.offset); data.limit(info.offset + info.size)
                        muxer.writeSampleData(track, data, info)
                    }
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
        } finally {
            codec.stop(); codec.release()
            if (track >= 0) muxer.stop()
            muxer.release()
        }
    }

    private fun presentationUs(frame: Int, rate: Int) = frame * 1_000_000L / rate
}
