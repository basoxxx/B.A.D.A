package app.bada.rapstudio.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size
import app.bada.rapstudio.audio.BeatGen

/** Icone dell'app (niente emoji: icone Material arrotondate, come nelle app di musica). */
object AppIcons {
    fun voiceStyle(id: String): ImageVector = when (id) {
        "trap" -> Icons.Rounded.SmartToy
        "melodic" -> Icons.Rounded.NightsStay
        "harmony" -> Icons.Rounded.QueueMusic
        "drill" -> Icons.Rounded.AcUnit
        "rap" -> Icons.Rounded.Mic
        "natural" -> Icons.Rounded.RecordVoiceOver
        "radio" -> Icons.Rounded.Radio
        else -> Icons.Rounded.GraphicEq
    }

    fun beatStyle(s: BeatGen.Style): ImageVector = when (s) {
        BeatGen.Style.TRAP -> Icons.Rounded.LocalFireDepartment
        BeatGen.Style.DARK -> Icons.Rounded.DarkMode
        BeatGen.Style.MELODIC -> Icons.Rounded.Piano
        BeatGen.Style.DRILL -> Icons.Rounded.AcUnit
        BeatGen.Style.UKDRILL -> Icons.Rounded.Thunderstorm
        BeatGen.Style.JERSEY -> Icons.Rounded.Speed
        BeatGen.Style.BOOMBAP -> Icons.Rounded.Album
        BeatGen.Style.LOFI -> Icons.Rounded.Coffee
        BeatGen.Style.REGGAETON -> Icons.Rounded.Nightlife
        BeatGen.Style.AFRO -> Icons.Rounded.WbSunny
    }

    fun instrument(i: BeatGen.Instrument): ImageVector = when (i) {
        BeatGen.Instrument.BELL -> Icons.Rounded.NotificationsActive
        BeatGen.Instrument.PIANO -> Icons.Rounded.Piano
        BeatGen.Instrument.RHODES -> Icons.Rounded.MusicNote
        BeatGen.Instrument.PLUCK -> Icons.Rounded.Waves
        BeatGen.Instrument.SYNTH -> Icons.Rounded.Bolt
        BeatGen.Instrument.MARIMBA -> Icons.Rounded.GridView
        BeatGen.Instrument.PAD -> Icons.Rounded.Cloud
        BeatGen.Instrument.FLUTE -> Icons.Rounded.Air
    }
}

@Composable
fun Ico(v: ImageVector, desc: String? = null, size: Dp = 24.dp, tint: Color = Color.Unspecified, modifier: Modifier = Modifier) {
    if (tint == Color.Unspecified) Icon(v, desc, modifier.then(Modifier.size(size)))
    else Icon(v, desc, modifier.then(Modifier.size(size)), tint = tint)
}
