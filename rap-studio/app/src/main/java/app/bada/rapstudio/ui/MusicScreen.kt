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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
import coil3.compose.AsyncImage
import app.bada.rapstudio.music.Music
import app.bada.rapstudio.music.Queue
import app.bada.rapstudio.music.Playlists
import app.bada.rapstudio.net.YouTube
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Colori di MusicaLibera (index.html): viola e azzurro come l'icona
private val MlPurple = Color(0xFF8B5CF6)
private val MlCyan = Color(0xFF22D3EE)
private val MlPanel = Color(0xFF15171F)
private val MlPanel2 = Color(0xFF1C1F2A)
private val MlLine = Color(0xFF262A38)
private val MlMuted = Color(0xFF98A0B3)
private val MlGrad = Brush.linearGradient(listOf(MlPurple, MlCyan))

/** Stato della ricerca che resta anche cambiando scheda. */
private object SearchState {
    var query by mutableStateOf("")
    var results by mutableStateOf<List<Music.Track>>(emptyList())
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var searched by mutableStateOf("")
    var section by mutableIntStateOf(0)  // 0 cerca, 1 libreria, 2 playlist, 3 download
    var openPlaylist by mutableStateOf<String?>(null)
    var addTo by mutableStateOf<Music.Track?>(null)  // brano da aggiungere a una playlist (finestra aperta)
}

/** Scheda "Musica": MusicaLibera dentro l'app. */
@Composable
fun MusicScreen(onUseAsBeat: (Music.Track) -> Unit) {
    val st = SearchState
    LaunchedEffect(Unit) { Music.loadLibrary() }
    NotificationPermission()
    Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF1E1638), Color(0xFF0E0F14), Color(0xFF0E0F14))))) {
        Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)).background(MlGrad), contentAlignment = Alignment.Center) {
                Text("♪", fontSize = 20.sp, color = Color.White, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(10.dp))
            Text("MusicaLibera", fontSize = 24.sp, fontWeight = FontWeight.Black)
        }
        Row(Modifier.padding(horizontal = 16.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val active = Music.downloadsActive
            listOf("🔍 Cerca", "📚 Libreria", "🎶 Playlist", "⬇️ Download" + if (active > 0) " ($active)" else "").forEachIndexed { i, label ->
                Pill(label, st.section == i) { st.section = i; if (i == 1) Music.loadLibrary() }
            }
        }
        Spacer(Modifier.height(10.dp))
        when (st.section) {
            0 -> SearchSection(onUseAsBeat)
            1 -> LibrarySection(onUseAsBeat)
            2 -> PlaylistSection(onUseAsBeat)
            else -> DownloadsSection()
        }
    }
}

// --- Playlist ---------------------------------------------------------------------------------

/** Finestra "Aggiungi a playlist": scegli una playlist o creane una nuova. */
@Composable
fun AddToPlaylistDialog() {
    val t = SearchState.addTo ?: return
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { SearchState.addTo = null },
        title = { Text("Aggiungi a playlist") },
        text = {
            Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                Text(t.title, color = MlMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(8.dp))
                Playlists.all.forEach { p ->
                    Text("🎶  ${p.name}  ·  ${p.tracks.size}", Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                        .clickable { Playlists.add(p.id, t); SearchState.addTo = null }.padding(vertical = 10.dp, horizontal = 6.dp))
                }
                OutlinedTextField(name, { name = it }, label = { Text("Nuova playlist") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(onClick = { val p = Playlists.create(name); Playlists.add(p.id, t); SearchState.addTo = null }) { Text("Crea e aggiungi") }
        },
        dismissButton = { TextButton(onClick = { SearchState.addTo = null }) { Text("Annulla") } },
    )
}

@Composable
private fun PlaylistSection(onUseAsBeat: (Music.Track) -> Unit) {
    val open = Playlists.byId(SearchState.openPlaylist)
    if (open != null) { PlaylistDetail(open, onUseAsBeat); return }
    var dialog by remember { mutableIntStateOf(0) }  // 1 nuova, 2 importa
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { dialog = 1 }, colors = ButtonDefaults.buttonColors(containerColor = MlPanel2, contentColor = Color.White)) { Text("➕ Nuova") }
                Button(onClick = { dialog = 2 }, enabled = Playlists.importing == null,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1DB954), contentColor = Color.Black)) { Text("Importa da Spotify") }
            }
            Playlists.importing?.let { msg ->
                Column(Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(10.dp)).background(MlPanel).padding(12.dp)) {
                    Text(msg, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    LinearProgressIndicator(progress = { Playlists.importProgress }, Modifier.fillMaxWidth().padding(top = 6.dp), color = MlCyan)
                }
            }
        }
        if (Playlists.all.isEmpty() && Playlists.importing == null) item {
            Hint("🎶", "Nessuna playlist. Creane una, aggiungi brani dal menu ⋮ mentre ascolti, oppure importala da Spotify.")
        }
        items(Playlists.all, key = { it.id }) { p ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MlPanel).border(1.dp, MlLine, RoundedCornerShape(12.dp))
                .clickable { SearchState.openPlaylist = p.id }.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Cover(p.tracks.firstOrNull { it.thumb != null }?.thumb, 56.dp, 8.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(p.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${p.tracks.size} brani", color = MlMuted, fontSize = 12.sp)
                }
                RoundIcon("▶", "Riproduci ${p.name}", 44.dp, bg = MlPurple) { if (p.tracks.isNotEmpty()) Music.playList(p.tracks) }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
    when (dialog) {
        1 -> NameDialog("Nuova playlist", "") { dialog = 0; if (it != null) SearchState.openPlaylist = Playlists.create(it).id }
        2 -> ImportDialog { dialog = 0 }
    }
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
        title = { Text("Importa da Spotify") },
        text = {
            Column {
                Text("In Spotify: playlist → ⋯ → Condividi → Copia link, e incollalo qui. La playlist deve essere pubblica. " +
                    "Va bene anche un elenco, una canzone per riga: Artista - Titolo.", color = MlMuted, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(text, { text = it }, placeholder = { Text("https://open.spotify.com/playlist/…") },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp, max = 220.dp))
            }
        },
        confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = { Playlists.import(text); onClose() }) { Text("Importa") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Annulla") } },
    )
}

@Composable
private fun PlaylistDetail(p: Playlists.Playlist, onUseAsBeat: (Music.Track) -> Unit) {
    BackHandler { SearchState.openPlaylist = null }
    var rename by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RoundIcon("‹", "Indietro", 40.dp) { SearchState.openPlaylist = null }
                Column(Modifier.weight(1f)) {
                    Text(p.name, fontSize = 22.sp, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val dl = p.tracks.count { t -> Music.jobs.any { it.track.key == t.key && it.status == "done" } }
                    Text("${p.tracks.size} brani" + if (dl > 0) " · $dl scaricati" else "", color = MlMuted, fontSize = 12.sp)
                }
                var menu by remember { mutableStateOf(false) }
                Box {
                    TextButton(onClick = { menu = true }) { Text("⋮", fontSize = 20.sp, color = MlMuted) }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem(text = { Text("✏️  Rinomina") }, onClick = { menu = false; rename = true })
                        DropdownMenuItem(text = { Text("🗑  Elimina playlist") }, onClick = { menu = false; confirmDelete = true })
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.clip(RoundedCornerShape(50)).background(MlGrad).clickable(enabled = p.tracks.isNotEmpty()) { Music.shuffle = false; Music.playList(p.tracks) }
                    .padding(horizontal = 18.dp, vertical = 10.dp)) { Text("▶ Riproduci", fontWeight = FontWeight.Bold, color = Color.White) }
                Pill("🔀", false) { if (p.tracks.isNotEmpty()) { Music.shuffle = true; Music.playList(p.tracks, p.tracks.indices.random()) } }
                Pill("⬇ Scarica tutto", false) { Playlists.downloadAll(p.id) }
            }
            Spacer(Modifier.height(8.dp))
            if (p.tracks.isEmpty()) Hint("➕", "Vuota: cerca un brano e dal menu ⋮ scegli «Aggiungi a playlist».")
        }
        itemsIndexed(p.tracks, key = { i, t -> "$i:${t.key}" }) { i, t ->
            TrackRow(t, onClick = { Music.playList(p.tracks, i) }, onUseAsBeat = onUseAsBeat, onRemove = { Playlists.remove(p.id, i) })
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
    if (rename) NameDialog("Rinomina playlist", p.name) { rename = false; if (it != null) Playlists.rename(p.id, it) }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Eliminare «${p.name}»?") },
        text = { Text("I brani già scaricati restano nel telefono.") },
        confirmButton = { TextButton(onClick = { confirmDelete = false; SearchState.openPlaylist = null; Playlists.delete(p.id) }) { Text("Elimina") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Annulla") } },
    )
}

@Composable
private fun Pill(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(50)).background(if (selected) Color.White else MlPanel2)
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
    ) { Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (selected) Color.Black else Color.White) }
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

// --- Cerca ------------------------------------------------------------------------------------

@Composable
private fun SearchSection(onUseAsBeat: (Music.Track) -> Unit) {
    val st = SearchState
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    fun doSearch() {
        val q = st.query.trim()
        if (q.isEmpty()) return
        focus.clearFocus()
        st.loading = true; st.error = null; st.searched = q
        scope.launch {
            try {
                val r = withContext(Dispatchers.IO) { YouTube.search(q) }
                st.results = r.map { Music.Track("yt:${it.url}", it.title, it.channel, it.durationSec, it.thumbnail, yt = it.url, live = it.durationSec < 0) }
            } catch (e: Exception) {
                st.error = e.message ?: "errore"; st.results = emptyList()
            } finally { st.loading = false }
        }
    }
    Column(Modifier.fillMaxSize()) {
        TextField(
            st.query, { st.query = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            placeholder = { Text("Brano, artista, playlist…", color = Color(0xFF555555)) },
            leadingIcon = { Text("🔍", fontSize = 16.sp) },
            trailingIcon = { if (st.query.isNotEmpty()) TextButton(onClick = { st.query = "" }) { Text("✕", color = Color(0xFF555555)) } },
            singleLine = true,
            shape = RoundedCornerShape(50),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Color.White, unfocusedContainerColor = Color.White,
                focusedTextColor = Color.Black, unfocusedTextColor = Color.Black, cursorColor = MlPurple,
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { doSearch() }),
        )
        Spacer(Modifier.height(10.dp))
        when {
            st.loading -> Hint("◌", "Ricerca su YouTube…", spinning = true)
            st.error != null -> Hint("⚠️", "Errore nella ricerca: ${st.error}")
            st.results.isEmpty() && st.searched.isNotEmpty() -> Hint("🔎", "Nessun risultato per “${st.searched}”.")
            st.results.isEmpty() -> Hint("🎵", "Cerca la tua musica: gratis, senza annunci.")
            else -> {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Risultati", fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    RoundIcon("🔀", "Casuale", 44.dp, bg = MlPanel2) { Music.shuffle = true; Music.playList(st.results, st.results.indices.random()) }
                    Spacer(Modifier.width(10.dp))
                    Box(
                        Modifier.size(52.dp).clip(CircleShape).background(MlGrad).semantics { contentDescription = "Riproduci tutto" }
                            .clickable { Music.playList(st.results, 0) },
                        contentAlignment = Alignment.Center,
                    ) { Text("▶", fontSize = 22.sp, color = Color.White) }
                }
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
                    itemsIndexed(st.results, key = { _, t -> t.key }) { i, t ->
                        TrackRow(t, onClick = { Music.playList(st.results, i) }, onUseAsBeat = onUseAsBeat)
                    }
                }
            }
        }
    }
}

@Composable
private fun Hint(icon: String, text: String, spinning: Boolean = false) {
    Column(Modifier.fillMaxWidth().padding(top = 40.dp, start = 24.dp, end = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (spinning) CircularProgressIndicator(color = MlCyan) else Text(icon, fontSize = 40.sp)
        Spacer(Modifier.height(10.dp))
        Text(text, color = MlMuted, fontSize = 15.sp)
    }
}

/** Riga brano: copertina, titolo, artista, durata, ⬇ e menu. */
@Composable
private fun TrackRow(t: Music.Track, onClick: () -> Unit, onUseAsBeat: (Music.Track) -> Unit, onRemove: (() -> Unit)? = null) {
    val now = Music.current?.key == t.key
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (now) MlPanel2 else Color.Transparent)
            .clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(t.thumb, 52.dp, 6.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(t.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (now) MlCyan else Color.White)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (t.live) Text("● LIVE ", color = Color(0xFFF87171), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Text(listOfNotNull(t.artist.ifBlank { null }, t.durationSec.takeIf { it > 0 }?.let { Queue.fmtDur(it) }).joinToString(" · "),
                    color = MlMuted, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (t.yt != null && !t.live) DownloadButton(t)
        Box {
            TextButton(onClick = { menu = true }, modifier = Modifier.semantics { contentDescription = "Altro" }) { Text("⋮", fontSize = 18.sp, color = MlMuted) }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem(text = { Text("▶  Riproduci ora") }, onClick = { menu = false; onClick() })
                DropdownMenuItem(text = { Text("➕  Aggiungi alla coda") }, onClick = { menu = false; Music.enqueue(t) })
                DropdownMenuItem(text = { Text("🎶  Aggiungi a playlist") }, onClick = { menu = false; SearchState.addTo = t })
                DropdownMenuItem(text = { Text("🎤  Usa come base nello Studio") }, onClick = { menu = false; onUseAsBeat(t) })
                if (onRemove != null) DropdownMenuItem(text = { Text("✕  Togli dalla playlist") }, onClick = { menu = false; onRemove() })
            }
        }
    }
}

@Composable
private fun DownloadButton(t: Music.Track) {
    val job = Music.jobs.lastOrNull { it.track.key == t.key }
    val (icon, desc) = when (job?.status) {
        "downloading" -> "${(job.progress * 100).toInt()}%" to "Download in corso"
        "done" -> "✓" to "Scaricato"
        else -> "⬇" to "Scarica"
    }
    Box(
        Modifier.size(36.dp).clip(CircleShape).background(MlPanel2).border(1.dp, MlLine, CircleShape)
            .semantics { contentDescription = desc }
            .clickable(enabled = job?.status != "downloading" && job?.status != "done") { Music.download(t) },
        contentAlignment = Alignment.Center,
    ) { Text(icon, fontSize = if (icon.length > 2) 10.sp else 14.sp, color = if (job?.status == "done") Color(0xFF34D399) else Color.White) }
}

@Composable
private fun Cover(url: String?, size: Dp, corner: Dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(corner)).background(Brush.linearGradient(listOf(Color(0xFF312E81), Color(0xFF0E7490)))),
        contentAlignment = Alignment.Center) {
        if (url != null) AsyncImage(url, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Text("♪", fontSize = (size.value * 0.4f).sp, color = Color(0xFFE0E7FF))
    }
}

@Composable
private fun RoundIcon(icon: String, desc: String, size: Dp, bg: Color = Color.Transparent, tint: Color = Color.White, onClick: () -> Unit) {
    Box(
        Modifier.size(size).clip(CircleShape).background(bg).semantics { contentDescription = desc }.clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(icon, fontSize = (size.value * 0.42f).sp, color = tint) }
}

// --- Libreria -------------------------------------------------------------------------------

@Composable
private fun LibrarySection(onUseAsBeat: (Music.Track) -> Unit) {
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
    val groups = items.groupBy { it.folder }.toSortedMap(String.CASE_INSENSITIVE_ORDER)
    var open by remember { mutableStateOf(setOf<String>()) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            OutlinedTextField(filter, { filter = it }, Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(50),
                placeholder = { Text("Filtra per titolo o artista…") })
        }
        if (!Music.libraryAll && Build.VERSION.SDK_INT >= 29) item {
            OutlinedButton(onClick = { ask.launch(perm) }, modifier = Modifier.fillMaxWidth()) { Text("📱 Mostra anche la musica del telefono") }
        }
        if (groups.isEmpty()) item { Hint("📚", if (filter.isBlank()) "Nessun brano: scarica qualcosa con ⬇ dalla ricerca." else "Nessun brano trovato.") }
        groups.forEach { (folder, list) ->
            item(key = "f:$folder") {
                val isOpen = folder in open || filter.isNotBlank() || groups.size == 1
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MlPanel).border(1.dp, MlLine, RoundedCornerShape(12.dp))) {
                    Row(Modifier.fillMaxWidth().clickable { open = if (folder in open) open - folder else open + folder }.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("📁 $folder", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${list.size} brani · ${Queue.fmtBytes(list.sumOf { it.size })}", color = MlMuted, fontSize = 12.sp)
                        Spacer(Modifier.width(6.dp))
                        RoundIcon("▶", "Riproduci cartella", 32.dp, bg = MlPanel2) { Music.playList(list, 0) }
                    }
                    if (isOpen) list.forEachIndexed { i, t -> TrackRow(t, onClick = { Music.playList(list, i) }, onUseAsBeat = onUseAsBeat) }
                }
            }
        }
    }
}

// --- Download -------------------------------------------------------------------------------

@Composable
private fun DownloadsSection() {
    if (Music.jobs.isEmpty()) {
        Hint("⬇️", "Nessun download ancora. Cerca un brano e premi ⬇: finisce nella cartella Musica/MusicaLibera e nella Libreria.")
        return
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(Music.jobs.reversed()) { j ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MlPanel).border(1.dp, MlLine, RoundedCornerShape(12.dp)).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Cover(j.track.thumb, 44.dp, 6.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text((if (j.track.artist.isNotBlank()) j.track.artist + " — " else "") + j.track.title,
                        fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Box(Modifier.padding(top = 7.dp).fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)).background(MlPanel2)) {
                        Box(Modifier.fillMaxWidth(if (j.status == "downloading") j.progress else 1f).fillMaxHeight().background(MlGrad))
                    }
                    j.error?.let { Text(it, fontSize = 11.sp, color = Color(0xFFF87171), maxLines = 2) }
                }
                Spacer(Modifier.width(10.dp))
                when (j.status) {
                    "downloading" -> Text("${(j.progress * 100).toInt()}%", color = MlMuted, fontSize = 12.sp)
                    "done" -> Text("✓ fatto", color = Color(0xFF34D399), fontSize = 12.sp)
                    else -> Text("✗ errore", color = Color(0xFFF87171), fontSize = 12.sp)
                }
            }
        }
    }
}

// --- Mini player e "In riproduzione" ---------------------------------------------------------

/** Barra in basso, sopra le schede: brano attuale, play/pausa, avanzamento. Tocca per aprire. */
@Composable
fun MiniPlayer(onUseAsBeat: (Music.Track) -> Unit) {
    val t = Music.current ?: return
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp).clip(RoundedCornerShape(8.dp))
            .background(Color(0xFF2A2140)).clickable { Music.expanded = true }.semantics { contentDescription = "Apri il player" },
    ) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(t.thumb, 40.dp, 5.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(t.title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, modifier = Modifier.basicMarquee())
                Text(t.artist.ifBlank { "MusicaLibera" }, color = MlMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (Music.loading) CircularProgressIndicator(Modifier.size(22.dp), color = MlCyan, strokeWidth = 2.dp)
            else RoundIcon(if (Music.playing) "❚❚" else "▶", if (Music.playing) "Pausa" else "Play", 40.dp) { Music.toggle() }
            RoundIcon("🎤", "Usa come base", 40.dp) { onUseAsBeat(t) }
            RoundIcon("⏭", "Successivo", 40.dp) { Music.next(auto = false) }
        }
        val frac = if (Music.durationMs > 0) Music.positionMs.toFloat() / Music.durationMs else 0f
        Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp).height(2.dp).background(Color.White.copy(alpha = 0.2f))) {
            Box(Modifier.fillMaxWidth(frac.coerceIn(0f, 1f)).fillMaxHeight().background(Color.White))
        }
        Spacer(Modifier.height(2.dp))
    }
}

/** Schermata intera "In riproduzione": copertina grande, comandi, coda. */
@Composable
fun NowPlaying(onUseAsBeat: (Music.Track) -> Unit) {
    val t = Music.current ?: run { Music.expanded = false; return }
    BackHandler { Music.expanded = false }
    var dragging by remember { mutableStateOf<Float?>(null) }
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF4C2A85), Color(0xFF1A1330), Color(0xFF0E0F14))))
        .clickable(enabled = false) {}) {
        LazyColumn(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(), contentPadding = PaddingValues(horizontal = 22.dp, vertical = 8.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RoundIcon("⌄", "Chiudi il player", 44.dp) { Music.expanded = false }
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("IN RIPRODUZIONE", fontSize = 11.sp, letterSpacing = 1.5.sp, color = MlMuted)
                        Text(if (t.yt != null) "da YouTube" else "dalla libreria", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(Modifier.width(44.dp))
                }
                Spacer(Modifier.height(18.dp))
                Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(10.dp))
                    .background(Brush.linearGradient(listOf(Color(0xFF312E81), Color(0xFF0E7490)))), contentAlignment = Alignment.Center) {
                    val big = t.bigThumb
                    if (big != null) AsyncImage(big, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    else Text("♪", fontSize = 120.sp, color = Color(0xFFE0E7FF))
                }
                Spacer(Modifier.height(22.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(t.title, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.basicMarquee())
                        Text(t.artist.ifBlank { "MusicaLibera" }, color = MlMuted, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (t.yt != null && !t.live) DownloadButton(t)
                }
                Spacer(Modifier.height(10.dp))
                val dur = Music.durationMs.coerceAtLeast(1)
                val pos = dragging ?: (Music.positionMs.toFloat() / dur).coerceIn(0f, 1f)
                Slider(pos, { dragging = it }, onValueChangeFinished = { dragging?.let { Music.seekTo((it * dur).toLong()) }; dragging = null },
                    colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White, inactiveTrackColor = Color.White.copy(alpha = 0.25f)))
                Row {
                    Text(Queue.fmtDur((pos * dur / 1000).toLong()), fontSize = 11.sp, color = MlMuted, modifier = Modifier.weight(1f))
                    Text(if (Music.durationMs > 0) Queue.fmtDur(Music.durationMs / 1000) else "--:--", fontSize = 11.sp, color = MlMuted)
                }
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    RoundIcon("🔀", "Casuale", 46.dp, bg = if (Music.shuffle) MlCyan.copy(alpha = 0.25f) else Color.Transparent) {
                        Music.shuffle = !Music.shuffle
                        app.bada.rapstudio.Studio.toast(if (Music.shuffle) "Riproduzione casuale: accesa" else "Riproduzione casuale: spenta")
                    }
                    RoundIcon("⏮", "Precedente", 54.dp) { Music.prev() }
                    Box(Modifier.size(72.dp).clip(CircleShape).background(Color.White)
                        .semantics { contentDescription = if (Music.playing) "Pausa" else "Play" }.clickable { Music.toggle() },
                        contentAlignment = Alignment.Center) {
                        if (Music.loading) CircularProgressIndicator(Modifier.size(30.dp), color = Color.Black, strokeWidth = 3.dp)
                        else Text(if (Music.playing) "❚❚" else "▶", fontSize = 28.sp, color = Color.Black)
                    }
                    RoundIcon("⏭", "Successivo", 54.dp) { Music.next(auto = false) }
                    RoundIcon(if (Music.repeat == Queue.REPEAT_ONE) "🔂" else "🔁", "Ripeti", 46.dp,
                        bg = if (Music.repeat != Queue.REPEAT_OFF) MlCyan.copy(alpha = 0.25f) else Color.Transparent) {
                        Music.cycleRepeat()
                        app.bada.rapstudio.Studio.toast(listOf("Ripeti: spento", "Ripeti: brano", "Ripeti: tutto")[Music.repeat])
                    }
                }
                Spacer(Modifier.height(16.dp))
                Button(onClick = { onUseAsBeat(t) }, modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White.copy(alpha = 0.12f), contentColor = Color.White)) {
                    Text("🎤  Usa come base nello Studio")
                }
                Button(onClick = { SearchState.addTo = t }, modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White.copy(alpha = 0.12f), contentColor = Color.White)) {
                    Text("🎶  Aggiungi a playlist")
                }
                Spacer(Modifier.height(20.dp))
                Text("In coda", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
            }
            itemsIndexed(Music.queue, key = { i, q -> "$i:${q.key}" }) { i, q ->
                val now = i == Music.index
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { Music.playIndex(i) }.padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Cover(q.thumb, 42.dp, 4.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(q.title, color = if (now) MlCyan else Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(q.artist, color = MlMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (!now) TextButton(onClick = { Music.removeFromQueue(i) }) { Text("✕", color = MlMuted) }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}
