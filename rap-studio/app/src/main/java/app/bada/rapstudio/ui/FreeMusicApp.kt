package app.bada.rapstudio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bada.rapstudio.BuildConfig
import app.bada.rapstudio.Studio
import app.bada.rapstudio.Updater
import app.bada.rapstudio.music.Dj
import app.bada.rapstudio.music.Music
import app.bada.rapstudio.music.Offline
import app.bada.rapstudio.music.Queue

private val FmBg = Color(0xFF121212)
private val FmBar = Color(0xFF0A0A0A)
private val FmGreen = Color(0xFF1ED760)
private val FmMuted = Color(0xFFB3B3B3)

/** FreeMusic: solo la musica, con le schede in basso come Spotify (Home, Cerca, La tua libreria, Impostazioni). */
@Composable
fun FreeMusicApp(snack: SnackbarHostState, onCheckUpdates: () -> Unit) {
    var settings by remember { mutableStateOf(false) }
    CompositionLocalProvider(LocalContentColor provides Color.White) {
        Box(Modifier.fillMaxSize().background(FmBg)) {
            Scaffold(
                containerColor = FmBg,
                snackbarHost = { SnackbarHost(snack) },
                bottomBar = {
                    Column(Modifier.background(FmBar)) {
                        MiniPlayer(onUseAsBeat = {})
                        NavigationBar(containerColor = FmBar) {
                            val items = listOf(Icons.Rounded.Home to "Home", Icons.Rounded.Search to "Cerca", Icons.Rounded.LibraryMusic to "La tua libreria", Icons.Rounded.Settings to "Impostazioni")
                            items.forEachIndexed { i, (icon, label) ->
                                val sel = if (i == 3) settings else !settings && MusicUi.tab == i
                                NavigationBarItem(
                                    selected = sel,
                                    onClick = { if (i == 3) settings = true else { settings = false; MusicUi.openPlaylist = null; MusicUi.tab = i } },
                                    icon = { Ico(icon, null) },
                                    label = { Text(label, maxLines = 1, fontSize = 11.sp) },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = Color.White, selectedTextColor = Color.White, indicatorColor = Color.Transparent,
                                        unselectedIconColor = FmMuted, unselectedTextColor = FmMuted,
                                    ),
                                )
                            }
                        }
                    }
                },
            ) { pad ->
                Box(Modifier.padding(pad).fillMaxSize()) {
                    if (settings) FreeMusicSettings(onCheckUpdates) else MusicScreen(onUseAsBeat = {})
                }
            }
            if (Music.expanded) NowPlaying(onUseAsBeat = {})
            AddToPlaylistDialog()
        }
    }
}

@Composable
private fun FreeMusicSettings(onCheckUpdates: () -> Unit) {
    val ctx = LocalContext.current
    var auto by remember { mutableStateOf(Updater.isEnabled(ctx)) }
    var confirmClear by remember { mutableStateOf(false) }
    val sw = SwitchDefaults.colors(checkedTrackColor = FmGreen, checkedThumbColor = Color.White)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Impostazioni", fontSize = 24.sp, fontWeight = FontWeight.Bold)

        Text("DJ Baso", fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Row {
            Column(Modifier.weight(1f)) {
                Text("Voce del DJ")
                Text("Ogni tanto dice cosa sta mettendo e perché.", color = FmMuted, fontSize = 13.sp)
            }
            Switch(Dj.voiceOn, { Dj.setVoice(it) }, colors = sw)
        }
        if (Dj.voiceOn) OutlinedButton(onClick = { Dj.nextVoice() }) { Text("Cambia voce" + if (Dj.voiceLabel.isNotBlank()) " (${Dj.voiceLabel})" else "", color = Color.White) }

        HorizontalDivider(color = Color(0xFF2A2A2A))
        Text("Musica offline", fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text("I brani che ascolti spesso restano nel telefono e suonano anche senza internet. Occupano ${Queue.fmtBytes(Offline.savedBytes())}.",
            color = FmMuted, fontSize = 13.sp)
        OutlinedButton(onClick = { confirmClear = true }) { Text("Libera spazio", color = Color.White) }

        HorizontalDivider(color = Color(0xFF2A2A2A))
        Text("In auto", fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text(
            "FreeMusic funziona con Android Auto: DJ Baso, Brani che ti piacciono, playlist, recenti, consigliati, offline e ricerca a voce. " +
                "Le app installate fuori dal Play Store compaiono in Android Auto solo dopo averlo permesso: apri Android Auto, tocca più volte " +
                "\"Versione\" per attivare le impostazioni sviluppatore, poi dal menu in alto attiva \"Origini sconosciute\".",
            color = FmMuted, fontSize = 13.sp,
        )

        HorizontalDivider(color = Color(0xFF2A2A2A))
        Text("Aggiornamenti", fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Row {
            Column(Modifier.weight(1f)) {
                Text("Controlla da solo")
                Text("Cerca nuove versioni e le installa con un tocco.", color = FmMuted, fontSize = 13.sp)
            }
            Switch(auto, { auto = it; Updater.setEnabled(ctx, it) }, colors = sw)
        }
        OutlinedButton(onClick = onCheckUpdates) { Text("Controlla ora", color = Color.White) }
        Text("FreeMusic ${BuildConfig.VERSION_NAME}", color = FmMuted, fontSize = 13.sp)

        HorizontalDivider(color = Color(0xFF2A2A2A))
        Text(
            "Usa NewPipeExtractor (GPLv3) per cercare e ascoltare da YouTube senza pubblicità, OkHttp e Media3 (Apache 2.0). " +
                "Scaricare da YouTube va contro i loro termini di servizio: usalo per te.",
            color = FmMuted, fontSize = 12.sp,
        )
    }
    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text("Liberare spazio?") },
        text = { Text("I brani salvati offline vengono tolti dal telefono. Gli ascolti e le playlist restano.") },
        confirmButton = { TextButton(onClick = { confirmClear = false; Offline.clearSaved(); Studio.toast("Spazio liberato") }) { Text("Libera") } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Annulla") } },
    )
}
