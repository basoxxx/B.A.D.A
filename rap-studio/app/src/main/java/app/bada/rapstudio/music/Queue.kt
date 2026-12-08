package app.bada.rapstudio.music

import kotlin.random.Random

/**
 * Logica della coda di MusicaLibera (stessa del player web): casuale, ripeti brano / tutto.
 * Pura, senza Android: si testa sul PC.
 */
object Queue {
    const val REPEAT_OFF = 0
    const val REPEAT_ONE = 1
    const val REPEAT_ALL = 2

    /** Indice del brano dopo [idx]; null = fine della coda. [auto] = il brano è finito da solo. */
    fun next(idx: Int, size: Int, shuffle: Boolean, repeat: Int, auto: Boolean, rnd: Random = Random.Default): Int? {
        if (size <= 0) return null
        if (shuffle && size > 1) {
            var k: Int
            do { k = rnd.nextInt(size) } while (k == idx)
            return k
        }
        if (idx + 1 >= size) return if (repeat == REPEAT_ALL || !auto && repeat != REPEAT_OFF) 0 else null
        return idx + 1
    }

    /** Dove finisce la posizione [i] dopo aver spostato un elemento da [from] a [to] (conta le posizioni, non i brani: vale anche con doppioni). */
    fun shiftedIndex(i: Int, from: Int, to: Int): Int = when {
        i < 0 -> i
        i == from -> to
        from < i && to >= i -> i - 1
        from > i && to <= i -> i + 1
        else -> i
    }

    /**
     * È un brano musicale o un video qualsiasi (reaction, intervista, vlog, podcast...)? Serve a DJ, consigliati e
     * coda automatica, che prendono i "video simili" di YouTube. Puro: si prova sul PC.
     */
    fun isMusic(title: String, channel: String, durationSec: Long): Boolean {
        if (durationSec !in 60..600) return false  // live, shorts, video lunghi
        val t = " " + title.lowercase() + " "
        val c = channel.lowercase()
        if (NOT_MUSIC.any { it in t }) return false
        if (NOT_MUSIC_CHANNEL.any { it in c }) return false
        // segni da brano: canale ufficiale dell'artista, "Artista - Titolo", video/audio ufficiale, testo, feat, prod
        val musicSign = c.endsWith(" - topic") || c.endsWith("vevo") || MUSIC_SIGNS.any { it in t } || Regex("""\S\s[-–—]\s\S""").containsMatchIn(title)
        return musicSign || durationSec in 100..360
    }

    private val NOT_MUSIC = listOf(
        "reaction", "reagisco", "reazione", " react ", "intervista", "interview", "podcast", "vlog", "trailer", "tutorial",
        "recensione", "review", "unboxing", "gameplay", "diretta", "livestream", "compilation", "full album", "album completo",
        "top 10", "top 5", "top 20", "classifica", "making of", "behind the scenes", "backstage", "dietro le quinte",
        "documentario", "documentary", "#shorts", " shorts ", "prank", "scherzo", "challenge", "storia di", "spiegazione",
        "explained", "analisi", "commento", "puntata", "episodio", " ep. ", "talk", "speech", "conferenza", "notizie", " news ",
        "tg ", "servizio", "highlights", "how to", "come fare", "lezione", "corso di", "beat tutorial", "type beat",
        "1 ora", "1 hour", "10 ore", "10 hours", "mix 20", "playlist", "radio 24/7", "24/7",
    )
    private val NOT_MUSIC_CHANNEL = listOf("podcast", "news", "tg24", "fanpage", "reaction", "gaming")
    private val MUSIC_SIGNS = listOf(
        "official video", "official music video", "official audio", "video ufficiale", "audio ufficiale", "videoclip",
        "lyrics", "lyric video", "testo", " feat", " ft.", " ft ", "prod.", "prod by", "(audio)", "[audio]", "visualizer", "remix",
    )

    /** "Indietro": oltre i 3 secondi ricomincia il brano (-1), altrimenti il precedente. */
    fun prev(idx: Int, positionMs: Long): Int = if (positionMs > 3000 || idx <= 0) -1 else idx - 1

    /** Nome file sicuro, come safe_name() del server: niente caratteri vietati, max 120. */
    fun safeName(s: String?): String =
        (s ?: "").replace(Regex("""[<>:"/\\|?*\u0000-\u001f]"""), "").trim(' ', '.').take(120).ifEmpty { "brano" }

    fun fmtDur(sec: Long): String {
        val s = sec.coerceAtLeast(0)
        val h = s / 3600; val m = (s % 3600) / 60; val ss = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, ss) else "%d:%02d".format(m, ss)
    }

    fun fmtBytes(b: Long): String = when {
        b > 1_000_000_000 -> "%.1f GB".format(b / 1e9)
        b > 1_000_000 -> "%.1f MB".format(b / 1e6)
        else -> "${b / 1000} kB"
    }
}
