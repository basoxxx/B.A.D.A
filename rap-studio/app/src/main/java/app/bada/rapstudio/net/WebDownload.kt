package app.bada.rapstudio.net

import java.io.File
import java.io.IOException
import java.net.URLDecoder

/** Download di un file audio da un link diretto o dal browser interno (NCS, Pixabay, FMA...). */
object WebDownload {
    data class Result(val file: File, val title: String)

    private val AUDIO_EXT = setOf("mp3", "m4a", "aac", "wav", "ogg", "opus", "flac", "webm")

    fun download(
        url: String, dir: File, id: String,
        cookies: String? = null, referer: String? = null, contentDisposition: String? = null,
        onProgress: (Float) -> Unit = {},
    ): Result {
        val b = okhttp3.Request.Builder().url(url).header("User-Agent", Http.UA)
        cookies?.let { b.header("Cookie", it) }
        referer?.let { b.header("Referer", it) }
        Http.client.newCall(b.build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("Download non riuscito (HTTP ${r.code})")
            val type = r.header("Content-Type")?.lowercase() ?: ""
            val name = fileName(contentDisposition ?: r.header("Content-Disposition"), r.request.url.toString())
            val ext = name.substringAfterLast('.', "").lowercase()
            if (!type.startsWith("audio/") && ext !in AUDIO_EXT && "octet-stream" !in type) {
                throw IOException("Il link non porta a un file audio ($type)")
            }
            val out = File(dir, "$id.${ext.takeIf { it in AUDIO_EXT } ?: "mp3"}")
            val body = r.body ?: throw IOException("Risposta vuota")
            val total = body.contentLength()
            body.byteStream().use { input ->
                out.outputStream().use { os ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        os.write(buf, 0, n)
                        done += n
                        if (total > 0) onProgress(done.toFloat() / total)
                    }
                }
            }
            return Result(out, titleFrom(name))
        }
    }

    fun fileName(contentDisposition: String?, url: String): String {
        contentDisposition?.let { cd ->
            Regex("""filename\*=UTF-8''([^;]+)""", RegexOption.IGNORE_CASE).find(cd)?.let {
                return URLDecoder.decode(it.groupValues[1], "UTF-8")
            }
            Regex("""filename="?([^";]+)"?""", RegexOption.IGNORE_CASE).find(cd)?.let { return it.groupValues[1].trim() }
        }
        val path = url.substringBefore('?').substringBefore('#').substringAfterLast('/')
        return runCatching { URLDecoder.decode(path, "UTF-8") }.getOrDefault(path).ifBlank { "base.mp3" }
    }

    /** "NCS - Artist - Song Name (Free Download).mp3" -> "NCS - Artist - Song Name" */
    fun titleFrom(fileName: String): String =
        fileName.substringBeforeLast('.').replace('_', ' ')
            .replace(Regex("""\s*[\[(](free download|official|ncs release)[^\])]*[\])]""", RegexOption.IGNORE_CASE), "")
            .trim().ifBlank { "Base" }

    /** "Artista - Titolo" -> ("Artista", "Titolo"); NCS mette "NCS" davanti, lo togliamo. */
    fun splitArtist(name: String): Pair<String, String> {
        val clean = name.removePrefix("NCS - ").removePrefix("NCS ").trim()
        val parts = clean.split(" - ", limit = 2)
        return if (parts.size == 2) parts[0].trim() to parts[1].trim() else "" to clean
    }
}
