package app.bada.rapstudio.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import app.bada.rapstudio.Studio
import app.bada.rapstudio.music.Dj
import app.bada.rapstudio.music.Music
import app.bada.rapstudio.music.Offline
import app.bada.rapstudio.music.Playlists
import app.bada.rapstudio.music.Queue
import app.bada.rapstudio.music.Recommend
import app.bada.rapstudio.net.YouTube
import coil3.compose.AsyncImage
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Stile Spotify: nero morbido, grigi, testo bianco e il verde come unico colore.
private val Bg = Color(0xFF121212)
private val Surface1 = Color(0xFF181818)
private val Surface2 = Color(0xFF2A2A2A)
private val Muted = Color(0xFFB3B3B3)
private val Accent2 = Color(0xFF1ED760)
private val OfflineGreen = Color(0xFF1ED760)

/** Colore principale della copertina (per lo sfondo del player, come Spotify). */
private val coverColors = HashMap<String, Color>()

@Composable
private fun coverColor(url: String?): Color {
    val ctx = LocalContext.current
    var c by remember(url) { mutableStateOf(url?.let { coverColors[it] } ?: Color(0xFF3E3E3E)) }
    LaunchedEffect(url) {
        if (url == null || coverColors.containsKey(url)) return@LaunchedEffect
        val col = withContext(Dispatchers.IO) {
            try {
                val req = coil3.request.ImageRequest.Builder(ctx).data(url).size(24)
                    .allowHardware(false).build()
                val img = (coil3.SingletonImageLoader.get(ctx).execute(req) as? coil3.request.SuccessResult)?.image ?: return@withContext null
                dominant(img.toBitmap())
            } catch (e: Exception) { null }
        } ?: return@LaunchedEffect
        coverColors[url] = col; c = col
    }
    return c
}

/** Media dei pixel, pesata sui colori più vivi; poi scurita perché il testo bianco si legga. */
private fun dominant(b: android.graphics.Bitmap): Color {
    var r = 0.0; var g = 0.0; var bl = 0.0; var w = 0.0
    val hsv = FloatArray(3)
    for (y in 0 until b.height) for (x in 0 until b.width) {
        val p = b.getPixel(x, y)
        android.graphics.Color.colorToHSV(p, hsv)
        val k = 0.15 + hsv[1] * hsv[2]
        r += android.graphics.Color.red(p) * k; g += android.graphics.Color.green(p) * k; bl += android.graphics.Color.blue(p) * k; w += k
    }
    if (w <= 0) return Color(0xFF3E3E3E)
    android.graphics.Color.RGBToHSV((r / w).toInt(), (g / w).toInt(), (bl / w).toInt(), hsv)
    hsv[1] = (hsv[1] * 1.2f).coerceAtMost(0.75f)
    hsv[2] = hsv[2].coerceIn(0.28f, 0.5f)
    return Color(android.graphics.Color.HSVToColor(hsv))
}

@Composable
private fun GreenSwitch() = SwitchDefaults.colors(checkedTrackColor = Accent2, checkedThumbColor = Color.White, uncheckedTrackColor = Surface2)

private fun greeting(): String = when (java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)) {
    in 5..12 -> "Buongiorno"; in 13..17 -> "Buon pomeriggio"; else -> "Buonasera"
}

/** Copertina di una playlist ("Brani che ti piacciono" ha il cuore su sfondo viola-blu, come su Spotify). */
@Composable
private fun PlaylistCover(p: Playlists.Playlist, size: Dp, corner: Dp = 4.dp) {
    if (p.id == Playlists.LIKED) {
        Box(Modifier.size(size).clip(RoundedCornerShape(corner)).background(Brush.linearGradient(listOf(Color(0xFF450AF5), Color(0xFFC4EFD9)))),
            contentAlignment = Alignment.Center) { Ico(Icons.Rounded.Favorite, null, size * 0.4f, tint = Color.White) }
    } else Cover(p.tracks.firstOrNull { it.thumb != null }?.thumb, size, corner)
}

/** Stato della scheda Musica che resta anche cambiando scheda. */
/** Solo musica (app FreeMusic): niente "Usa come base", schede in basso. */
private val MUSIC_ONLY = app.bada.rapstudio.BuildConfig.MUSIC_ONLY

object MusicUi {
    var tab by mutableIntStateOf(0)        // 0 home, 1 cerca, 2 libreria
    var libTab by mutableIntStateOf(0)     // 0 playlist, 1 offline, 2 nel telefono, 3 download
    var query by mutableStateOf("")
    var results by mutableStateOf<List<Music.Track>>(emptyList())
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var searched by mutableStateOf("")
    var openPlaylist by mutableStateOf<String?>(null)
    var addTo by mutableStateOf<Music.Track?>(null)  // brano da aggiungere a una playlist (finestra aperta)
}

/** Scheda "Musica": MusicaLibera dentro l'app. */
@Composable
fun MusicScreen(onUseAsBeat: (Music.Track) -> Unit) {
    val ui = MusicUi
    LaunchedEffect(Unit) { Music.loadLibrary() }
    NotificationPermission()
    val open = Playlists.byId(ui.openPlaylist)
    CompositionLocalProvider(LocalContentColor provides Color.White) {
    Column(Modifier.fillMaxSize().background(Bg)) {
        if (open != null) { PlaylistDetail(open, onUseAsBeat); return@Column }
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(when (ui.tab) { 1 -> "Cerca"; 2 -> "La tua libreria"; else -> greeting() }, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (Music.downloadsActive > 0) IconBtn(Icons.Rounded.Downloading, "Download in corso") { ui.tab = 2; ui.libTab = 3 }
            IconBtn(Icons.Rounded.Search, "Cerca") { ui.tab = 1 }
        }
        if (!MUSIC_ONLY) Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Home", "Cerca", "La tua libreria").forEachIndexed { i, l -> Chip(l, ui.tab == i) { ui.tab = i } }
        }
        when (ui.tab) {
            0 -> HomeSection(onUseAsBeat)
            1 -> SearchSection(onUseAsBeat)
            else -> LibrarySection(onUseAsBeat)
        }
    }
    }
}

@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(50)).background(if (selected) Accent2 else Surface2)
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 7.dp),
    ) { Text(label, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = if (selected) Color.Black else Color.White) }
}

@Composable
private fun IconBtn(icon: ImageVector, desc: String, size: Dp = 24.dp, tint: Color = Color.White, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.semantics { contentDescription = desc }) { Ico(icon, null, size, tint = tint) }
}

@Composable
private fun NotificationPermission() {
    if (Build.VERSION.SDK_INT < 33) return
    val ctx = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val playing = Music.current != null
    LaunchedEffect(playing) {
        if (playing && ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            ask.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}

@Composable
private fun Cover(url: String?, size: Dp, corner: Dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size).clip(RoundedCornerShape(corner)).background(Surface2), contentAlignment = Alignment.Center) {
        if (url != null) AsyncImage(url, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Ico(Icons.Rounded.MusicNote, null, size * 0.42f, tint = Muted)
    }
}

@Composable
private fun Empty(icon: ImageVector, text: String, loading: Boolean = false) {
    Column(Modifier.fillMaxWidth().padding(top = 48.dp, start = 32.dp, end = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (loading) CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp) else Ico(icon, null, 44.dp, tint = Muted)
        Spacer(Modifier.height(12.dp))
        Text(text, color = Muted, fontSize = 15.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable
private fun SectionTitle(text: String, action: String? = null, onAction: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 18.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        if (action != null) TextButton(onClick = onAction) { Text(action, color = Color.White) }
    }
}

// --- Home ---------------------------------------------------------------------------------------

@Composable
private fun HomeSection(onUseAsBeat: (Music.Track) -> Unit) {
    Offline.version  // ridisegna quando un brano diventa disponibile offline
    val recent = Offline.recent(20)
    val most = Offline.mostPlayed(20)
    val saved = Offline.saved()
    LaunchedEffect(recent.firstOrNull()?.key) { Recommend.refresh() }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item { QuickTiles(recent) }
        item { DjCard() }
        if (recent.isEmpty() && Playlists.all.isEmpty()) item {
            Empty(Icons.Rounded.Headphones, "Cerca un brano per iniziare: senza annunci, anche a schermo spento. " +
                "Quello che ascolti spesso resta nel telefono e suona anche offline.")
            Box(Modifier.fillMaxWidth().padding(top = 16.dp), contentAlignment = Alignment.Center) {
                Button(onClick = { MusicUi.tab = 1 }, colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)) { Text("Cerca musica") }
            }
        }
        if (recent.isNotEmpty()) {
            item { SectionTitle("Scelte rapide", "Riproduci") { Music.playList(recent, 0, "Scelte rapide") } }
            item { QuickPicks(recent.take(12), onUseAsBeat, "Scelte rapide") }
        }
        val forYou = Recommend.forYou
        if (forYou.isNotEmpty() || Recommend.loading) {
            item {
                SectionTitle("Consigliati per te", if (forYou.isNotEmpty()) "Riproduci" else null) {
                    Music.shuffle = false; Music.playList(forYou, 0, "Consigliati per te")
                }
            }
            if (forYou.isEmpty()) item { Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp) } }
            else item { QuickPicks(forYou.take(16), onUseAsBeat, "Consigliati per te") }
        }
        Recommend.mixes.forEach { m ->
            if (m.tracks.isNotEmpty()) {
                item(key = "mix:${m.seed.key}") {
                    Column {
                        Text("PERCHÉ HAI ASCOLTATO", color = Muted, fontSize = 11.sp, letterSpacing = 1.sp, modifier = Modifier.padding(start = 16.dp, top = 18.dp))
                        Row(Modifier.padding(start = 16.dp, end = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(m.seed.title, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            TextButton(onClick = { Music.playList(listOf(m.seed) + m.tracks, 0, "Radio di ${m.seed.title}") }) { Text("Radio", color = Color.White) }
                        }
                        TrackCarousel(m.tracks, "Simili a ${m.seed.title}")
                    }
                }
            }
        }
        if (Playlists.all.isNotEmpty()) {
            item { SectionTitle("Le tue playlist", "Tutte") { MusicUi.tab = 2; MusicUi.libTab = 0 } }
            item {
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(Playlists.all, key = { it.id }) { p ->
                        Card(p.name, "${p.tracks.size} brani", null, playlist = p) { MusicUi.openPlaylist = p.id }
                    }
                }
            }
        }
        if (most.isNotEmpty()) {
            item { SectionTitle("I più ascoltati", "Riproduci") { Music.playList(most, 0, "I più ascoltati") } }
            item { TrackCarousel(most, "I più ascoltati") }
        }
        if (saved.isNotEmpty()) {
            item { SectionTitle("Disponibili offline", "Riproduci") { Music.playList(saved.shuffled(), 0, "Offline") } }
            item { TrackCarousel(saved, "Offline") }
        }
    }
}

/** Le 6 scorciatoie in alto (2 colonne), come la Home di Spotify. */
@Composable
private fun QuickTiles(recent: List<Music.Track>) {
    data class Tile(val title: String, val cover: @Composable () -> Unit, val onClick: () -> Unit)
    val tiles = ArrayList<Tile>()
    Playlists.byId(Playlists.LIKED)?.let { p ->
        tiles += Tile("Brani che ti piacciono", { PlaylistCover(p, 56.dp, 0.dp) }) { MusicUi.openPlaylist = p.id }
    }
    tiles += Tile("DJ Baso", {
        Box(Modifier.size(56.dp).background(Brush.linearGradient(listOf(Color(0xFF5B21B6), Color(0xFF0F766E)))), contentAlignment = Alignment.Center) {
            Text("DJ", fontWeight = FontWeight.Black, fontSize = 18.sp)
        }
    }) { if (!Dj.active) Dj.start() else Music.expanded = true }
    Playlists.all.filter { it.id != Playlists.LIKED }.take(2).forEach { p ->
        tiles += Tile(p.name, { PlaylistCover(p, 56.dp, 0.dp) }) { MusicUi.openPlaylist = p.id }
    }
    recent.filter { r -> tiles.none { it.title == r.title } }.take(6 - tiles.size).forEach { t ->
        tiles += Tile(t.title, { Cover(t.thumb, 56.dp, 0.dp) }) { Music.playList(recent, recent.indexOf(t), "Scelte rapide") }
    }
    if (tiles.size < 2) return
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        tiles.take(6).chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { t ->
                    Row(Modifier.weight(1f).height(56.dp).clip(RoundedCornerShape(4.dp)).background(Surface2).clickable(onClick = t.onClick),
                        verticalAlignment = Alignment.CenterVertically) {
                        t.cover()
                        Text(t.title, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 8.dp))
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** DJ Baso: la radio che sceglie per te (come il DJ delle app di musica). */
@Composable
private fun DjCard() {
    val on = Dj.active && Music.source == Dj.SOURCE
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).clip(RoundedCornerShape(16.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF5B21B6), Color(0xFF1E3A8A), Color(0xFF0F766E))))
            .clickable { if (on) Music.toggle() else Dj.start() }.padding(18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("DJ BASO", fontWeight = FontWeight.Black, fontSize = 22.sp, letterSpacing = 2.sp)
            Text(
                when {
                    Dj.starting -> "Sto scegliendo i brani…"
                    on -> "In onda: " + (Music.current?.title ?: "")
                    else -> "Sceglie le canzoni per te in base a quello che ascolti, e ti dice perché."
                },
                fontSize = 13.sp, color = Color.White.copy(alpha = 0.85f), maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(12.dp))
        Box(Modifier.size(52.dp).clip(CircleShape).background(Color.White).semantics { contentDescription = "DJ Baso" }, contentAlignment = Alignment.Center) {
            if (Dj.starting) CircularProgressIndicator(Modifier.size(24.dp), color = Color.Black, strokeWidth = 2.dp)
            else Ico(if (on && Music.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, null, 30.dp, tint = Color.Black)
        }
    }
}

/** Griglia a righe di 4 come le "scelte rapide": tocco = riproduci. */
@Composable
private fun QuickPicks(list: List<Music.Track>, onUseAsBeat: (Music.Track) -> Unit, from: String) {
    val cols = list.chunked(4)
    LazyRow(contentPadding = PaddingValues(horizontal = 8.dp)) {
        items(cols) { col ->
            Column(Modifier.width(310.dp)) {
                col.forEach { t ->
                    TrackRow(t, onClick = { Music.playList(list, list.indexOf(t), from) }, onUseAsBeat = onUseAsBeat, swipeable = false)
                }
            }
        }
    }
}

@Composable
private fun TrackCarousel(list: List<Music.Track>, from: String) {
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        itemsIndexed(list, key = { i, t -> "$i:${t.key}" }) { i, t -> Card(t.title, t.artist, t.thumb, offline = Offline.isSaved(t)) { Music.playList(list, i, from) } }
    }
}

@Composable
private fun Card(title: String, subtitle: String, thumb: String?, offline: Boolean = false, playlist: Playlists.Playlist? = null, onClick: () -> Unit) {
    Column(Modifier.width(148.dp).clip(RoundedCornerShape(6.dp)).clickable(onClick = onClick)) {
        if (playlist != null) PlaylistCover(playlist, 148.dp, 6.dp) else Cover(thumb, 148.dp, 6.dp)
        Spacer(Modifier.height(6.dp))
        Text(title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (offline) { Ico(Icons.Rounded.DownloadDone, "Offline", 14.dp, tint = OfflineGreen); Spacer(Modifier.width(3.dp)) }
            Text(subtitle, color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

// --- Cerca ----------------------------------------------------------------------------------------

@Composable
private fun SearchSection(onUseAsBeat: (Music.Track) -> Unit) {
    val ui = MusicUi
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    fun doSearch() {
        val q = ui.query.trim()
        if (q.isEmpty()) return
        // incollato il link di una playlist: si importa
        if (YouTube.playlistLink(q) != null || app.bada.rapstudio.music.Spotify.link(q) != null) {
            Playlists.import(q); ui.tab = 2; ui.libTab = 0; ui.query = ""; return
        }
        focus.clearFocus()
        ui.loading = true; ui.error = null; ui.searched = q
        scope.launch {
            try {
                val r = withContext(Dispatchers.IO) { YouTube.search(q) }
                ui.results = r.map { Music.Track("yt:${it.url}", it.title, it.channel, it.durationSec, it.thumbnail, yt = it.url, live = it.durationSec < 0) }
            } catch (e: Exception) {
                ui.error = e.message ?: "errore"; ui.results = emptyList()
            } finally { ui.loading = false }
        }
    }
    Column(Modifier.fillMaxSize()) {
        TextField(
            ui.query, { ui.query = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            placeholder = { Text("Cerca brani, artisti o incolla una playlist", color = Muted) },
            leadingIcon = { Ico(Icons.Rounded.Search, null, 22.dp, tint = Muted) },
            trailingIcon = { if (ui.query.isNotEmpty()) IconBtn(Icons.Rounded.Close, "Cancella", 20.dp, Muted) { ui.query = "" } },
            singleLine = true,
            shape = RoundedCornerShape(50),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Surface2, unfocusedContainerColor = Surface2,
                focusedTextColor = Color.White, unfocusedTextColor = Color.White, cursorColor = Color.White,
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { doSearch() }),
        )
        when {
            ui.loading -> Empty(Icons.Rounded.Search, "Cerco…", loading = true)
            ui.error != null -> Empty(Icons.Rounded.ErrorOutline, "Errore nella ricerca: ${ui.error}")
            ui.results.isEmpty() && ui.searched.isNotEmpty() -> Empty(Icons.Rounded.SearchOff, "Nessun risultato per \"${ui.searched}\".")
            ui.results.isEmpty() -> Empty(Icons.Rounded.LibraryMusic, "Cerca la tua musica: gratis, senza annunci.")
            else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = 16.dp)) {
                item {
                    Row(Modifier.padding(horizontal = 8.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PillButton(Icons.Rounded.PlayArrow, "Riproduci", primary = true) { Music.shuffle = false; Music.playList(ui.results, 0, "Ricerca") }
                        PillButton(Icons.Rounded.Shuffle, "Casuale") { Music.shuffle = true; Music.playList(ui.results, ui.results.indices.random(), "Ricerca") }
                    }
                }
                itemsIndexed(ui.results, key = { _, t -> t.key }) { i, t ->
                    TrackRow(t, onClick = { Music.playList(ui.results, i, "Ricerca") }, onUseAsBeat = onUseAsBeat)
                }
            }
        }
    }
}

@Composable
private fun PillButton(icon: ImageVector, label: String, primary: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(if (primary) Color.White else Surface2).clickable(onClick = onClick)
            .padding(start = 12.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Ico(icon, null, 20.dp, tint = if (primary) Color.Black else Color.White)
        Spacer(Modifier.width(6.dp))
        Text(label, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = if (primary) Color.Black else Color.White)
    }
}

/** Riga brano: copertina, titolo, artista · durata, stato offline/download e menu. */
@Composable
private fun TrackRow(t: Music.Track, onClick: () -> Unit, onUseAsBeat: (Music.Track) -> Unit, onRemove: (() -> Unit)? = null, swipeable: Boolean = true) {
    // nelle righe che scorrono di lato (scelte rapide) lo scorrimento serve alla lista, non alla coda
    if (!swipeable) { TrackRowContent(t, onClick, onUseAsBeat, onRemove); return }
    var last by remember { mutableLongStateOf(0L) }
    val swipe = rememberSwipeToDismissBoxState(confirmValueChange = { v ->
        if (v == SwipeToDismissBoxValue.StartToEnd && System.currentTimeMillis() - last > 800) { last = System.currentTimeMillis(); Music.enqueue(t) }
        false  // la riga torna al suo posto
    })
    SwipeToDismissBox(
        swipe, enableDismissFromEndToStart = false,
        backgroundContent = {
            if (swipe.dismissDirection == SwipeToDismissBoxValue.StartToEnd) Row(
                Modifier.fillMaxSize().clip(RoundedCornerShape(6.dp)).background(Accent2).padding(start = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Ico(Icons.Rounded.QueueMusic, null, 24.dp, tint = Color.Black)
                Spacer(Modifier.width(8.dp))
                Text("Aggiungi in coda", color = Color.Black, fontWeight = FontWeight.Bold)
            }
        },
    ) { TrackRowContent(t, onClick, onUseAsBeat, onRemove) }
}

@Composable
private fun TrackRowContent(t: Music.Track, onClick: () -> Unit, onUseAsBeat: (Music.Track) -> Unit, onRemove: (() -> Unit)?) {
    val now = Music.current?.key == t.key
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(Bg).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            Cover(t.thumb, 48.dp, 4.dp)
            if (now) Box(Modifier.size(48.dp).clip(RoundedCornerShape(4.dp)).background(Color.Black.copy(alpha = 0.5f)), contentAlignment = Alignment.Center) {
                Ico(if (Music.playing) Icons.Rounded.GraphicEq else Icons.Rounded.Pause, null, 22.dp, tint = Color.White)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(t.title, fontWeight = FontWeight.Medium, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (now) Accent2 else Color.White)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (Offline.isSaved(t)) { Ico(Icons.Rounded.DownloadDone, "Offline", 14.dp, tint = OfflineGreen); Spacer(Modifier.width(3.dp)) }
                if (t.live) Text("LIVE  ", color = Color(0xFFFF4E45), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Text(listOfNotNull(t.artist.ifBlank { null }, t.durationSec.takeIf { it > 0 }?.let { Queue.fmtDur(it) }).joinToString(" • "),
                    color = Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Box {
            IconBtn(Icons.Rounded.MoreVert, "Altro", 22.dp, Muted) { menu = true }
            DropdownMenu(menu, { menu = false }, containerColor = Surface2) {
                MenuItem(Icons.Rounded.PlayArrow, "Riproduci ora") { menu = false; onClick() }
                MenuItem(if (Playlists.isLiked(t)) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    if (Playlists.isLiked(t)) "Togli da Brani che ti piacciono" else "Mi piace") { menu = false; Playlists.toggleLike(t) }
                MenuItem(Icons.Rounded.SkipNext, "Riproduci dopo") { menu = false; Music.playNext(t) }
                MenuItem(Icons.Rounded.QueueMusic, "Aggiungi alla coda") { menu = false; Music.enqueue(t) }
                MenuItem(Icons.Rounded.PlaylistAdd, "Aggiungi a playlist") { menu = false; MusicUi.addTo = t }
                if (!MUSIC_ONLY) MenuItem(Icons.Rounded.Mic, "Usa come base nello Studio") { menu = false; onUseAsBeat(t) }
                if (t.yt != null && !t.live) {
                    MenuItem(Icons.Rounded.OfflinePin, "Tieni offline") { menu = false; Offline.saveNow(listOf(t)); Studio.toast("Disponibile offline a breve") }
                    MenuItem(Icons.Rounded.Download, "Scarica in Musica") { menu = false; Music.download(t) }
                }
                if (onRemove != null) MenuItem(Icons.Rounded.RemoveCircleOutline, "Togli dalla playlist") { menu = false; onRemove() }
            }
        }
    }
}

@Composable
private fun MenuItem(icon: ImageVector, label: String, onClick: () -> Unit) {
    DropdownMenuItem(text = { Text(label) }, leadingIcon = { Ico(icon, null, 22.dp) }, onClick = onClick)
}

// --- Libreria ---------------------------------------------------------------------------------------

@Composable
private fun LibrarySection(onUseAsBeat: (Music.Track) -> Unit) {
    val ui = MusicUi
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val active = Music.downloadsActive
            listOf("Playlist", "Offline", "Nel telefono", if (active > 0) "Download ($active)" else "Download").forEachIndexed { i, l ->
                FilterChip(selected = ui.libTab == i, onClick = { ui.libTab = i }, label = { Text(l) })
            }
        }
        when (ui.libTab) {
            0 -> PlaylistList()
            1 -> OfflineList(onUseAsBeat)
            2 -> PhoneLibrary(onUseAsBeat)
            else -> DownloadsList()
        }
    }
}

@Composable
private fun PlaylistList() {
    var dialog by remember { mutableIntStateOf(0) }  // 1 nuova, 2 importa
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
        item {
            ListAction(Icons.Rounded.Add, "Nuova playlist") { dialog = 1 }
            ListAction(Icons.Rounded.CloudDownload, "Importa da Spotify o YouTube Music", enabled = Playlists.importing == null) { dialog = 2 }
            Playlists.importing?.let { msg ->
                Column(Modifier.fillMaxWidth().padding(8.dp).clip(RoundedCornerShape(8.dp)).background(Surface1).padding(12.dp)) {
                    Text(msg, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    LinearProgressIndicator(progress = { Playlists.importProgress }, Modifier.fillMaxWidth().padding(top = 6.dp), color = Color.White, trackColor = Surface2)
                }
            }
        }
        items(Playlists.all, key = { it.id }) { p ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).clickable { MusicUi.openPlaylist = p.id }.padding(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                PlaylistCover(p, 56.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(p.name, fontWeight = FontWeight.Medium, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val off = p.tracks.count { Offline.isSaved(it) }
                    Text("Playlist • ${p.tracks.size} brani" + if (off > 0) " • $off offline" else "", color = Muted, fontSize = 13.sp)
                }
            }
        }
    }
    when (dialog) {
        1 -> NameDialog("Nuova playlist", "") { dialog = 0; if (it != null) MusicUi.openPlaylist = Playlists.create(it).id }
        2 -> ImportDialog { dialog = 0 }
    }
}

@Composable
private fun ListAction(icon: ImageVector, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).clickable(enabled = enabled, onClick = onClick).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(56.dp).clip(RoundedCornerShape(4.dp)).background(Surface2), contentAlignment = Alignment.Center) { Ico(icon, null, 28.dp, tint = Color.White) }
        Spacer(Modifier.width(12.dp))
        Text(label, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = if (enabled) Color.White else Muted)
    }
}

@Composable
private fun OfflineList(onUseAsBeat: (Music.Track) -> Unit) {
    val saved = Offline.saved()
    var confirm by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
        item {
            Text("I brani che ascolti spesso (o che scegli \"Tieni offline\") restano nel telefono: partono subito e suonano anche senza internet. " +
                "Occupano ${Queue.fmtBytes(Offline.savedBytes())}.", color = Muted, fontSize = 13.sp, modifier = Modifier.padding(8.dp))
            if (saved.isNotEmpty()) Row(Modifier.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(Icons.Rounded.Shuffle, "Casuale", primary = true) { Music.shuffle = true; Music.playList(saved, saved.indices.random(), "Offline") }
                PillButton(Icons.Rounded.DeleteOutline, "Svuota") { confirm = true }
            }
        }
        if (saved.isEmpty()) item { Empty(Icons.Rounded.OfflinePin, "Ancora niente: ascolta un brano 3 volte, o dal menu scegli \"Tieni offline\".") }
        itemsIndexed(saved, key = { _, t -> t.key }) { i, t -> TrackRow(t, onClick = { Music.playList(saved, i, "Offline") }, onUseAsBeat = onUseAsBeat) }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Svuotare la musica offline?") },
        text = { Text("Le playlist restano; i brani torneranno offline se li riascolti spesso.") },
        confirmButton = { TextButton(onClick = { confirm = false; Offline.clearSaved() }) { Text("Svuota") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Annulla") } },
    )
}

@Composable
private fun PhoneLibrary(onUseAsBeat: (Music.Track) -> Unit) {
    val ctx = LocalContext.current
    var filter by remember { mutableStateOf("") }
    val perm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) { Music.libraryAll = true; Music.loadLibrary() }
    }
    LaunchedEffect(Unit) {
        if (ContextCompat.checkSelfPermission(ctx, perm) == PackageManager.PERMISSION_GRANTED && !Music.libraryAll) { Music.libraryAll = true; Music.loadLibrary() }
    }
    val items = Music.library.filter { filter.isBlank() || (it.title + " " + it.artist + " " + it.folder).contains(filter.trim(), ignoreCase = true) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
        item {
            OutlinedTextField(filter, { filter = it }, Modifier.fillMaxWidth().padding(8.dp), singleLine = true, shape = RoundedCornerShape(50),
                leadingIcon = { Ico(Icons.Rounded.FilterList, null, 20.dp) }, placeholder = { Text("Filtra per titolo o artista") })
            if (!Music.libraryAll && Build.VERSION.SDK_INT >= 29) ListAction(Icons.Rounded.PhoneAndroid, "Mostra anche la musica del telefono") { ask.launch(perm) }
        }
        if (items.isEmpty()) item { Empty(Icons.Rounded.LibraryMusic, if (filter.isBlank()) "Nessun brano: dal menu di un brano scegli \"Scarica in Musica\"." else "Nessun brano trovato.") }
        itemsIndexed(items, key = { _, t -> t.key }) { i, t -> TrackRow(t, onClick = { Music.playList(items, i, "Nel telefono") }, onUseAsBeat = onUseAsBeat) }
    }
}

@Composable
private fun DownloadsList() {
    if (Music.jobs.isEmpty()) { Empty(Icons.Rounded.Download, "Nessun download. Dal menu di un brano o con \"Scarica tutto\" in una playlist: finiscono in Musica/MusicaLibera."); return }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(Music.jobs.reversed()) { j ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Cover(j.track.thumb, 44.dp, 4.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(j.track.title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    LinearProgressIndicator(progress = { if (j.status == "downloading") j.progress else 1f }, Modifier.fillMaxWidth().padding(top = 6.dp),
                        color = if (j.status == "error") Color(0xFFFF4E45) else Color.White, trackColor = Surface2)
                    j.error?.let { Text(it, fontSize = 11.sp, color = Color(0xFFFF4E45), maxLines = 2) }
                }
                Spacer(Modifier.width(10.dp))
                when (j.status) {
                    "downloading" -> Text("${(j.progress * 100).toInt()}%", color = Muted, fontSize = 12.sp)
                    "done" -> Ico(Icons.Rounded.DownloadDone, "Fatto", 22.dp, tint = OfflineGreen)
                    else -> Ico(Icons.Rounded.ErrorOutline, "Errore", 22.dp, tint = Color(0xFFFF4E45))
                }
            }
        }
    }
}

// --- Playlist -----------------------------------------------------------------------------------------

/** Finestra "Aggiungi a playlist": scegli una playlist o creane una nuova. */
@Composable
fun AddToPlaylistDialog() {
    val t = MusicUi.addTo ?: return
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { MusicUi.addTo = null },
        title = { Text("Aggiungi a playlist") },
        text = {
            Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                Text(t.title, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(8.dp))
                Playlists.all.forEach { p ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).clickable { Playlists.add(p.id, t); MusicUi.addTo = null }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        PlaylistCover(p, 40.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(p.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${p.tracks.size}", color = Muted)
                    }
                }
                OutlinedTextField(name, { name = it }, label = { Text("Nuova playlist") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton(onClick = { val p = Playlists.create(name); Playlists.add(p.id, t); MusicUi.addTo = null }) { Text("Crea e aggiungi") } },
        dismissButton = { TextButton(onClick = { MusicUi.addTo = null }) { Text("Annulla") } },
    )
}

@Composable
private fun NameDialog(title: String, initial: String, onDone: (String?) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = { onDone(null) },
        title = { Text(title) },
        text = { OutlinedTextField(name, { name = it }, label = { Text("Nome") }, singleLine = true) },
        confirmButton = { TextButton(onClick = { onDone(name) }) { Text("OK") } },
        dismissButton = { TextButton(onClick = { onDone(null) }) { Text("Annulla") } },
    )
}

@Composable
private fun ImportDialog(onClose: () -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Importa playlist") },
        text = {
            Column {
                Text("Spotify: playlist, Condividi, Copia link.\nYouTube Music o YouTube: playlist, Condividi, Copia link.\n" +
                    "La playlist deve essere pubblica (o non in elenco). Va bene anche un elenco, una canzone per riga: Artista - Titolo.",
                    color = Muted, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(text, { text = it }, placeholder = { Text("Incolla il link qui") },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp, max = 220.dp))
            }
        },
        confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = { Playlists.import(text); onClose() }) { Text("Importa") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Annulla") } },
    )
}

@Composable
private fun PlaylistDetail(p: Playlists.Playlist, onUseAsBeat: (Music.Track) -> Unit) {
    BackHandler { MusicUi.openPlaylist = null }
    var rename by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val cover = p.tracks.firstOrNull { it.thumb != null }?.thumb
    val tint = if (p.id == Playlists.LIKED) Color(0xFF3B1E8F) else coverColor(cover)
    LazyColumn(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(tint, Bg, Bg))), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconBtn(Icons.Rounded.ArrowBack, "Indietro") { MusicUi.openPlaylist = null }
                Spacer(Modifier.weight(1f))
                Box {
                    IconBtn(Icons.Rounded.MoreVert, "Altro") { menu = true }
                    DropdownMenu(menu, { menu = false }, containerColor = Surface2) {
                        if (p.id != Playlists.LIKED) MenuItem(Icons.Rounded.Edit, "Rinomina") { menu = false; rename = true }
                        MenuItem(Icons.Rounded.Download, "Scarica tutto in Musica") { menu = false; Playlists.downloadAll(p.id) }
                        MenuItem(Icons.Rounded.DeleteOutline, "Elimina playlist") { menu = false; confirmDelete = true }
                    }
                }
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                PlaylistCover(p, 200.dp, 8.dp)
                Spacer(Modifier.height(16.dp))
                Text(p.name, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val total = p.tracks.sumOf { it.durationSec.coerceAtLeast(0) }
                val off = p.tracks.count { Offline.isSaved(it) }
                Text("Playlist • ${p.tracks.size} brani • ${total / 60} min" + if (off > 0) " • $off offline" else "", color = Muted, fontSize = 13.sp)
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    val allOff = p.tracks.isNotEmpty() && off == p.tracks.size
                    RoundAction(if (allOff) Icons.Rounded.DownloadDone else Icons.Rounded.DownloadForOffline, if (allOff) "Già offline" else "Tieni offline",
                        tint = if (allOff) OfflineGreen else Color.White) { Playlists.keepOffline(p.id) }
                    Box(Modifier.size(64.dp).clip(CircleShape).background(Accent2).semantics { contentDescription = "Riproduci" }
                        .clickable(enabled = p.tracks.isNotEmpty()) { Music.shuffle = false; Music.playList(p.tracks, 0, "Playlist «${p.name}»") },
                        contentAlignment = Alignment.Center) { Ico(Icons.Rounded.PlayArrow, null, 36.dp, tint = Color.Black) }
                    RoundAction(Icons.Rounded.Shuffle, "Casuale") {
                        if (p.tracks.isNotEmpty()) { Music.shuffle = true; Music.playList(p.tracks, p.tracks.indices.random(), "Playlist «${p.name}»") }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            if (p.tracks.isEmpty()) Empty(Icons.Rounded.PlaylistAdd, "Vuota: cerca un brano e dal menu scegli \"Aggiungi a playlist\".")
        }
        itemsIndexed(p.tracks, key = { i, t -> "$i:${t.key}" }) { i, t ->
            Box(Modifier.padding(horizontal = 8.dp)) {
                TrackRow(t, onClick = { Music.playList(p.tracks, i, "Playlist «${p.name}»") }, onUseAsBeat = onUseAsBeat, onRemove = { Playlists.remove(p.id, i) })
            }
        }
    }
    if (rename) NameDialog("Rinomina playlist", p.name) { rename = false; if (it != null) Playlists.rename(p.id, it) }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Eliminare \"${p.name}\"?") },
        text = { Text("I brani già scaricati restano nel telefono.") },
        confirmButton = { TextButton(onClick = { confirmDelete = false; MusicUi.openPlaylist = null; Playlists.delete(p.id) }) { Text("Elimina") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Annulla") } },
    )
}

@Composable
private fun RoundAction(icon: ImageVector, desc: String, tint: Color = Color.White, onClick: () -> Unit) {
    Box(Modifier.size(44.dp).clip(CircleShape).background(Surface2).semantics { contentDescription = desc }.clickable(onClick = onClick),
        contentAlignment = Alignment.Center) { Ico(icon, null, 24.dp, tint = tint) }
}

// --- Mini player e "In riproduzione" ---------------------------------------------------------------

/** Barra in basso, sopra le schede: brano attuale, play/pausa, avanzamento. Tocca per aprire. */
@Composable
fun MiniPlayer(onUseAsBeat: (Music.Track) -> Unit) {
    val t = Music.current ?: return
    CompositionLocalProvider(LocalContentColor provides Color.White) { MiniPlayerBar(t, onUseAsBeat) }
}

@Composable
private fun MiniPlayerBar(t: Music.Track, onUseAsBeat: (Music.Track) -> Unit) {
    val tint = coverColor(t.thumb)
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp).clip(RoundedCornerShape(8.dp))
            .background(tint.copy(red = tint.red * 0.7f, green = tint.green * 0.7f, blue = tint.blue * 0.7f))
            .clickable { Music.expanded = true }.semantics { contentDescription = "Apri il player" },
    ) {
        Row(Modifier.padding(start = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(t.thumb, 42.dp, 4.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(t.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, modifier = Modifier.basicMarquee())
                Text(t.artist.ifBlank { "MusicaLibera" }, color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (!MUSIC_ONLY) IconBtn(Icons.Rounded.Mic, "Usa come base", 22.dp) { onUseAsBeat(t) }
            val liked = Playlists.isLiked(t)
            IconBtn(if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, if (liked) "Ti piace" else "Mi piace", 22.dp,
                if (liked) Accent2 else Color.White) { Playlists.toggleLike(t) }
            if (Music.loading) Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(22.dp), color = Color.White, strokeWidth = 2.dp) }
            else IconBtn(if (Music.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (Music.playing) "Pausa" else "Play", 30.dp) { Music.toggle() }
            IconBtn(Icons.Rounded.SkipNext, "Successivo", 28.dp) { Music.next(auto = false) }
        }
        val frac = if (Music.durationMs > 0) Music.positionMs.toFloat() / Music.durationMs else 0f
        Box(Modifier.fillMaxWidth().height(2.dp).background(Color.White.copy(alpha = 0.15f))) {
            Box(Modifier.fillMaxWidth(frac.coerceIn(0f, 1f)).fillMaxHeight().background(Color.White))
        }
    }
}

/** Schermata intera "In riproduzione": copertina grande, comandi, prossimi brani. */
@Composable
fun NowPlaying(onUseAsBeat: (Music.Track) -> Unit) {
    val t = Music.current ?: run { Music.expanded = false; return }
    BackHandler { Music.expanded = false }
    var dragging by remember { mutableStateOf<Float?>(null) }
    val tint by androidx.compose.animation.animateColorAsState(coverColor(t.bigThumb), label = "tinta")
    // trascina per riordinare la coda (maniglia a destra), come Spotify
    var dragIdx by remember { mutableIntStateOf(-1) }
    var dragDy by remember { mutableFloatStateOf(0f) }
    val rowPx = with(androidx.compose.ui.platform.LocalDensity.current) { 60.dp.toPx() }
    // fuori dallo Scaffold il colore del testo predefinito è nero: qui tutto bianco
    CompositionLocalProvider(LocalContentColor provides Color.White) {
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(tint, tint.copy(alpha = 0.55f).compositeOver(Bg), Bg)))
        .clickable(enabled = false) {}) {
        LazyColumn(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(), contentPadding = PaddingValues(horizontal = 24.dp, vertical = 8.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconBtn(Icons.Rounded.KeyboardArrowDown, "Chiudi il player", 30.dp) { Music.expanded = false }
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("IN RIPRODUZIONE DA", fontSize = 10.sp, letterSpacing = 1.2.sp, color = Muted)
                        Text(Music.source.ifBlank { if (t.yt != null) "YouTube" else "Telefono" }, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconBtn(Icons.Rounded.PlaylistAdd, "Aggiungi a playlist", 26.dp) { MusicUi.addTo = t }
                }
                Spacer(Modifier.height(20.dp))
                Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(8.dp)).background(Surface2), contentAlignment = Alignment.Center) {
                    val big = t.bigThumb
                    if (big != null) AsyncImage(big, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    else Ico(Icons.Rounded.MusicNote, null, 120.dp, tint = Muted)
                }
                Spacer(Modifier.height(24.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(t.title, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.basicMarquee())
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (Offline.isSaved(t)) { Ico(Icons.Rounded.DownloadDone, "Offline", 16.dp, tint = OfflineGreen); Spacer(Modifier.width(4.dp)) }
                            Text(t.artist.ifBlank { "MusicaLibera" }, color = Muted, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    val liked = Playlists.isLiked(t)
                    IconBtn(if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, if (liked) "Ti piace" else "Mi piace", 28.dp,
                        if (liked) Accent2 else Color.White) { Playlists.toggleLike(t) }
                    if (t.yt != null && !t.live) {
                        val off = Offline.isSaved(t)
                        IconBtn(if (off) Icons.Rounded.DownloadDone else Icons.Rounded.DownloadForOffline, if (off) "Offline" else "Tieni offline", 26.dp,
                            if (off) OfflineGreen else Color.White) { if (!off) { Offline.saveNow(listOf(t)); Studio.toast("Disponibile offline a breve") } }
                    }
                }
                Spacer(Modifier.height(6.dp))
                val dur = Music.durationMs.coerceAtLeast(1)
                val pos = dragging ?: (Music.positionMs.toFloat() / dur).coerceIn(0f, 1f)
                Slider(pos, { dragging = it }, onValueChangeFinished = { dragging?.let { Music.seekTo((it * dur).toLong()) }; dragging = null },
                    colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White, inactiveTrackColor = Color.White.copy(alpha = 0.2f)))
                Row {
                    Text(Queue.fmtDur((pos * dur / 1000).toLong()), fontSize = 11.sp, color = Muted, modifier = Modifier.weight(1f))
                    Text(if (Music.durationMs > 0) Queue.fmtDur(Music.durationMs / 1000) else "--:--", fontSize = 11.sp, color = Muted)
                }
                Spacer(Modifier.height(4.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    IconBtn(Icons.Rounded.Shuffle, "Casuale", 26.dp, if (Music.shuffle) Accent2 else Color.White) {
                        Music.shuffle = !Music.shuffle
                        Studio.toast(if (Music.shuffle) "Riproduzione casuale: attiva" else "Riproduzione casuale: disattiva")
                    }
                    IconBtn(Icons.Rounded.SkipPrevious, "Precedente", 40.dp) { Music.prev() }
                    Box(Modifier.size(72.dp).clip(CircleShape).background(Color.White)
                        .semantics { contentDescription = if (Music.playing) "Pausa" else "Play" }.clickable { Music.toggle() },
                        contentAlignment = Alignment.Center) {
                        if (Music.loading) CircularProgressIndicator(Modifier.size(30.dp), color = Color.Black, strokeWidth = 3.dp)
                        else Ico(if (Music.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, null, 40.dp, tint = Color.Black)
                    }
                    IconBtn(Icons.Rounded.SkipNext, "Successivo", 40.dp) { Music.next(auto = false) }
                    IconBtn(if (Music.repeat == Queue.REPEAT_ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat, "Ripeti", 26.dp,
                        if (Music.repeat != Queue.REPEAT_OFF) Accent2 else Color.White) {
                        Music.cycleRepeat()
                        Studio.toast(listOf("Ripeti: disattivato", "Ripeti: brano", "Ripeti: tutto")[Music.repeat])
                    }
                }
                Spacer(Modifier.height(16.dp))
                if (!MUSIC_ONLY) Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.1f)).clickable { onUseAsBeat(t) }.padding(12.dp),
                    horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
                ) {
                    Ico(Icons.Rounded.Mic, null, 20.dp, tint = Color.White)
                    Spacer(Modifier.width(8.dp))
                    Text("Usa come base nello Studio", fontWeight = FontWeight.SemiBold)
                }
                if (Dj.active && Music.source == Dj.SOURCE) {
                    Spacer(Modifier.height(16.dp))
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .background(Brush.linearGradient(listOf(Color(0xFF5B21B6), Color(0xFF1E3A8A)))).padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("DJ BASO IN ONDA", fontWeight = FontWeight.Black, letterSpacing = 1.sp, modifier = Modifier.weight(1f))
                            Text("Voce", fontSize = 12.sp, color = Color.White.copy(alpha = 0.8f))
                            Spacer(Modifier.width(6.dp))
                            Switch(Dj.voiceOn, { Dj.setVoice(it) }, colors = GreenSwitch())
                        }
                        if (Dj.lastLine.isNotBlank()) Text("\u201C${Dj.lastLine}\u201D", fontSize = 13.sp, color = Color.White.copy(alpha = 0.85f))
                        if (Dj.voiceOn) TextButton(onClick = { Dj.nextVoice() }) {
                            Text("Cambia voce" + if (Dj.voiceLabel.isNotBlank()) " (${Dj.voiceLabel})" else "", color = Color.White)
                        }
                    }
                }
                Spacer(Modifier.height(22.dp))
                var saveAs by remember { mutableStateOf(false) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Coda", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Text("Tieni premuta la maniglia e trascina per spostare", fontSize = 11.sp, color = Muted)
                    }
                    Text("Riproduzione automatica", fontSize = 12.sp, color = Muted)
                    Spacer(Modifier.width(6.dp))
                    Switch(Music.autoplay, { Music.autoplay = it }, colors = GreenSwitch())
                }
                Row {
                    TextButton(onClick = { saveAs = true }) { Text("Salva come playlist", color = Color.White) }
                    TextButton(onClick = { Music.clearUpcoming() }) { Text("Svuota i prossimi", color = Muted) }
                }
                if (saveAs) NameDialog("Salva la coda come playlist", Music.source.ifBlank { "La mia coda" }) { name ->
                    saveAs = false
                    if (name != null) { Playlists.create(name, Music.queue.toList()); Studio.toast("Playlist creata: $name") }
                }
                Spacer(Modifier.height(4.dp))
            }
            // chiavi stabili (anche con lo stesso brano due volte): la riga trascinata resta la stessa mentre si sposta
            val seen = HashMap<String, Int>()
            val keys = Music.queue.map { q -> val n = seen.merge(q.key, 1, Int::plus)!!; "${q.key}#$n" }
            itemsIndexed(Music.queue, key = { i, _ -> keys.getOrElse(i) { "x$i" } }) { i, q ->
                val idx by rememberUpdatedState(i)
                val now = i == Music.index
                val dragged = i == dragIdx
                Row(
                    Modifier.fillMaxWidth().height(60.dp)
                        .then(if (dragged) Modifier.zIndex(1f) else Modifier.animateItem())
                        .graphicsLayer { translationY = if (dragged) dragDy else 0f; shadowElevation = if (dragged) 16f else 0f }
                        .clip(RoundedCornerShape(6.dp)).background(if (dragged) Surface2 else Color.Transparent)
                        .clickable { Music.playIndex(i) }.padding(start = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Cover(q.thumb, 44.dp, 4.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(q.title, color = if (now) Accent2 else Color.White, fontWeight = FontWeight.Medium, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (Offline.isReady(q)) { Ico(Icons.Rounded.Bolt, "Pronto", 13.dp, tint = OfflineGreen); Spacer(Modifier.width(3.dp)) }
                            if (Music.autoFrom in 0..i) { Ico(Icons.Rounded.AutoAwesome, "Aggiunto in automatico", 12.dp, tint = Muted); Spacer(Modifier.width(3.dp)) }
                            Text(q.artist, color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (now) Ico(Icons.Rounded.GraphicEq, null, 20.dp, tint = Accent2)
                    else {
                        Box {
                            var qm by remember { mutableStateOf(false) }
                            IconBtn(Icons.Rounded.MoreVert, "Opzioni coda", 20.dp, Muted) { qm = true }
                            DropdownMenu(qm, { qm = false }, containerColor = Surface2) {
                                if (i > Music.index + 1) MenuItem(Icons.Rounded.SkipNext, "Riproduci dopo") { qm = false; Music.moveInQueue(i, Music.index + 1) }
                                MenuItem(Icons.Rounded.Close, "Togli dalla coda") { qm = false; Music.removeFromQueue(i) }
                            }
                        }
                        Box(
                            Modifier.size(44.dp).semantics { contentDescription = "Trascina per spostare" }
                                .pointerInput(keys.getOrNull(i)) {
                                    detectDragGestures(
                                        onDragStart = { dragIdx = idx; dragDy = 0f },
                                        onDragEnd = { dragIdx = -1; dragDy = 0f },
                                        onDragCancel = { dragIdx = -1; dragDy = 0f },
                                    ) { change, amount ->
                                        change.consume()
                                        dragDy += amount.y
                                        // superata mezza riga: scambio col vicino (il brano che suona resta quello)
                                        while (dragDy > rowPx / 2 && dragIdx < Music.queue.lastIndex) { Music.moveInQueue(dragIdx, dragIdx + 1); dragIdx++; dragDy -= rowPx }
                                        while (dragDy < -rowPx / 2 && dragIdx > 0) { Music.moveInQueue(dragIdx, dragIdx - 1); dragIdx--; dragDy += rowPx }
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) { Ico(Icons.Rounded.DragHandle, null, 24.dp, tint = Muted) }
                    }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}
}
