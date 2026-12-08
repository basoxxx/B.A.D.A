package app.bada.rapstudio.ui

import androidx.compose.material.icons.rounded.*
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bada.rapstudio.Studio
import app.bada.rapstudio.audio.KeyDetect
import app.bada.rapstudio.data.Beat
import app.bada.rapstudio.net.YouTube
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun BeatsScreen(onChosen: () -> Unit, onOpenSite: (Site) -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(if (Studio.beats.isEmpty()) 0 else 1) }
    Column(Modifier.fillMaxSize()) {
        PrimaryScrollableTabRow(selectedTabIndex = tab, edgePadding = 8.dp) {
            listOf("Crea", "Le mie", "YouTube", "Siti gratis", "Importa").forEachIndexed { i, t ->
                Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t, maxLines = 1) })
            }
        }
        when (tab) {
            0 -> CreateBeat(onChosen)
            1 -> MyBeats(onChosen)
            2 -> YouTubeSearch()
            3 -> FreeSites(onOpenSite)
            else -> ImportTab()
        }
    }
}

@Composable
private fun MyBeats(onChosen: () -> Unit) {
    val s = Studio
    var confirmDelete by remember { mutableStateOf<Beat?>(null) }
    if (s.beats.isEmpty()) {
        Column(Modifier.padding(24.dp)) {
            Text("Ancora nessuna base.", style = MaterialTheme.typography.titleMedium)
            Text("Cercane una su YouTube, scaricala da un sito gratuito o importa un file.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    LazyColumn(contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(s.beats, key = { it.id }) { b ->
            val selected = s.beat?.id == b.id
            Card(
                Modifier.fillMaxWidth().clickable { s.selectBeat(b); onChosen() },
                colors = CardDefaults.cardColors(containerColor = if (selected) Accent.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceContainer),
            ) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(b.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SourceBadge(b.source)
                            val extra = listOfNotNull(
                                b.artist.takeIf { it.isNotBlank() },
                                b.durationSec.takeIf { it > 0 }?.let { formatTime(it) },
                                b.key.takeIf { it >= 0 }?.let { KeyDetect.NOTE_NAMES[it] + if (b.minor) "m" else "" },
                            ).joinToString(" · ")
                            Text("  $extra", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    TextButton(onClick = { if (s.previewing == b.id) s.stopPreview() else s.previewBeat(b) }) {
                        Ico(if (s.previewing == b.id) androidx.compose.material.icons.Icons.Rounded.Stop else androidx.compose.material.icons.Icons.Rounded.PlayArrow, if (s.previewing == b.id) "Stop" else "Ascolta")
                    }
                    TextButton(onClick = { confirmDelete = b }) { Ico(androidx.compose.material.icons.Icons.Rounded.Close, "Elimina") }
                }
            }
        }
        item {
            Text(
                "Verde = fonte con licenza gratuita verificata. Giallo = da controllare: per pubblicare la canzone serve la licenza del produttore.",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(8.dp),
            )
        }
    }
    confirmDelete?.let { b ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Eliminare la base?") },
            text = { Text(b.title) },
            confirmButton = { TextButton(onClick = { s.deleteBeat(b); confirmDelete = null }) { Text("Elimina") } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Annulla") } },
        )
    }
}

private val QUICK = listOf(
    "free trap beat", "NCS trap", "type beat no copyright", "drill beat free", "boom bap instrumental",
    "melodic trap beat free", "reggaeton beat free", "rap italiano base libera",
)

@Composable
private fun YouTubeSearch() {
    val s = Studio
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<List<YouTube.Result>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun search(q: String) {
        if (q.isBlank()) return
        val link = YouTube.extractLink(q)
        if (link != null) { s.importYouTube(link, null); return }
        query = q; loading = true; error = null
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { YouTube.search(q) } }
            loading = false
            r.onSuccess { results = it }.onFailure { error = "Ricerca non riuscita: ${it.message}" }
        }
    }

    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = query, onValueChange = { query = it },
            label = { Text("Cerca una base o incolla un link") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { search(query) }),
            modifier = Modifier.fillMaxWidth().padding(12.dp),
        )
        LazyRow(contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(QUICK) { q -> AssistChip(onClick = { search(q) }, label = { Text(q) }) }
        }
        if (loading) Row(Modifier.padding(24.dp)) { CircularProgressIndicator() }
        error?.let { Text(it, color = Hot, modifier = Modifier.padding(16.dp)) }
        LazyColumn(contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(results, key = { it.url }) { r ->
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                    Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Thumb(r.thumbnail, Modifier.width(96.dp).height(54.dp).clip(RoundedCornerShape(6.dp)))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(r.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
                            Text(
                                listOf(r.channel, if (r.durationSec > 0) formatTime(r.durationSec.toDouble()) else "").filter { it.isNotBlank() }.joinToString(" · "),
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            TextButton(onClick = {
                                if (s.previewing == r.url) s.stopPreview() else s.previewUrl(r.url) { YouTube.previewUrl(r.url) }
                            }) { Ico(if (s.previewing == r.url) androidx.compose.material.icons.Icons.Rounded.Stop else androidx.compose.material.icons.Icons.Rounded.PlayArrow, if (s.previewing == r.url) "Stop" else "Ascolta") }
                            TextButton(onClick = { s.importYouTube(r.url, null) }) { Text("Usa") }
                        }
                    }
                }
            }
            if (results.isNotEmpty()) item {
                Text(
                    "L'audio viene scaricato con NewPipeExtractor solo per uso personale. Per pubblicare compra o scarica la licenza dal produttore (link nella descrizione del video).",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(8.dp),
                )
            }
        }
    }
}

data class Site(val name: String, val url: String, val note: String)

val SITES = listOf(
    Site("NCS – NoCopyrightSounds", "https://ncs.io/music-search?q=&genre=31", "Uso libero con credito. Tocca il pulsante di download della traccia."),
    Site("Pixabay Music", "https://pixabay.com/music/search/trap/", "Royalty-free, si può anche pubblicare."),
    Site("Free Music Archive", "https://freemusicarchive.org/genre/Hip-Hop/", "Creative Commons: controlla attribuzione e uso commerciale."),
    Site("ccMixter", "https://ccmixter.org/view/media/samples/instrumentals", "Strumentali Creative Commons, di solito con attribuzione."),
    Site("Looperman", "https://www.looperman.com/loops?keys=trap", "Loop gratuiti da usare nelle tue basi (serve un account gratuito)."),
)

@Composable
private fun FreeSites(onOpenSite: (Site) -> Unit) {
    LazyColumn(contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text("Apri un sito, scegli una traccia e premi il suo pulsante di download: la base finisce da sola in \"Le mie\".",
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(4.dp))
        }
        items(SITES) { site ->
            Card(Modifier.fillMaxWidth().clickable { onOpenSite(site) }, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                Column(Modifier.padding(14.dp)) {
                    Text(site.name, style = MaterialTheme.typography.titleSmall)
                    Text(site.note, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun ImportTab() {
    val s = Studio
    var link by rememberSaveable { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? -> uri?.let { s.importFile(it) } }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Da un file sul telefono", style = MaterialTheme.typography.titleSmall)
        Button(onClick = { picker.launch(arrayOf("audio/*", "video/mp4", "application/ogg")) }) { Text("Scegli file audio") }
        Spacer(Modifier.height(8.dp))
        Text("Da un link", style = MaterialTheme.typography.titleSmall)
        OutlinedTextField(
            value = link, onValueChange = { link = it }, singleLine = true,
            label = { Text("Link YouTube o link diretto a mp3/wav") }, modifier = Modifier.fillMaxWidth(),
        )
        OutlinedButton(onClick = { s.importLink(link); link = "" }, enabled = link.isNotBlank()) { Text("Importa") }
        Spacer(Modifier.height(8.dp))
        Text("Da un'altra app", style = MaterialTheme.typography.titleSmall)
        Text("Da YouTube, dal browser, da WhatsApp o Telegram tocca Condividi e scegli Rap Studio: link e file audio vengono importati da soli.",
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
