package app.bada.rapstudio.music

import android.content.ComponentName
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.bada.rapstudio.Studio
import app.bada.rapstudio.net.Http
import app.bada.rapstudio.net.YouTube
import java.io.File
import kotlin.concurrent.thread

/**
 * MusicaLibera dentro Rap Studio: cerca su YouTube, ascolta senza annunci (anche a schermo spento,
 * con i comandi nella notifica), scarica nella cartella Musica e libreria locale.
 * È il porting del player web (server.py + index.html) con NewPipe al posto di yt-dlp.
 */
object Music {
    /** Un brano: da YouTube ([yt] = link) oppure un file del telefono ([uri]). */
    data class Track(
        val key: String,
        val title: String,
        val artist: String,
        val durationSec: Long = 0,
        val thumb: String? = null,
        val yt: String? = null,
        val uri: String? = null,
        val live: Boolean = false,
        val folder: String = "",
        val size: Long = 0,
    ) {
        /** Identità del brano: lo stesso video YouTube ha sempre lo stesso id, da qualunque parte arrivi. */
        val id: String get() = yt ?: key
        /** Copertina grande per la schermata "In riproduzione". */
        val bigThumb: String? get() = yt?.let { YouTube.videoId(it) }?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" } ?: thumb
    }

    class Job(val track: Track) {
        var status by mutableStateOf("downloading")  // downloading | done | error
        var progress by mutableFloatStateOf(0f)
        var error by mutableStateOf<String?>(null)
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var app: Context
    private var player: ExoPlayer? = null
    /** Il player visto dalla notifica: "avanti/indietro" usano la nostra coda. */
    var sessionPlayer: Player? = null
        private set
    private var controller: Any? = null  // MediaController che tiene acceso il servizio

    val queue = mutableStateListOf<Track>()
    var index by mutableIntStateOf(-1)
        private set
    val current: Track? get() = queue.getOrNull(index)
    var playing by mutableStateOf(false)
        private set
    var loading by mutableStateOf(false)
        private set
    var positionMs by mutableLongStateOf(0L)
        private set
    var durationMs by mutableLongStateOf(0L)
        private set
    var shuffle by mutableStateOf(false)
    var repeat by mutableIntStateOf(Queue.REPEAT_OFF)
    var expanded by mutableStateOf(false)  // schermata "In riproduzione" aperta
    /** Coda automatica: quando la coda sta per finire si aggiungono brani simili (come la radio delle app di musica). */
    var autoplay by mutableStateOf(true)
    /** Da dove arriva la coda ("Playlist «Allenamento»", "Ricerca"...), per "In riproduzione da". */
    var source by mutableStateOf("")
    /** Primo indice dei brani aggiunti dalla coda automatica (-1 = nessuno). */
    var autoFrom by mutableIntStateOf(-1)
        private set
    /** Con "casuale" il prossimo si sceglie in anticipo, così si può precaricare quello giusto. */
    private var upcoming = -1
    private var relatedFor: String? = null

    val jobs = mutableStateListOf<Job>()
    val library = mutableStateListOf<Track>()
    var libraryAll by mutableStateOf(false)  // anche la musica del telefono (serve il permesso)

    /** URL degli stream YouTube già risolti (scadono dopo qualche ora, come nel server). */
    private val streamCache = java.util.concurrent.ConcurrentHashMap<String, Pair<String, Long>>()
    private const val STREAM_TTL = 4 * 3600_000L
    private var fellBack = false

    fun init(ctx: Context) {
        if (player != null) return
        app = ctx.applicationContext
        Offline.init(app)
        Recommend.init(app)
        Dj.init(app)
        restoreQueue()
        val http = DefaultHttpDataSource.Factory().setUserAgent(Http.UA).setAllowCrossProtocolRedirects(true)
        val p = ExoPlayer.Builder(app)
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(app, http)))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            .setHandleAudioBecomingNoisy(true)  // cuffie staccate = pausa
            .build()
        p.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) { loading = false; durationMs = p.duration.coerceAtLeast(0) }
                if (state == Player.STATE_ENDED) {
                    if (repeat == Queue.REPEAT_ONE) { p.seekTo(0); p.play() } else next(auto = true)
                }
            }
            override fun onPlayerError(error: PlaybackException) {
                val t = current ?: return
                // come il "proxy di riserva" del server: un URL nuovo una volta, poi si passa oltre
                if (t.yt != null && !fellBack) {
                    fellBack = true
                    streamCache.remove(t.yt)
                    playIndex(index, keepFallback = true)
                } else {
                    loading = false
                    Studio.toast("Impossibile riprodurre: ${t.title}")
                }
            }
        })
        player = p
        sessionPlayer = object : ForwardingPlayer(p) {
            private val extra = listOf(
                Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
            )
            override fun getAvailableCommands(): Player.Commands = super.getAvailableCommands().buildUpon().addAll(*extra.toIntArray()).build()
            override fun isCommandAvailable(command: Int) = command in extra || super.isCommandAvailable(command)
            override fun hasNextMediaItem() = true
            override fun hasPreviousMediaItem() = true
            override fun seekToNext() = next(auto = false)
            override fun seekToNextMediaItem() = next(auto = false)
            override fun seekToPrevious() = prev()
            override fun seekToPreviousMediaItem() = prev()
            // Android Auto / assistente: sceglie un brano dalla nostra libreria -> parte con la nostra coda
            override fun setMediaItems(mediaItems: MutableList<MediaItem>) { if (!Catalog.play(mediaItems, 0)) super.setMediaItems(mediaItems) }
            override fun setMediaItems(mediaItems: MutableList<MediaItem>, resetPosition: Boolean) {
                if (!Catalog.play(mediaItems, 0)) super.setMediaItems(mediaItems, resetPosition)
            }
            override fun setMediaItems(mediaItems: MutableList<MediaItem>, startIndex: Int, startPositionMs: Long) {
                if (!Catalog.play(mediaItems, startIndex)) super.setMediaItems(mediaItems, startIndex, startPositionMs)
            }
            override fun setMediaItem(mediaItem: MediaItem) { if (!Catalog.play(listOf(mediaItem), 0)) super.setMediaItem(mediaItem) }
            override fun setMediaItem(mediaItem: MediaItem, resetPosition: Boolean) {
                if (!Catalog.play(listOf(mediaItem), 0)) super.setMediaItem(mediaItem, resetPosition)
            }
            override fun setMediaItem(mediaItem: MediaItem, startPositionMs: Long) {
                if (!Catalog.play(listOf(mediaItem), 0)) super.setMediaItem(mediaItem, startPositionMs)
            }
            override fun addMediaItems(mediaItems: MutableList<MediaItem>) {
                // "aggiungi in coda" da un controller: si accoda nella nostra coda
                var used = false
                mediaItems.forEach { m -> Catalog.trackOf(m.mediaId)?.let { enqueue(it); used = true } }
                if (!used) super.addMediaItems(mediaItems)
            }
            // in pausa/idle con la coda ripresa: "play" dall'auto o dalle cuffie riparte dal brano salvato
            override fun play() { if (player?.currentMediaItem == null && current != null && !loading) toggle() else super.play() }
        }
    }

    /** Collega il servizio della notifica (musica in background, comandi su schermata di blocco). */
    private fun ensureService() {
        if (controller != null) return
        val token = SessionToken(app, ComponentName(app, MusicService::class.java))
        val f = MediaController.Builder(app, token).buildAsync()
        controller = f
    }

    /** Ogni ~50 ms dall'interfaccia: posizione per la barra di avanzamento. */
    fun tick() {
        val p = player ?: return
        // prima del primo play (coda ripresa) la posizione è quella salvata, non lo 0 del player vuoto
        if (current != null && hasMedia) { positionMs = p.currentPosition.coerceAtLeast(0); if (p.duration > 0) durationMs = p.duration }
        // ogni tanto si ricorda il punto del brano: riaprendo l'app si riparte da lì
        if (playing && System.currentTimeMillis() - lastSave > 10_000) { lastSave = System.currentTimeMillis(); saveQueue() }
    }

    // --- riproduzione -----------------------------------------------------------------------

    /** Riproduce [list] partendo da [start] (come "Riproduci tutto" o un tocco su un risultato). */
    fun playList(list: List<Track>, start: Int = 0, from: String = "") {
        if (list.isEmpty()) return
        if (from != Dj.SOURCE && Dj.active) Dj.stop()
        resumeMs = 0; resumeKey = null
        queue.clear(); queue.addAll(list)
        source = from; autoFrom = -1; relatedFor = null
        playIndex(start.coerceIn(0, list.lastIndex))
    }

    fun enqueue(t: Track) {
        if (current == null) { playList(listOf(t)); return }
        queue.add(t)
        Studio.toast("Aggiunto alla coda: ${t.title}")
        saveQueue()
    }

    /** "Riproduci dopo": subito dopo il brano che sta suonando. */
    fun playNext(t: Track) {
        if (current == null) { playList(listOf(t)); return }
        queue.add(index + 1, t)
        if (autoFrom > index) autoFrom++
        upcoming = -1
        Studio.toast("Dopo questo: ${t.title}")
        saveQueue(); prefetchNext()
    }

    /** Sposta un brano della coda (su/giù). Il brano che suona resta quello. */
    fun moveInQueue(from: Int, to: Int) {
        if (from !in queue.indices || to !in queue.indices || from == to) return
        val t = queue.removeAt(from)
        queue.add(to, t)
        index = Queue.shiftedIndex(index, from, to)
        // il confine dei "aggiunti in automatico" resta tra gli stessi brani
        if (autoFrom >= 0) autoFrom = Queue.shiftedIndex(autoFrom, from, to)
        upcoming = -1
        saveQueue(); prefetchNext()
    }

    /** Toglie tutti i brani dopo quello che suona. */
    fun clearUpcoming() {
        if (index < 0) { queue.clear(); saveQueue(); return }
        while (queue.size > index + 1) queue.removeAt(queue.lastIndex)
        if (autoFrom > index) autoFrom = -1
        upcoming = -1; relatedFor = null
        saveQueue()
    }

    private fun prefetchNext() { Offline.prefetch(listOfNotNull(queue.getOrNull(index + 1))) }

    // --- coda ricordata tra un avvio e l'altro (come le app di musica: riapri e riprendi) ---

    /** Punto da cui riprendere [resumeKey] (solo dopo aver riaperto l'app). */
    private var resumeMs = 0L
    private var resumeKey: String? = null
    private val hasMedia: Boolean get() = player?.currentMediaItem != null
    private var lastSave = 0L
    private fun queueFile() = File(app.filesDir, "music-queue.json")

    fun saveQueue() {
        if (!::app.isInitialized) return
        val arr = org.json.JSONArray()
        // al massimo 200 brani, sempre compreso quello che suona
        val skip = (index - 50).coerceIn(0, (queue.size - 200).coerceAtLeast(0))
        queue.drop(skip).take(200).forEach { arr.put(Playlists.trackJson(it)) }
        val pos = if (hasMedia) player?.currentPosition ?: 0L else resumeMs
        val o = org.json.JSONObject().put("q", arr).put("i", (index - skip).coerceAtLeast(0)).put("src", source)
            .put("pos", pos).put("auto", if (autoFrom >= 0) (autoFrom - skip).coerceAtLeast(0) else -1)
        try { queueFile().writeText(o.toString()) } catch (_: Exception) {}
    }

    private fun restoreQueue() {
        try {
            val o = org.json.JSONObject(queueFile().readText())
            val arr = o.getJSONArray("q")
            val list = (0 until arr.length()).map { Playlists.trackFrom(arr.getJSONObject(it)) }
            if (list.isEmpty()) return
            queue.clear(); queue.addAll(list)
            index = o.optInt("i", 0).coerceIn(0, list.lastIndex)
            source = o.optString("src")
            autoFrom = o.optInt("auto", -1)
            resumeMs = o.optLong("pos")
            resumeKey = current?.key
            durationMs = (current?.durationSec ?: 0) * 1000
            positionMs = resumeMs
        } catch (_: Exception) {}
    }

    fun playIndex(i: Int, keepFallback: Boolean = false) {
        val p = player ?: return
        val t = queue.getOrNull(i) ?: return
        if (!keepFallback) fellBack = false
        if (queue.getOrNull(i)?.key != resumeKey) { resumeMs = 0; resumeKey = null }
        index = i
        loading = true
        positionMs = 0; durationMs = t.durationSec * 1000
        Studio.pauseForMusic()
        ensureService()
        upcoming = -1
        thread(name = "music-resolve") {
            val src = try { resolve(t) } catch (e: Exception) {
                main.post {
                    if (index != i) return@post
                    loading = false
                    if (!Offline.online()) {
                        // senza rete: si salta al prossimo brano che è già nel telefono
                        val k = (1..queue.size).map { (i + it) % queue.size }.firstOrNull { Offline.fileFor(queue[it]) != null && it != i }
                        if (k != null) { Studio.toast("Sei offline: suono i brani salvati"); playIndex(k) }
                        else Studio.toast("Sei offline e questo brano non è salvato")
                    } else Studio.toast("Impossibile riprodurre: ${t.title}")
                }
                return@thread
            }
            main.post {
                if (index != i) return@post  // nel frattempo si è passati ad altro
                val meta = MediaMetadata.Builder().setTitle(t.title).setArtist(t.artist.ifBlank { "MusicaLibera" })
                    .apply { t.bigThumb?.let { setArtworkUri(Uri.parse(it)) } }.build()
                val start = if (t.key == resumeKey) resumeMs else 0L
                resumeMs = 0; resumeKey = null
                p.setMediaItem(MediaItem.Builder().setUri(src).setMediaId(t.key).setMediaMetadata(meta).build(), start)
                p.prepare()
                p.play()
                Offline.played(t, looping = repeat != Queue.REPEAT_OFF)
                prepareAhead()
                saveQueue()
                if (Dj.active) Dj.onTrack(t, i)
            }
        }
    }

    /** Precarica i prossimi 2 brani e allunga la coda automatica quando sta per finire. */
    private fun prepareAhead() {
        val n = if (shuffle) {
            if (upcoming !in queue.indices || upcoming == index) upcoming = Queue.next(index, queue.size, true, repeat, true) ?: -1
            listOf(upcoming)
        } else listOf(index + 1, index + 2)
        Offline.prefetch(n.mapNotNull { queue.getOrNull(it) })
        val t = current ?: return
        if (Dj.active && index >= queue.size - 3) {
            // il DJ continua da solo: altri consigli, preferiti e simili
            val more = Dj.more(queue.map { it.id }.toHashSet())
            if (more.isNotEmpty()) { queue.addAll(more); Offline.prefetch(more.take(1)); return }
        }
        if (autoplay && !shuffle && t.yt != null && index >= queue.size - 2 && relatedFor != t.yt && Offline.online()) {
            relatedFor = t.yt
            val yt = t.yt
            thread(name = "music-related") {
                val rel = try { YouTube.related(yt) } catch (e: Exception) { emptyList() }
                main.post {
                    if (current?.yt != yt) return@post
                    val have = queue.map { it.id }.toHashSet()
                    val add = rel.filter { it.url !in have && Queue.isMusic(it.title, it.channel, it.durationSec) }.take(5).map {
                        Track(key = it.url, title = it.title, artist = it.channel, durationSec = it.durationSec, thumb = it.thumbnail, yt = it.url)
                    }
                    if (add.isEmpty()) return@post
                    if (autoFrom < 0) autoFrom = queue.size
                    queue.addAll(add)
                    Offline.prefetch(add.take(1))
                }
            }
        }
    }

    private fun resolve(t: Track): String {
        t.uri?.let { return it }
        Offline.fileFor(t)?.let { return Uri.fromFile(it).toString() }  // già nel telefono: parte subito, anche offline
        val yt = t.yt ?: error("brano senza sorgente")
        streamCache[yt]?.let { (url, at) -> if (System.currentTimeMillis() - at < STREAM_TTL) return url }
        val url = YouTube.previewUrl(yt)
        streamCache[yt] = url to System.currentTimeMillis()
        return url
    }

    fun toggle() {
        val p = player ?: return
        if (current == null) { if (queue.isNotEmpty()) playIndex(0); return }
        if (p.isPlaying) p.pause() else {
            if (p.playbackState == Player.STATE_IDLE || p.playbackState == Player.STATE_ENDED) { playIndex(index); return }
            Studio.pauseForMusic()
            p.play()
        }
    }

    fun pause() { player?.pause(); saveQueue() }

    /** Abbassa la musica mentre parla il DJ. */
    fun duck(on: Boolean) { player?.volume = if (on) 0.25f else 1f }

    fun next(auto: Boolean) {
        val n = if (shuffle && upcoming in queue.indices && upcoming != index) upcoming else Queue.next(index, queue.size, shuffle, repeat, auto)
        if (n == null) { player?.pause(); return }
        playIndex(n)
    }

    fun prev() {
        val p = player ?: return
        val k = Queue.prev(index, p.currentPosition)
        if (k < 0) p.seekTo(0) else playIndex(k)
    }

    fun seekTo(ms: Long) {
        if (!hasMedia && current != null) { resumeMs = ms; resumeKey = current?.key } else player?.seekTo(ms)
        positionMs = ms
    }

    fun cycleRepeat() { repeat = (repeat + 1) % 3 }

    fun removeFromQueue(i: Int) {
        if (i == index || i !in queue.indices) return
        queue.removeAt(i)
        if (i < index) index--
        if (autoFrom > i) autoFrom--
        upcoming = -1
        saveQueue()
    }

    // --- download (come /api/download: in background, con avanzamento) -----------------------

    /** Al massimo 2 download insieme: con "Scarica tutto" gli altri aspettano in coda. */
    private val dlSlots = java.util.concurrent.Semaphore(2)

    fun download(t: Track, quiet: Boolean = false) {
        val yt = t.yt ?: return
        if (jobs.any { it.track.key == t.key && it.status == "downloading" }) return
        val job = Job(t)
        jobs.add(job)
        if (!quiet) Studio.toast("Download avviato: ${t.title}")
        thread(name = "music-dl") {
            dlSlots.acquireUninterruptibly()
            try {
                val tmp = File(app.cacheDir, "music-dl").apply { mkdirs() }
                val audio = YouTube.download(yt, tmp, "dl${System.nanoTime()}") { f -> main.post { job.progress = f } }
                val name = Queue.safeName(if (t.artist.isNotBlank()) "${t.artist} - ${t.title}" else t.title)
                saveToMusic(audio.file, name)
                audio.file.delete()
                main.post { job.status = "done"; job.progress = 1f; loadLibrary() }
            } catch (e: Exception) {
                main.post { job.status = "error"; job.error = (e.message ?: "errore").take(200) }
            } finally {
                dlSlots.release()
            }
        }
    }

    val downloadsActive: Int get() = jobs.count { it.status == "downloading" }

    private const val FOLDER = "MusicaLibera"

    private fun saveToMusic(f: File, name: String) {
        val ext = f.extension
        val mime = when (ext) { "m4a" -> "audio/mp4"; "webm" -> "audio/webm"; "opus" -> "audio/ogg"; else -> "audio/*" }
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, "$name.$ext")
                put(MediaStore.Audio.Media.TITLE, name)
                put(MediaStore.Audio.Media.MIME_TYPE, mime)
                put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/$FOLDER")
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            val r = app.contentResolver
            val uri = r.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values) ?: error("Impossibile salvare in Musica")
            r.openOutputStream(uri)!!.use { os -> f.inputStream().use { it.copyTo(os) } }
            values.clear(); values.put(MediaStore.Audio.Media.IS_PENDING, 0)
            r.update(uri, values, null, null)
        } else {
            val dir = File(app.getExternalFilesDir(Environment.DIRECTORY_MUSIC), FOLDER).apply { mkdirs() }
            f.copyTo(File(dir, "$name.$ext"), overwrite = true)
        }
    }

    // --- libreria locale (come /api/library) ------------------------------------------------

    fun loadLibrary() {
        if (!::app.isInitialized) return
        thread(name = "music-lib") {
            val out = try { scan() } catch (e: Exception) { emptyList() }
            main.post { library.clear(); library.addAll(out) }
        }
    }

    private fun scan(): List<Track> {
        val out = ArrayList<Track>()
        if (Build.VERSION.SDK_INT >= 29) {
            val cols = arrayOf(
                MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.DURATION, MediaStore.Audio.Media.RELATIVE_PATH, MediaStore.Audio.Media.SIZE,
            )
            val ours = "${MediaStore.Audio.Media.RELATIVE_PATH} LIKE ?"
            val sel = if (libraryAll) "${MediaStore.Audio.Media.IS_MUSIC} != 0 OR $ours" else ours
            app.contentResolver.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cols, sel, arrayOf("%$FOLDER%"),
                "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE")?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id).toString()
                    val artist = c.getString(2)?.takeIf { it != "<unknown>" } ?: ""
                    val folder = c.getString(4)?.trimEnd('/')?.substringAfterLast('/')?.ifBlank { null } ?: "(radice)"
                    out.add(Track("local:$uri", c.getString(1) ?: "brano", artist, c.getLong(3) / 1000, uri = uri, folder = folder, size = c.getLong(5)))
                }
            }
        } else {
            val dir = File(app.getExternalFilesDir(Environment.DIRECTORY_MUSIC), FOLDER)
            dir.listFiles()?.sortedBy { it.name.lowercase() }?.forEach { f ->
                out.add(Track("local:${f.path}", f.nameWithoutExtension, "", uri = Uri.fromFile(f).toString(), folder = FOLDER, size = f.length()))
            }
        }
        return out
    }
}
