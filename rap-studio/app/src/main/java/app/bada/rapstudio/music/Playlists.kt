package app.bada.rapstudio.music

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.bada.rapstudio.Studio
import app.bada.rapstudio.net.YouTube
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.concurrent.thread

/** Playlist di MusicaLibera: si creano ascoltando, si importano da Spotify, si scaricano in blocco. */
object Playlists {
    data class Playlist(val id: String, val name: String, val tracks: List<Music.Track>)

    val all = mutableStateListOf<Playlist>()
    /** Import in corso: "Cerco 12/40: Artista - Titolo". */
    var importing by mutableStateOf<String?>(null)
    var importProgress by mutableStateOf(0f)

    private lateinit var file: File
    private val main = Handler(Looper.getMainLooper())

    fun init(ctx: Context) {
        file = File(ctx.filesDir, "playlists.json")
        all.clear(); all.addAll(load())
    }

    fun byId(id: String?) = all.firstOrNull { it.id == id }

    /** "Brani che ti piacciono" (il cuore, come su Spotify): una playlist speciale, sempre in cima. */
    const val LIKED = "liked"
    val liked: List<Music.Track> get() = byId(LIKED)?.tracks ?: emptyList()
    fun isLiked(t: Music.Track) = liked.any { it.key == t.key }

    fun toggleLike(t: Music.Track) {
        if (byId(LIKED) == null) { all.add(0, Playlist(LIKED, "Brani che ti piacciono", emptyList())) }
        if (isLiked(t)) {
            update(LIKED) { p -> p.copy(tracks = p.tracks.filter { it.key != t.key }) }
            Studio.toast("Tolto da Brani che ti piacciono")
        } else {
            update(LIKED) { p -> p.copy(tracks = listOf(t) + p.tracks) }
            Studio.toast("Aggiunto a Brani che ti piacciono")
        }
    }

    fun create(name: String, tracks: List<Music.Track> = emptyList()): Playlist {
        val p = Playlist("pl${System.currentTimeMillis()}", name.ifBlank { "Playlist ${all.size + 1}" }, tracks)
        all.add(if (byId(LIKED) != null) 1 else 0, p); save(); return p
    }

    fun rename(id: String, name: String) = update(id) { it.copy(name = name.ifBlank { it.name }) }
    fun delete(id: String) { all.removeAll { it.id == id }; save() }

    fun add(id: String, t: Music.Track) {
        val p = byId(id) ?: return
        if (p.tracks.any { it.key == t.key }) { Studio.toast("Già in «${p.name}»"); return }
        update(id) { it.copy(tracks = it.tracks + t) }
        Studio.toast("Aggiunto a «${p.name}»")
    }

    fun remove(id: String, index: Int) = update(id) { p -> p.copy(tracks = p.tracks.filterIndexed { i, _ -> i != index }) }

    private fun update(id: String, f: (Playlist) -> Playlist) {
        val i = all.indexOfFirst { it.id == id }
        if (i < 0) return
        all[i] = f(all[i]); save()
    }

    /** Scarica sul telefono tutti i brani YouTube della playlist (2 alla volta). */
    fun downloadAll(id: String) {
        val p = byId(id) ?: return
        val todo = p.tracks.filter { it.yt != null && !it.live && Music.jobs.none { j -> j.track.key == it.key && j.status != "error" } }
        if (todo.isEmpty()) { Studio.toast("Niente da scaricare: sono già tutti sul telefono"); return }
        todo.forEach { Music.download(it, quiet = true) }
        Studio.toast("Scarico ${todo.size} brani in Musica/MusicaLibera")
    }

    /** Tiene la playlist nel telefono per ascoltarla anche offline (memoria dell'app). */
    fun keepOffline(id: String) {
        val p = byId(id) ?: return
        Offline.saveNow(p.tracks)
        Studio.toast("«${p.name}» sarà disponibile offline")
    }

    /** Link Spotify (playlist/album) o elenco "Artista - Titolo": cerca ogni brano su YouTube e crea la playlist. */
    fun import(input: String) {
        if (importing != null) return
        importing = "Leggo la playlist…"; importProgress = 0f
        thread(name = "pl-import") {
            try {
                // YouTube / YouTube Music: i brani sono già quelli giusti, niente ricerca
                YouTube.playlistLink(input)?.let { url ->
                    val (pname, items) = YouTube.playlist(url)
                    if (items.isEmpty()) error("Playlist vuota o privata")
                    val list = items.map { y -> Music.Track(key = y.url, title = y.title, artist = y.channel, durationSec = y.durationSec, thumb = y.thumbnail, yt = y.url) }
                    main.post { create(pname, list); importing = null; Studio.toast("«$pname»: ${list.size} brani") }
                    return@thread
                }
                val (name, wanted) = if (Spotify.link(input) != null) Spotify.fetch(input) else "Playlist importata" to Spotify.parseTextList(input)
                if (wanted.isEmpty()) error("Nessun brano trovato")
                val found = ArrayList<Music.Track>()
                var missing = 0
                wanted.forEachIndexed { i, w ->
                    val q = if (w.artist.isNotBlank()) "${w.artist} - ${w.title}" else w.title
                    main.post { importing = "Cerco ${i + 1}/${wanted.size}: $q"; importProgress = i.toFloat() / wanted.size }
                    val r = try { YouTube.search(q) } catch (e: Exception) { emptyList() }
                    val best = Spotify.pick(r.map { Spotify.Candidate(it.title, it.channel, it.durationSec) }, w)
                    if (best == null) missing++
                    else r[best].let { y ->
                        found += Music.Track(key = y.url, title = w.title, artist = w.artist.ifBlank { y.channel },
                            durationSec = y.durationSec, thumb = y.thumbnail, yt = y.url)
                    }
                }
                main.post {
                    create(name, found)
                    importing = null
                    Studio.toast("«$name»: ${found.size} brani" + if (missing > 0) " ($missing non trovati)" else "")
                }
            } catch (e: Exception) {
                main.post { importing = null; Studio.toast("Import non riuscito: ${e.message ?: e.javaClass.simpleName}") }
            }
        }
    }

    // --- salvataggio -------------------------------------------------------------------------

    private fun save() {
        val arr = JSONArray()
        all.forEach { p ->
            arr.put(JSONObject().put("id", p.id).put("name", p.name).put("tracks", JSONArray().apply { p.tracks.forEach { put(trackJson(it)) } }))
        }
        try { file.writeText(arr.toString()) } catch (_: Exception) {}
    }

    private fun load(): List<Playlist> = try {
        val arr = JSONArray(file.readText())
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val t = o.optJSONArray("tracks") ?: JSONArray()
            Playlist(o.getString("id"), o.optString("name"), (0 until t.length()).map { trackFrom(t.getJSONObject(it)) })
        }
    } catch (_: Exception) { emptyList() }

    fun trackJson(t: Music.Track): JSONObject = JSONObject().put("key", t.key).put("title", t.title).put("artist", t.artist)
        .put("dur", t.durationSec).put("thumb", t.thumb ?: "").put("yt", t.yt ?: "").put("uri", t.uri ?: "")

    fun trackFrom(o: JSONObject) = Music.Track(
        key = o.getString("key"), title = o.optString("title"), artist = o.optString("artist"), durationSec = o.optLong("dur"),
        thumb = o.optString("thumb").ifBlank { null }, yt = o.optString("yt").ifBlank { null }, uri = o.optString("uri").ifBlank { null },
    )
}
