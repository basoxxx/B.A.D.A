package app.bada.rapstudio.net

import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.io.File
import java.io.IOException

/**
 * Ricerca e download dell'audio da YouTube con NewPipeExtractor (la libreria open source di NewPipe, GPLv3).
 * Nota: scaricare da YouTube va contro i loro termini di servizio; l'app lo fa solo su richiesta dell'utente,
 * per uso personale, e segna queste basi in giallo finché non si ha la licenza.
 */
object YouTube {
    data class Result(
        val url: String,
        val title: String,
        val channel: String,
        val durationSec: Long,
        val thumbnail: String?,
    )

    data class Audio(val title: String, val channel: String, val url: String, val file: File, val durationSec: Long)

    @Volatile private var ready = false

    fun init() {
        if (ready) return
        synchronized(this) {
            if (!ready) {
                NewPipe.init(NpDownloader(), Localization("it", "IT"), ContentCountry("IT"))
                ready = true
            }
        }
    }

    private val LINK = Regex("""(?:youtube\.com/(?:watch\?v=|shorts/|live/|embed/)|youtu\.be/|music\.youtube\.com/watch\?v=)([\w-]{11})""")

    /** "Guarda questo video https://youtu.be/xyz" -> link pulito, oppure null. */
    fun extractLink(text: String): String? = LINK.find(text)?.let { "https://www.youtube.com/watch?v=${it.groupValues[1]}" }

    fun search(query: String): List<Result> {
        init()
        val ex = ServiceList.YouTube.getSearchExtractor(query, listOf("videos"), "")
        ex.fetchPage()
        return ex.initialPage.items.filterIsInstance<StreamInfoItem>().map { item ->
            Result(
                url = item.url,
                title = item.name,
                channel = item.uploaderName ?: "",
                durationSec = item.duration,
                thumbnail = item.thumbnails.sortedBy { it.width }.firstOrNull { it.width >= 300 }?.url
                    ?: item.thumbnails.lastOrNull()?.url,
            )
        }
    }

    private fun toResult(item: StreamInfoItem) = Result(
        url = item.url,
        title = item.name,
        channel = (item.uploaderName ?: "").removeSuffix(" - Topic"),
        durationSec = item.duration,
        thumbnail = item.thumbnails.sortedBy { it.width }.firstOrNull { it.width >= 300 }?.url ?: item.thumbnails.lastOrNull()?.url,
    )

    private val LIST = Regex("""[?&]list=([\w-]{10,})""")

    /** Link di una playlist YouTube o YouTube Music ("...?list=..."), oppure null. */
    fun playlistLink(text: String): String? = LIST.find(text)?.let { "https://www.youtube.com/playlist?list=${it.groupValues[1]}" }

    /** Nome e brani di una playlist YouTube / YouTube Music (fino a [max] brani). */
    fun playlist(url: String, max: Int = 500): Pair<String, List<Result>> {
        init()
        val info = org.schabi.newpipe.extractor.playlist.PlaylistInfo.getInfo(ServiceList.YouTube, url)
        val out = ArrayList<Result>()
        info.relatedItems.forEach { out += toResult(it) }
        var page = info.nextPage
        while (page != null && out.size < max) {
            val more = org.schabi.newpipe.extractor.playlist.PlaylistInfo.getMoreItems(ServiceList.YouTube, url, page)
            more.items.forEach { out += toResult(it) }
            page = if (more.hasNextPage()) more.nextPage else null
        }
        return (info.name ?: "Playlist YouTube") to out.filter { it.durationSec != 0L }.take(max)
    }

    /** Brani consigliati dopo questo (per la coda automatica, come la "radio" delle app di musica). */
    fun related(url: String): List<Result> {
        init()
        return StreamInfo.getInfo(ServiceList.YouTube, url).relatedItems.filterIsInstance<StreamInfoItem>()
            .filter { it.duration in 60..900 }.map(::toResult)
    }

    /** URL diretto dell'audio, per l'anteprima senza scaricare. */
    fun previewUrl(url: String): String { init(); return bestAudio(StreamInfo.getInfo(ServiceList.YouTube, url)).content }

    /** ID del video (11 caratteri) da un link, per le copertine i.ytimg.com. */
    fun videoId(url: String): String? = LINK.find(url)?.groupValues?.get(1)

    fun download(url: String, dir: File, id: String, onProgress: (Float) -> Unit): Audio {
        init()
        val info = StreamInfo.getInfo(ServiceList.YouTube, url)
        val stream = bestAudio(info)
        val ext = when (stream.format) {
            MediaFormat.M4A -> "m4a"
            MediaFormat.WEBMA, MediaFormat.WEBMA_OPUS -> "webm"
            MediaFormat.OPUS -> "opus"
            else -> stream.format?.suffix ?: "audio"
        }
        val file = File(dir, "$id.$ext")
        try {
            rangedDownload(stream.content, file, onProgress)
        } catch (e: Exception) {
            file.delete()
            throw DownloadFailed(e.message ?: "errore", info.name, linksIn(info.description?.content ?: ""))
        }
        return Audio(info.name, info.uploaderName ?: "", url, file, info.duration)
    }

    /** Download non riuscito: i link nella descrizione (download ufficiale del produttore) sono il piano B. */
    class DownloadFailed(msg: String, val title: String, val links: List<String>) : IOException(msg)

    private val FREE_HOSTS = listOf(
        "ncs.io", "hypeddit", "drive.google", "dropbox", "beatstars", "pixabay", "freemusicarchive",
        "soundcloud", "bandcamp", "toneden", "bit.ly", "linktr.ee", "gumroad", "mediafire", "wetransfer",
    )

    /** Link utili della descrizione: prima quelli dei siti di download noti. */
    fun linksIn(description: String): List<String> {
        val all = Regex("""https?://[^\s"'<>)]+""").findAll(description).map { it.value.replace("&amp;", "&").trimEnd('.', ',') }
            .filter { "youtube.com" !in it && "youtu.be" !in it && "instagram.com" !in it && "tiktok.com" !in it }
            .distinct().toList()
        val (known, other) = all.partition { u -> FREE_HOSTS.any { it in u.lowercase() } }
        return (known + other).take(8)
    }

    private fun bestAudio(info: StreamInfo): AudioStream {
        val usable = info.audioStreams.filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
        // M4A prima: Android lo decodifica ovunque; poi il bitrate più alto
        return usable.sortedWith(compareByDescending<AudioStream> { it.format == MediaFormat.M4A }.thenByDescending { it.averageBitrate })
            .firstOrNull() ?: throw IOException("Nessun audio scaricabile per questo video")
    }

    /** YouTube rallenta i download in un colpo solo: a pezzi da 1 MB va alla massima velocità. */
    private fun rangedDownload(url: String, out: File, onProgress: (Float) -> Unit) {
        val chunk = 1L shl 20
        var pos = 0L
        var total = -1L
        out.outputStream().use { os ->
            while (total < 0 || pos < total) {
                val req = okhttp3.Request.Builder().url(url).header("User-Agent", Http.UA)
                    .header("Range", "bytes=$pos-${pos + chunk - 1}").build()
                Http.client.newCall(req).execute().use { r ->
                    if (r.code == 416) return  // oltre la fine
                    if (!r.isSuccessful) throw IOException("Download non riuscito (HTTP ${r.code})")
                    r.header("Content-Range")?.substringAfter('/')?.toLongOrNull()?.let { total = it }
                    val bytes = r.body!!.bytes()
                    os.write(bytes)
                    pos += bytes.size
                    if (r.code == 200) total = pos  // il server ha ignorato il Range e mandato tutto
                    if (bytes.isEmpty()) total = pos
                }
                if (total > 0) onProgress((pos.toFloat() / total).coerceIn(0f, 1f))
            }
        }
    }

    private class NpDownloader : Downloader() {
        override fun execute(request: Request): Response {
            val method = request.httpMethod()
            val body = request.dataToSend()?.toRequestBody()
                ?: if (method == "POST" || method == "PUT") ByteArray(0).toRequestBody() else null
            val b = okhttp3.Request.Builder().url(request.url()).method(method, body).header("User-Agent", Http.UA)
            for ((name, values) in request.headers()) {
                b.removeHeader(name)
                values.forEach { b.addHeader(name, it) }
            }
            Http.client.newCall(b.build()).execute().use { r ->
                if (r.code == 429) throw ReCaptchaException("YouTube chiede una verifica (troppe richieste)", request.url())
                return Response(r.code, r.message, r.headers.toMultimap(), r.body?.string(), r.request.url.toString())
            }
        }
    }
}
