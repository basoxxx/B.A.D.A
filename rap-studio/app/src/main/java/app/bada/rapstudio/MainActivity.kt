package app.bada.rapstudio

import android.Manifest
import app.bada.rapstudio.music.Music
import app.bada.rapstudio.ui.MiniPlayer
import app.bada.rapstudio.ui.MusicScreen
import app.bada.rapstudio.ui.NowPlaying
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.material.icons.rounded.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.bada.rapstudio.ui.BeatsScreen
import app.bada.rapstudio.ui.RapTheme
import app.bada.rapstudio.ui.SettingsScreen
import app.bada.rapstudio.ui.Site
import app.bada.rapstudio.ui.StudioScreen
import app.bada.rapstudio.ui.TakesScreen
import app.bada.rapstudio.ui.WebSourceScreen
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    private var hasMic by mutableStateOf(false)
    private var onMusicTab = false
    private var update by mutableStateOf<Updater.Release?>(null)
    private var updateProgress by mutableStateOf<Float?>(null)

    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        hasMic = ok
        if (ok) Studio.startEngine() else Studio.toast("Senza microfono si possono solo ascoltare le basi")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Studio.init(this)
        if (!BuildConfig.MUSIC_ONLY) {
            hasMic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            if (!hasMic) askMic.launch(Manifest.permission.RECORD_AUDIO)
        }
        handleIntent(intent)
        checkUpdates(force = false)
        setContent { RapTheme { if (BuildConfig.MUSIC_ONLY) MusicOnly() else App() } }
    }

    override fun onStart() {
        super.onStart()
        if (BuildConfig.MUSIC_ONLY) return  // FreeMusic: niente microfono, lo schermo si spegne normalmente
        if (hasMic && !onMusicTab) Studio.startEngine()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    override fun onStop() {
        super.onStop()
        // In background il microfono resta aperto solo se si sta registrando
        if (!Studio.recording) Studio.stopEngine()
        Studio.stopPreview()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    /** Link o file condivisi da altre app (YouTube, browser, WhatsApp...) e risposta dell'installer. */
    private fun handleIntent(i: Intent?) {
        i ?: return
        Updater.handleInstallStatus(this, i)?.let { Studio.toast(it); return }
        if (i.getBooleanExtra("open_music", false)) { Music.expanded = Music.current != null; i.removeExtra("open_music"); return }
        if (BuildConfig.MUSIC_ONLY) { handleMusicShare(i); return }
        when (i.action) {
            Intent.ACTION_SEND -> {
                @Suppress("DEPRECATION")
                val stream = if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) else i.getParcelableExtra(Intent.EXTRA_STREAM)
                val text = i.getStringExtra(Intent.EXTRA_TEXT)
                when {
                    stream != null -> Studio.importFile(stream)
                    !text.isNullOrBlank() -> Studio.importLink(text)
                }
            }
            Intent.ACTION_VIEW -> i.data?.let { uri ->
                if (uri.scheme == "content" || uri.scheme == "file") Studio.importFile(uri) else Studio.importLink(uri.toString())
            }
        }
        i.action = null
    }

    /** FreeMusic: un link condiviso da YouTube / YouTube Music / Spotify si ascolta (playlist: si importa). */
    private fun handleMusicShare(i: Intent) {
        val text = if (i.action == Intent.ACTION_SEND) i.getStringExtra(Intent.EXTRA_TEXT) else i.dataString
        i.action = null
        if (text.isNullOrBlank()) return
        val yt = app.bada.rapstudio.net.YouTube
        when {
            yt.playlistLink(text) != null || app.bada.rapstudio.music.Spotify.link(text) != null -> {
                app.bada.rapstudio.music.Playlists.import(text)
                app.bada.rapstudio.ui.MusicUi.tab = 2
                Studio.toast("Importo la playlist…")
            }
            else -> {
                val url = Regex("""https?://\S+""").find(text)?.value
                val id = url?.let { yt.videoId(it) }
                if (id == null) { Studio.toast("Link non riconosciuto"); return }
                val title = text.substringBefore(url).trim().ifBlank { "YouTube" }
                Music.playList(listOf(Music.Track("yt:https://www.youtube.com/watch?v=$id", title, "", yt = "https://www.youtube.com/watch?v=$id")), 0, "Condiviso")
                Music.expanded = true
            }
        }
    }

    @Composable
    private fun MusicOnly() {
        val snack = remember { SnackbarHostState() }
        LaunchedEffect(Unit) { while (true) { Music.tick(); delay(250) } }
        LaunchedEffect(Studio.message) { Studio.message?.let { snack.showSnackbar(it); Studio.message = null } }
        app.bada.rapstudio.ui.FreeMusicApp(snack, onCheckUpdates = { checkUpdates(force = true) })
        UpdateDialog()
    }

    private fun checkUpdates(force: Boolean) {
        Updater.check(this, force) { r, err ->
            update = r
            if (force) Studio.toast(err ?: if (r == null) "Hai già l'ultima versione" else "Nuova versione disponibile")
        }
    }

    @Composable
    private fun App() {
        var tab by rememberSaveable { mutableIntStateOf(0) }
        var site by remember { mutableStateOf<Site?>(null) }
        val snack = remember { SnackbarHostState() }

        LaunchedEffect(Unit) { while (true) { Studio.tick(); Music.tick(); delay(50) } }
        // Scheda Musica: microfono staccato (motore audio spento), niente voce in cassa e niente modalità "chiamata".
        // Nello Studio la voce in cassa si zittisce mentre suona un brano di MusicaLibera.
        LaunchedEffect(tab, hasMic) {
            onMusicTab = tab == 2
            if (tab == 2) { if (!Studio.recording) Studio.stopEngine() }
            else if (hasMic) Studio.startEngine()
        }
        LaunchedEffect(tab, Music.playing) { Studio.setMonitorAllowed(tab != 2 && !Music.playing) }
        LaunchedEffect(Studio.message) {
            Studio.message?.let { snack.showSnackbar(it); Studio.message = null }
        }

        val openSite = site
        if (openSite != null) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(top = 32.dp)) {
                WebSourceScreen(openSite) { site = null }
                BusyOverlay()
            }
            return
        }

        val useAsBeat: (Music.Track) -> Unit = { t ->
            Music.pause(); Music.expanded = false; tab = 0
            if (t.yt != null) Studio.importYouTube(t.yt, t.title) else t.uri?.let { Studio.importFile(Uri.parse(it)) }
        }
        Box(Modifier.fillMaxSize()) {
        Scaffold(
            snackbarHost = { SnackbarHost(snack) },
            bottomBar = {
                Column {
                    MiniPlayer(onUseAsBeat = useAsBeat)
                    NavigationBar {
                        val I = androidx.compose.material.icons.Icons.Rounded
                        listOf(I.Mic to "Studio", I.GraphicEq to "Basi", I.Headphones to "Musica", I.LibraryMusic to "Canzoni", I.Settings to "Impost.").forEachIndexed { i, (icon, label) ->
                            NavigationBarItem(selected = tab == i, onClick = { tab = i }, icon = { app.bada.rapstudio.ui.Ico(icon, null) }, label = { Text(label, maxLines = 1) })
                        }
                    }
                }
            },
        ) { pad ->
            Box(Modifier.padding(pad).fillMaxSize()) {
                when (tab) {
                    0 -> StudioScreen(onPickBeat = { tab = 1 })
                    1 -> BeatsScreen(onChosen = { tab = 0 }, onOpenSite = { site = it })
                    2 -> MusicScreen(onUseAsBeat = useAsBeat)
                    3 -> TakesScreen(launch = { startActivity(it) })
                    else -> SettingsScreen(onCheckUpdates = { checkUpdates(force = true) })
                }
                BusyOverlay()
            }
        }
        if (Music.expanded) NowPlaying(onUseAsBeat = useAsBeat)
        app.bada.rapstudio.ui.AddToPlaylistDialog()
        app.bada.rapstudio.ui.CalibrationDialog()
        }

        Studio.ytFallback?.let { f ->
            AlertDialog(
                onDismissRequest = { Studio.ytFallback = null },
                title = { Text("YouTube non ha dato l'audio") },
                text = {
                    Column {
                        Text("${f.title}\n(${f.message})", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (f.links.isEmpty()) {
                            Text("Nella descrizione non ci sono link di download. Riprova più tardi o cerca la base sui siti gratuiti.")
                        } else {
                            Text("Link dalla descrizione del video: aprine uno e premi il download, la base si importa da sola.", Modifier.padding(vertical = 8.dp))
                            f.links.forEach { link ->
                                TextButton(onClick = { Studio.ytFallback = null; site = Site(link.substringAfter("//").substringBefore('/'), link, "") }) {
                                    Text(link, maxLines = 1)
                                }
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { Studio.ytFallback = null }) { Text("Chiudi") } },
            )
        }

        UpdateDialog()
    }

    @Composable
    private fun UpdateDialog() {
        update?.let { r ->
            AlertDialog(
                onDismissRequest = { if (updateProgress == null) update = null },
                title = { Text("Aggiornamento disponibile") },
                text = {
                    Column {
                        Text("${r.name} (ora hai la ${BuildConfig.VERSION_NAME})")
                        if (r.notes.isNotBlank()) Text(r.notes.take(400), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        updateProgress?.let { LinearProgressIndicator(progress = { it }, Modifier.fillMaxWidth().padding(top = 8.dp)) }
                    }
                },
                confirmButton = {
                    TextButton(enabled = updateProgress == null, onClick = {
                        updateProgress = 0f
                        Updater.install(this, r, onProgress = { updateProgress = it }) { err ->
                            updateProgress = null; Studio.toast(err)
                        }
                    }) { Text("Aggiorna") }
                },
                dismissButton = { TextButton(onClick = { update = null }) { Text("Più tardi") } },
            )
        }
    }

    @Composable
    private fun BusyOverlay() {
        val label = Studio.busy ?: return
        Box(Modifier.fillMaxSize().background(Color(0x99000000)), contentAlignment = Alignment.Center) {
            Card {
                Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    val p = Studio.busyProgress
                    if (p == null) CircularProgressIndicator() else CircularProgressIndicator(progress = { p })
                    Text(label, Modifier.padding(top = 12.dp))
                }
            }
        }
    }
}
