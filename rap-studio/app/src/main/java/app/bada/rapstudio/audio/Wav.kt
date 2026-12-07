package app.bada.rapstudio.audio

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** WAV mono 16 bit scritto mentre si registra; l'intestazione si completa alla chiusura. */
class WavWriter(file: File, private val rate: Int) : AutoCloseable {
    private val raf = RandomAccessFile(file, "rw").apply { setLength(0); write(ByteArray(44)) }
    private var bytes = 0L
    private var buf = ByteBuffer.allocate(8192).order(ByteOrder.LITTLE_ENDIAN)
    var frames = 0L; private set

    fun write(samples: FloatArray, count: Int) {
        if (buf.capacity() < count * 2) buf = ByteBuffer.allocate(count * 2).order(ByteOrder.LITTLE_ENDIAN)
        buf.clear()
        for (i in 0 until count) buf.putShort((samples[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort())
        raf.write(buf.array(), 0, count * 2)
        bytes += count * 2
        frames += count
    }

    override fun close() {
        raf.seek(0)
        raf.write(header(rate, 1, bytes))
        raf.close()
    }

    companion object {
        fun header(rate: Int, channels: Int, dataBytes: Long): ByteArray {
            val b = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            b.put("RIFF".toByteArray()); b.putInt((36 + dataBytes).toInt()); b.put("WAVE".toByteArray())
            b.put("fmt ".toByteArray()); b.putInt(16); b.putShort(1); b.putShort(channels.toShort())
            b.putInt(rate); b.putInt(rate * channels * 2); b.putShort((channels * 2).toShort()); b.putShort(16)
            b.put("data".toByteArray()); b.putInt(dataBytes.toInt())
            return b.array()
        }

        /** Legge un WAV 16 bit mono scritto da [WavWriter]. */
        fun readMono(file: File): FloatArray {
            val bytes = file.readBytes()
            var pos = 12
            while (pos + 8 <= bytes.size) {
                val id = String(bytes, pos, 4)
                val len = ByteBuffer.wrap(bytes, pos + 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
                if (id == "data") {
                    val n = minOf(len, bytes.size - pos - 8) / 2
                    val sb = ByteBuffer.wrap(bytes, pos + 8, n * 2).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                    return FloatArray(n) { sb.get() / 32768f }
                }
                pos += 8 + len + (len and 1)
            }
            return FloatArray(0)
        }

        fun writeStereo(file: File, left: FloatArray, right: FloatArray, rate: Int) {
            val n = left.size
            val b = ByteBuffer.allocate(44 + n * 4).order(ByteOrder.LITTLE_ENDIAN)
            b.put(header(rate, 2, n * 4L))
            for (i in 0 until n) {
                b.putShort((left[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort())
                b.putShort((right[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort())
            }
            file.writeBytes(b.array())
        }
    }
}
