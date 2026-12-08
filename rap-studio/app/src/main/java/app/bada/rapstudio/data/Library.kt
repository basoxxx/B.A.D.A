package app.bada.rapstudio.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Da dove arriva una base: decide il colore del badge e il testo dei crediti. */
enum class Source(val label: String, val verified: Boolean) {
    NCS("NCS", true),
    PIXABAY("Pixabay", true),
    FMA("Free Music Archive", true),
    CCMIXTER("ccMixter", true),
    LOOPERMAN("Looperman", true),
    GENERATED("Creata da te", true),
    YOUTUBE("YouTube", false),
    WEB("Web", false),
    FILE("File", false);

    companion object {
        fun fromUrl(url: String?): Source {
            val u = url?.lowercase() ?: return FILE
            return when {
                "ncs.io" in u || "nocopyrightsounds" in u -> NCS
                "pixabay." in u -> PIXABAY
                "freemusicarchive" in u -> FMA
                "ccmixter" in u -> CCMIXTER
                "looperman" in u -> LOOPERMAN
                "youtube.com" in u || "youtu.be" in u || "googlevideo" in u -> YOUTUBE
                else -> WEB
            }
        }
    }
}

data class Beat(
    val id: String,
    val title: String,
    val artist: String,
    val source: Source,
    val sourceUrl: String?,
    val file: String,           // nome del file originale dentro beats/
    val durationSec: Double = 0.0,
    val key: Int = -1,          // tonica 0..11, -1 = non rilevata
    val minor: Boolean = false,
    val addedAt: Long = System.currentTimeMillis(),
    val bpm: Float = 0f,        // 0 = non rilevato
) {
    /** Crediti da mettere quando si condivide: NCS e Creative Commons li chiedono. */
    fun credit(): String = buildString {
        append("Base: ").append(title)
        if (artist.isNotBlank()) append(" – ").append(artist)
        when (source) {
            Source.NCS -> append(" [NCS Release]")
            Source.FILE -> {}
            Source.GENERATED -> append(" (prodotta con Rap Studio)")
            else -> append(" (").append(source.label).append(")")
        }
        if (!sourceUrl.isNullOrBlank()) append("\n").append(sourceUrl)
    }

    fun toJson() = JSONObject().put("id", id).put("title", title).put("artist", artist).put("source", source.name)
        .put("sourceUrl", sourceUrl ?: "").put("file", file).put("duration", durationSec).put("key", key)
        .put("minor", minor).put("addedAt", addedAt).put("bpm", bpm.toDouble())

    companion object {
        fun fromJson(o: JSONObject) = Beat(
            bpm = o.optDouble("bpm", 0.0).toFloat(),
            id = o.getString("id"), title = o.optString("title"), artist = o.optString("artist"),
            source = runCatching { Source.valueOf(o.optString("source")) }.getOrDefault(Source.FILE),
            sourceUrl = o.optString("sourceUrl").ifBlank { null }, file = o.getString("file"),
            durationSec = o.optDouble("duration", 0.0), key = o.optInt("key", -1), minor = o.optBoolean("minor"),
            addedAt = o.optLong("addedAt"),
        )
    }
}

data class Take(
    val id: String,
    val name: String,
    val beatId: String?,
    val rate: Int,
    val beatStart: Long,      // frame della base quando è partita la registrazione
    val latency: Int,         // compensazione andata/ritorno in frame (stima Oboe + calibrazione)
    val frames: Long,
    val beatGain: Float = 0.8f,
    val voiceGain: Float = 1f,
    val createdAt: Long = System.currentTimeMillis(),
    val chainLatency: Int = 0,        // ritardo dell'autotune già dentro la voce registrata con effetti
    val recParams: List<Float>? = null, // effetti usati mentre si registrava
    val fx: List<Float>? = null,      // effetti scelti dopo (si rielabora la voce pulita); null = come registrato
    val fxName: String? = null,
    val parentId: String? = null,     // layer: voce aggiunta sopra un'altra take (doppia, adlib, armonia)
) {
    val seconds: Double get() = frames.toDouble() / rate

    fun toJson() = JSONObject().put("id", id).put("name", name).put("beatId", beatId ?: "").put("rate", rate)
        .put("beatStart", beatStart).put("latency", latency).put("frames", frames)
        .put("beatGain", beatGain.toDouble()).put("voiceGain", voiceGain.toDouble()).put("createdAt", createdAt)
        .put("chainLatency", chainLatency).put("fxName", fxName ?: "").put("parentId", parentId ?: "")
        .apply {
            recParams?.let { put("recParams", JSONArray(it.map(Float::toDouble))) }
            fx?.let { put("fx", JSONArray(it.map(Float::toDouble))) }
        }

    companion object {
        fun fromJson(o: JSONObject) = Take(
            id = o.getString("id"), name = o.optString("name"), beatId = o.optString("beatId").ifBlank { null },
            rate = o.optInt("rate", 48000), beatStart = o.optLong("beatStart"), latency = o.optInt("latency"),
            frames = o.optLong("frames"), beatGain = o.optDouble("beatGain", 0.8).toFloat(),
            voiceGain = o.optDouble("voiceGain", 1.0).toFloat(), createdAt = o.optLong("createdAt"),
            chainLatency = o.optInt("chainLatency", 0), recParams = floats(o.optJSONArray("recParams")),
            fx = floats(o.optJSONArray("fx")), fxName = o.optString("fxName").ifBlank { null },
            parentId = o.optString("parentId").ifBlank { null },
        )

        private fun floats(a: JSONArray?): List<Float>? = a?.let { arr -> (0 until arr.length()).map { arr.getDouble(it).toFloat() } }
    }
}

/** Basi e registrazioni nella memoria privata dell'app, indicizzate in due file JSON. */
class Library(ctx: Context) {
    val beatsDir = File(ctx.filesDir, "beats").apply { mkdirs() }
    val takesDir = File(ctx.filesDir, "takes").apply { mkdirs() }
    val cacheDir = File(ctx.cacheDir, "pcm").apply { mkdirs() }
    private val beatsIndex = File(beatsDir, "index.json")
    private val takesIndex = File(takesDir, "index.json")

    @Synchronized fun beats(): List<Beat> = read(beatsIndex).map(Beat::fromJson).sortedByDescending { it.addedAt }
    @Synchronized fun takes(): List<Take> = read(takesIndex).map(Take::fromJson).sortedByDescending { it.createdAt }

    fun beat(id: String?): Beat? = id?.let { i -> beats().firstOrNull { it.id == i } }
    fun beatFile(b: Beat) = File(beatsDir, b.file)
    fun takeFile(t: Take) = File(takesDir, "${t.id}.wav")
    fun takeDryFile(t: Take) = File(takesDir, "${t.id}_dry.wav")
    fun pcmCache(b: Beat, rate: Int) = File(cacheDir, "${b.id}_$rate.pcm")

    fun newId(): String = UUID.randomUUID().toString().take(8)

    @Synchronized fun saveBeat(b: Beat) = write(beatsIndex, beats().filter { it.id != b.id } + b) { it.toJson() }
    @Synchronized fun saveTake(t: Take) = write(takesIndex, takes().filter { it.id != t.id } + t) { it.toJson() }

    @Synchronized fun deleteBeat(b: Beat) {
        beatFile(b).delete()
        cacheDir.listFiles { f -> f.name.startsWith(b.id + "_") }?.forEach { it.delete() }
        write(beatsIndex, beats().filter { it.id != b.id }) { it.toJson() }
    }

    @Synchronized fun deleteTake(t: Take) {
        val gone = takes().filter { it.id == t.id || it.parentId == t.id }  // con la take se ne vanno i suoi layer
        gone.forEach { takeFile(it).delete(); takeDryFile(it).delete() }
        val ids = gone.map { it.id }.toSet()
        write(takesIndex, takes().filter { it.id !in ids }) { it.toJson() }
    }

    private fun read(f: File): List<JSONObject> {
        if (!f.exists()) return emptyList()
        return runCatching {
            val a = JSONArray(f.readText())
            (0 until a.length()).map { a.getJSONObject(it) }
        }.getOrDefault(emptyList())
    }

    private fun <T> write(f: File, items: List<T>, conv: (T) -> JSONObject) {
        val a = JSONArray()
        items.forEach { a.put(conv(it)) }
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(a.toString())
        tmp.renameTo(f)  // scrittura atomica: un crash non lascia l'indice a metà
    }
}
