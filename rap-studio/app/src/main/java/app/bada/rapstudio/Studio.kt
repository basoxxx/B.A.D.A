package app.bada.rapstudio

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import app.bada.rapstudio.audio.KeyDetect
import app.bada.rapstudio.audio.Mixer
import app.bada.rapstudio.audio.NativeEngine
import app.bada.rapstudio.audio.Param
import app.bada.rapstudio.audio.Pcm
import app.bada.rapstudio.audio.PcmCodec
import app.bada.rapstudio.audio.WavWriter
import app.bada.rapstudio.data.Beat
import app.bada.rapstudio.data.Library
import app.bada.rapstudio.data.Source
import app.bada.rapstudio.data.Take
import app.bada.rapstudio.net.WebDownload
import app.bada.rapstudio.net.YouTube
import java.io.File
import kotlin.concurrent.thread

/** Stato dell'app (osservabile da Compose) e tutte le operazioni: un solo studio per processo. */
object Studio {
    lateinit var lib: Library; private set
    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())

    // --- stato osservato dall'interfaccia ---
    var engineRate by mutableIntStateOf(0)
    var engineError by mutableStateOf<String?>(null)
    var outputName by mutableStateOf("")
    var beat by mutableStateOf<Beat?>(null)
    var beatLoading by mutableStateOf<Float?>(null)
    var beatFrames by mutableLongStateOf(0L)
    var beatPos by mutableLongStateOf(0L)
    var playing by mutableStateOf(false)
    var recording by mutableStateOf(false)
    var recFrames by mutableLongStateOf(0L)
    var level by mutableFloatStateOf(0f)
    var pitchHz by mutableFloatStateOf(0f)
    var correction by mutableFloatStateOf(0f)
    var message by mutableStateOf<String?>(null)
    var busy by mutableStateOf<String?>(null)        // operazione lunga in corso (download, export)
    var busyProgress by mutableStateOf<Float?>(null)
    val params = mutableStateListOf<Float>()
    val beats = mutableStateListOf<Beat>()
    val takes = mutableStateListOf<Take>()
    var latencyOffsetMs by mutableIntStateOf(0)
    var previewing by mutableStateOf<String?>(null)  // id della base o registrazione in ascolto
    var ytFallback by mutableStateOf<YouTube.DownloadFailed?>(null)

    private val DEFAULTS = floatArrayOf(0f, 1f, 0f, 1f, 0.8f, 1f, 0f, 2f, 3f, 0.5f, 0.15f, 0.8f, 1f, 1f)
    private var loadedRate = 0
    private var writer: Thread? = null
    private var player: MediaPlayer? = null

    fun init(ctx: Context) {
        if (::lib.isInitialized) return
        app = ctx.applicationContext
        lib = Library(app)
        val p = prefs()
        params.clear()
        for (i in 0 until Param.COUNT) params.add(p.getFloat("p$i", DEFAULTS[i]))
        latencyOffsetMs = p.getInt("latency_offset_ms", 0)
        refresh()
        beat = lib.beat(p.getString("beat", null))
    }

    private fun prefs() = app.getSharedPreferences("studio", Context.MODE_PRIVATE)

    fun refresh() {
        beats.clear(); beats.addAll(lib.beats())
        takes.clear(); takes.addAll(lib.takes())
    }

    fun toast(msg: String) { message = msg }

    private fun background(label: String?, work: () -> Unit) {
        if (label != null) { busy = label; busyProgress = null }
        thread {
            try { work() } catch (e: Throwable) {
                main.post { toast(e.message ?: e.javaClass.simpleName) }
            } finally {
                if (label != null) main.post { busy = null; busyProgress = null }
            }
        }
    }

    private fun progress(p: Float) { main.post { busyProgress = p } }

    // --- motore ---

    fun startEngine() {
        if (NativeEngine.isRunning()) { engineRate = NativeEngine.sampleRate(); return }
        val r = NativeEngine.start(0)
        if (r <= 0) {
            engineError = "Non riesco ad aprire microfono e uscita audio (errore $r)"
            return
        }
        engineError = null
        engineRate = r
        for (i in params.indices) NativeEngine.setParam(i, params[i])
        updateOutputName()
        beat?.let { loadBeat(it) }
    }

    fun stopEngine() {
        if (recording) stopRecording()
        NativeEngine.stop()
        playing = false
    }

    /** Nome del dispositivo di uscita: per vedere subito se l'adattatore USB-C è riconosciuto. */
    fun updateOutputName() {
        val am = app.getSystemService(AudioManager::class.java)
        val id = NativeEngine.outputDeviceId()
        val dev = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.id == id }
            ?: am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.type in USB_TYPES }
        outputName = when (dev?.type) {
            null -> ""
            in USB_TYPES -> "USB: ${dev.productName}"
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "Jack cuffie"
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET -> "Bluetooth (ritardo alto!)"
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Altoparlante del telefono"
            else -> dev.productName.toString()
        }
    }

    private val USB_TYPES = setOf(AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_ACCESSORY)

    /** Chiamato dall'interfaccia ogni ~50 ms. */
    fun tick() {
        if (!NativeEngine.isRunning()) return
        val r = NativeEngine.sampleRate()
        if (r != engineRate) {  // il motore si è riavviato su un altro dispositivo (USB collegata/scollegata)
            engineRate = r
            updateOutputName()
            beat?.let { loadBeat(it) }
        }
        beatPos = NativeEngine.beatPosition()
        playing = NativeEngine.isBeatPlaying()
        level = NativeEngine.inputPeak()
        pitchHz = NativeEngine.pitchHz()
        correction = NativeEngine.correction()
        if (NativeEngine.takeBeatEnded() && recording) stopRecording()
        if (NativeEngine.takeOverflow()) toast("Telefono troppo lento: un pezzo di registrazione è andato perso")
    }

    fun setParam(id: Int, v: Float) {
        params[id] = v
        NativeEngine.setParam(id, v)
        prefs().edit().putFloat("p$id", v).apply()
    }

    fun applyPreset(name: String) {
        val v = when (name) {
            "Trap" -> mapOf(Param.AUTOTUNE_ON to 1f, Param.SPEED to 1f, Param.AMOUNT to 1f, Param.EQ_LOW to 0f, Param.EQ_MID to 2f, Param.EQ_HIGH to 4f, Param.COMP to 0.6f, Param.REVERB to 0.2f)
            "Melodico" -> mapOf(Param.AUTOTUNE_ON to 1f, Param.SPEED to 0.6f, Param.AMOUNT to 0.9f, Param.EQ_LOW to 0f, Param.EQ_MID to 1f, Param.EQ_HIGH to 3f, Param.COMP to 0.5f, Param.REVERB to 0.35f)
            "Naturale" -> mapOf(Param.AUTOTUNE_ON to 1f, Param.SPEED to 0.3f, Param.AMOUNT to 0.5f, Param.EQ_LOW to 0f, Param.EQ_MID to 1f, Param.EQ_HIGH to 2f, Param.COMP to 0.4f, Param.REVERB to 0.1f)
            "Rap secco" -> mapOf(Param.AUTOTUNE_ON to 0f, Param.EQ_LOW to -1f, Param.EQ_MID to 3f, Param.EQ_HIGH to 2f, Param.COMP to 0.7f, Param.REVERB to 0.05f)
            else -> emptyMap()
        }
        v.forEach { (k, x) -> setParam(k, x) }
    }

    fun setLatencyOffset(ms: Int) {
        latencyOffsetMs = ms
        prefs().edit().putInt("latency_offset_ms", ms).apply()
    }

    // --- base ---

    fun selectBeat(b: Beat) {
        stopPreview()
        beat = b
        prefs().edit().putString("beat", b.id).apply()
        loadBeat(b)
    }

    private fun loadBeat(b: Beat) {
        val rate = if (engineRate > 0) engineRate else 48000
        beatLoading = 0f
        NativeEngine.clearBeat()
        thread {
            try {
                val pcm = beatPcm(b, rate) { p -> main.post { beatLoading = p } }
                NativeEngine.loadBeat(pcm.data)
                loadedRate = rate
                val withKey = if (b.key < 0) KeyDetect.detect(pcm)?.let { k ->
                    b.copy(key = k.tonic, minor = k.minor).also { lib.saveBeat(it) }
                } ?: b else b
                main.post {
                    beatFrames = pcm.frames.toLong()
                    beatPos = 0
                    beatLoading = null
                    if (beat?.id == b.id) beat = withKey
                    refresh()
                }
            } catch (e: Throwable) {
                main.post { beatLoading = null; toast("Non riesco a leggere la base: ${e.message}") }
            }
        }
    }

    private fun beatPcm(b: Beat, rate: Int, onProgress: (Float) -> Unit = {}): Pcm {
        val cache = lib.pcmCache(b, rate)
        if (cache.exists()) return PcmCodec.load(cache, rate)
        val pcm = PcmCodec.decode(lib.beatFile(b), rate, onProgress)
        PcmCodec.save(pcm, cache)
        if (b.durationSec <= 0) lib.saveBeat(b.copy(durationSec = pcm.seconds))
        return pcm
    }

    /** Imposta l'autotune nella tonalità rilevata dalla base. */
    fun useBeatKey() {
        val b = beat ?: return
        if (b.key < 0) { toast("Tonalità non ancora rilevata"); return }
        setParam(Param.KEY, b.key.toFloat())
        setParam(Param.MODE, if (b.minor) 1f else 0f)
        toast("Autotune in ${KeyDetect.NOTE_NAMES[b.key]} ${if (b.minor) "minore" else "maggiore"}")
    }

    fun togglePlay() {
        if (beat == null || beatLoading != null) return
        if (beatFrames > 0 && NativeEngine.beatPosition() >= beatFrames) NativeEngine.seekBeat(0)
        NativeEngine.setBeatPlaying(!NativeEngine.isBeatPlaying())
    }

    fun seek(fraction: Float) {
        NativeEngine.seekBeat((beatFrames * fraction.coerceIn(0f, 1f)).toLong())
        beatPos = NativeEngine.beatPosition()
    }

    // --- registrazione ---

    fun startRecording() {
        if (recording || engineRate <= 0) return
        stopPreview()
        val rate = engineRate
        val id = lib.newId()
        val file = File(lib.takesDir, "$id.wav")
        if (beat != null && beatFrames > 0 && NativeEngine.beatPosition() >= beatFrames - rate) NativeEngine.seekBeat(0)
        NativeEngine.startRecording()
        if (beat != null) NativeEngine.setBeatPlaying(true)
        recording = true
        recFrames = 0
        val beatAtStart = beat
        writer = thread(name = "rec-writer") {
            val buf = FloatArray(8192)
            WavWriter(file, rate).use { w ->
                while (true) {
                    val stillRecording = NativeEngine.isRecording()
                    val n = NativeEngine.readRecorded(buf)
                    if (n > 0) { w.write(buf, n); val f = w.frames; main.post { recFrames = f } }
                    else if (!stillRecording) break
                    else Thread.sleep(20)
                }
            }
            val take = Take(
                id = id,
                name = "${beatAtStart?.title ?: "A cappella"} – take ${lib.takes().size + 1}",
                beatId = beatAtStart?.id,
                rate = rate,
                beatStart = NativeEngine.recordStartBeatPosition(),
                latency = NativeEngine.latencyFrames() + latencyOffsetMs * rate / 1000,
                frames = file.length().minus(44).coerceAtLeast(0) / 2,
                beatGain = params[Param.BEAT_GAIN],
                voiceGain = 1f,
            )
            lib.saveTake(take)
            main.post { refresh(); toast("Registrazione salvata") }
        }
    }

    fun stopRecording() {
        if (!recording) return
        NativeEngine.stopRecording()
        NativeEngine.setBeatPlaying(false)
        recording = false
    }

    // --- import ---

    fun importFile(uri: Uri) = background("Importo il file…") {
        val id = lib.newId()
        val cr = app.contentResolver
        var name = "Base"
        cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) name = c.getString(0) ?: name
        }
        val ext = name.substringAfterLast('.', "mp3").lowercase().take(5)
        val file = File(lib.beatsDir, "$id.$ext")
        cr.openInputStream(uri)?.use { input -> file.outputStream().use { input.copyTo(it) } } ?: error("File non leggibile")
        addBeat(Beat(id, WebDownload.titleFrom(name), "", Source.FILE, null, file.name))
    }

    /** Link incollato o condiviso: YouTube passa da NewPipe, il resto è un download diretto. */
    fun importLink(text: String) {
        val yt = YouTube.extractLink(text)
        if (yt != null) { importYouTube(yt, null); return }
        val url = Regex("""https?://\S+""").find(text)?.value ?: run { toast("Nessun link trovato"); return }
        importWeb(url, null, null, null)
    }

    fun importYouTube(url: String, knownTitle: String?) = background("Scarico l'audio da YouTube…") {
        val id = lib.newId()
        val a = try {
            YouTube.download(url, lib.beatsDir, id, ::progress)
        } catch (e: YouTube.DownloadFailed) {
            main.post { ytFallback = e }
            return@background
        }
        val source = if (a.channel.contains("NoCopyrightSounds", true) || a.title.contains("NCS", false)) Source.NCS else Source.YOUTUBE
        addBeat(Beat(id, knownTitle ?: a.title, a.channel, source, url, a.file.name, a.durationSec.toDouble()))
    }

    fun importWeb(url: String, cookies: String?, referer: String?, contentDisposition: String?) = background("Scarico la base…") {
        val id = lib.newId()
        val r = WebDownload.download(url, lib.beatsDir, id, cookies, referer, contentDisposition, ::progress)
        val source = Source.fromUrl(referer ?: url)
        val (artist, title) = WebDownload.splitArtist(r.title)
        addBeat(Beat(id, title, artist, source, referer ?: url, r.file.name))
    }

    private fun addBeat(b: Beat) {
        lib.saveBeat(b)
        main.post {
            refresh()
            toast("Base aggiunta: ${b.title}")
            selectBeat(b)
        }
    }

    fun deleteBeat(b: Beat) {
        if (beat?.id == b.id) { NativeEngine.clearBeat(); beat = null; beatFrames = 0 }
        lib.deleteBeat(b)
        refresh()
    }

    // --- ascolto, export, condivisione ---

    fun previewBeat(b: Beat) = play(b.id, lib.beatFile(b))

    fun previewUrl(id: String, url: () -> String) = background("Preparo l'anteprima…") {
        val u = url()
        main.post { play(id, null, u) }
    }

    fun previewTake(t: Take) = background("Preparo l'ascolto…") {
        val out = File(app.cacheDir, "preview.wav")
        val mix = render(t)
        WavWriter.writeStereo(out, mix.left, mix.right, t.rate)
        main.post { play(t.id, out) }
    }

    private fun play(id: String, file: File?, url: String? = null) {
        stopPreview()
        if (NativeEngine.isBeatPlaying()) NativeEngine.setBeatPlaying(false)
        val mp = MediaPlayer()
        try {
            if (file != null) mp.setDataSource(file.absolutePath) else mp.setDataSource(url)
            mp.setOnCompletionListener { stopPreview() }
            mp.setOnPreparedListener { it.start() }
            mp.prepareAsync()
            player = mp
            previewing = id
        } catch (e: Exception) {
            mp.release(); toast("Non riesco a riprodurre: ${e.message}")
        }
    }

    fun stopPreview() {
        player?.let { runCatching { it.stop() }; it.release() }
        player = null
        previewing = null
    }

    private fun render(t: Take): Mixer.Stereo {
        val vocal = WavWriter.readMono(lib.takeFile(t))
        val b = lib.beat(t.beatId)
        val pcm = b?.let { runCatching { beatPcm(it, t.rate) }.getOrNull() }
        return Mixer.mix(vocal, pcm, t.beatStart, t.latency, t.beatGain, t.voiceGain, t.rate)
    }

    fun updateTake(t: Take) { lib.saveTake(t); refresh() }

    fun deleteTake(t: Take) { stopPreview(); lib.deleteTake(t); refresh() }

    /** Mix voce + base in M4A, copia in Musica/Rap Studio e apre "Condividi" con i crediti della base. */
    fun exportAndShare(t: Take, launch: (Intent) -> Unit) = background("Creo la canzone…") {
        val dir = File(app.cacheDir, "exports").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val safe = t.name.replace(Regex("""[^\w\s\-àèéìòù]"""), "").trim().ifBlank { "canzone" }
        val out = File(dir, "$safe.m4a")
        val mix = render(t)
        Mixer.encodeM4a(mix, t.rate, out, ::progress)
        saveToMusic(out)
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.files", out)
        val credit = lib.beat(t.beatId)?.credit()
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "audio/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TITLE, t.name)
            if (credit != null) putExtra(Intent.EXTRA_TEXT, "${t.name}\n$credit")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        main.post { launch(Intent.createChooser(send, "Condividi la canzone")) }
    }

    private fun saveToMusic(f: File) {
        if (Build.VERSION.SDK_INT < 29) return
        runCatching {
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, f.name)
                put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
                put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/Rap Studio")
            }
            val uri = app.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values) ?: return
            app.contentResolver.openOutputStream(uri)?.use { os -> f.inputStream().use { it.copyTo(os) } }
        }
    }
}
