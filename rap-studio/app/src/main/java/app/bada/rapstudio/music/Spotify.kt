package app.bada.rapstudio.music

import app.bada.rapstudio.net.Http
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/**
 * Import da Spotify senza account: la pagina pubblica "embed" della playlist contiene titolo e artisti
 * di ogni brano (fino a ~100). Poi ogni brano si cerca su YouTube.
 */
object Spotify {
    data class Wanted(val title: String, val artist: String, val durationSec: Long = 0)
    data class Candidate(val title: String, val channel: String, val durationSec: Long)

    private val LINK = Regex("""open\.spotify\.com/(?:intl-\w+/)?(?:embed/)?(playlist|album)/([A-Za-z0-9]{10,40})""")

    /** (tipo, id) dal link, oppure null. */
    fun link(text: String): Pair<String, String>? = LINK.find(text)?.let { it.groupValues[1] to it.groupValues[2] }

    fun fetch(text: String): Pair<String, List<Wanted>> {
        val (type, id) = link(text) ?: error("Link Spotify non valido")
        val req = Request.Builder().url("https://open.spotify.com/embed/$type/$id").header("User-Agent", Http.UA).build()
        val html = Http.client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) error("Spotify ha risposto ${r.code}")
            r.body?.string() ?: ""
        }
        return parseEmbed(html)
    }

    /** Nome e brani dal JSON __NEXT_DATA__ della pagina embed. */
    fun parseEmbed(html: String): Pair<String, List<Wanted>> {
        val m = Regex("""<script[^>]*id="__NEXT_DATA__"[^>]*>(.*?)</script>""", RegexOption.DOT_MATCHES_ALL).find(html)
            ?: error("Pagina Spotify non riconosciuta (la playlist è privata?)")
        val root = JSONObject(m.groupValues[1])
        val holder = findWith(root, "trackList") ?: error("Nella playlist non ci sono brani leggibili")
        val list = holder.getJSONArray("trackList")
        val name = holder.optString("name").ifBlank { holder.optString("title") }.ifBlank { "Playlist Spotify" }
        val out = (0 until list.length()).mapNotNull { i ->
            val o = list.optJSONObject(i) ?: return@mapNotNull null
            val title = o.optString("title").ifBlank { o.optString("name") }
            if (title.isBlank()) return@mapNotNull null
            Wanted(title, o.optString("subtitle").replace(' ', ' ').trim(), o.optLong("duration") / 1000)
        }
        return name to out
    }

    private fun findWith(v: Any?, key: String): JSONObject? = when (v) {
        is JSONObject -> if (v.optJSONArray(key) != null) v else v.keys().asSequence().firstNotNullOfOrNull { findWith(v.opt(it), key) }
        is JSONArray -> (0 until v.length()).firstNotNullOfOrNull { findWith(v.opt(it), key) }
        else -> null
    }

    /** Elenco incollato: una canzone per riga, "Artista - Titolo" (anche numerato). */
    fun parseTextList(text: String): List<Wanted> = text.lines().map { it.trim().replace(Regex("""^\d+[.)]\s*"""), "") }
        .filter { it.isNotBlank() && !it.startsWith("http") }
        .map { line ->
            val parts = line.split(Regex("""\s+[-–—]\s+"""), limit = 2)
            if (parts.size == 2) Wanted(parts[1].trim(), parts[0].trim()) else Wanted(line, "")
        }

    /** Il risultato YouTube più adatto: durata vicina, niente cover/karaoke/live se non richiesti. */
    fun pick(results: List<Candidate>, w: Wanted): Int? {
        if (results.isEmpty()) return null
        val bad = listOf("karaoke", "cover", "instrumental", "8d", "slowed", "sped up", "reverb", "nightcore", "live")
        fun score(c: Candidate, rank: Int): Double {
            var s = -rank * 1.0
            val t = c.title.lowercase()
            bad.forEach { b -> if (b in t && b !in w.title.lowercase()) s -= 6 }
            if (w.durationSec > 0 && c.durationSec > 0) s -= abs(c.durationSec - w.durationSec).coerceAtMost(120) / 10.0
            if (w.artist.isNotBlank() && w.artist.split(',').first().trim().lowercase().let { it in t || it in c.channel.lowercase() }) s += 3
            if (c.channel.endsWith("- Topic") || c.channel.contains("VEVO", true)) s += 2
            return s
        }
        return results.take(8).withIndex().maxByOrNull { (i, c) -> score(c, i) }?.index
    }
}
