package app.bada.rapstudio.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bada.rapstudio.Studio
import kotlin.math.log10
import kotlin.math.roundToInt

/** Proposta alla prima registrazione + calibrazione guidata di cassa e microfono. */
@Composable
fun CalibrationDialog() {
    val s = Studio
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    if (s.calibOffer) {
        AlertDialog(
            onDismissRequest = { s.dismissCalibOffer(false) },
            title = { Text("Prima registrazione") },
            text = {
                Text("Vuoi calibrare cassa e microfono? In 15 secondi l'app trova il volume più alto della base e della voce in cassa " +
                    "senza fischi e senza che la base entri nella voce. Consigliato se registri con la cassa.")
            },
            confirmButton = { Button(onClick = { s.openCalibration(); s.runCalibration() }) { Text("Calibra") } },
            dismissButton = { TextButton(onClick = { s.dismissCalibOffer(true) }) { Text("Registra subito") } },
        )
    }
    if (s.calibStep == 0) return
    AlertDialog(
        onDismissRequest = {},
        title = { Text("Calibra cassa e microfono") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (s.calibStep) {
                    1 -> {
                        Text("1. Collega la cassa e mettila al volume che vuoi per il freestyle.")
                        Text("2. Tieni il microfono dove lo terrai quando rappi.")
                        Text("3. Premi Inizia: la cassa fa un soffio e un fischio che sale (5 secondi), poi rappi tu per 5 secondi.")
                        Text("Stai in silenzio durante il suono di prova.", color = muted, fontSize = 13.sp)
                    }
                    2 -> {
                        Text("Suono di prova in corso: resta in silenzio.")
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    3 -> {
                        if (!s.calibVoiceNow) {
                            Text("Preparati a rappare forte come quando registri…")
                            Text("${s.calibCountdown}", fontSize = 44.sp, fontWeight = FontWeight.Bold)
                        } else {
                            Text("Rappa ora!", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                            Text("Ancora ${s.calibCountdown} s", color = muted)
                            val db = 20 * log10(s.level.coerceAtLeast(1e-4f))
                            LinearProgressIndicator({ ((db + 50f) / 50f).coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
                        }
                    }
                    4 -> {
                        val r = s.calibResult
                        if (r == null) CircularProgressIndicator() else {
                            Text("Volume base: ${(r.beatGain * 100).roundToInt()}%", fontWeight = FontWeight.SemiBold)
                            Text("Voce in cassa: " + if (r.monitorOn) "${(r.voiceGain * 100).roundToInt()}%" else "spenta", fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(4.dp))
                            r.notes.forEach { Text(it, color = muted, fontSize = 13.sp) }
                        }
                    }
                }
            }
        },
        confirmButton = {
            when (s.calibStep) {
                1 -> Button(onClick = { s.runCalibration() }) { Text("Inizia") }
                4 -> Button(onClick = { s.applyCalibration() }) { Text("Applica") }
                else -> {}
            }
        },
        dismissButton = {
            Column {
                if (s.calibStep == 4) TextButton(onClick = { s.runCalibration() }) { Text("Rifai") }
                TextButton(onClick = { s.closeCalibration() }) { Text(if (s.calibStep == 4) "Lascia com'era" else "Annulla") }
            }
        },
    )
}
