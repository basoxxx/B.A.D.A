package app.bada.rapstudio.ui

import androidx.compose.material.icons.rounded.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.text.font.FontWeight
import app.bada.rapstudio.Studio
import app.bada.rapstudio.audio.BeatGen
import app.bada.rapstudio.audio.KeyDetect
import kotlin.math.roundToInt

/** Generatore di basi: poche scelte chiare, poi "Genera" e si va a registrare. */
@Composable
fun CreateBeat(onChosen: () -> Unit) {
    var style by rememberSaveable { mutableStateOf(BeatGen.Style.TRAP) }
    var instrument by rememberSaveable { mutableStateOf(BeatGen.Instrument.BELL) }
    var bpm by rememberSaveable { mutableFloatStateOf(BeatGen.Style.TRAP.bpm.toFloat()) }
    var key by rememberSaveable { mutableIntStateOf(-1) }  // -1 = a caso
    var minor by rememberSaveable { mutableStateOf(true) }
    var length by rememberSaveable { mutableStateOf(BeatGen.Length.MEDIUM) }
    var rolls by rememberSaveable { mutableFloatStateOf(0.6f) }
    var slides by rememberSaveable { mutableStateOf(true) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Crea la tua base", style = MaterialTheme.typography.titleMedium)
        Text("Ogni volta esce una base diversa. È tua: puoi pubblicare le canzoni senza licenze.", color = muted, fontSize = 13.sp)

        Label("Stile")
        // griglia di schede a 2 colonne: tutti gli stili visibili insieme
        BeatGen.Style.entries.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { st ->
                    val sel = style == st
                    Card(
                        onClick = { style = st; bpm = st.bpm.toFloat(); instrument = st.instrument },
                        modifier = Modifier.weight(1f),
                        colors = CardDefaults.cardColors(containerColor = if (sel) Accent.copy(alpha = 0.22f) else MaterialTheme.colorScheme.surfaceContainer),
                        border = if (sel) BorderStroke(2.dp, Accent) else null,
                    ) {
                        Column(Modifier.padding(10.dp)) {
                            androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) { Ico(AppIcons.beatStyle(st), null, 18.dp, tint = Accent); androidx.compose.foundation.layout.Spacer(Modifier.width(6.dp)); Text(st.label, fontWeight = FontWeight.SemiBold) }
                            Text(st.desc, fontSize = 11.sp, color = muted, lineHeight = 14.sp, maxLines = 2, minLines = 2)
                        }
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        Label("Strumento della melodia")
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(BeatGen.Instrument.entries) { ins ->
                FilterChip(selected = instrument == ins, onClick = { instrument = ins }, label = { Text(ins.label) }, leadingIcon = { Ico(AppIcons.instrument(ins), null, 18.dp) })
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Tempo", Modifier.width(90.dp))
            Slider(bpm, { bpm = it.roundToInt().toFloat() }, valueRange = 60f..180f, modifier = Modifier.weight(1f))
            Text("${bpm.roundToInt()} BPM", Modifier.width(72.dp), fontSize = 13.sp, color = muted)
        }
        Label("Tonalità")
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            item { FilterChip(selected = key < 0, onClick = { key = -1 }, label = { Text("A caso") }) }
            items((0 until 12).toList()) { k -> FilterChip(selected = key == k, onClick = { key = k }, label = { Text(KeyDetect.NOTE_NAMES[k]) }) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(selected = minor, onClick = { minor = true }, label = { Text("Minore (scura)") })
            FilterChip(selected = !minor, onClick = { minor = false }, label = { Text("Maggiore (allegra)") })
        }
        Label("Lunghezza")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            BeatGen.Length.entries.forEach { l ->
                val secs = (l.bars * 4 * 60.0 / bpm).roundToInt()
                FilterChip(selected = length == l, onClick = { length = l }, label = { Text("${l.label} ${formatTime(secs.toDouble())}") })
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.width(90.dp)) {
                Text(if (style.groove == BeatGen.Groove.TRAP) "Rullate" else "Hi-hat extra")
                Text("hi-hat", fontSize = 11.sp, color = muted)
            }
            Slider(rolls, { rolls = it }, modifier = Modifier.weight(1f))
            Text("${(rolls * 100).roundToInt()}%", Modifier.width(72.dp), fontSize = 13.sp, color = muted)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (style.groove != BeatGen.Groove.BOOMBAP) Column(Modifier.weight(1f)) {
                Text("Slide sull'808")
                Text("il basso che scivola tra le note", fontSize = 12.sp, color = muted)
            }
            if (style.groove != BeatGen.Groove.BOOMBAP) Switch(slides, { slides = it })
        }
        Button(
            onClick = {
                val seed = System.nanoTime()
                val k = if (key >= 0) key else java.util.Random(seed).nextInt(12)
                Studio.generateBeat(BeatGen.Settings(style, instrument, bpm.roundToInt(), k, minor, length, rolls, slides, seed))
                onChosen()
            },
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) { Text("Genera base", fontSize = 16.sp) }
        Text("Non ti piace? Premi di nuovo: esce un'altra base con le stesse scelte.", color = muted, fontSize = 12.sp)
    }
}

@Composable
private fun Label(text: String) = Text(text, style = MaterialTheme.typography.titleSmall)
