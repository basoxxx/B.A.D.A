package app.bada.rapstudio.audio

/**
 * "Registra sopra" (punch-in): la nuova ripresa sostituisce la vecchia solo nel tratto registrato,
 * con una dissolvenza breve all'entrata e all'uscita per non sentire scatti.
 */
object Punch {
    /**
     * Posizione nel file della take vecchia che corrisponde al primo campione della nuova.
     * Il campione i di una take suona sulla base al frame beatStart + i - latency.
     */
    fun offset(oldBeatStart: Long, oldLatency: Int, newBeatStart: Long, newLatency: Int): Int =
        (newBeatStart - oldBeatStart + oldLatency - newLatency).coerceAtLeast(0).toInt()

    fun splice(old: FloatArray, new: FloatArray, offset: Int, fade: Int): FloatArray {
        val end = offset + new.size
        val out = FloatArray(maxOf(old.size, end))
        old.copyInto(out, 0, 0, minOf(offset, old.size))
        val f = minOf(fade, new.size / 2).coerceAtLeast(1)
        for (j in new.indices) {
            val i = offset + j
            val o = if (i < old.size) old[i] else 0f
            val g = when {
                j < f -> (j + 1).toFloat() / f                       // entrata
                j >= new.size - f && end < old.size -> (new.size - j).toFloat() / f  // uscita: si torna alla vecchia
                else -> 1f
            }
            out[i] = new[j] * g + o * (1f - g)
        }
        if (end < old.size) old.copyInto(out, end, end, old.size)
        return out
    }
}
