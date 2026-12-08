package app.bada.rapstudio.music

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.setValue
import app.bada.rapstudio.net.YouTube
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/**
 * Musica pronta anche senza rete.
 * - Precarica: i prossimi brani della coda si scaricano in anticipo (cartella cache), così partono subito.
 * - Salvati offline: i brani che ascolti spesso (3 volte, o 2 se li tieni in ripetizione) restano nel telefono
 *   (memoria dell'app, non nella cartella Musica) e suonano anche senza internet.
 */
object Offline {
    private const val PREFETCH_KEEP = 30
    private const val SAVED_MAX = 150
    private const val SAVE_AFTER = 3

    data class Stat(val track: Music.Track, val count: Int, val last: Long, val saved: Boolean)

    /** Storico ascolti: per "Ascoltati di recente" e "I più ascoltati". */
    val stats = mutableStateListOf<Stat>()
    /** Cambia quando un file è pronto: l'interfaccia ridisegna le spunte "offline". */
    var version by mutableIntStateOf(0)
        private set

    private lateinit var app: Context
    private lateinit var prefetchDir: File
    private lateinit var savedDir: File
    private lateinit var statsFile: File
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "music-offline").apply { isDaemon = true } }
    private val pending = HashSet<String>()

    fun init(ctx: Context) {
        app = ctx.applicationContext
        prefetchDir = File(app.cacheDir, "music-prefetch").apply { mkdirs() }
        savedDir = File(app.filesDir, "music-offline").apply { mkdirs() }
        statsFile = File(app.filesDir, "music-stats.json")
        stats.clear(); stats.addAll(load())
        // un download interrotto lascia file a metà: si buttano
        File(prefetchDir, "tmp").deleteRecursively()
        File(savedDir, "tmp").deleteRecursively()
    }

    private fun vid(t: Music.Track): String? = t.yt?.let { YouTube.videoId(it) }

    private fun find(dir: File, id: String) = dir.listFiles()?.firstOrNull { it.isFile && it.nameWithoutExtension == id && it.length() > 0 }

    /** File già nel telefono per questo brano (salvato o precaricato), o null. */
    fun fileFor(t: Music.Track): File? {
        if (!::savedDir.isInitialized) return null
        val id = vid(t) ?: return null
        return find(savedDir, id) ?: find(prefetchDir, id)?.also { it.setLastModified(System.currentTimeMillis()) }
    }

    fun isSaved(t: Music.Track): Boolean { version; val id = vid(t) ?: return false; return find(savedDir, id) != null }
    fun isReady(t: Music.Track): Boolean { version; return fileFor(t) != null }

    fun online(): Boolean {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /** Scarica in anticipo (in coda, uno alla volta) i brani che stanno per arrivare. */
    fun prefetch(tracks: List<Music.Track>) {
        if (!::app.isInitialized || !online()) return
        tracks.forEach { t -> fetch(t, prefetchDir) }
    }

    private fun fetch(t: Music.Track, dir: File) {
        val id = vid(t) ?: return
        val yt = t.yt ?: return
        if (t.live) return
        val key = "${dir.name}/$id"
        synchronized(pending) { if (key in pending) return; pending += key }
        worker.execute {
            try {
                if (find(dir, id) != null) return@execute
                // già precaricato e ora da salvare: basta spostarlo
                if (dir == savedDir) find(prefetchDir, id)?.let { f -> if (f.renameTo(File(savedDir, f.name))) return@execute }
                if (!online()) return@execute
                val tmp = File(dir, "tmp").apply { mkdirs() }
                val a = YouTube.download(yt, tmp, id) {}
                a.file.renameTo(File(dir, a.file.name))
                tmp.delete()
                trim()
            } catch (_: Exception) {
            } finally {
                synchronized(pending) { pending -= key }
                main.post { version++ }
            }
        }
    }

    private fun trim() {
        prefetchDir.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() }?.drop(PREFETCH_KEEP)?.forEach { it.delete() }
        val keep = stats.filter { it.saved }.sortedByDescending { it.last }.take(SAVED_MAX).mapNotNull { vid(it.track) }.toSet()
        savedDir.listFiles()?.filter { it.isFile && it.nameWithoutExtension !in keep && keep.size >= SAVED_MAX }?.forEach { it.delete() }
    }

    /** Un brano è partito: si conta, e se lo ascolti spesso si salva offline. */
    fun played(t: Music.Track, looping: Boolean) {
        if (t.yt == null || t.live) return
        val i = stats.indexOfFirst { it.track.key == t.key }
        val old = stats.getOrNull(i)
        val count = (old?.count ?: 0) + 1
        val save = old?.saved == true || count >= SAVE_AFTER || (looping && count >= 2)
        val st = Stat(t, count, System.currentTimeMillis(), save)
        if (i >= 0) stats.removeAt(i)
        stats.add(0, st)
        if (stats.size > 500) stats.removeRange(500, stats.size)
        save()
        if (save) fetch(t, savedDir)
    }

    /** Salva subito offline (dal menu del brano o della playlist). */
    fun saveNow(tracks: List<Music.Track>) {
        tracks.filter { it.yt != null && !it.live }.forEach { t ->
            val i = stats.indexOfFirst { it.track.key == t.key }
            val st = stats.getOrNull(i)?.copy(saved = true) ?: Stat(t, 0, 0, true)
            if (i >= 0) stats[i] = st else stats.add(st)
            fetch(t, savedDir)
        }
        save()
    }

    fun recent(n: Int = 20) = stats.filter { it.last > 0 }.sortedByDescending { it.last }.take(n).map { it.track }
    fun mostPlayed(n: Int = 20) = stats.filter { it.count >= 2 }.sortedByDescending { it.count }.take(n).map { it.track }
    fun saved(): List<Music.Track> { version; return stats.filter { it.saved && isSaved(it.track) }.map { it.track } }

    fun savedBytes(): Long { version; return savedDir.listFiles()?.sumOf { it.length() } ?: 0 }

    fun clearSaved() {
        savedDir.listFiles()?.forEach { it.deleteRecursively() }
        stats.replaceAll { it.copy(saved = false) }
        save(); version++
    }

    private fun save() {
        val arr = JSONArray()
        stats.forEach { arr.put(JSONObject().put("t", Playlists.trackJson(it.track)).put("c", it.count).put("l", it.last).put("s", it.saved)) }
        try { statsFile.writeText(arr.toString()) } catch (_: Exception) {}
    }

    private fun load(): List<Stat> = try {
        val arr = JSONArray(statsFile.readText())
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Stat(Playlists.trackFrom(o.getJSONObject("t")), o.optInt("c"), o.optLong("l"), o.optBoolean("s"))
        }
    } catch (_: Exception) { emptyList() }
}
