package app.bada.rapstudio

import android.Manifest
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import app.bada.rapstudio.audio.BeatGen
import app.bada.rapstudio.audio.NativeEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Usa l'app come una persona su un emulatore: genera una base, la ascolta, registra,
 * cambia stile alla voce ed esporta. Salva uno screenshot a ogni passo in
 * /sdcard/Android/data/app.bada.rapstudio/files/screens e un riepilogo in report.txt.
 */
@RunWith(AndroidJUnit4::class)
class AppFlowTest {
    @get:Rule val mic: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.RECORD_AUDIO)

    private val inst = InstrumentationRegistry.getInstrumentation()
    private val dev = UiDevice.getInstance(inst)
    private val ctx = inst.targetContext
    private val out = File(ctx.getExternalFilesDir(null), "screens").apply { deleteRecursively(); mkdirs() }
    private val report = StringBuilder()
    private var n = 0

    private fun log(s: String) { report.appendLine(s); File(out, "report.txt").writeText(report.toString()) }
    private fun shot(name: String) {
        dev.waitForIdle(); Thread.sleep(400)
        dev.takeScreenshot(File(out, "%02d_%s.png".format(++n, name)))
    }
    private fun find(sel: BySelector, ms: Long = 10_000): UiObject2 {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            dev.findObject(sel)?.let { return it }
            // l'emulatore a volte mostra "X isn't responding" del sistema: si chiude e si va avanti
            (dev.findObject(By.text("Wait")) ?: dev.findObject(By.text("Attendi")))?.click()
            Thread.sleep(300)
        }
        shot("MANCA"); error("Non trovo $sel")
    }
    private fun tap(text: String, ms: Long = 10_000) = tap(By.textContains(text), ms)
    /** Scorre la schermata finché compare il testo, poi lo tocca. */
    private fun scrollTap(text: String) {
        val sel = By.textContains(text)
        if (dev.findObject(sel) == null) {
            dev.findObjects(By.scrollable(true)).maxByOrNull { it.visibleBounds.height() }
                ?.scrollUntil(Direction.DOWN, Until.findObject(sel))
        }
        tap(sel)
    }
    private fun waitNotBusy(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (Studio.busy != null && System.currentTimeMillis() < end) Thread.sleep(250)
        assertTrue("operazione ancora in corso: ${Studio.busy}", Studio.busy == null)
        dev.waitForIdle()
    }
    private fun dismissPopups() {
        dev.findObject(By.text("Più tardi"))?.click()   // aggiornamento disponibile (la build di test è vecchia)
        dev.findObject(By.text("Ho capito"))?.click()   // guida iniziale
    }

    /** Chiude il pannello in basso con "Fatto" (scorrendo il pannello se serve). Mai "indietro": uscirebbe dall'app. */
    private fun closeSheet() {
        repeat(3) {
            var fatto = dev.findObject(By.text("Fatto"))
            if (fatto == null) {
                dev.findObjects(By.scrollable(true)).maxByOrNull { it.visibleBounds.height() }
                    ?.scrollUntil(Direction.DOWN, Until.findObject(By.text("Fatto")))
                fatto = dev.findObject(By.text("Fatto"))
            }
            if (fatto == null) return@repeat
            try { fatto.click() } catch (e: androidx.test.uiautomator.StaleObjectException) { return@repeat }  // ridisegnato: si riprova
            Thread.sleep(800)
        }
        find(By.desc("Registra"))
    }

    /** Tocca un elemento; se lo schermo lo ridisegna proprio in quel momento lo ritrova e riprova. */
    private fun tap(sel: BySelector, ms: Long = 10_000) {
        // lo schermo che si ridisegna (visualizzatore, riascolto) rende "vecchio" l'elemento: si prende il centro e si tocca lì
        repeat(15) {
            try {
                val c = find(sel, ms).visibleCenter
                dev.click(c.x, c.y); return
            } catch (e: androidx.test.uiautomator.StaleObjectException) { Thread.sleep(300) }
        }
        find(sel, ms).click()
    }

    @Test fun fullSession() {
        val launch = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(launch)
        find(By.text("Studio"), 20_000)
        Thread.sleep(2500); shot("avvio")
        dismissPopups(); Thread.sleep(500); dismissPopups()
        log("motore audio: running=${NativeEngine.isRunning()} rate=${Studio.engineRate} latenza=${NativeEngine.latencyFrames()} frame")
        assertTrue("il motore audio deve partire", NativeEngine.isRunning())
        shot("studio")

        // --- generatore di basi ---
        tap(By.text("Basi")); find(By.textContains("Crea la tua base"))
        tap("Boom bap"); Thread.sleep(400); shot("crea_base")
        scrollTap("Corta")
        val t0 = System.currentTimeMillis()
        scrollTap("Genera base")
        Thread.sleep(300); shot("generazione_in_corso")
        waitNotBusy(420_000)
        log("base generata in ${(System.currentTimeMillis() - t0) / 1000.0} s")
        find(By.textContains("Pronto a registrare"), 20_000)
        val b = Studio.beat
        assertNotNull("la base generata deve essere nello Studio", b)
        log("base: ${b!!.title}  durata ${b.durationSec}s  bpm ${b.bpm}  tonalità ${b.key}${if (b.minor == true) "m" else ""}")
        val t1 = System.currentTimeMillis()
        while (Studio.beatFrames == 0L && System.currentTimeMillis() - t1 < 60_000) Thread.sleep(200)
        assertTrue("base caricata nel motore", Studio.beatFrames > 0L)
        Thread.sleep(800); shot("studio_con_base")
        assertTrue("stile scelto: ${b.title}", b.title.startsWith(BeatGen.Style.BOOMBAP.label))

        // --- blocco testi ---
        tap(By.desc("Testo"))
        find(By.clazz("android.widget.EditText")).text = "Prima barra sulla base boom bap\nSeconda barra, flow pulito"
        Thread.sleep(500); shot("testo")
        assertTrue("testo salvato", Studio.lyrics.startsWith("Prima barra"))
        closeSheet()

        // --- ascolto e registrazione ---
        tap(By.desc("Registra"))
        // prima registrazione: l'app propone la calibrazione di cassa e microfono
        if (dev.wait(Until.findObject(By.text("Prima registrazione")), 4000) != null) {
            shot("calibrazione_proposta")
            tap(By.text("Calibra"))
            val tc = System.currentTimeMillis()
            var seen3 = false
            while (Studio.calibStep in 1..3 && System.currentTimeMillis() - tc < 60_000) {
                if (Studio.calibStep == 3 && Studio.calibVoiceNow && !seen3) { seen3 = true; Thread.sleep(500); shot("calibrazione_voce") }
                Thread.sleep(200)
            }
            Thread.sleep(600); shot("calibrazione_risultato")
            val r = Studio.calibResult
            log("calibrazione: passo=${Studio.calibStep} base=${r?.beatGain} voce=${r?.voiceGain} ritorno=${r?.monitorOn} note=${r?.notes}")
            assertEquals("calibrazione arrivata al risultato", 4, Studio.calibStep)
            tap(By.text("Lascia com'era")); Thread.sleep(800)
            tap(By.desc("Registra"))
        } else log("calibrazione non proposta")
        Thread.sleep(5000); shot("registrazione")
        log("testo visibile durante la registrazione: ${dev.findObject(By.textContains("Prima barra")) != null}")
        log("durante la registrazione: pitch=${Studio.pitchHz}Hz picco=${NativeEngine.inputPeak()} posizione base=${NativeEngine.beatPosition()}")
        // mentre registri lo schermo si aggiorna di continuo: se l'accessibilità non trova il tasto, si ferma da codice
        val stop = dev.wait(Until.findObject(By.desc("Ferma registrazione")), 5000)
        if (stop != null) stop.click() else { log("tasto stop non trovato dall'accessibilità: fermo da codice"); inst.runOnMainSync { Studio.stopRecording() } }
        val t2 = System.currentTimeMillis()
        while (Studio.takes.isEmpty() && System.currentTimeMillis() - t2 < 20_000) Thread.sleep(200)
        assertEquals("una registrazione salvata", 1, Studio.takes.size)
        val take = Studio.takes[0]
        log("registrazione: ${take.name}  ${take.seconds}s  latenza ${take.latency}  catena ${take.chainLatency}")
        assertTrue("registrazione di almeno 4 s", take.seconds > 4)
        shot("dopo_registrazione")

        // --- riascolto immediato (come Voloco): parte da solo dopo la registrazione ---
        val t5 = System.currentTimeMillis()
        while (Studio.reviewTake == null && System.currentTimeMillis() - t5 < 15_000) Thread.sleep(200)
        log("riascolto pronto: ${Studio.reviewTake?.name}")
        tap(By.desc("Riascolta")); Thread.sleep(2500)
        val p1 = NativeEngine.beatPosition(); Thread.sleep(1000)
        log("riascolto: la base avanza ${NativeEngine.beatPosition() - p1} frame/s, livello voce ${Studio.level}")
        shot("riascolto")
        tap(By.text("Trap melodico")); Thread.sleep(1500); shot("riascolto_stile")
        log("stile in riascolto: ${Studio.styleId}")

        // --- layer (seconda voce sopra la take, come Voloco) ---
        tap(By.desc("Aggiungi voce"))
        val t7 = System.currentTimeMillis()
        while (!Studio.recording && System.currentTimeMillis() - t7 < 20_000) Thread.sleep(200)
        Thread.sleep(3000); shot("layer_in_registrazione")
        inst.runOnMainSync { Studio.stopRecording() }
        val t8 = System.currentTimeMillis()
        while (Studio.takes.none { it.parentId != null } && System.currentTimeMillis() - t8 < 20_000) Thread.sleep(200)
        assertTrue("layer salvato", Studio.takes.any { it.parentId != null })
        log("layer: ${Studio.takes.first { it.parentId != null }.name}")
        val t9 = System.currentTimeMillis()
        while (Studio.reviewTake == null && System.currentTimeMillis() - t9 < 20_000) Thread.sleep(200)
        shot("layer_riascolto")
        tap(By.desc("Chiudi riascolto")); Thread.sleep(800)
        log("stile salvato sulla take: ${Studio.takes.first { it.parentId == null }.fxName}")

        // --- registra sopra (punch-in): si torna a 2 s e si registra 2 s ---
        inst.runOnMainSync { Studio.seek(2.0f * Studio.engineRate / Studio.beatFrames) }
        Thread.sleep(700); shot("punch_pronto")
        log("punch-in pronto: ${Studio.punchTarget?.name}  altoparlante=${Studio.speakerMode}")
        if (Studio.punchTarget != null) {
            val count = Studio.takes.size
            val target = Studio.punchTarget!!
            val before = target.frames
            tap(By.desc("Registra")); Thread.sleep(2500)
            inst.runOnMainSync { Studio.stopRecording() }
            val t3 = System.currentTimeMillis()
            while (Studio.recording && System.currentTimeMillis() - t3 < 15_000) Thread.sleep(200)
            Thread.sleep(3000)
            assertEquals("punch-in: nessuna take nuova", count, Studio.takes.size)
            log("punch-in su ${target.name}: frame $before -> ${Studio.takes.first { it.id == target.id }.frames}")
        }

        // --- pannello avanzato dello Studio ---
        tap(By.desc("Effetti")); Thread.sleep(800); shot("effetti")
        dev.findObjects(By.scrollable(true)).maxByOrNull { it.visibleBounds.height() }?.scroll(Direction.DOWN, 1f)
        Thread.sleep(400); shot("effetti_avanzate")
        closeSheet()

        // --- registrazioni: cambio stile ed export ---
        inst.runOnMainSync { Studio.exitReview() }
        tap(By.text("Canzoni")); tap(By.textContains("take 1"))
        Thread.sleep(600); shot("dettaglio_take")
        tap(By.text("Trap melodico"))
        waitNotBusy(120_000)
        Thread.sleep(500); shot("stile_cambiato")
        log("stile dopo il cambio: ${Studio.takes[0].fxName}")
        scrollTap("Esporta e condividi")
        Thread.sleep(300); shot("export_in_corso")
        waitNotBusy(180_000)
        Thread.sleep(2500); shot("condividi")
        val m4a = File(ctx.cacheDir, "exports").listFiles()?.firstOrNull { it.name.endsWith(".m4a") }
        assertNotNull("file m4a esportato", m4a)
        log("export: ${m4a!!.name}  ${m4a.length() / 1024} KB")
        assertTrue("export non vuoto", m4a.length() > 30_000)
        // chiude il pannello di condivisione (a volte serve più di un "indietro")
        repeat(4) { if (dev.findObject(By.text("Basi")) == null) { dev.pressBack(); Thread.sleep(1200) } }

        // --- le altre schede ---
        tap(By.text("Basi")); tap(By.text("Le mie")); Thread.sleep(600); shot("le_mie_basi")
        tap(By.text("Siti gratis")); Thread.sleep(600); shot("siti_gratis")
        tap(By.text("Impost.")); Thread.sleep(600); shot("impostazioni")

        // --- MusicaLibera: playlist (la ricerca YouTube dipende dalla rete: solo nel resoconto) ---
        tap(By.text("Musica")); Thread.sleep(800); shot("musica")
        tap(By.text("La tua libreria")); Thread.sleep(500)
        tap(By.text("Nuova playlist"))
        find(By.clazz("android.widget.EditText")).text = "Allenamento"
        tap(By.text("OK")); Thread.sleep(700); shot("playlist_nuova")
        assertTrue("playlist creata", app.bada.rapstudio.music.Playlists.all.any { it.name == "Allenamento" })
        inst.runOnMainSync { app.bada.rapstudio.music.Playlists.import("Sfera Ebbasta - Ciny\nGuè - Chico") }
        val t4 = System.currentTimeMillis()
        while (app.bada.rapstudio.music.Playlists.importing != null && System.currentTimeMillis() - t4 < 90_000) Thread.sleep(500)
        log("import elenco: ${app.bada.rapstudio.music.Playlists.all.map { it.name + "=" + it.tracks.size }}")
        dev.pressBack(); Thread.sleep(600); shot("playlist_elenco")
        // riproduzione (dipende dalla rete: solo resoconto) con precarica e coda automatica
        val imported = app.bada.rapstudio.music.Playlists.all.firstOrNull { it.tracks.isNotEmpty() }
        if (imported != null) {
            inst.runOnMainSync { app.bada.rapstudio.music.Music.playList(imported.tracks, 0, "Playlist") }
            val t6 = System.currentTimeMillis()
            while (!app.bada.rapstudio.music.Music.playing && System.currentTimeMillis() - t6 < 40_000) Thread.sleep(500)
            Thread.sleep(8000)
            log("musica: in riproduzione=${app.bada.rapstudio.music.Music.playing} coda=${app.bada.rapstudio.music.Music.queue.size} " +
                "pronti=${app.bada.rapstudio.music.Music.queue.count { app.bada.rapstudio.music.Offline.isReady(it) }}")
            inst.runOnMainSync { app.bada.rapstudio.music.Music.expanded = true }
            Thread.sleep(1500); shot("in_riproduzione")
            inst.runOnMainSync { app.bada.rapstudio.music.Music.expanded = false; app.bada.rapstudio.music.Music.pause() }
        }
        // cuore (Brani che ti piacciono) e scorciatoie della Home stile Spotify
        inst.runOnMainSync {
            app.bada.rapstudio.music.Playlists.toggleLike(app.bada.rapstudio.music.Music.Track("prova", "Brano di prova", "Artista"))
        }
        assertTrue("brano nei preferiti", app.bada.rapstudio.music.Playlists.liked.any { it.key == "prova" })
        tap(By.text("Home")); Thread.sleep(1200); shot("musica_home")
        log("home: Brani che ti piacciono=${dev.findObject(By.text("Brani che ti piacciono")) != null} DJ=${dev.findObject(By.desc("DJ Baso")) != null}")
        log("TUTTO OK")
    }
}
