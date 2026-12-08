package app.bada.rapstudio.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.ui.graphics.vector.ImageVector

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
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.*
import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.*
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

/** Schermata di registrazione a tutto schermo: base in alto, visualizzatore al centro, effetti e REC in basso. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudioScreen(onPickBeat: () -> Unit) {
    val s = Studio
    var sheet by rememberSaveable { mutableIntStateOf(0) }  // 0 nessuno, 1 effetti, 2 testo
    LaunchedEffect(s.beat?.id) { s.loadLyrics() }
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF2B1648), Color(0xFF140E20), Color(0xFF0A0710))))) {
        Column(Modifier.fillMaxSize()) {
            s.engineError?.let {
                Card(Modifier.padding(12.dp), colors = CardDefaults.cardColors(containerColor = Hot.copy(alpha = 0.15f))) {
                    Column(Modifier.padding(12.dp)) {
                        Text(it, color = Hot)
                        TextButton(onClick = { s.startEngine() }) { Text("Riprova") }
                    }
                }
            }
            TopBeatBar(onPickBeat)
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                when {
                    s.showGuide -> Box(Modifier.padding(16.dp)) { Guide() }
                    s.recording && s.lyrics.isNotBlank() -> {
                        Visualizer()
                        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)))
                        LyricsOverlay()
                    }
                    else -> Visualizer()
                }
            }
            when {
                s.recording && s.layerParent != null -> LayerChip()
                s.reviewTake != null || s.reviewLoading -> ReviewBar()
                else -> PunchChip()
            }
            QuickToggles()
            PresetCarousel()
            BottomControls(onLyrics = { sheet = 2 }, onFx = { sheet = 1 })
        }
    }
    if (sheet != 0) {
        ModalBottomSheet(
            onDismissRequest = { sheet = 0 }, containerColor = Color(0xFF1B1426),
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            // intestazione fissa: "Fatto" resta sempre visibile anche scorrendo il pannello
            Row(Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (sheet == 1) "Effetti voce" else "Testo", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                Button(onClick = { sheet = 0 }) { Text("Fatto") }
            }
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (sheet == 1) {
                    MicRow()
                    QuickControls()
                    UserPresets()
                    Section("Avanzate: autotune") { AutotuneControls() }
                    Section("Avanzate: voce ed EQ") { VoiceControls() }
                    Section("Avanzate: effetti") { EffectControls() }
                    Section("Ascolto in cassa") { MonitorControls() }
                } else {
                    OutlinedTextField(
                        s.lyrics, { s.updateLyrics(it) },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("Strofa 1…\nRitornello…") },
                        minLines = 6, maxLines = 16,
                    )
                    Text("Resta salvato con questa base. Mentre registri si vede in grande al centro.",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** Base in alto: titolo (tocca per cambiarla), play, avanzamento. */
@Composable
private fun TopBeatBar(onPickBeat: () -> Unit) {
    val s = Studio
    val b = s.beat
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).clip(RoundedCornerShape(24.dp)).background(Color.White.copy(alpha = 0.08f))
                    .clickable(enabled = !s.recording) { onPickBeat() }.padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Ico(Icons.Rounded.MusicNote, null, 20.dp, tint = Accent)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(b?.title ?: "Scegli una base", fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
                    val info = if (b == null) "o registra a cappella" else listOfNotNull(
                        b.bpm.takeIf { it > 0 }?.let { "${it.roundToInt()} BPM" },
                        b.key.takeIf { it >= 0 }?.let { KeyDetect.NOTE_NAMES[it] + if (b.minor) " min" else " mag" },
                        b.source.label,
                    ).joinToString(" · ")
                    Text(info, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Ico(Icons.Rounded.ChevronRight, null, 22.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if ((b != null || s.reviewTake != null) && s.beatLoading == null) {
                Spacer(Modifier.width(8.dp))
                RoundButton(if (s.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (s.playing) "Pausa" else "Play", 46.dp, enabled = !s.recording) { s.togglePlay() }
            }
        }
        val loading = s.beatLoading
        if (b != null && loading != null) {
            Spacer(Modifier.height(8.dp))
            Text("Preparo la base (tonalità e tempo)…", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            LinearProgressIndicator(progress = { loading }, Modifier.fillMaxWidth().padding(top = 4.dp))
        } else if (b != null || s.reviewTake != null) {
            val rate = s.engineRate.coerceAtLeast(1)
            val total = if (s.beatFrames > 0) s.beatFrames else s.reviewEnd
            val frac = if (total > 0) (s.beatPos.toFloat() / total).coerceIn(0f, 1f) else 0f
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(formatTime(s.beatPos.toDouble() / rate), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Slider(value = frac, onValueChange = { s.seek(it) }, enabled = !s.recording, modifier = Modifier.weight(1f).padding(horizontal = 8.dp).height(28.dp))
                Text(formatTime(total.toDouble() / rate), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Visualizzatore: onda della voce che scorre, alone che pulsa e nota cantata al centro. */
@Composable
private fun Visualizer() {
    val s = Studio
    val hist = remember { mutableStateListOf<Float>().apply { repeat(64) { add(0f) } } }
    LaunchedEffect(Unit) {
        while (true) {
            // niente ridisegni inutili: fermo mentre l'app lavora (genera, esporta) e quando è tutto silenzio
            val v = dbFrac(s.level)
            if (s.busy == null && (v > 0.003f || hist.last() > 0.003f)) { hist.removeAt(0); hist.add(if (v > 0.003f) v else 0f) }
            kotlinx.coroutines.delay(if (s.busy == null) 45L else 300L)
        }
    }
    val glow by animateFloatAsState(dbFrac(s.level), label = "glow")
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().padding(vertical = 12.dp)) {
            val cx = size.width / 2; val cy = size.height / 2
            val r = minOf(size.width, size.height) * (0.26f + 0.12f * glow)
            drawCircle(Brush.radialGradient(listOf(Accent.copy(alpha = 0.35f + 0.4f * glow), Color.Transparent), center = Offset(cx, cy), radius = r * 1.6f), r * 1.6f, Offset(cx, cy))
            drawCircle(Accent.copy(alpha = 0.55f), r, Offset(cx, cy), style = Stroke(width = 3.dp.toPx()))
            // onda: barre speculari attorno alla linea centrale
            val n = hist.size
            val w = size.width / n
            val bar = Brush.verticalGradient(listOf(Hot, Accent, Hot), startY = cy - size.height * 0.3f, endY = cy + size.height * 0.3f)
            for (i in 0 until n) {
                val v = hist[i]
                val h = 4.dp.toPx() + v * size.height * 0.55f
                val alpha = 0.25f + 0.75f * i / n
                drawRoundRect(bar, Offset(i * w + w * 0.2f, cy - h / 2), Size(w * 0.6f, h), CornerRadius(w * 0.3f), alpha = alpha)
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            val left = s.micCheckLeft
            if (left != null) {
                Text("Rappa forte ora…", color = Warn, fontSize = 18.sp)
                Text("${left.roundToInt().coerceAtLeast(1)}", fontSize = 56.sp, fontWeight = FontWeight.Bold, color = Warn)
            } else {
                val note = if (s.pitchHz > 0f) KeyDetect.noteName(s.pitchHz) else "–"
                Text(note, fontSize = 54.sp, fontWeight = FontWeight.Black, color = if (s.pitchHz > 0f) Color.White else Color.White.copy(alpha = 0.35f))
                NoteDisplay()
            }
        }
    }
}

/** Livello del microfono in scala dB (-48..0 dBFS → 0..1): si vede bene anche la voce bassa. */
private fun dbFrac(level: Float): Float {
    val db = 20 * kotlin.math.log10(level.coerceAtLeast(1e-5f))
    return ((db + 48f) / 48f).coerceIn(0f, 1f)
}

/** Testo in grande mentre registri. */
@Composable
private fun LyricsOverlay() {
    Text(
        Studio.lyrics, fontSize = 24.sp, lineHeight = 34.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
    )
}

/** Carosello degli effetti voce: bolle rotonde, quella scelta più grande. */
@Composable
private fun PresetCarousel() {
    val s = Studio
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(horizontal = 16.dp),
        verticalAlignment = Alignment.Bottom, modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
    ) {
        items(s.allStyles) { st ->
            val sel = s.styleId == st.id
            val size by animateDpAsState(if (sel) 70.dp else 56.dp, label = "preset")
            Column(Modifier.width(78.dp).clickable { s.applyStyle(st) }, horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier.size(size).clip(CircleShape)
                        .background(if (sel) Brush.linearGradient(listOf(Accent, Hot)) else Brush.linearGradient(listOf(Color(0xFF2E2540), Color(0xFF221B30))))
                        .border(if (sel) 3.dp else 1.dp, if (sel) Color.White else Color.White.copy(alpha = 0.12f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) { Ico(AppIcons.voiceStyle(st.id), null, if (sel) 32.dp else 26.dp, tint = Color.White) }
                Text(st.name, fontSize = 11.sp, maxLines = 2, lineHeight = 13.sp, textAlign = TextAlign.Center,
                    fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                    color = if (sel) Color.White else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

/** Testo · REC · Effetti. */
/** Riascolto della take appena registrata: base e voce subito, e lo stile si cambia mentre suona. */
@Composable
private fun ReviewBar() {
    val s = Studio
    val t = s.reviewTake
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp).clip(RoundedCornerShape(16.dp))
            .background(Accent.copy(alpha = 0.18f)).padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Ico(Icons.Rounded.Headphones, null, 20.dp, tint = Accent)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(if (t == null) "Preparo il riascolto…" else "Riascolto", fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Text(t?.name ?: "", fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (t != null) Text("Tocca uno stile: lo senti subito", fontSize = 11.sp, color = Accent, maxLines = 1)
        }
        if (t != null) {
            IconButton(onClick = { s.restartReview() }, modifier = Modifier.semantics { contentDescription = "Da capo" }) {
                Ico(Icons.Rounded.Replay, null, 22.dp, tint = Color.White)
            }
            IconButton(onClick = { s.togglePlay() }, modifier = Modifier.semantics { contentDescription = if (s.playing) "Pausa riascolto" else "Riascolta" }) {
                Ico(if (s.playing) Icons.Rounded.PauseCircle else Icons.Rounded.PlayCircle, null, 34.dp, tint = Color.White)
            }
            IconButton(onClick = { s.startLayer() }, modifier = Modifier.semantics { contentDescription = "Aggiungi voce" }) {
                Ico(Icons.Rounded.Layers, null, 24.dp, tint = Color.White)
            }
            IconButton(onClick = { s.exitReview() }, modifier = Modifier.semantics { contentDescription = "Chiudi riascolto" }) {
                Ico(Icons.Rounded.Close, null, 20.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else CircularProgressIndicator(Modifier.size(22.dp).padding(end = 8.dp), strokeWidth = 2.dp)
    }
}

/** Mentre si registra un layer: le altre voci suonano insieme alla base. */
@Composable
private fun LayerChip() {
    val p = Studio.layerParent ?: return
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp).clip(RoundedCornerShape(50))
            .background(Hot.copy(alpha = 0.16f)).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Ico(Icons.Rounded.Layers, null, 18.dp, tint = Hot)
        Spacer(Modifier.width(8.dp))
        Text("Nuova voce sopra «${p.name}»", fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Salva le regolazioni come preset tuo; quelli salvati si possono eliminare. */
@Composable
private fun UserPresets() {
    val s = Studio
    var naming by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("I tuoi preset", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        OutlinedButton(onClick = { naming = true }) { Ico(Icons.Rounded.BookmarkAdd, null, 18.dp); Spacer(Modifier.width(6.dp)); Text("Salva questo suono") }
    }
    s.userStyles.forEach { st ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(st.name, Modifier.weight(1f).clickable { s.applyStyle(st) }.padding(vertical = 6.dp),
                fontWeight = if (s.styleId == st.id) FontWeight.Bold else FontWeight.Normal)
            IconButton(onClick = { s.deleteUserStyle(st) }) { Ico(Icons.Rounded.DeleteOutline, "Elimina ${st.name}", 20.dp) }
        }
    }
    if (naming) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { naming = false },
            title = { Text("Nome del preset") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true, placeholder = { Text("Es. Mia voce trap") }) },
            confirmButton = { TextButton(onClick = { s.saveUserStyle(name); naming = false }) { Text("Salva") } },
            dismissButton = { TextButton(onClick = { naming = false }) { Text("Annulla") } },
        )
    }
}

/** Interruttori veloci, come in Voloco: voce in cassa (ritorno) e autotune. */
@Composable
private fun QuickToggles() {
    val s = Studio
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val mon = s.params.getOrNull(Param.MONITOR)?.let { it > 0.5f } ?: true
        FilterChip(
            selected = mon, onClick = { s.setParam(Param.MONITOR, if (mon) 0f else 1f, manual = false) },
            label = { Text("Voce in cassa", fontSize = 12.sp) },
            leadingIcon = { Ico(if (mon) Icons.Rounded.Hearing else Icons.Rounded.HearingDisabled, null, 18.dp) },
        )
        val at = s.params.getOrNull(Param.AUTOTUNE_ON)?.let { it > 0.5f } ?: true
        FilterChip(
            selected = at, onClick = { s.setParam(Param.AUTOTUNE_ON, if (at) 0f else 1f) },
            label = { Text("Autotune " + if (at) keyShort() else "spento", fontSize = 12.sp) },
            leadingIcon = { Ico(Icons.Rounded.GraphicEq, null, 18.dp) },
        )
    }
}

private fun keyShort(): String {
    val k = Studio.params.getOrNull(Param.KEY)?.toInt()?.coerceIn(0, 11) ?: return ""
    return when (Studio.params[Param.MODE].toInt()) { 1 -> KeyDetect.NOTE_NAMES[k] + "m"; 2 -> "cromatico"; else -> KeyDetect.NOTE_NAMES[k] }
}

/** "Registri sopra": si è tornati indietro dentro l'ultima take, REC la sostituisce da lì. */
@Composable
private fun PunchChip() {
    val s = Studio
    val t = s.punchTarget
    if (s.recording || s.beat == null || (t == null && !s.punchOff)) return
    val rate = s.engineRate.coerceAtLeast(1)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp).clip(RoundedCornerShape(50))
            .background(if (t != null) Hot.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (t != null) "Registri sopra «${t.name}» da ${formatTime(s.beatPos.toDouble() / rate)}"
            else "Nuova take (non registri sopra)",
            fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        TextButton(onClick = { s.punchOff = !s.punchOff }) { Text(if (t != null) "Nuova take" else "Registra sopra", fontSize = 12.sp) }
    }
}

@Composable
private fun BottomControls(onLyrics: () -> Unit, onFx: () -> Unit) {
    val s = Studio
    val bg by animateColorAsState(if (s.recording) Hot else Color.White, label = "rec")
    val rate = s.engineRate.coerceAtLeast(1)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            RoundButton(Icons.Rounded.EditNote, "Testo", 54.dp, enabled = !s.recording, onClick = onLyrics)
            Text("Testo", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.size(92.dp).clip(CircleShape).background(bg.copy(alpha = 0.18f)).border(4.dp, bg, CircleShape).testTag("rec")
                    .semantics { contentDescription = if (s.recording) "Ferma registrazione" else "Registra" }
                    .clickable(enabled = s.engineRate > 0) { if (s.recording) s.stopRecording() else s.startRecording() },
                contentAlignment = Alignment.Center,
            ) {
                if (s.recording) Box(Modifier.size(30.dp).clip(RoundedCornerShape(6.dp)).background(Hot))
                else Box(Modifier.size(66.dp).clip(CircleShape).background(Hot))
            }
            Text(
                when {
                    s.recording -> "REC  " + formatTime(s.recFrames.toDouble() / rate)
                    s.punchTarget != null && !s.punchOff -> "Registri sopra da " + formatTime(s.beatPos.toDouble() / rate)
                    else -> "Pronto a registrare"
                },
                fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                color = if (s.recording) Hot else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp),
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            RoundButton(Icons.Rounded.Tune, "Effetti", 54.dp, onClick = onFx)
            Text("Effetti", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun RoundButton(icon: ImageVector, desc: String, size: androidx.compose.ui.unit.Dp, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.size(size).clip(CircleShape).background(Color.White.copy(alpha = if (enabled) 0.1f else 0.04f))
            .semantics { contentDescription = desc }.clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Ico(icon, null, size * 0.46f, tint = if (enabled) Color.White else Color.White.copy(alpha = 0.4f)) }
}

/** Uscita audio e "Regola mic" (nel pannello effetti). */
@Composable
private fun MicRow() {
    val s = Studio
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(if (s.outputName.isNotBlank()) "Uscita: ${s.outputName} (mono)" else "",
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, modifier = Modifier.weight(1f), maxLines = 2)
        OutlinedButton(onClick = { s.startMicCheck() }, enabled = !s.recording && s.micCheckLeft == null) { Text("Regola mic") }
    }
    OutlinedButton(onClick = { s.openCalibration() }, enabled = !s.recording, modifier = Modifier.fillMaxWidth()) {
        Text(if (s.calibrated) "Ricalibra cassa e microfono" else "Calibra cassa e microfono (consigliato)")
    }
    if (s.speakerMode) Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Cancellazione eco", fontSize = 14.sp)
            Text("Toglie dalla registrazione la base che esce dalla cassa. Se la voce ti sembra \"tagliata\", spegnila.",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = s.echoCancel, onCheckedChange = { s.setEchoCancelOn(it) })
    }
    if (s.speakerMode) Text(
        "Cancellazione eco attiva: Android toglie la base dal microfono e se la voce in cassa fischia il fischio viene tolto da solo. " +
            "Con le cuffie il ritorno è più pulito.",
        color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp,
    )
}

@Composable
private fun Guide() {
    Card(colors = CardDefaults.cardColors(containerColor = Accent.copy(alpha = 0.12f))) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Come si usa", style = MaterialTheme.typography.titleMedium)
            Text("1. Va bene anche il microfono del telefono; con le cuffie ti senti in diretta.")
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
                TextButton(onClick = { s.seek(0f) }, enabled = !s.recording) { Text("Inizio") }
                TextButton(onClick = { s.togglePlay() }, enabled = !s.recording) { Text(if (s.playing) "Pausa" else "Play") }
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
            val arrow = when { c > 0.15f -> "+"; c < -0.15f -> "-"; else -> "ok" }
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
            items(s.allStyles) { st ->
                val selected = s.styleId == st.id
                Card(
                    Modifier.width(150.dp).clickable { s.applyStyle(st) },
                    colors = CardDefaults.cardColors(containerColor = if (selected) Accent.copy(alpha = 0.25f) else MaterialTheme.colorScheme.surfaceContainer),
                    border = if (selected) androidx.compose.foundation.BorderStroke(1.5.dp, Accent) else null,
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Ico(AppIcons.voiceStyle(st.id), null, 22.dp, tint = Accent)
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
