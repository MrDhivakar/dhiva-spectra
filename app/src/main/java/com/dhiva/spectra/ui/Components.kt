package com.dhiva.spectra.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.dhiva.spectra.core.Availability
import com.dhiva.spectra.core.Perms

val Cyan = Color(0xFF22D3EE)
val ElectricBlue = Color(0xFF3B82F6)

private val DarkColors = darkColorScheme(
    primary = Cyan, onPrimary = Color.Black, secondary = ElectricBlue,
    background = Color(0xFF05080F), surface = Color(0xFF0A1020), surfaceVariant = Color(0xFF111A2E),
    onSurface = Color(0xFFE6EEF8), onBackground = Color(0xFFE6EEF8), onSurfaceVariant = Color(0xFF9FB3CC),
)
private val LightColors = lightColorScheme(
    primary = Color(0xFF0369A1), secondary = Color(0xFF2563EB), background = Color(0xFFF4F8FC),
    surface = Color.White, surfaceVariant = Color(0xFFE3EDF7),
)

@Composable
fun DhivaTheme(mode: String, content: @Composable () -> Unit) {
    val dark = when (mode) { "dark" -> true; "light" -> false; else -> androidx.compose.foundation.isSystemInDarkTheme() }
    MaterialTheme(colorScheme = if (dark) DarkColors else LightColors, content = content)
}

@Composable
fun ScreenColumn(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
}

@Composable
fun SectionCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}

@Composable
fun KeyValue(k: String, v: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(k, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        Text(v, Modifier.weight(1f), textAlign = TextAlign.End, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun Note(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
fun StatusChip(a: Availability) {
    val color = when (a) {
        Availability.AVAILABLE -> Color(0xFF34D399)
        Availability.PERMISSION_REQUIRED -> Cyan
        Availability.OFFLINE, Availability.DISABLED -> Color(0xFFFBBF24)
        else -> Color(0xFFF87171)
    }
    Surface(color = color.copy(alpha = 0.18f), shape = MaterialTheme.shapes.small) {
        Text(a.label, Modifier.padding(horizontal = 10.dp, vertical = 4.dp), color = color, style = MaterialTheme.typography.labelMedium)
    }
}

fun Int?.fmt(unit: String = ""): String = this?.let { "$it $unit".trim() } ?: "Unavailable"

@Composable
fun LineChart(values: List<Int>, unit: String = "dBm", modifier: Modifier = Modifier.fillMaxWidth().height(120.dp)) {
    if (values.size < 2) { Note("Collecting samples… (needs at least 2 real readings)"); return }
    val line = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
    Canvas(modifier) {
        val min = values.min() - 3f; val max = values.max() + 3f
        val range = (max - min).coerceAtLeast(1f)
        drawLine(grid, Offset(0f, 0f), Offset(size.width, 0f)); drawLine(grid, Offset(0f, size.height), Offset(size.width, size.height))
        val path = Path()
        values.forEachIndexed { i, v ->
            val x = size.width * i / (values.size - 1); val y = size.height * (1 - (v - min) / range)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, line, style = Stroke(width = 4f))
    }
    Note("min ${values.min()} / max ${values.max()} $unit over the last ${values.size} readings")
}

/** Shows [content] only when [perms] are granted; otherwise explains why they are needed. */
@Composable
fun PermissionGate(perms: Array<String>, why: String, content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    var granted by remember { mutableStateOf(Perms.has(ctx, perms)) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted = Perms.has(ctx, perms) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) granted = Perms.has(ctx, perms) }
        owner.lifecycle.addObserver(o); onDispose { owner.lifecycle.removeObserver(o) }
    }
    if (granted) content() else ScreenColumn {
        StatusChip(Availability.PERMISSION_REQUIRED)
        SectionCard("Why this permission is needed") {
            Text(why)
            Button(onClick = { launcher.launch(perms) }) { Text("Grant permission") }
            OutlinedButton(onClick = { openAppSettings(ctx) }) { Text("Open app settings") }
            Note("If you denied the prompt twice, Android will not show it again; use app settings.")
        }
    }
}

fun openAppSettings(ctx: android.content.Context) {
    ctx.startActivity(Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

@Composable
fun ConsentDialog(text: String, onYes: () -> Unit, onNo: () -> Unit) {
    AlertDialog(onDismissRequest = onNo, title = { Text("Network request consent") }, text = { Text(text) },
        confirmButton = { TextButton(onClick = onYes) { Text("Allow") } },
        dismissButton = { TextButton(onClick = onNo) { Text("Cancel") } })
}
