package app.bada.rapstudio.music

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import app.bada.rapstudio.MainActivity
import app.bada.rapstudio.net.YouTube
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlin.concurrent.thread

/**
 * Tiene viva la musica a schermo spento (notifica, cuffie, schermata di blocco) ed è la "libreria" che vedono
 * Android Auto, gli smartwatch e gli assistenti vocali: DJ Baso, Brani che ti piacciono, playlist, recenti,
 * consigliati, offline e ricerca ("riproduci ... su FreeMusic").
 */
class MusicService : MediaLibraryService() {
    private var session: MediaLibrarySession? = null

    override fun onCreate() {
        super.onCreate()
        Music.init(this)
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).putExtra("open_music", true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaLibrarySession.Builder(this, Music.sessionPlayer!!, Catalog).setSessionActivity(open).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        // app chiusa dalle recenti senza musica in corso: si chiude anche il servizio
        val p = session?.player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        session?.release()
        session = null
        super.onDestroy()
    }
}

/**
 * Albero per Android Auto. Ogni brano ha un id "t|gruppo|indice": quando l'auto lo sceglie, il player
 * (Music.sessionPlayer) riconosce l'id e fa partire tutto il gruppo da quel brano, con la nostra coda.
 */
object Catalog : MediaLibraryService.MediaLibrarySession.Callback {
    private const val ROOT = "root"
    private const val DJ = "dj"
    /** Gruppi di brani mostrati all'auto (id gruppo -> titolo, brani). */
    private val groups = HashMap<String, Pair<String, List<Music.Track>>>()

    private fun folder(id: String, title: String, sub: String? = null, art: Uri? = null) = MediaItem.Builder().setMediaId(id)
        .setMediaMetadata(
            MediaMetadata.Builder().setTitle(title).setSubtitle(sub).setArtworkUri(art)
                .setIsBrowsable(true).setIsPlayable(false).setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED).build(),
        ).build()

    private fun track(group: String, i: Int, t: Music.Track) = MediaItem.Builder().setMediaId("t|$group|$i")
        .setUri("freemusic://track/${Uri.encode(t.id)}")  // segnaposto: il vero indirizzo lo trova Music quando parte
        .setMediaMetadata(
            MediaMetadata.Builder().setTitle(t.title).setArtist(t.artist).setArtworkUri(t.bigThumb?.let(Uri::parse))
                .setIsBrowsable(false).setIsPlayable(true).setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC).build(),
        ).build()

    private fun groupsNow(): List<Triple<String, String, List<Music.Track>>> {
        val out = ArrayList<Triple<String, String, List<Music.Track>>>()
        Playlists.liked.takeIf { it.isNotEmpty() }?.let { out += Triple("liked", "Brani che ti piacciono", it) }
        Offline.recent(30).takeIf { it.isNotEmpty() }?.let { out += Triple("recent", "Ascoltati di recente", it) }
        Recommend.forYou.takeIf { it.isNotEmpty() }?.let { out += Triple("foryou", "Consigliati per te", it) }
        Offline.mostPlayed(30).takeIf { it.isNotEmpty() }?.let { out += Triple("most", "I più ascoltati", it) }
        Offline.saved().takeIf { it.isNotEmpty() }?.let { out += Triple("offline", "Disponibili offline", it) }
        Playlists.all.filter { it.id != Playlists.LIKED && it.tracks.isNotEmpty() }.forEach { out += Triple("pl:${it.id}", it.name, it.tracks) }
        out.forEach { (id, title, list) -> groups[id] = title to list }
        return out
    }

    private fun children(parent: String): List<MediaItem> {
        val all = groupsNow()
        if (parent == ROOT) {
            val dj = MediaItem.Builder().setMediaId(DJ).setUri("freemusic://dj")
                .setMediaMetadata(MediaMetadata.Builder().setTitle("DJ Baso").setSubtitle("Sceglie le canzoni per te")
                    .setIsBrowsable(false).setIsPlayable(true).setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION).build()).build()
            return listOf(dj) + all.map { (id, title, list) -> folder(id, title, "${list.size} brani", list.firstNotNullOfOrNull { it.bigThumb }?.let(Uri::parse)) }
        }
        val list = groups[parent]?.second ?: return emptyList()
        return list.take(200).mapIndexed { i, t -> track(parent, i, t) }
    }

    override fun onGetLibraryRoot(
        session: MediaLibraryService.MediaLibrarySession, browser: MediaSession.ControllerInfo, params: MediaLibraryService.LibraryParams?,
    ): ListenableFuture<LibraryResult<MediaItem>> = Futures.immediateFuture(LibraryResult.ofItem(folder(ROOT, "FreeMusic"), params))

    override fun onGetChildren(
        session: MediaLibraryService.MediaLibrarySession, browser: MediaSession.ControllerInfo, parentId: String,
        page: Int, pageSize: Int, params: MediaLibraryService.LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
        val all = children(parentId)
        val from = (page * pageSize).coerceAtMost(all.size)
        return Futures.immediateFuture(LibraryResult.ofItemList(all.subList(from, (from + pageSize).coerceAtMost(all.size)), params))
    }

    override fun onGetItem(
        session: MediaLibraryService.MediaLibrarySession, browser: MediaSession.ControllerInfo, mediaId: String,
    ): ListenableFuture<LibraryResult<MediaItem>> {
        groupsNow()
        val item = itemFor(mediaId) ?: return Futures.immediateFuture(LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE))
        return Futures.immediateFuture(LibraryResult.ofItem(item, null))
    }

    private fun itemFor(id: String): MediaItem? {
        if (id == ROOT) return folder(ROOT, "FreeMusic")
        groups[id]?.let { (title, list) -> return folder(id, title, "${list.size} brani") }
        val p = id.split('|')
        if (p.size == 3 && p[0] == "t") groups[p[1]]?.second?.getOrNull(p[2].toIntOrNull() ?: -1)?.let { return track(p[1], p[2].toInt(), it) }
        return null
    }

    // --- ricerca (anche a voce: "Ok Google, riproduci Lazza su FreeMusic") ---

    override fun onSearch(
        session: MediaLibraryService.MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, params: MediaLibraryService.LibraryParams?,
    ): ListenableFuture<LibraryResult<Void>> {
        thread(name = "auto-search") {
            val n = search(query).size
            session.notifySearchResultChanged(browser, query, n, params)
        }
        return Futures.immediateFuture(LibraryResult.ofVoid())
    }

    override fun onGetSearchResult(
        session: MediaLibraryService.MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String,
        page: Int, pageSize: Int, params: MediaLibraryService.LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
        val f = SettableFuture.create<LibraryResult<ImmutableList<MediaItem>>>()
        thread(name = "auto-search") {
            val list = search(query)
            val from = (page * pageSize).coerceAtMost(list.size)
            f.set(LibraryResult.ofItemList(list.subList(from, (from + pageSize).coerceAtMost(list.size)).mapIndexed { i, t -> track("search", from + i, t) }, params))
        }
        return f
    }

    private fun search(query: String): List<Music.Track> {
        val res = try { YouTube.search(query) } catch (e: Exception) { emptyList() }
        val list = res.filter { it.durationSec > 0 }.map {
            Music.Track("yt:${it.url}", it.title, it.channel, it.durationSec, it.thumbnail, yt = it.url)
        }.sortedByDescending { Queue.isMusic(it.title, it.artist, it.durationSec) }
        groups["search"] = "Ricerca: $query" to list
        return list
    }

    /** L'auto (o l'assistente) chiede di riprodurre: si accettano i nostri id; una richiesta a voce diventa una ricerca. */
    override fun onAddMediaItems(
        mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>,
    ): ListenableFuture<MutableList<MediaItem>> {
        val q = mediaItems.firstOrNull()?.requestMetadata?.searchQuery
        if (!q.isNullOrBlank() && mediaItems.first().mediaId.isBlank()) {
            val f = SettableFuture.create<MutableList<MediaItem>>()
            thread(name = "auto-voice") {
                val list = search(q)
                f.set(if (list.isEmpty()) mutableListOf() else mutableListOf(track("search", 0, list.first())))
            }
            return f
        }
        return Futures.immediateFuture(mediaItems.map { it.buildUpon().setUri(it.localConfiguration?.uri ?: Uri.parse("freemusic://${it.mediaId}")).build() }.toMutableList())
    }

    /** Riaccendi l'auto: riprende la coda di prima. */
    override fun onPlaybackResumption(
        mediaSession: MediaSession, controller: MediaSession.ControllerInfo,
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
        val q = Music.queue.toList()
        if (q.isEmpty()) return Futures.immediateFailedFuture(UnsupportedOperationException("coda vuota"))
        groups["resume"] = (Music.source.ifBlank { "Coda" }) to q
        val items = q.mapIndexed { i, t -> track("resume", i, t) }
        return Futures.immediateFuture(MediaSession.MediaItemsWithStartPosition(items, Music.index.coerceAtLeast(0), Music.positionMs))
    }

    fun trackOf(id: String): Music.Track? {
        val p = id.split('|')
        if (p.size != 3 || p[0] != "t") return null
        return groups[p[1]]?.second?.getOrNull(p[2].toIntOrNull() ?: -1)
    }

    /** Chiamato dal player quando l'auto sceglie qualcosa: true se l'ha gestito. */
    fun play(items: List<MediaItem>, start: Int): Boolean {
        val id = items.getOrNull(start.coerceAtLeast(0))?.mediaId ?: items.firstOrNull()?.mediaId ?: return false
        if (id == DJ) { Dj.start(); return true }
        val p = id.split('|')
        if (p.size != 3 || p[0] != "t") return false
        val (title, list) = groups[p[1]] ?: return false
        val i = p[2].toIntOrNull() ?: return false
        if (i !in list.indices) return false
        if (p[1] == "resume") Music.playIndex(i) else Music.playList(list, i, title)
        return true
    }
}
