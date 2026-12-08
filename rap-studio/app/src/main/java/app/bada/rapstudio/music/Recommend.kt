package app.bada.rapstudio.music

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.bada.rapstudio.net.YouTube
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.concurrent.thread

/**
 * "Consigliati per te": parte dai brani che ascolti di più e di recente, prende i brani simili di ognuno
 * e mette in cima quelli che tornano più volte (piacciono a più "semi"). Niente già ascoltato troppo.
 * Si aggiorna al massimo ogni qualche ora (e si ricorda tra un avvio e l'altro).
 */
object Recommend {
    data class Mix(val seed: Music.Track, val tracks: List<Music.Track>)

    var forYou by mutableStateOf<List<Music.Track>>(emptyList())
        private set
    /** "Perché hai ascoltato X": una riga per i 3 artisti/brani più ascoltati. */
    var mixes by mutableStateOf<List<Mix>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set

    private const val MAX_AGE = 4 * 3600_000L
    private lateinit var file: File
    private var updatedAt = 0L
    private var seedsKey = ""
    private val main by lazy { Handler(Looper.getMainLooper()) }

    fun init(ctx: Context) {
        file = File(ctx.filesDir, "music-recommend.json")
        load()
    }

    /** I semi: i più ascoltati e gli ultimi ascoltati (diversi tra loro), al massimo 5. */
    fun seeds(): List<Music.Track> =
        (Offline.mostPlayed(4) + Offline.recent(6)).filter { it.yt != null }.distinctBy { it.id }.take(5)

    /** Pura: classifica i candidati (brano -> da quanti semi arriva e in che posizione). */
    fun rank(lists: List<List<Music.Track>>, exclude: Set<String>, max: Int = 30): List<Music.Track> {
        val score = LinkedHashMap<String, Pair<Music.Track, Double>>()
        lists.forEach { list ->
            list.forEachIndexed { i, t ->
                if (t.id in exclude) return@forEachIndexed
                val s = 1.0 / (1 + i * 0.15)  // i primi simili contano di più
                val old = score[t.key]
                score[t.key] = (old?.first ?: t) to ((old?.second ?: 0.0) + s)
            }
        }
        // un artista non riempie tutta la lista: al massimo 3 brani per artista
        val perArtist = HashMap<String, Int>()
        return score.values.sortedByDescending { it.second }.map { it.first }.filter { t ->
            val a = t.artist.lowercase().trim()
            val n = perArtist.getOrDefault(a, 0)
            if (n >= 3) false else { perArtist[a] = n + 1; true }
        }.take(max)
    }

    fun refresh(force: Boolean = false) {
        if (loading || !::file.isInitialized) return
        val seeds = seeds()
        if (seeds.isEmpty()) return
        val key = seeds.joinToString { it.key }
        val age = System.currentTimeMillis() - updatedAt
        if (!force && forYou.isNotEmpty() && (age < 30 * 60_000L || (age < MAX_AGE && key == seedsKey))) return
        if (!Offline.online()) return
        loading = true
        thread(name = "music-recommend") {
            val lists = seeds.map { s ->
                try {
                    YouTube.related(s.yt!!).filter { Queue.isMusic(it.title, it.channel, it.durationSec) }.map { r ->
                        Music.Track(key = r.url, title = r.title, artist = r.channel, durationSec = r.durationSec, thumb = r.thumbnail, yt = r.url)
                    }
                } catch (e: Exception) { emptyList() }
            }
            // ascoltati troppe volte = li conosci già: non sono "consigli"
            val known = (Offline.stats.filter { it.count >= 3 }.map { it.track } + seeds).map { it.id }.toSet()
            val ranked = rank(lists, known)
            val mx = seeds.zip(lists).filter { it.second.isNotEmpty() }.take(3)
                .map { (s, l) -> Mix(s, l.filter { it.id !in known }.take(12)) }
            main.post {
                loading = false
                if (ranked.isEmpty()) return@post
                forYou = ranked; mixes = mx; updatedAt = System.currentTimeMillis(); seedsKey = key
                save()
            }
        }
    }

    private fun save() {
        try {
            val o = JSONObject().put("at", updatedAt).put("seeds", seedsKey)
                .put("forYou", JSONArray().apply { forYou.forEach { put(Playlists.trackJson(it)) } })
                .put("mixes", JSONArray().apply {
                    mixes.forEach { m ->
                        put(JSONObject().put("seed", Playlists.trackJson(m.seed)).put("tracks", JSONArray().apply { m.tracks.forEach { put(Playlists.trackJson(it)) } }))
                    }
                })
            file.writeText(o.toString())
        } catch (_: Exception) {}
    }

    private fun load() {
        try {
            val o = JSONObject(file.readText())
            updatedAt = o.optLong("at"); seedsKey = o.optString("seeds")
            val f = o.getJSONArray("forYou")
            forYou = (0 until f.length()).map { Playlists.trackFrom(f.getJSONObject(it)) }.filter { Queue.isMusic(it.title, it.artist, it.durationSec) }
            val m = o.getJSONArray("mixes")
            mixes = (0 until m.length()).map { i ->
                val x = m.getJSONObject(i); val t = x.getJSONArray("tracks")
                Mix(Playlists.trackFrom(x.getJSONObject("seed")), (0 until t.length()).map { Playlists.trackFrom(t.getJSONObject(it)) }.filter { Queue.isMusic(it.title, it.artist, it.durationSec) })
            }
        } catch (_: Exception) {}
    }
}
