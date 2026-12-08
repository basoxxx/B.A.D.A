package app.bada.rapstudio.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.rounded.*
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bada.rapstudio.Studio
import app.bada.rapstudio.data.Take
import app.bada.rapstudio.audio.KeyDetect
import app.bada.rapstudio.audio.Param
import app.bada.rapstudio.audio.Style
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

@Composable
fun TakesScreen(launch: (Intent) -> Unit) {
    val s = Studio
    var open by remember { mutableStateOf<String?>(null) }
    var rename by remember { mutableStateOf<Take?>(null) }
    var delete by remember { mutableStateOf<Take?>(null) }
    // voce già registrata altrove (a cappella): passa negli effetti come una take
    val pickVocal = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) s.importVocal(uri)
    }
    val roots = s.takes.filter { it.parentId == null }
    if (roots.isEmpty()) {
        Column(Modifier.padding(24.dp)) {
            Text("Nessuna registrazione.", style = MaterialTheme.typography.titleMedium)
            Text("Premi il pulsante rosso nello Studio per registrare sopra la base.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton(onClick = { pickVocal.launch("audio/*") }, modifier = Modifier.padding(top = 12.dp)) { Text("Importa una voce registrata") }
        }
        return
    }
    LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            OutlinedButton(onClick = { pickVocal.launch("audio/*") }) {
                Ico(androidx.compose.material.icons.Icons.Rounded.FileUpload, null, 18.dp); Spacer(Modifier.width(6.dp)); Text("Importa una voce registrata")
            }
        }
        items(roots, key = { it.id }) { t ->
            val expanded = open == t.id
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            ) {
                Column(Modifier.padding(12.dp)) {
                    // si apre/chiude toccando il titolo, non i comandi dentro il dettaglio
                    Row(Modifier.clickable { open = if (expanded) null else t.id }, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(t.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                formatTime(t.seconds) + s.layersOf(t).size.let { if (it > 0) " · ${it + 1} voci" else "" } + " · " + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(t.createdAt)),
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        // Play immediato come in Voloco: base e voce dal motore, nessun mix da aspettare
                        val on = (s.reviewTake?.id == t.id && s.playing) || s.previewing == t.id
                        TextButton(onClick = {
                            when {
                                s.previewing == t.id -> s.stopPreview()
                                s.reviewTake?.id == t.id -> s.togglePlay()
                                else -> s.review(t)
                            }
                        }) {
                            Ico(if (on) androidx.compose.material.icons.Icons.Rounded.PauseCircle else androidx.compose.material.icons.Icons.Rounded.PlayCircle,
                                if (on) "Pausa" else "Ascolta", 34.dp)
                        }
                    }
                    if (expanded) TakeDetail(t, launch, onRename = { rename = t }, onDelete = { delete = t })
                }
            }
        }
    }
    rename?.let { t ->
        var name by remember(t.id) { mutableStateOf(t.name) }
        AlertDialog(
            onDismissRequest = { rename = null },
            title = { Text("Rinomina") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = { TextButton(onClick = { s.updateTake(t.copy(name = name.trim().ifBlank { t.name })); rename = null }) { Text("Salva") } },
            dismissButton = { TextButton(onClick = { rename = null }) { Text("Annulla") } },
        )
    }
    delete?.let { t ->
        AlertDialog(
            onDismissRequest = { delete = null },
            title = { Text("Eliminare la registrazione?") },
            text = { Text(t.name) },
            confirmButton = { TextButton(onClick = { s.deleteTake(t); delete = null }) { Text("Elimina") } },
            dismissButton = { TextButton(onClick = { delete = null }) { Text("Annulla") } },
        )
    }
}

@Composable
private fun TakeDetail(t: Take, launch: (Intent) -> Unit, onRename: () -> Unit, onDelete: () -> Unit) {
    val s = Studio
    var beatGain by remember(t.id) { mutableStateOf(t.beatGain) }
    var voiceGain by remember(t.id) { mutableStateOf(t.voiceGain) }
    var syncMs by remember(t.id) { mutableStateOf(0f) }
    val beat = s.lib.beat(t.beatId)
    Column(Modifier.padding(top = 8.dp)) {
        Text(beat?.let { "Base: ${it.title}" } ?: "A cappella", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Base", Modifier.width(70.dp), fontSize = 14.sp)
            Slider(beatGain, { beatGain = it }, valueRange = 0f..1.5f, modifier = Modifier.weight(1f),
                onValueChangeFinished = { s.updateTake(t.copy(beatGain = beatGain)) })
            Text("${(beatGain * 100).roundToInt()}%", Modifier.width(48.dp), fontSize = 13.sp)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Voce", Modifier.width(70.dp), fontSize = 14.sp)
            Slider(voiceGain, { voiceGain = it }, valueRange = 0f..2f, modifier = Modifier.weight(1f),
                onValueChangeFinished = { s.updateTake(t.copy(voiceGain = voiceGain)) })
            Text("${(voiceGain * 100).roundToInt()}%", Modifier.width(48.dp), fontSize = 13.sp)
        }
        if (beat != null) {
            // Se la voce sembra in ritardo o in anticipo sulla base si sposta qui, al millisecondo.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Sync", Modifier.width(70.dp), fontSize = 14.sp)
                Slider(syncMs, { syncMs = it }, valueRange = -150f..150f, modifier = Modifier.weight(1f),
                    onValueChangeFinished = {
                        s.updateTake(t.copy(latency = t.latency + (syncMs * t.rate / 1000).roundToInt()))
                        syncMs = 0f
                    })
                Text("%+.0f ms".format(syncMs), Modifier.width(56.dp), fontSize = 13.sp)
            }
        }
        if (s.canRestyle(t)) RestylePanel(t)
        LayersPanel(t)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
            Button(onClick = { s.exportAndShare(t, launch) }) { Text("Esporta e condividi") }
            OutlinedButton(onClick = onRename) { Text("Rinomina") }
        }
        TextButton(onClick = onDelete) { Text("Elimina", color = Hot) }
        if (beat != null && !beat.source.verified) {
            Text("La base non ha una licenza verificata: va bene per te e per gli amici, per pubblicare serve la licenza del produttore.",
                fontSize = 12.sp, color = Warn)
        }
    }
}

/** Layer: le altre voci registrate sopra questa take (doppie, adlib, armonie). */
@Composable
private fun LayersPanel(t: Take) {
    val s = Studio
    val layers = s.layersOf(t)
    Text(if (layers.isEmpty()) "Una voce. Per aggiungere doppie o adlib: Play, poi \"Aggiungi voce\" nello Studio."
        else "Voci sopra questa take: ${layers.size}", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
    layers.forEach { l ->
        var gain by remember(l.id) { mutableStateOf(l.voiceGain) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { if (s.reviewTake?.id == l.id) s.togglePlay() else s.review(l) }) {
                Ico(if (s.reviewTake?.id == l.id && s.playing) androidx.compose.material.icons.Icons.Rounded.Pause else androidx.compose.material.icons.Icons.Rounded.PlayArrow,
                    "Ascolta ${l.name}", 22.dp)
            }
            Column(Modifier.weight(1f)) {
                Text(l.name.substringAfterLast(" – "), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Slider(gain, { gain = it }, valueRange = 0f..2f, onValueChangeFinished = { s.updateTake(l.copy(voiceGain = gain)) }, modifier = Modifier.height(28.dp))
            }
            IconButton(onClick = { s.deleteTake(l) }) { Ico(androidx.compose.material.icons.Icons.Rounded.DeleteOutline, "Elimina ${l.name}", 20.dp) }
        }
    }
}

/** Stile e tonalità cambiabili dopo: si rielabora la voce pulita salvata durante la registrazione. */
@Composable
private fun RestylePanel(t: Take) {
    val s = Studio
    var keyDialog by remember { mutableStateOf(false) }
    Text("Stile voce: " + (if (t.fx == null) "come registrato" + (t.fxName?.let { " ($it)" } ?: "") else t.fxName ?: "personalizzato"),
        fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 4.dp)) {
        item { FilterChip(selected = t.fx == null, onClick = { s.restyleTake(t, null) }, label = { Text("Originale") }) }
        items(s.allStyles) { st ->
            FilterChip(selected = t.fx != null && t.fxName == st.name, onClick = { s.restyleTake(t, st) }, label = { Text(st.name) }, leadingIcon = { Ico(AppIcons.voiceStyle(st.id), null, 18.dp) })
        }
    }
    val p = (t.fx ?: t.recParams)!!
    val k = p[Param.KEY].toInt().coerceIn(0, 11)
    val m = p[Param.MODE].toInt()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Tonalità autotune: " + if (m == 2) "tutte le note" else "${KeyDetect.NOTE_NAMES[k]} ${if (m == 1) "minore" else "maggiore"}",
            fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        TextButton(onClick = { keyDialog = true }) { Text("Cambia") }
    }
    if (keyDialog) KeyDialog(key = k, mode = m, auto = null, onAuto = {}, onPick = { nk, nm -> s.retuneTake(t, nk, nm) }, onDismiss = { keyDialog = false })
}
