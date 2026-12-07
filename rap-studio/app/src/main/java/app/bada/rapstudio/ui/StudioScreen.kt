package app.bada.rapstudio.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bada.rapstudio.Studio
import app.bada.rapstudio.audio.KeyDetect
import app.bada.rapstudio.audio.Param
import kotlin.math.roundToInt

@Composable
fun StudioScreen(onPickBeat: () -> Unit) {
    val s = Studio
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        s.engineError?.let {
            Card(colors = CardDefaults.cardColors(containerColor = Hot.copy(alpha = 0.15f))) {
                Column(Modifier.padding(12.dp)) {
                    Text(it, color = Hot)
                    TextButton(onClick = { s.startEngine() }) { Text("Riprova") }
                }
            }
        }
        BeatCard(onPickBeat)
        RecordPanel()
        Presets()
        Section("Autotune", initiallyOpen = true) { AutotuneControls() }
        Section("Voce: EQ, compressore, riverbero") { VoiceControls() }
        Section("Mix e ascolto") { MixControls() }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun BeatCard(onPickBeat: () -> Unit) {
    val s = Studio
    val b = s.beat
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(16.dp)) {
            if (b == null) {
                Text("Nessuna base scelta", style = MaterialTheme.typography.titleMedium)
                Text("Puoi anche registrare a cappella.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = onPickBeat) { Text("Scegli una base") }
                return@Column
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(b.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SourceBadge(b.source)
                        if (b.artist.isNotBlank()) Text("  ${b.artist}", color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                TextButton(onClick = onPickBeat) { Text("Cambia") }
            }
            val loading = s.beatLoading
            if (loading != null) {
                Spacer(Modifier.height(8.dp))
                Text("Preparo la base…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                LinearProgressIndicator(progress = { loading }, Modifier.fillMaxWidth())
                return@Column
            }
            val rate = s.engineRate.coerceAtLeast(1)
            val frac = if (s.beatFrames > 0) s.beatPos.toFloat() / s.beatFrames else 0f
            Slider(value = frac, onValueChange = { s.seek(it) }, enabled = !s.recording)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(formatTime(s.beatPos.toDouble() / rate) + " / " + formatTime(s.beatFrames.toDouble() / rate), color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { s.seek(0f) }, enabled = !s.recording) { Text("⏮ Inizio") }
                TextButton(onClick = { s.togglePlay() }, enabled = !s.recording) { Text(if (s.playing) "⏸ Pausa" else "▶ Play") }
            }
            if (b.key >= 0) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Tonalità stimata: ${KeyDetect.NOTE_NAMES[b.key]} ${if (b.minor) "minore" else "maggiore"}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { s.useBeatKey() }) { Text("Usa per autotune") }
                }
            }
        }
    }
}

@Composable
fun SourceBadge(source: app.bada.rapstudio.data.Source) {
    val c = if (source.verified) Ok else Warn
    Text(
        source.label, fontSize = 11.sp, color = c, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.border(1.dp, c, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
    )
}

@Composable
private fun RecordPanel() {
    val s = Studio
    val bg by animateColorAsState(if (s.recording) Hot else Color(0xFF3A2F4D), label = "rec")
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(84.dp).clip(CircleShape).background(bg)
                    .clickable(enabled = s.engineRate > 0) { if (s.recording) s.stopRecording() else s.startRecording() },
                contentAlignment = Alignment.Center,
            ) {
                if (s.recording) Box(Modifier.size(26.dp).clip(RoundedCornerShape(4.dp)).background(Color.White))
                else Box(Modifier.size(30.dp).clip(CircleShape).background(Hot.copy(alpha = 0.9f)).border(3.dp, Color.White, CircleShape))
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                val rate = s.engineRate.coerceAtLeast(1)
                Text(
                    if (s.recording) "REC  " + formatTime(s.recFrames.toDouble() / rate) else "Pronto a registrare",
                    style = MaterialTheme.typography.titleMedium,
                    color = if (s.recording) Hot else MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(6.dp))
                // livello del microfono
                val lvl = (s.level * 1.4f).coerceIn(0f, 1f)
                Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(Color(0xFF2A2338))) {
                    Box(Modifier.fillMaxWidth(lvl).height(8.dp).background(if (lvl > 0.9f) Hot else Ok))
                }
                Spacer(Modifier.height(6.dp))
                val note = KeyDetect.noteName(s.pitchHz)
                val corr = s.correction
                Text(
                    "Nota: $note" + if (s.pitchHz > 0 && s.params[Param.AUTOTUNE_ON] > 0.5f) "   correzione ${"%+.1f".format(corr)} st" else "",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp,
                )
                if (s.outputName.isNotBlank()) Text("Uscita: ${s.outputName} (mono)", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun Presets() {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("Trap", "Melodico", "Naturale", "Rap secco").forEach { p ->
            AssistChip(onClick = { Studio.applyPreset(p) }, label = { Text(p) })
        }
    }
}

@Composable
private fun Section(title: String, initiallyOpen: Boolean = false, content: @Composable () -> Unit) {
    var open by remember { mutableStateOf(initiallyOpen) }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column {
            Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Text(if (open) "▲" else "▼", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (open) Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) { content() }
        }
    }
}

@Composable
private fun ParamSlider(label: String, id: Int, range: ClosedFloatingPointRange<Float>, format: (Float) -> String) {
    val v = Studio.params[id]
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(110.dp), fontSize = 14.sp)
        Slider(value = v, onValueChange = { Studio.setParam(id, it) }, valueRange = range, modifier = Modifier.weight(1f))
        Text(format(v), Modifier.width(56.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private val pct: (Float) -> String = { "${(it * 100).roundToInt()}%" }
private val db: (Float) -> String = { "%+.0f dB".format(it) }

@Composable
private fun AutotuneControls() {
    val s = Studio
    val on = s.params[Param.AUTOTUNE_ON] > 0.5f
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Attivo", Modifier.weight(1f))
        Switch(checked = on, onCheckedChange = { s.setParam(Param.AUTOTUNE_ON, if (it) 1f else 0f) })
    }
    Text("Tonalità", fontSize = 14.sp)
    val key = s.params[Param.KEY].toInt()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (row in 0 until 2) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (k in row * 6 until row * 6 + 6) {
                    FilterChip(selected = key == k, onClick = { s.setParam(Param.KEY, k.toFloat()) },
                        label = { Text(KeyDetect.NOTE_NAMES[k], fontSize = 12.sp) }, modifier = Modifier.weight(1f))
                }
            }
        }
    }
    val mode = s.params[Param.MODE].toInt()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("Maggiore", "Minore", "Cromatica").forEachIndexed { i, name ->
            FilterChip(selected = mode == i, onClick = { s.setParam(Param.MODE, i.toFloat()) }, label = { Text(name) })
        }
    }
    ParamSlider("Velocità", Param.SPEED, 0f..1f) { if (it > 0.9f) "robot" else pct(it) }
    ParamSlider("Intensità", Param.AMOUNT, 0f..1f, pct)
}

@Composable
private fun VoiceControls() {
    ParamSlider("Guadagno mic", Param.INPUT_GAIN, -12f..18f, db)
    ParamSlider("Bassi", Param.EQ_LOW, -12f..12f, db)
    ParamSlider("Medi (presenza)", Param.EQ_MID, -12f..12f, db)
    ParamSlider("Alti (aria)", Param.EQ_HIGH, -12f..12f, db)
    ParamSlider("Compressore", Param.COMP, 0f..1f, pct)
    ParamSlider("Riverbero", Param.REVERB, 0f..1f, pct)
}

@Composable
private fun MixControls() {
    val s = Studio
    ParamSlider("Volume base", Param.BEAT_GAIN, 0f..1.5f, pct)
    ParamSlider("Voce in cassa", Param.VOICE_GAIN, 0f..1.5f, pct)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Ascoltati in diretta")
            Text("Se il microfono è vicino alla cassa può fischiare: allontanalo o abbassa la voce.",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = s.params[Param.MONITOR] > 0.5f, onCheckedChange = { s.setParam(Param.MONITOR, if (it) 1f else 0f) })
    }
}
