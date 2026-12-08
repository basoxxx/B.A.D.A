package app.bada.rapstudio

import app.bada.rapstudio.music.Music
import app.bada.rapstudio.audio.Punch
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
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
import app.bada.rapstudio.audio.BeatGen
import app.bada.rapstudio.audio.Calibration
import kotlin.math.roundToInt
import app.bada.rapstudio.audio.KeyDetect
import app.bada.rapstudio.audio.Mixer
import app.bada.rapstudio.audio.NativeEngine
import app.bada.rapstudio.audio.Param
import app.bada.rapstudio.audio.Pcm
import app.bada.rapstudio.audio.Style
import app.bada.rapstudio.audio.Tempo
import app.bada.rapstudio.audio.PcmCodec
import app.bada.rapstudio.audio.WavWriter
import app.bada.rapstudio.data.Beat
import app.bada.rapstudio.data.Library
import app.bada.rapstudio.data.Source
import app.bada.rapstudio.data.Take
import app.bada.rapstudio.net.WebDownload
import app.bada.rapstudio.net.YouTube
import app.bada.rapstudio.net.Http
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
    var styleId by mutableStateOf<String?>(null)      // stile voce scelto (null = regolato a mano)
    var autoKey by mutableStateOf(true)               // tonalità e BPM presi dalla base
    var micCheckLeft by mutableStateOf<Float?>(null)  // regolazione automatica del mic in corso: secondi rimasti
    var showGuide by mutableStateOf(true)

    private var micCheckEnd = 0L
    private var micCheckPeak = 0f
    private var loadedRate = 0
    private var writer: Thread? = null

    /** Take su cui si registra sopra se si preme REC adesso (si è tornati indietro dentro di lei). */
    var punchTarget by mutableStateOf<Take?>(null)
        private set
    /** L'utente ha scelto "nuova take" invece di registrare sopra. */
    var punchOff by mutableStateOf(false)

    private fun findPunchTarget(): Take? {
        val b = beat ?: return null
        if (punchOff || engineRate <= 0) return null
        // in riascolto si registra sopra la take che stai ascoltando, altrimenti sull'ultima della base
        val t = reviewTake?.takeIf { it.beatId == b.id } ?: takes.firstOrNull { it.beatId == b.id } ?: return null
        if (t.rate != engineRate) return null
        val pos = beatPos
        val start = t.beatStart - t.latency
        // da metà secondo dopo l'inizio fino alla fine: ripartire da capo fa una take nuova
        return if (pos > start + t.rate / 2 && pos < start + t.frames) t else null
    }
    private var player: androidx.media3.exoplayer.ExoPlayer? = null

    fun init(ctx: Context) {
        if (::lib.isInitialized) return
        app = ctx.applicationContext
        lib = Library(app)
        val p = prefs()
        params.clear()
        for (i in 0 until Param.COUNT) params.add(p.getFloat("p$i", Param.DEFAULTS[i]))
        styleId = p.getString("style", if (p.contains("p0")) null else "trap")
        loadUserStyles()
        echoCancel = p.getBoolean("echo_cancel", true)
        if (!p.contains("p0")) Style.byId("trap")?.let { st -> st.applyTo(params.toFloatArray()).forEachIndexed { i, v -> params[i] = v } }
        autoKey = p.getBoolean("auto_key", true)
        showGuide = p.getBoolean("guide", true)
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
    private var lastFbToast = 0L

    private fun micGranted() = androidx.core.content.ContextCompat.checkSelfPermission(app, android.Manifest.permission.RECORD_AUDIO) ==
        android.content.pm.PackageManager.PERMISSION_GRANTED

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

    /** Vero se il suono esce dall'altoparlante del telefono (niente cuffie, USB o Bluetooth). */
    var speakerMode by mutableStateOf(false)
        private set

    private fun detectSpeaker(): Boolean {
        val ext = externalOutput() ?: return true
        // cassa collegata con adattatore USB/jack: la riconosce la calibrazione (rientra nel microfono)
        return ext in speakerOutputs()
    }

    /** Uscita esterna (USB, jack, Bluetooth) come "tipo:nome", o null se suona l'altoparlante del telefono. */
    private fun externalOutput(): String? {
        val am = app.getSystemService(AudioManager::class.java)
        val d = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.type in USB_TYPES || it.type in HEADPHONE_TYPES } ?: return null
        return "${d.type}:${d.productName}"
    }

    private fun speakerOutputs(): Set<String> = prefs().getStringSet("speaker_outputs", emptySet()) ?: emptySet()
    private fun markSpeakerOutput(key: String, on: Boolean) {
        val set = speakerOutputs().toMutableSet()
        if (on) set += key else set -= key
        prefs().edit().putStringSet("speaker_outputs", set).apply()
    }

    private var deviceWatch = false

    /** Con l'altoparlante del telefono: microfono "da chiamata" con cancellazione d'eco (la base non rientra). */
    var echoCancel by mutableStateOf(true)
        private set

    fun setEchoCancelOn(on: Boolean) {
        echoCancel = on
        prefs().edit().putBoolean("echo_cancel", on).apply()
        if (NativeEngine.isRunning() && !recording && speakerMode) {
            val pos = NativeEngine.beatPosition(); val was = NativeEngine.isBeatPlaying()
            NativeEngine.stop(); startEngine()
            if (pos > 0) NativeEngine.seekBeat(pos)
            if (was) NativeEngine.setBeatPlaying(true)
        }
    }

    /** Cuffie/USB collegate o scollegate: il motore riparte con il microfono giusto. */
    private fun watchDevices() {
        if (deviceWatch) return
        deviceWatch = true
        val am = app.getSystemService(AudioManager::class.java)
        am.registerAudioDeviceCallback(object : android.media.AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = changed()
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = changed()
            private fun changed() {
                if (!NativeEngine.isRunning() || recording) return
                if ((detectSpeaker() && echoCancel) == NativeEngine.speakerMode() && detectSpeaker() == speakerMode) { updateOutputName(); return }
                val wasPlaying = NativeEngine.isBeatPlaying()
                val pos = NativeEngine.beatPosition()
                NativeEngine.stop()
                startEngine()
                if (beat != null && pos > 0) NativeEngine.seekBeat(pos)
                if (wasPlaying) NativeEngine.setBeatPlaying(true)
            }
        }, main)
    }

    fun startEngine() {
        watchDevices()
        if (NativeEngine.isRunning()) { engineRate = NativeEngine.sampleRate(); return }
        speakerMode = detectSpeaker()
        NativeEngine.setSpeakerMode(speakerMode && echoCancel)
        val r = NativeEngine.start(0)
        if (r <= 0) {
            engineError = "Non riesco ad aprire microfono e uscita audio (errore $r)"
            return
        }
        engineError = null
        engineRate = r
        for (i in params.indices) NativeEngine.setParam(i, params[i])
        setMonitorAllowed(monitorAllowed)
        updateOutputName()
        beat?.let { loadBeat(it) }
    }

    fun stopEngine() {
        if (recording) stopRecording()
        if (reviewTake != null) exitReview()
        NativeEngine.stop()
        playing = false
    }

    /** Voce in cassa permessa solo nello Studio e quando non suona la musica (scheda Musica = microfono staccato). */
    private var monitorAllowed = true
    fun setMonitorAllowed(on: Boolean) {
        monitorAllowed = on
        NativeEngine.setParam(Param.MONITOR, if (on || recording) params[Param.MONITOR] else 0f)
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

    private val HEADPHONE_TYPES = setOf(
        AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET,
    )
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
        if (!recording) punchTarget = findPunchTarget()
        level = NativeEngine.inputPeak()
        micCheckLeft?.let {
            micCheckPeak = maxOf(micCheckPeak, level)
            val left = (micCheckEnd - System.currentTimeMillis()) / 1000f
            if (left > 0) micCheckLeft = left else finishMicCheck()
        }
        pitchHz = NativeEngine.pitchHz()
        correction = NativeEngine.correction()
        if (NativeEngine.takeBeatEnded() && recording) stopRecording()
        if (NativeEngine.takeFeedback() && System.currentTimeMillis() - lastFbToast > 15_000) {
            lastFbToast = System.currentTimeMillis()
            toast("Fischio tolto dalla voce in cassa. Se torna, allontana il microfono dalla cassa o usa le cuffie")
        }
        if (NativeEngine.takeOverflow()) toast("Telefono troppo lento: un pezzo di registrazione è andato perso")
    }

    /** [manual] = l'utente ha toccato una regolazione: lo stile diventa "personalizzato". */
    fun setParam(id: Int, v: Float, manual: Boolean = true) {
        if (params[id] == v) return
        params[id] = v
        NativeEngine.setParam(id, if (id == Param.MONITOR && !monitorAllowed && !recording) 0f else v)
        prefs().edit().putFloat("p$id", v).apply()
        if (manual && id in Param.FX && styleId != null) { styleId = null; prefs().edit().remove("style").apply() }
    }

    /** Preset voce salvati dall'utente (come i Vocal Presets di Voloco). */
    val userStyles = mutableStateListOf<Style>()
    val allStyles: List<Style> get() = Style.ALL + userStyles
    fun styleById(id: String?) = allStyles.firstOrNull { it.id == id }

    private fun loadUserStyles() {
        userStyles.clear()
        try {
            val arr = org.json.JSONArray(prefs().getString("user_styles", "[]"))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val v = o.getJSONObject("values")
                userStyles += Style(o.getString("id"), o.getString("name"), "Preset tuo", v.keys().asSequence().associate { it.toInt() to v.getDouble(it).toFloat() })
            }
        } catch (_: Exception) {}
    }

    private fun saveUserStyles() {
        val arr = org.json.JSONArray()
        userStyles.forEach { st ->
            val v = org.json.JSONObject(); st.values.forEach { (k, x) -> v.put(k.toString(), x.toDouble()) }
            arr.put(org.json.JSONObject().put("id", st.id).put("name", st.name).put("values", v))
        }
        prefs().edit().putString("user_styles", arr.toString()).apply()
    }

    /** Salva le regolazioni attuali degli effetti come preset con un nome. */
    fun saveUserStyle(name: String) {
        val st = Style("user${System.currentTimeMillis()}", name.ifBlank { "Mio preset ${userStyles.size + 1}" }, "Preset tuo",
            Param.FX.associateWith { params[it] })
        userStyles += st; saveUserStyles()
        styleId = st.id; prefs().edit().putString("style", st.id).apply()
        toast("Preset «${st.name}» salvato")
    }

    fun deleteUserStyle(st: Style) {
        userStyles.removeAll { it.id == st.id }; saveUserStyles()
        if (styleId == st.id) styleId = null
    }

    fun applyStyle(st: Style) {
        st.applyTo(params.toFloatArray()).forEachIndexed { i, v -> setParam(i, v, manual = false) }
        styleId = st.id
        prefs().edit().putString("style", st.id).apply()
    }

    fun useAutoKey(on: Boolean) {
        autoKey = on
        prefs().edit().putBoolean("auto_key", on).apply()
        if (on) beat?.let { applyBeatAnalysis(it) }
    }

    // --- testo della canzone: uno per base, salvato mentre scrivi ---
    var lyrics by mutableStateOf("")
        private set
    private fun lyricsKey() = "lyrics_" + (beat?.id ?: "acappella")
    fun loadLyrics() { lyrics = prefs().getString(lyricsKey(), "") ?: "" }
    fun updateLyrics(text: String) { lyrics = text; prefs().edit().putString(lyricsKey(), text).apply() }

    fun hideGuide() { showGuide = false; prefs().edit().putBoolean("guide", false).apply() }

    /** Tonalità e BPM della base dentro autotune ed eco, se l'utente lo vuole. */
    private fun applyBeatAnalysis(b: Beat) {
        if (!autoKey) return
        if (b.key >= 0) {
            setParam(Param.KEY, b.key.toFloat(), manual = false)
            setParam(Param.MODE, if (b.minor) 1f else 0f, manual = false)
        }
        if (b.bpm > 0) setParam(Param.ECHO_MS, Tempo.echoMs(b.bpm), manual = false)
    }

    /** 4 secondi di prova: si rappa forte e il guadagno del mic si regola da solo. */
    fun startMicCheck() {
        if (engineRate <= 0) { toast("Il microfono non è attivo"); return }
        micCheckPeak = 0f
        micCheckEnd = System.currentTimeMillis() + 4000
        micCheckLeft = 4f
    }

    private fun finishMicCheck() {
        micCheckLeft = null
        val peak = micCheckPeak
        if (peak < 0.003f) { toast("Non sento niente: controlla che il microfono sia collegato"); return }
        // picco della voce a circa -8 dBFS dopo il guadagno: spazio per le urla, niente distorsione
        val db = (20 * kotlin.math.log10(0.4f / peak)).coerceIn(-12f, 18f)
        setParam(Param.INPUT_GAIN, Math.round(db).toFloat(), manual = false)
        toast("Volume mic regolato: ${"%+d".format(Math.round(db))} dB")
    }

    fun setLatencyOffset(ms: Int) {
        latencyOffsetMs = ms
        prefs().edit().putInt("latency_offset_ms", ms).apply()
    }

    // --- base ---

    fun selectBeat(b: Beat) {
        stopPreview()
        if (reviewTake != null) exitReview()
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
                val stored = lib.beat(b.id) ?: b  // beatPcm può aver appena salvato la durata
                var analyzed = stored
                if (stored.key < 0) KeyDetect.detect(pcm)?.let { k -> analyzed = analyzed.copy(key = k.tonic, minor = k.minor) }
                if (stored.bpm <= 0f) Tempo.detect(pcm)?.let { bpm -> analyzed = analyzed.copy(bpm = bpm) }
                if (analyzed != stored) lib.saveBeat(analyzed)
                val withKey = analyzed
                main.post {
                    applyBeatAnalysis(withKey)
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

    /** La musica di MusicaLibera si ferma quando parte la base o si registra (e viceversa). */
    fun pauseForMusic() {
        stopPreview()
        if (NativeEngine.isRunning() && NativeEngine.isBeatPlaying() && !recording) NativeEngine.setBeatPlaying(false)
    }

    fun togglePlay() {
        if ((beat == null && reviewTake == null) || beatLoading != null) return
        if (!NativeEngine.isBeatPlaying()) Music.pause()
        if (reviewTake != null) {
            if (NativeEngine.beatPosition() >= reviewEnd - 1) NativeEngine.seekBeat(reviewStart)
        } else if (beatFrames > 0 && NativeEngine.beatPosition() >= beatFrames) NativeEngine.seekBeat(0)
        NativeEngine.setBeatPlaying(!NativeEngine.isBeatPlaying())
    }

    fun seek(fraction: Float) {
        val total = if (beatFrames > 0) beatFrames else reviewEnd
        NativeEngine.seekBeat((total * fraction.coerceIn(0f, 1f)).toLong())
        beatPos = NativeEngine.beatPosition()
    }

    // --- calibrazione cassa e microfono ---

    /** 0 chiusa, 1 spiegazione, 2 misura cassa, 3 prova voce, 4 risultato. */
    var calibStep by mutableIntStateOf(0)
        private set
    /** Secondi che mancano nella prova voce (3, 2, 1 = conto alla rovescia; poi i secondi da rappare). */
    var calibCountdown by mutableIntStateOf(0)
        private set
    var calibVoiceNow by mutableStateOf(false)
        private set
    var calibResult by mutableStateOf<Calibration.Result?>(null)
        private set
    /** Alla prima registrazione si propone la calibrazione (una volta sola). */
    var calibOffer by mutableStateOf(false)
        private set
    val calibrated: Boolean get() = prefs().getBoolean("calibrated", false)

    /** Ogni apertura/chiusura/avvio cambia il numero: un giro vecchio della calibrazione si accorge di essere superato e si ferma. */
    private val calibGen = java.util.concurrent.atomic.AtomicInteger()

    fun openCalibration() {
        if (recording) return
        calibGen.incrementAndGet()
        if (reviewTake != null) exitReview()
        stopPreview(); Music.pause()
        if (NativeEngine.isRunning()) NativeEngine.setBeatPlaying(false)
        calibOffer = false
        calibResult = null
        calibStep = 1
    }

    fun closeCalibration() {
        calibGen.incrementAndGet()
        NativeEngine.calibStop()
        calibStep = 0; calibVoiceNow = false
    }

    fun dismissCalibOffer(record: Boolean) {
        calibOffer = false
        if (record) startRecording()
    }

    /** Fa partire suono di prova e prova voce, poi mostra i volumi consigliati. */
    fun runCalibration() {
        if (calibStep == 2 || calibStep == 3) return
        if (!NativeEngine.isRunning()) startEngine()
        if (!NativeEngine.isRunning()) { toast("Microfono non disponibile"); return }
        calibStep = 2
        val gen = calibGen.incrementAndGet()
        val alive = { calibGen.get() == gen }
        val notes = ArrayList<String>()
        thread(name = "calibration") {
            try {
                var rate = engineRate
                var room = Calibration.room(capture(Calibration.probe(rate), alive).first, rate)
                if (!alive()) return@thread
                // la "cuffia" è in realtà una cassa (adattatore USB/jack): si prova la cancellazione d'eco
                val ext = externalOutput()
                if (ext != null && !speakerMode && room.avg > 0.02f && echoCancel) {
                    onMain { markSpeakerOutput(ext, true); restartEngine() }
                    rate = engineRate
                    val probe = Calibration.probe(rate)
                    val mic = capture(probe, alive).first
                    // interrotta o misura incompleta: si torna come prima, mai una cuffia segnata come cassa per sbaglio
                    if (!alive() || mic.size < probe.size * 0.9) {
                        onMain { markSpeakerOutput(ext, false); restartEngine() }
                        if (!alive()) return@thread
                    }
                    val with = Calibration.room(mic, rate)
                    if (mic.size >= probe.size * 0.9 && with.avg < room.avg * 0.7f) {
                        room = with
                        notes += "Ho riconosciuto una cassa collegata: attivata la cancellazione dell'eco."
                    } else onMain { markSpeakerOutput(ext, false); restartEngine() }
                }
                if (!alive()) return@thread
                main.post { if (alive()) calibStep = 3 }
                for (c in 3 downTo 1) { main.post { if (alive()) calibCountdown = c }; Thread.sleep(800); if (!alive()) return@thread }
                main.post { if (alive()) { calibVoiceNow = true; calibCountdown = Calibration.VOICE_S.toInt() } }
                val left = Thread {
                    for (c in Calibration.VOICE_S.toInt() downTo 1) { main.post { if (alive()) calibCountdown = c }; Thread.sleep(1000) }
                }.apply { start() }
                val (dry, wet) = capture(FloatArray((Calibration.VOICE_S * rate).toInt()), alive)
                left.join()
                if (!alive()) return@thread
                val voice = Calibration.voice(dry, wet)
                val r = Calibration.recommend(room, voice, if (speakerMode) 0.7f else 1f)
                main.post {
                    if (!alive()) return@post
                    calibVoiceNow = false
                    calibResult = r.copy(notes = notes + r.notes)
                    calibStep = 4
                }
            } catch (e: Exception) {
                main.post { if (alive()) { calibStep = 0; calibVoiceNow = false; toast("Calibrazione non riuscita: ${e.message ?: "errore"}") } }
            }
        }
    }

    fun applyCalibration() {
        val r = calibResult ?: return
        setParam(Param.BEAT_GAIN, (r.beatGain * 20).roundToInt() / 20f)
        setParam(Param.VOICE_GAIN, (r.voiceGain * 20).roundToInt() / 20f)
        setParam(Param.MONITOR, if (r.monitorOn) 1f else 0f, manual = false)
        prefs().edit().putBoolean("calibrated", true).apply()
        calibStep = 0
        toast("Volumi calibrati: base ${(r.beatGain * 100).roundToInt()}%, voce in cassa ${if (r.monitorOn) "${(r.voiceGain * 100).roundToInt()}%" else "spenta"}")
    }

    private fun onMain(block: () -> Unit) {
        val latch = java.util.concurrent.CountDownLatch(1)
        main.post { try { block() } finally { latch.countDown() } }
        latch.await()
    }

    private fun restartEngine() {
        NativeEngine.stop()
        startEngine()
    }

    /** Suona [signal] e restituisce il microfono (pulito, dopo gli effetti). */
    private fun capture(signal: FloatArray, alive: () -> Boolean): Pair<FloatArray, FloatArray> {
        val dryOut = ArrayList<FloatArray>(); val wetOut = ArrayList<FloatArray>()
        val buf = FloatArray(8192); val wbuf = FloatArray(8192)
        // il microfono appena aperto ha bisogno di un attimo
        Thread.sleep(300)
        if (!alive()) return FloatArray(0) to FloatArray(0)
        NativeEngine.calibStart(signal)
        val deadline = System.currentTimeMillis() + signal.size * 1000L / engineRate.coerceAtLeast(8000) + 4000
        var done = false
        while (!done) {
            done = !NativeEngine.calibRunning() || System.currentTimeMillis() > deadline || !alive()
            while (true) {
                val n = NativeEngine.readRecordedDry(buf)
                val m = NativeEngine.readRecorded(wbuf)
                if (n > 0) dryOut += buf.copyOf(n)
                if (m > 0) wetOut += wbuf.copyOf(m)
                if (n <= 0 && m <= 0) break
            }
            if (!done) Thread.sleep(30)
        }
        NativeEngine.calibStop()
        fun join(l: List<FloatArray>): FloatArray {
            val out = FloatArray(l.sumOf { it.size }); var k = 0
            l.forEach { it.copyInto(out, k); k += it.size }
            return out
        }
        return join(dryOut) to join(wetOut)
    }

    // --- registrazione ---

    fun startRecording() {
        if (recording || engineRate <= 0) return
        if (!calibrated && !prefs().getBoolean("calib_offered", false)) {
            prefs().edit().putBoolean("calib_offered", true).apply()
            calibOffer = true
            return
        }
        if (reviewTake != null) exitReview()
        stopPreview()
        Music.pause()
        val rate = engineRate
        val id = lib.newId()
        val file = File(lib.takesDir, "$id.wav")
        val dryFile = File(lib.takesDir, "${id}_dry.wav")
        val recParams = params.toList()
        val layerOf = layerParent
        val punch = if (layerOf != null) null else punchTarget
        if (beat != null && beatFrames > 0 && NativeEngine.beatPosition() >= beatFrames - rate) NativeEngine.seekBeat(0)
        NativeEngine.setParam(Param.MONITOR, params[Param.MONITOR])
        NativeEngine.startRecording()
        if (beat != null || layerOf != null) NativeEngine.setBeatPlaying(true)
        recording = true
        recFrames = 0
        val beatAtStart = beat
        val styleAtStart = styleId
        writer = thread(name = "rec-writer") {
            val buf = FloatArray(8192)
            val dryBuf = FloatArray(8192)
            var chainLat = 0
            WavWriter(file, rate).use { w ->
                WavWriter(dryFile, rate).use { dw ->
                    while (true) {
                        val stillRecording = NativeEngine.isRecording()
                        chainLat = maxOf(chainLat, NativeEngine.chainLatency())
                        val n = NativeEngine.readRecorded(buf)
                        val nd = NativeEngine.readRecordedDry(dryBuf)
                        if (nd > 0) dw.write(dryBuf, nd)
                        if (n > 0) { w.write(buf, n); val f = w.frames; main.post { recFrames = f } }
                        else if (nd <= 0 && !stillRecording) break
                        else if (n <= 0) Thread.sleep(20)
                    }
                }
            }
            val take = Take(
                id = id,
                name = if (layerOf != null) "${layerOf.name} – voce ${lib.takes().count { it.parentId == layerOf.id } + 2}"
                    else "${beatAtStart?.title ?: "A cappella"} – take ${lib.takes().count { it.parentId == null } + 1}",
                beatId = layerOf?.beatId ?: beatAtStart?.id,
                parentId = layerOf?.id,
                rate = rate,
                beatStart = NativeEngine.recordStartBeatPosition(),
                latency = NativeEngine.latencyFrames() + latencyOffsetMs * rate / 1000,
                frames = file.length().minus(44).coerceAtLeast(0) / 2,
                beatGain = params[Param.BEAT_GAIN],
                voiceGain = 1f,
                chainLatency = chainLat,
                recParams = recParams,
                fxName = styleById(styleAtStart)?.name,
            )
            if (punch != null) {
                val off = Punch.offset(punch.beatStart, punch.latency, take.beatStart, take.latency)
                val fade = rate / 100  // 10 ms
                val oldWet = lib.takeFile(punch); val oldDry = lib.takeDryFile(punch)
                val wet = Punch.splice(WavWriter.readMono(oldWet), WavWriter.readMono(file), off, fade)
                WavWriter(oldWet, rate).use { it.write(wet, wet.size) }
                if (oldDry.exists() && dryFile.exists()) {
                    val dry = Punch.splice(WavWriter.readMono(oldDry), WavWriter.readMono(dryFile), off, fade)
                    WavWriter(oldDry, rate).use { it.write(dry, dry.size) }
                }
                file.delete(); dryFile.delete()
                lib.saveTake(punch.copy(frames = wet.size.toLong(), chainLatency = maxOf(punch.chainLatency, chainLat)))
                val sec = off / rate
                main.post {
                    refresh(); toast("Registrato sopra «${punch.name}» da ${sec / 60}:${"%02d".format(sec % 60)}")
                    lib.takes().firstOrNull { it.id == punch.id }?.let { review(it, autoplay = false) }
                }
            } else {
                lib.saveTake(take)
                main.post { refresh(); toast("Registrazione salvata: premi Play per riascoltarla"); review(take, autoplay = false) }
            }
        }
    }

    fun stopRecording() {
        if (!recording) return
        NativeEngine.stopRecording()
        NativeEngine.setBeatPlaying(false)
        recording = false
        if (layerParent != null) { layerParent = null; NativeEngine.clearBed() }
    }

    // --- import ---

    /** Importa una voce già registrata (a cappella) e la passa negli effetti, come una take. */
    fun importVocal(uri: Uri) = background("Importo la voce…") {
        val rate = if (engineRate > 0) engineRate else 48000
        val tmp = File(app.cacheDir, "vocal-import")
        app.contentResolver.openInputStream(uri)?.use { input -> tmp.outputStream().use { input.copyTo(it) } } ?: error("File non leggibile")
        var name = "Voce importata"
        app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) name = c.getString(0)?.substringBeforeLast('.') ?: name }
        val pcm = PcmCodec.decode(tmp, rate) { progress(it) }
        tmp.delete()
        val dry = FloatArray(pcm.data.size / 2) { i -> (pcm.data[2 * i] + pcm.data[2 * i + 1]) / 65536f }
        val p = params.toFloatArray()
        val wet = NativeEngine.processOffline(dry, p, rate, rate)
        val id = lib.newId()
        val t = Take(
            id = id, name = name, beatId = beat?.id, rate = rate, beatStart = 0, latency = 0,
            frames = dry.size.toLong(), beatGain = params[Param.BEAT_GAIN], recParams = p.toList(), fxName = styleById(styleId)?.name,
        )
        WavWriter(lib.takeFile(t), rate).use { it.write(wet, minOf(wet.size, dry.size)) }
        WavWriter(lib.takeDryFile(t), rate).use { it.write(dry, dry.size) }
        lib.saveTake(t)
        main.post { refresh(); toast("Voce importata: premi Play per sentirla con la base"); review(t, autoplay = false) }
    }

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

    /** Crea una base con il generatore, la salva (WAV + cache già pronta) e la mette nello Studio. */
    fun generateBeat(settings: BeatGen.Settings) = background("Creo la base…") {
        val rate = if (engineRate > 0) engineRate else 48000
        val id = lib.newId()
        val pcm = BeatGen.generate(settings, rate, ::progress)
        val file = File(lib.beatsDir, "$id.wav")
        val l = FloatArray(pcm.frames) { pcm.data[2 * it] / 32768f }
        val r = FloatArray(pcm.frames) { pcm.data[2 * it + 1] / 32768f }
        WavWriter.writeStereo(file, l, r, rate)
        val beat = Beat(
            id, BeatGen.title(settings), "Rap Studio", Source.GENERATED, null, file.name,
            durationSec = pcm.seconds, key = settings.key, minor = settings.minor, bpm = settings.bpm.toFloat(),
        )
        PcmCodec.save(pcm, lib.pcmCache(beat, rate))
        addBeat(beat)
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

    // --- riascolto (come Voloco): base + voce dal motore, subito, senza mix ----------------------

    /** Take in riascolto nello Studio: il carosello stili cambia la voce mentre suona. */
    var reviewTake by mutableStateOf<Take?>(null)
        private set
    var reviewLoading by mutableStateOf(false)
        private set
    /** Dove inizia la voce della take (frame della base): "Da capo" del riascolto. */
    var reviewStart by mutableLongStateOf(0L)
        private set
    /** Fine del riascolto (frame): con le take a cappella non c'è una base a dare la durata. */
    var reviewEnd by mutableLongStateOf(0L)
        private set

    private fun takeParams(t: Take) = (t.fx ?: t.recParams)

    fun review(t: Take, autoplay: Boolean = true) {
        if (recording) return
        if (!NativeEngine.isRunning() && micGranted()) startEngine()
        if (engineRate <= 0 || t.rate != engineRate) { previewTake(t); return }  // registrata con un'altra scheda audio
        stopPreview(); Music.pause()
        if (reviewTake != null && reviewTake?.id != t.id) exitReview()
        NativeEngine.setBeatPlaying(false)
        val b = t.beatId?.let { lib.beat(it) }
        if (b != null && beat?.id != b.id) selectBeat(b)
        if (b == null && beat != null) { beat = null; NativeEngine.clearBeat(); beatFrames = 0; loadLyrics() }
        reviewLoading = true
        thread(name = "review") {
            try {
                val dry = lib.takeDryFile(t)
                val useDry = dry.exists() && takeParams(t) != null
                val data = WavWriter.readMono(if (useDry) dry else lib.takeFile(t))
                val start = t.beatStart - if (useDry) t.latency else t.latency + t.chainLatency
                val bed = sumVoices(groupOf(t).filter { it.id != t.id })  // gli altri layer suonano insieme
                val t0 = System.currentTimeMillis()
                while (beatLoading != null && System.currentTimeMillis() - t0 < 60_000) Thread.sleep(40)
                main.post {
                    reviewLoading = false
                    if (recording) return@post
                    if (useDry) {
                        takeParams(t)!!.forEachIndexed { i, v -> if (i in Param.FX || i == Param.KEY || i == Param.MODE) setParam(i, v, manual = false) }
                        styleId = allStyles.firstOrNull { it.name == t.fxName }?.id
                    }
                    NativeEngine.setReviewGain(t.voiceGain)
                    NativeEngine.loadVocal(data, start, wet = !useDry)
                    if (bed != null) NativeEngine.loadBed(bed.first, bed.second) else NativeEngine.clearBed()
                    reviewTake = t
                    reviewStart = maxOf(0L, minOf(start, bed?.second ?: start))
                    reviewEnd = maxOf(beatFrames, start + data.size, bed?.let { it.second + it.first.size } ?: 0L)
                    NativeEngine.seekBeat(reviewStart)
                    beatPos = reviewStart
                    if (autoplay) NativeEngine.setBeatPlaying(true)
                }
            } catch (e: Exception) {
                main.post { reviewLoading = false; toast("Non riesco a riascoltare: ${e.message}") }
            }
        }
    }

    /** Esce dal riascolto; se nel frattempo hai cambiato stile, la take lo tiene (come in Voloco). */
    fun exitReview() {
        val t = reviewTake ?: return
        NativeEngine.setBeatPlaying(false)
        NativeEngine.clearVocal()
        NativeEngine.clearBed()
        reviewTake = null
        val now = params.toList()
        val before = takeParams(t)
        if (before != null && lib.takeDryFile(t).exists() && Param.FX.any { before.getOrNull(it) != now[it] } ||
            before != null && (before.getOrNull(Param.KEY) != now[Param.KEY] || before.getOrNull(Param.MODE) != now[Param.MODE])) {
            val name = styleById(styleId)?.name ?: "Personalizzato"
            lib.takes().firstOrNull { it.id == t.id }?.let { cur -> updateTake(cur.copy(fx = now, fxName = name)) }
        }
    }

    /** Layer in registrazione: la nuova voce va sopra questa take (le altre voci si sentono in cuffia/cassa). */
    var layerParent by mutableStateOf<Take?>(null)
        private set
    const val MAX_LAYERS = 8

    /** Come i layer di Voloco: registri un'altra voce (doppia, adlib, armonia) sopra la take in riascolto. */
    fun startLayer() {
        val base = reviewTake ?: return
        val root = rootOf(base)
        val group = groupOf(base)
        if (group.size >= MAX_LAYERS) { toast("Massimo $MAX_LAYERS voci per canzone"); return }
        exitReview()
        reviewLoading = true
        thread(name = "layer-bed") {
            val bed = try { sumVoices(groupOf(root)) } catch (e: Exception) { null }
            main.post {
                reviewLoading = false
                if (bed == null) { toast("Non riesco a preparare le voci"); return@post }
                NativeEngine.loadBed(bed.first, bed.second)
                NativeEngine.seekBeat(maxOf(0L, bed.second)); beatPos = maxOf(0L, bed.second)
                layerParent = root
                startRecording()
            }
        }
    }

    fun restartReview() {
        if (reviewTake == null) return
        NativeEngine.seekBeat(reviewStart); beatPos = reviewStart
        if (!NativeEngine.isBeatPlaying()) NativeEngine.setBeatPlaying(true)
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
        Music.pause()
        // ExoPlayer (non MediaPlayer): gli stream di YouTube vogliono lo user-agent giusto e richieste a pezzi
        val http = androidx.media3.datasource.DefaultHttpDataSource.Factory()
            .setUserAgent(Http.UA).setAllowCrossProtocolRedirects(true)
        val mp = androidx.media3.exoplayer.ExoPlayer.Builder(app)
            .setMediaSourceFactory(androidx.media3.exoplayer.source.DefaultMediaSourceFactory(androidx.media3.datasource.DefaultDataSource.Factory(app, http)))
            .build()
        mp.addListener(object : androidx.media3.common.Player.Listener {
            override fun onPlaybackStateChanged(state: Int) { if (state == androidx.media3.common.Player.STATE_ENDED && player === mp) stopPreview() }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                if (player === mp) { stopPreview(); toast("Anteprima non disponibile: ${error.errorCodeName}") }
            }
        })
        val uri = if (file != null) android.net.Uri.fromFile(file) else android.net.Uri.parse(url)
        mp.setMediaItem(androidx.media3.common.MediaItem.fromUri(uri))
        mp.prepare()
        mp.play()
        player = mp
        previewing = id
    }

    fun stopPreview() {
        player?.let { runCatching { it.stop() }; it.release() }
        player = null
        previewing = null
    }

    /** Voce con effetti di una take e frame della base in cui suona il suo primo campione. */
    private fun voiceOf(t: Take): Pair<FloatArray, Long> {
        val dry = lib.takeDryFile(t)
        val fx = t.fx
        // effetti cambiati dopo: si rielabora la voce pulita (il ritardo dell'autotune è già tolto)
        return if (fx != null && dry.exists()) {
            NativeEngine.processOffline(WavWriter.readMono(dry), fx.toFloatArray(), t.rate, t.rate) to t.beatStart - t.latency
        } else {
            WavWriter.readMono(lib.takeFile(t)) to t.beatStart - t.latency - t.chainLatency
        }
    }

    /** Somma di più voci (ognuna col suo volume) in un'unica traccia; null se non ce ne sono. */
    private fun sumVoices(list: List<Take>): Pair<FloatArray, Long>? {
        if (list.isEmpty()) return null
        val parts = list.map { voiceOf(it) to it.voiceGain }
        val start = parts.minOf { it.first.second }
        val end = parts.maxOf { it.first.second + it.first.first.size }
        val out = FloatArray((end - start).toInt())
        parts.forEach { (v, g) -> val off = (v.second - start).toInt(); v.first.forEachIndexed { i, x -> out[off + i] += x * g } }
        return out to start
    }

    fun rootOf(t: Take): Take = t.parentId?.let { id -> takes.firstOrNull { it.id == id } ?: lib.takes().firstOrNull { it.id == id } } ?: t
    /** La take principale con tutti i suoi layer. */
    fun groupOf(t: Take): List<Take> { val r = rootOf(t); return listOf(r) + lib.takes().filter { it.parentId == r.id }.sortedBy { it.createdAt } }
    fun layersOf(t: Take): List<Take> = takes.filter { it.parentId == t.id }.sortedBy { it.createdAt }

    private fun render(t: Take): Mixer.Stereo {
        val root = rootOf(t)
        val group = groupOf(t)
        // tutte le voci (take + layer) insieme; il volume di ognuna è già dentro
        val (vocal, start) = sumVoices(group)!!
        val b = lib.beat(root.beatId)
        val pcm = b?.let { runCatching { beatPcm(it, root.rate) }.getOrNull() }
        val beatStart = maxOf(0L, start)
        val skip = (beatStart - start).toInt()  // voce prima dell'inizio della base (latenza): si salta
        return Mixer.mix(vocal, pcm, beatStart, skip, root.beatGain, 1f, root.rate * 3 / 2)
    }

    fun canRestyle(t: Take) = t.recParams != null && lib.takeDryFile(t).exists()

    /** Cambia lo stile voce di una registrazione già fatta; null = torna a come era stata registrata. */
    fun restyleTake(t: Take, st: Style?) {
        val base = (t.fx ?: t.recParams)?.toFloatArray() ?: return
        val updated = if (st == null) t.copy(fx = null)
        else t.copy(fx = st.applyTo(base).toList(), fxName = st.name)
        updateTake(updated)
        review(updated)
    }

    /** Cambia la tonalità dell'autotune di una registrazione già fatta. */
    fun retuneTake(t: Take, key: Int, mode: Int) {
        val base = (t.fx ?: t.recParams)?.toFloatArray() ?: return
        base[Param.KEY] = key.toFloat(); base[Param.MODE] = mode.toFloat()
        val updated = t.copy(fx = base.toList(), fxName = t.fxName)
        updateTake(updated)
        review(updated)
    }

    fun updateTake(t: Take) { lib.saveTake(t); refresh() }

    fun deleteTake(t: Take) { stopPreview(); if (reviewTake?.id == t.id) exitReview(); lib.deleteTake(t); refresh() }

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
