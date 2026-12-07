package app.bada.rapstudio.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.Brush
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bada.rapstudio.Studio
import app.bada.rapstudio.audio.KeyDetect
import app.bada.rapstudio.audio.Param
import app.bada.rapstudio.audio.Style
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
        if (s.showGuide) Guide()
        BeatCard(onPickBeat)
        RecordPanel()
        LyricsCard()
        QuickControls()
        Section("Avanzate: autotune") { AutotuneControls() }
        Section("Avanzate: voce ed EQ") { VoiceControls() }
        Section("Avanzate: effetti") { EffectControls() }
        Section("Ascolto in cassa") { MonitorControls() }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun Guide() {
    Card(colors = CardDefaults.cardColors(containerColor = Accent.copy(alpha = 0.12f))) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Come si usa", style = MaterialTheme.typography.titleMedium)
            Text("1. Collega l'adattatore: microfono nel rosa, cassa nel verde.")
            Text("2. Scegli una base: tonalità e tempo li capisce l'app.")
            Text("3. Premi \"Regola mic\" e rappa forte per 4 secondi.")
            Text("4. Scegli uno stile voce e premi il pulsante rosso.")
            Text("5. In Canzoni puoi cambiare stile anche dopo, poi Esporta e condividi.")
            TextButton(onClick = { Studio.hideGuide() }) { Text("Ho capito") }
        }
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
                        val info = listOfNotNull(
                            b.artist.takeIf { it.isNotBlank() },
                            b.bpm.takeIf { it > 0 }?.let { "${it.roundToInt()} BPM" },
                            b.key.takeIf { it >= 0 }?.let { KeyDetect.NOTE_NAMES[it] + if (b.minor) " min" else " mag" },
                        ).joinToString(" · ")
                        Text("  $info", color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
                    }
                }
                TextButton(onClick = onPickBeat, enabled = !s.recording) { Text("Cambia") }
            }
            val loading = s.beatLoading
            if (loading != null) {
                Spacer(Modifier.height(8.dp))
                Text("Preparo la base (tonalità e tempo)…", color = MaterialTheme.colorScheme.onSurfaceVariant)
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

/**
 * Palco di registrazione: nota cantata in grande, carosello degli effetti voce a bolle
 * e grande pulsante rosso al centro. Tutto quello che serve mentre rappi, senza scorrere.
 */
@Composable
private fun RecordPanel() {
    val s = Studio
    val bg by animateColorAsState(if (s.recording) Hot else Color(0xFF3A2F4D), label = "rec")
    val rate = s.engineRate.coerceAtLeast(1)
    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF1C1527))) {
        Column(
            Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Accent.copy(alpha = 0.18f), Color.Transparent)))
                .padding(vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // nota cantata, enorme
            val on = s.params[Param.AUTOTUNE_ON] > 0.5f
            val note = if (s.pitchHz > 0f) KeyDetect.noteName(s.pitchHz) else "–"
            Text(note, fontSize = 48.sp, fontWeight = FontWeight.Bold, color = if (s.pitchHz > 0f) Color.White else Color.White.copy(alpha = 0.3f))
            NoteDisplay()
            Spacer(Modifier.height(8.dp))
            Box(Modifier.padding(horizontal = 24.dp)) { LevelMeter(s.level) }
            Spacer(Modifier.height(14.dp))
            // carosello effetti voce
            LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(horizontal = 16.dp)) {
                items(Style.ALL) { st ->
                    val sel = s.styleId == st.id
                    Column(Modifier.width(76.dp).clickable { s.applyStyle(st) }, horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            Modifier.size(62.dp).clip(CircleShape)
                                .background(if (sel) Accent.copy(alpha = 0.35f) else Color.White.copy(alpha = 0.07f))
                                .border(if (sel) 3.dp else 1.dp, if (sel) Accent else Color.White.copy(alpha = 0.15f), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) { Text(st.emoji, fontSize = 26.sp) }
                        Text(st.name, fontSize = 11.sp, maxLines = 2, lineHeight = 13.sp, textAlign = TextAlign.Center,
                            color = if (sel) Accent else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
            if (!on) Text("Autotune spento", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else if (s.styleId == null) Text("Effetto regolato a mano", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(16.dp))
            // grande pulsante di registrazione
            Box(
                Modifier.size(104.dp).clip(CircleShape).background(bg).border(4.dp, Color.White.copy(alpha = 0.85f), CircleShape).testTag("rec")
                    .semantics { contentDescription = if (s.recording) "Ferma registrazione" else "Registra" }
                    .clickable(enabled = s.engineRate > 0) { if (s.recording) s.stopRecording() else s.startRecording() },
                contentAlignment = Alignment.Center,
            ) {
                if (s.recording) Box(Modifier.size(32.dp).clip(RoundedCornerShape(6.dp)).background(Color.White))
                else Box(Modifier.size(40.dp).clip(CircleShape).background(Hot))
            }
            Spacer(Modifier.height(8.dp))
            Text(
                if (s.recording) "REC  " + formatTime(s.recFrames.toDouble() / rate) else "Pronto a registrare",
                style = MaterialTheme.typography.titleMedium,
                color = if (s.recording) Hot else MaterialTheme.colorScheme.onSurface,
            )
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                val left = s.micCheckLeft
                if (left != null) {
                    Text("Rappa forte ora… ${left.roundToInt().coerceAtLeast(1)}", color = Warn, modifier = Modifier.weight(1f))
                } else {
                    Text(
                        if (s.outputName.isNotBlank()) "Uscita: ${s.outputName} (mono)" else "",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, modifier = Modifier.weight(1f),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    TextButton(onClick = { s.startMicCheck() }, enabled = !s.recording) { Text("🎚 Regola mic") }
                }
            }
        }
    }
}

/** Blocco testi: si scrive qui, e mentre registri il testo diventa grande per leggerlo rappando. */
@Composable
private fun LyricsCard() {
    val s = Studio
    LaunchedEffect(s.beat?.id) { s.loadLyrics() }
    var open by rememberSaveable { mutableStateOf(false) }
    val show = open || s.recording && s.lyrics.isNotBlank()
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(Modifier.fillMaxWidth().clickable { open = !open }, verticalAlignment = Alignment.CenterVertically) {
                Text("📝 Testo", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                val lines = s.lyrics.lines().count { it.isNotBlank() }
                if (!show) Text(if (lines == 0) "scrivi le tue barre" else "$lines righe", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(if (show) "  ▲" else "  ▼", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!show) return@Column
            if (s.recording) {
                Text(s.lyrics, fontSize = 22.sp, lineHeight = 30.sp, modifier = Modifier.padding(vertical = 8.dp))
            } else {
                OutlinedTextField(
                    s.lyrics, { s.updateLyrics(it) },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    placeholder = { Text("Strofa 1…\nRitornello…") },
                    minLines = 4, maxLines = 14,
                )
                Text("Il testo resta salvato con questa base. Mentre registri si vede in grande.",
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun LevelMeter(level: Float) {
    // scala in dB: -48..0 dBFS, verde fino a -12, giallo fino a -3, rosso oltre
    val db = 20 * kotlin.math.log10(level.coerceAtLeast(1e-4f))
    val frac = ((db + 48f) / 48f).coerceIn(0f, 1f)
    val color = when { db > -3f -> Hot; db > -12f -> Warn; else -> Ok }
    Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(Color(0xFF2A2338))) {
        Box(Modifier.fillMaxWidth(frac).height(8.dp).background(color))
    }
}

@Composable
private fun NoteDisplay() {
    val s = Studio
    val on = s.params[Param.AUTOTUNE_ON] > 0.5f
    val sung = KeyDetect.noteName(s.pitchHz)
    val text = when {
        s.pitchHz <= 0f -> if (on) "Autotune in ${keyLabel()}" else "Autotune spento"
        !on -> "Nota: $sung"
        else -> {
            val c = s.correction
            val arrow = when { c > 0.15f -> "↑"; c < -0.15f -> "↓"; else -> "✓" }
            "Nota: $sung  $arrow ${"%+.1f".format(c)}"
        }
    }
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
}

private fun keyLabel(): String {
    val k = Studio.params[Param.KEY].toInt().coerceIn(0, 11)
    return when (Studio.params[Param.MODE].toInt()) {
        1 -> "${KeyDetect.NOTE_NAMES[k]} minore"
        2 -> "cromatica"
        else -> "${KeyDetect.NOTE_NAMES[k]} maggiore"
    }
}

@Composable
private fun StylePicker() {
    val s = Studio
    Column {
        Text("Stile voce", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(6.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(end = 8.dp)) {
            items(Style.ALL) { st ->
                val selected = s.styleId == st.id
                Card(
                    Modifier.width(150.dp).clickable { s.applyStyle(st) },
                    colors = CardDefaults.cardColors(containerColor = if (selected) Accent.copy(alpha = 0.25f) else MaterialTheme.colorScheme.surfaceContainer),
                    border = if (selected) androidx.compose.foundation.BorderStroke(1.5.dp, Accent) else null,
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(st.emoji, fontSize = 22.sp)
                        Text(st.name, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Text(st.desc, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, minLines = 3)
                    }
                }
            }
        }
        if (s.styleId == null) Text("Regolato a mano", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Cinque regolazioni facili che muovono più parametri insieme. */
@Composable
private fun QuickControls() {
    val s = Studio
    var keyDialog by remember { mutableStateOf(false) }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Tonalità: ${keyLabel()}")
                    Text(if (s.autoKey) "Presa dalla base in automatico" else "Scelta a mano", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = { keyDialog = true }) { Text("Cambia") }
            }
            val on = s.params[Param.AUTOTUNE_ON] > 0.5f
            Macro("Autotune", if (on) s.params[Param.SPEED] else 0f, 0f..1f, { v ->
                when { v < 0.05f -> "spento"; v > 0.9f -> "robot"; v < 0.4f -> "leggero"; else -> "medio" }
            }) { v ->
                if (v < 0.05f) s.setParam(Param.AUTOTUNE_ON, 0f)
                else {
                    s.setParam(Param.AUTOTUNE_ON, 1f)
                    s.setParam(Param.SPEED, v)
                    s.setParam(Param.AMOUNT, (0.5f + 0.6f * v).coerceAtMost(1f))
                }
            }
            Macro("Brillantezza", s.params[Param.EQ_HIGH], -6f..9f, { "%+.0f".format(it) }) { s.setParam(Param.EQ_HIGH, it) }
            Macro("Corpo", s.params[Param.EQ_LOW], -6f..6f, { "%+.0f".format(it) }) { s.setParam(Param.EQ_LOW, it) }
            Macro("Spazio", (s.params[Param.REVERB] / 0.6f).coerceIn(0f, 1f), 0f..1f, { "${(it * 100).roundToInt()}%" }) { v ->
                s.setParam(Param.REVERB, v * 0.6f)
                s.setParam(Param.ECHO, v * 0.45f)
            }
            Macro("Volume base", s.params[Param.BEAT_GAIN], 0f..1.5f, { "${(it * 100).roundToInt()}%" }) { s.setParam(Param.BEAT_GAIN, it) }
        }
    }
    if (keyDialog) KeyDialog(
        key = s.params[Param.KEY].toInt(), mode = s.params[Param.MODE].toInt(), auto = s.autoKey,
        onAuto = { s.useAutoKey(it) },
        onPick = { k, m -> s.useAutoKey(false); s.setParam(Param.KEY, k.toFloat(), manual = false); s.setParam(Param.MODE, m.toFloat(), manual = false) },
        onDismiss = { keyDialog = false },
    )
}

@Composable
private fun Macro(label: String, value: Float, range: ClosedFloatingPointRange<Float>, format: (Float) -> String, onChange: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(104.dp), fontSize = 15.sp)
        Slider(value = value.coerceIn(range.start, range.endInclusive), onValueChange = onChange, valueRange = range, modifier = Modifier.weight(1f))
        Text(format(value), Modifier.width(56.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun KeyDialog(key: Int, mode: Int, auto: Boolean?, onAuto: (Boolean) -> Unit, onPick: (Int, Int) -> Unit, onDismiss: () -> Unit) {
    var k by remember { mutableStateOf(key.coerceIn(0, 11)) }
    var m by remember { mutableStateOf(mode.coerceIn(0, 2)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Tonalità dell'autotune") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (auto != null) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Automatica dalla base", Modifier.weight(1f))
                    Switch(auto, { onAuto(it); if (it) onDismiss() })
                }
                for (row in 0 until 3) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (i in row * 4 until row * 4 + 4) {
                            FilterChip(selected = k == i, onClick = { k = i }, label = { Text(KeyDetect.NOTE_NAMES[i]) }, modifier = Modifier.weight(1f))
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("Maggiore", "Minore", "Tutte le note").forEachIndexed { i, name ->
                        FilterChip(selected = m == i, onClick = { m = i }, label = { Text(name, fontSize = 12.sp) })
                    }
                }
                Text("Se non sai la tonalità lascia quella automatica, oppure \"Tutte le note\": funziona sempre.",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = { onPick(k, m); onDismiss() }) { Text("Usa") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annulla") } },
    )
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    var open by remember { mutableStateOf(false) }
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
private fun ParamSlider(label: String, id: Int, range: ClosedFloatingPointRange<Float>, hint: String? = null, format: (Float) -> String) {
    val v = Studio.params[id]
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.width(116.dp)) {
            Text(label, fontSize = 14.sp)
            if (hint != null) Text(hint, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 13.sp)
        }
        Slider(value = v.coerceIn(range.start, range.endInclusive), onValueChange = { Studio.setParam(id, it) }, valueRange = range, modifier = Modifier.weight(1f))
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
        Text("Autotune attivo", Modifier.weight(1f))
        Switch(checked = on, onCheckedChange = { s.setParam(Param.AUTOTUNE_ON, if (it) 1f else 0f) }, enabled = !s.recording)
    }
    ParamSlider("Velocità", Param.SPEED, 0f..1f, "quanto scatta sulla nota") {
        val ms = ((1 - it) * (1 - it) * 250).roundToInt()
        if (ms <= 2) "robot" else "$ms ms"
    }
    ParamSlider("Intensità", Param.AMOUNT, 0f..1f, "quanto corregge", pct)
    Text("Armonia (seconda voce)", fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp))
    val h = s.params[Param.HARMONY].toInt()
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("No", "Terza", "Quinta", "8va giù", "8va su").forEachIndexed { i, name ->
            FilterChip(selected = h == i, onClick = { s.setParam(Param.HARMONY, i.toFloat()) }, label = { Text(name, fontSize = 12.sp) })
        }
    }
    if (h != 0) ParamSlider("Volume armonia", Param.HARMONY_MIX, 0f..1f, null, pct)
}

@Composable
private fun VoiceControls() {
    ParamSlider("Guadagno mic", Param.INPUT_GAIN, -12f..18f, "o usa Regola mic", db)
    ParamSlider("Gate", Param.GATE, 0f..1f, "toglie rumore e base che rientra", pct)
    ParamSlider("Pulizia", Param.CLEAN, 0f..1f, "toglie il rimbombo", pct)
    ParamSlider("Corpo", Param.EQ_LOW, -12f..12f, "bassi", db)
    ParamSlider("Presenza", Param.EQ_MID, -12f..12f, "voce davanti", db)
    ParamSlider("Aria", Param.EQ_HIGH, -12f..12f, "brillantezza", db)
    ParamSlider("De-esser", Param.DEESS, 0f..1f, "smorza le s taglienti", pct)
    ParamSlider("Compressore", Param.COMP, 0f..1f, "volume più costante", pct)
    ParamSlider("Calore", Param.WARMTH, 0f..1f, "saturazione", pct)
}

@Composable
private fun EffectControls() {
    val s = Studio
    ParamSlider("Doppia voce", Param.DOUBLE, 0f..1f, "voce più larga", pct)
    ParamSlider("Eco", Param.ECHO, 0f..1f, null, pct)
    ParamSlider("Tempo eco", Param.ECHO_MS, 60f..1000f, if (s.autoKey && (s.beat?.bpm ?: 0f) > 0f) "a tempo con la base" else null) { "${it.roundToInt()} ms" }
    ParamSlider("Riverbero", Param.REVERB, 0f..1f, null, pct)
}

@Composable
private fun MonitorControls() {
    val s = Studio
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Ascoltati in diretta")
            Text("Se il microfono è vicino alla cassa può fischiare: allontanalo, alza il Gate o abbassa la voce.",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = s.params[Param.MONITOR] > 0.5f, onCheckedChange = { s.setParam(Param.MONITOR, if (it) 1f else 0f, manual = false) })
    }
    ParamSlider("Voce in cassa", Param.VOICE_GAIN, 0f..1.5f, null, pct)
}
