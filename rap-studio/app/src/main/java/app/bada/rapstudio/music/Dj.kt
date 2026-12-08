package app.bada.rapstudio.music

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.bada.rapstudio.Studio
import app.bada.rapstudio.net.YouTube
import java.util.Calendar
import java.util.Locale
import kotlin.concurrent.thread

/**
 * DJ Baso: una radio fatta per te. Mescola brani nuovi consigliati (simili a quelli che ascolti),
 * qualche tuo preferito e brani dello stesso mood, e ogni tanto parla sopra l'inizio del brano
 * (voce del telefono, musica abbassata) per dirti cosa sta mettendo e perché.
 */
object Dj {
    const val SOURCE = "DJ Baso"

    enum class Why { FIRST, FAVORITE, SIMILAR, NEW, MOOD }

    var active by mutableStateOf(false)
    var voiceOn by mutableStateOf(true)
        private set
    var starting by mutableStateOf(false)
        private set
    /** Ultima frase detta (si vede anche scritta nella schermata In riproduzione). */
    var lastLine by mutableStateOf("")
        private set

    private lateinit var app: Context
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val why = HashMap<String, Pair<Why, String?>>()  // brano -> perché (e il brano "seme")
    private var spoken = 0
    private var lastSpokenIdx = -10

    fun init(ctx: Context) {
        app = ctx.applicationContext
        voiceOn = app.getSharedPreferences("music", Context.MODE_PRIVATE).getBoolean("dj_voice", true)
    }

    fun setVoice(on: Boolean) {
        voiceOn = on
        app.getSharedPreferences("music", Context.MODE_PRIVATE).edit().putBoolean("dj_voice", on).apply()
        if (!on) { tts?.stop(); Music.duck(false) }
    }

    /** Parte la radio del DJ. */
    fun start() {
        if (starting) return
        starting = true
        spoken = 0; lastSpokenIdx = -10
        if (voiceOn) ensureTts()
        thread(name = "dj-start") {
            var list = pick(emptySet(), 15)
            if (list.size < 5 && Offline.online()) {
                // niente storico ancora: si parte dalle novità rap e si impara da lì
                val found = try { YouTube.search("rap italiano nuove uscite") } catch (e: Exception) { emptyList() }
                list = list + found.filter { Queue.isMusic(it.title, it.channel, it.durationSec) }.take(15).map {
                    Music.Track(key = it.url, title = it.title, artist = it.channel, durationSec = it.durationSec, thumb = it.thumbnail, yt = it.url)
                        .also { t -> why[t.id] = Why.NEW to null }
                }
            }
            main.post {
                starting = false
                if (list.isEmpty()) { Studio.toast("DJ Baso: serve internet o qualche brano ascoltato"); return@post }
                active = true
                Music.shuffle = false
                Music.playList(list, 0, SOURCE)
                Recommend.refresh()
            }
        }
    }

    fun stop() { active = false; tts?.stop(); Music.duck(false) }

    /** Altri brani quando la coda sta finendo (senza ripetere quelli già in coda). */
    fun more(have: Set<String>): List<Music.Track> = pick(have, 10)

    private fun pick(have: Set<String>, n: Int): List<Music.Track> {
        val seen = HashSet(have)
        val ok = { t: Music.Track -> Queue.isMusic(t.title, t.artist, t.durationSec) }
        val fresh = Recommend.forYou.filter { it.id !in seen && ok(it) }.shuffled()
        val favs = Offline.mostPlayed(30).filter { it.id !in seen }.shuffled()
        val mixes = Recommend.mixes.flatMap { m -> m.tracks.map { it to m.seed } }.filter { it.first.id !in seen && ok(it.first) }.shuffled()
        val out = ArrayList<Music.Track>()
        var f = 0; var v = 0; var m = 0
        // ritmo da radio: due scoperte, un preferito, un brano "perché hai ascoltato"
        while (out.size < n && (f < fresh.size || v < favs.size || m < mixes.size)) {
            fun add(t: Music.Track, w: Why, seed: String? = null) {
                if (seen.add(t.id)) { out += t; why[t.id] = w to seed }
            }
            repeat(2) { if (f < fresh.size) add(fresh[f++], Why.NEW) }
            if (v < favs.size) add(favs[v++], Why.FAVORITE)
            if (m < mixes.size) { val (t, s) = mixes[m++]; add(t, Why.SIMILAR, spokenArtist(s.artist).ifBlank { cleanTitle(s.title, s.artist).first }) }
        }
        return out
    }

    /** Un brano è partito: ogni tanto il DJ parla. */
    fun onTrack(t: Music.Track, idx: Int) {
        val (w, seed) = why[t.id] ?: (Why.MOOD to null)
        val first = spoken == 0
        // parla al primo brano, poi più o meno ogni 3 (e sempre per un "perché hai ascoltato")
        val talk = first || idx - lastSpokenIdx >= 3 || (w == Why.SIMILAR && idx - lastSpokenIdx >= 2)
        if (!talk) return
        lastSpokenIdx = idx
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val line = line(t, if (first) Why.FIRST else w, seed, hour, spoken)
        spoken++
        lastLine = line
        if (voiceOn) say(line)
    }

    // --- testi (puri: si provano sul PC) ---

    /** Titolo e artista "da pronunciare": senza (Official Video), [Lyrics], "- Topic", feat... */
    fun cleanTitle(title: String, artist: String): Pair<String, String> {
        var a = spokenArtist(artist)
        var t = title
            .replace(Regex("""\s*[\(\[][^\)\]]*[\)\]]"""), "")
            .replace(Regex("""(?i)\s+(official\s+(music\s+)?video|video\s+ufficiale|official\s+audio|lyrics?|testo|visualizer|prod\.?.*|ft\.?.*|feat\.?.*)$"""), "")
            .replace(Regex("""\s*[|｜].*$"""), "")
            .trim()
        // "Artista - Titolo": l'artista vero è nel titolo
        val dash = Regex("""\s+[-–—]\s+""").split(t, 2)
        if (dash.size == 2) {
            val (l, r) = dash
            if (a.isBlank() || l.contains(a, ignoreCase = true) || a.contains(l, ignoreCase = true) || a.lowercase().endsWith("records") || a.lowercase().contains("music")) {
                a = l.trim(); t = r.trim()
            }
        }
        return t.trim(' ', '-', '"').ifBlank { title } to a
    }

    fun spokenArtist(artist: String): String =
        artist.replace(Regex("""(?i)\s*-\s*topic$"""), "").replace(Regex("""(?i)vevo$"""), "").replace(Regex("""(?i)\s+official$"""), "").trim()

    fun line(track: Music.Track, w: Why, seed: String?, hour: Int, n: Int): String {
        val (t, a) = cleanTitle(track.title, track.artist)
        val who = if (a.isNotBlank()) "$t, di $a" else t
        return when (w) {
            Why.FIRST -> {
                val hi = when (hour) { in 5..12 -> "Buongiorno"; in 13..17 -> "Buon pomeriggio"; else -> "Buonasera" }
                "$hi, sono DJ Baso. Ho preparato una selezione su misura per te. Si parte con $who."
            }
            Why.FAVORITE -> listOf("Uno dei tuoi preferiti: $who.", "Questo lo conosci bene. $who.", "Torniamo su un pezzo che ascolti spesso: $who.")[n % 3]
            Why.SIMILAR -> if (seed != null) listOf("Visto che ascolti $seed, prova questo. $who.", "Se ti piace $seed, questo fa per te: $who.")[n % 2] else "Restiamo su questo mood con $who."
            Why.NEW -> listOf("Una scoperta per te: $who.", "Questo non l'hai ancora sentito. $who.", "Ti propongo qualcosa di nuovo: $who.")[n % 3]
            Why.MOOD -> listOf("Restiamo su questo mood con $who.", "Continuiamo così: $who.")[n % 2]
        }
    }

    // --- voce ---

    private fun ensureTts() {
        if (tts != null) return
        tts = TextToSpeech(app) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (!ttsReady) return@TextToSpeech
            val lang = tts?.setLanguage(Locale.ITALIAN) ?: TextToSpeech.LANG_NOT_SUPPORTED
            if (lang == TextToSpeech.LANG_MISSING_DATA || lang == TextToSpeech.LANG_NOT_SUPPORTED) {
                ttsReady = false
                main.post { Studio.toast("Per la voce del DJ installa la voce italiana (Impostazioni > Sintesi vocale)") }
                return@TextToSpeech
            }
            chooseVoice()
            tts?.setAudioAttributes(
                android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build(),
            )
            // tono un po' più basso e calmo: voce da radio, non da pubblicità
            tts?.setPitch(0.9f)
            tts?.setSpeechRate(1.0f)
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) { main.post { if (active && voiceOn) Music.duck(true) } }
                override fun onDone(id: String?) { main.post { Music.duck(false) } }
                override fun onStop(id: String?, interrupted: Boolean) { main.post { Music.duck(false) } }
                @Deprecated("vecchie versioni") override fun onError(id: String?) { main.post { Music.duck(false) } }
            })
            if (lastLine.isNotBlank() && active) say(lastLine)  // la prima frase era arrivata prima che la voce fosse pronta
        }
    }

    /** Voci italiane installate, la migliore (maschile, di qualità) per prima. */
    private fun italianVoices(): List<android.speech.tts.Voice> {
        val all = try { tts?.voices?.toList() } catch (e: Exception) { null } ?: return emptyList()
        val online = Offline.online()
        return all.filter { it.locale.language == "it" && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features }
            .filter { online || !it.isNetworkConnectionRequired }
            .sortedByDescending { voiceScore(it.name, it.quality, it.isNetworkConnectionRequired) }
    }

    /** Pura: punteggio di una voce dal nome (le voci Google italiane maschili sono "itc" e "itd"). */
    fun voiceScore(name: String, quality: Int, network: Boolean): Int {
        val n = name.lowercase()
        var s = 0
        if (MALE.any { it in n }) s += 20
        if (FEMALE.any { it in n }) s -= 20
        if (network) s += 3        // le voci online sono più naturali
        if (quality >= 400) s += 2
        return s
    }
    private val MALE = listOf("-itc-", "-itd-", "male", "#male", "uomo", "maschile")
    private val FEMALE = listOf("-itb-", "-iee-", "female", "donna", "femminile")

    var voiceLabel by mutableStateOf("")
        private set

    private fun chooseVoice() {
        val list = italianVoices()
        if (list.isEmpty()) return
        val want = app.getSharedPreferences("music", Context.MODE_PRIVATE).getString("dj_voice_name", null)
        val v = list.firstOrNull { it.name == want } ?: list.first()
        tts?.voice = v
        voiceLabel = "Voce ${list.indexOf(v) + 1} di ${list.size}"
    }

    /** Passa alla prossima voce italiana e la fa sentire. */
    fun nextVoice() {
        ensureTts()
        if (!ttsReady) return
        val list = italianVoices()
        if (list.isEmpty()) { Studio.toast("Nessuna voce italiana installata"); return }
        val cur = list.indexOfFirst { it.name == tts?.voice?.name }
        val v = list[(cur + 1) % list.size]
        tts?.voice = v
        app.getSharedPreferences("music", Context.MODE_PRIVATE).edit().putString("dj_voice_name", v.name).apply()
        voiceLabel = "Voce ${list.indexOf(v) + 1} di ${list.size}"
        tts?.speak("Sono DJ Baso. Ti piace questa voce?", TextToSpeech.QUEUE_FLUSH, null, "dj")
    }

    private fun say(text: String) {
        ensureTts()
        if (!ttsReady) return
        // un attimo dopo l'inizio del brano, come in radio
        main.postDelayed({ if (active && voiceOn) tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "dj") }, 1200)
    }
}
