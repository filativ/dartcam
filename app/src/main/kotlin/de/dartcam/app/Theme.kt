package de.dartcam.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*

/** Farben des Turnierboards. */
object C {
    val bg = Color(0xFF15140F)
    val panel = Color(0xFF211F18)
    val line = Color(0xFF3A372C)
    val cream = Color(0xFFEADFC6)
    val dim = Color(0xFFA89F88)
    val red = Color(0xFFCF3A2E)
    val green = Color(0xFF1E8A57)
    val greenText = Color(0xFF5CC491)
    val amber = Color(0xFFE8B23A)
}

val Condensed = FontFamily(Font(DeviceFontFamilyName("sans-serif-condensed"), FontWeight.Bold), Font(DeviceFontFamilyName("sans-serif-condensed"), FontWeight.Normal))

fun num(size: TextUnit, color: Color = C.cream) = TextStyle(fontFamily = Condensed, fontWeight = FontWeight.Bold, fontSize = size, color = color, lineHeight = size, fontFeatureSettings = "tnum")

@Composable fun DartTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(primary = C.green, onPrimary = Color.White, background = C.bg, surface = C.panel, onSurface = C.cream, onBackground = C.cream,
        surfaceVariant = C.panel, onSurfaceVariant = C.dim, outline = C.line, error = C.red, secondaryContainer = C.green, onSecondaryContainer = Color.White, surfaceContainerHigh = C.panel, surfaceContainerHighest = C.line),
) { Surface(Modifier.fillMaxSize(), color = C.bg, contentColor = C.cream, content = content) }

@Composable fun Big(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, color: Color = C.green, onClick: () -> Unit) =
    Button(onClick, modifier.heightIn(min = 56.dp), enabled = enabled, shape = RoundedCornerShape(10.dp), colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = if (color == C.cream) C.bg else Color.White, disabledContainerColor = C.line, disabledContentColor = C.dim),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) { Text(text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center) }

@Composable fun Quiet(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) =
    OutlinedButton(onClick, modifier.heightIn(min = 52.dp), enabled = enabled, shape = RoundedCornerShape(10.dp), border = BorderStroke(1.dp, C.line), colors = ButtonDefaults.outlinedButtonColors(contentColor = C.cream, disabledContentColor = C.dim),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) { Text(text, fontSize = 16.sp, textAlign = TextAlign.Center) }

/** Rundes Bildchen mit dem Anfangsbuchstaben. */
@Composable fun Avatar(name: String, size: Dp, color: Color = C.line, text: Color = C.cream) = Box(Modifier.size(size).background(color, androidx.compose.foundation.shape.CircleShape), contentAlignment = Alignment.Center) {
    val first = name.firstOrNull()?.let { if (it.isHighSurrogate() && name.length > 1) name.take(2) else it.uppercase() } ?: "?"
    Text(first, style = num((size.value * 0.52f).sp, text), maxLines = 1, softWrap = false)
}

/** Auswahl aus wenigen Möglichkeiten. */
@OptIn(ExperimentalLayoutApi::class)
@Composable fun <T> Choice(options: List<T>, selected: T, label: (T) -> String, modifier: Modifier = Modifier, onSelect: (T) -> Unit) =
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (o in options) {
            val on = o == selected
            Box(Modifier.clip(RoundedCornerShape(8.dp)).background(if (on) C.cream else C.panel).clickable { onSelect(o) }.heightIn(min = 48.dp).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                Text(label(o), color = if (on) C.bg else C.cream, fontSize = 16.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }

@Composable fun Toggle(text: String, on: Boolean, change: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth().clickable { change(!on) }.heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f).padding(end = 12.dp), fontSize = 16.sp)
        Switch(on, change, colors = SwitchDefaults.colors(checkedTrackColor = C.green, checkedThumbColor = Color.White, uncheckedTrackColor = C.panel, uncheckedThumbColor = C.dim, uncheckedBorderColor = C.line))
    }

/** Lautstärke des Callers; beim Loslassen ertönt eine Probe. */
@Composable fun VolumeControl(volume: Int, onChange: (Int) -> Unit, onDone: () -> Unit) = Column(Modifier.fillMaxWidth()) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Lautstärke der Stimme", Modifier.weight(1f), fontSize = 16.sp)
        Text("$volume %", style = num(22.sp))
    }
    Slider(volume.toFloat(), { onChange((it / 10).toInt() * 10) }, onValueChangeFinished = onDone, valueRange = 0f..CallerPlayer.MAX_VOLUME.toFloat(),
        colors = SliderDefaults.colors(thumbColor = C.cream, activeTrackColor = C.green, inactiveTrackColor = C.line))
}

@Composable fun Heading(text: String) = Text(text, Modifier.padding(top = 20.dp, bottom = 8.dp), style = num(22.sp))
@Composable fun Note(text: String, modifier: Modifier = Modifier, color: Color = C.dim) = Text(text, modifier, color = color, fontSize = 15.sp, lineHeight = 21.sp)

@Composable fun NoticeBar(text: String, onDismiss: () -> Unit) =
    Row(Modifier.fillMaxWidth().background(C.amber).clickable(onClick = onDismiss).padding(horizontal = 16.dp, vertical = 10.dp)) { Text(text, color = C.bg, fontSize = 15.sp, fontWeight = FontWeight.Medium) }

/** Einfache Unterseite mit Zurück-Knopf. */
@Composable fun Page(title: String, notice: String?, onDismiss: () -> Unit, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onBack, Modifier.heightIn(min = 48.dp)) { Text("‹ Zurück", color = C.cream, fontSize = 16.sp) }
            Text(title, Modifier.padding(start = 8.dp), style = num(24.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (notice != null) NoticeBar(notice, onDismiss)
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 32.dp), content = content)
        }
    }
