package app.bada.rapstudio.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bada.rapstudio.BuildConfig
import app.bada.rapstudio.Studio
import app.bada.rapstudio.Updater
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(onCheckUpdates: () -> Unit) {
    val ctx = LocalContext.current
    val s = Studio
    var auto by remember { mutableStateOf(Updater.isEnabled(ctx)) }
    var offset by remember { mutableStateOf(s.latencyOffsetMs.toFloat()) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Collegamento", style = MaterialTheme.typography.titleMedium)
        Text(
            "Adattatore USB-C con DAC e microfono, poi splitter TRRS: rosa al microfono, verde alla cassa. " +
                "L'app manda lo stesso segnale sui due canali, quindi la cassa con un solo ingresso riceve base e voce.",
            color = muted,
        )
        Text("Uscita attuale: ${s.outputName.ifBlank { "—" }}   ·   ${s.engineRate} Hz", color = muted, fontSize = 13.sp)
        Text("Evita il Bluetooth per registrare: il ritardo è troppo alto per cantare a tempo.", color = muted, fontSize = 13.sp)
        OutlinedButton(onClick = { s.openCalibration() }, enabled = !s.recording) { Text("Calibra cassa e microfono") }
        Text("Suona un suono di prova e ti fa rappare 5 secondi, poi imposta la base più alta possibile e la voce in cassa più alta possibile senza fischi.", color = muted, fontSize = 13.sp)

        HorizontalDivider()
        Text("Sincronizzazione voce", style = MaterialTheme.typography.titleMedium)
        Text("Il ritardo del telefono viene compensato da solo. Se nelle registrazioni la voce è sempre un po' in ritardo (o in anticipo), correggi qui; vale per le prossime registrazioni.", color = muted)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Slider(offset, { offset = it }, valueRange = -100f..200f, modifier = Modifier.weight(1f),
                onValueChangeFinished = { s.setLatencyOffset(offset.roundToInt()) })
            Text("%+d ms".format(offset.roundToInt()), Modifier.width(64.dp))
        }

        HorizontalDivider()
        Text("Aggiornamenti", style = MaterialTheme.typography.titleMedium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Controlla da solo")
                Text("Cerca nuove versioni nelle release del repo B.A.D.A e le installa con un tocco.", color = muted, fontSize = 13.sp)
            }
            Switch(auto, { auto = it; Updater.setEnabled(ctx, it) })
        }
        OutlinedButton(onClick = onCheckUpdates) { Text("Controlla ora") }
        Text("Versione ${BuildConfig.VERSION_NAME}", color = muted, fontSize = 13.sp)

        HorizontalDivider()
        Text("Licenze", style = MaterialTheme.typography.titleMedium)
        Text(
            "Rap Studio usa Oboe (Apache 2.0), OkHttp (Apache 2.0) e NewPipeExtractor (GPLv3) per cercare e scaricare l'audio da YouTube. " +
                "Scaricare da YouTube va contro i loro termini di servizio: usalo per te. Le basi delle fonti verdi (NCS, Pixabay, FMA, ccMixter, Looperman) " +
                "si possono usare seguendo la loro licenza; per le altre, prima di pubblicare compra la licenza dal produttore.",
            color = muted, fontSize = 13.sp,
        )
    }
}
