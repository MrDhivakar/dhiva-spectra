package com.dhiva.spectra.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas as ACanvas
import android.graphics.Paint
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.dhiva.spectra.core.*
import com.dhiva.spectra.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

class HeatmapViewModel(app: Application) : BaseVm(app) {
    private val dao = c.db.heat()
    private val wifi = WifiRepository(app)
    val plans = dao.plans().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val selectedId = MutableStateFlow<Long?>(null)
    val status = MutableStateFlow<String?>(null)
    val busy = MutableStateFlow(false)

    @OptIn(ExperimentalCoroutinesApi::class)
    val points: StateFlow<List<HeatPoint>> = selectedId.flatMapLatest { id -> if (id == null) flowOf(emptyList()) else dao.points(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun select(id: Long?) { selectedId.value = id; status.value = null }

    fun createPlan(name: String, w: Double, h: Double) = viewModelScope.launch {
        selectedId.value = dao.insertPlan(FloorPlan(name = name.trim(), widthM = w, heightM = h, createdTs = System.currentTimeMillis()))
    }

    fun deletePlan(id: Long) = viewModelScope.launch { dao.deletePointsOfPlan(id); dao.deletePlan(id); if (selectedId.value == id) selectedId.value = null }
    fun deletePoint(id: Long) = viewModelScope.launch { dao.deletePoint(id) }

    /** Averages 3 real readings of the connected network's RSSI; records nothing if Wi-Fi is not connected. */
    fun record(planId: Long, x: Double, y: Double) = viewModelScope.launch {
        busy.value = true; status.value = null
        val samples = ArrayList<ConnectedWifi>()
        repeat(3) { wifi.connected()?.let { samples += it }; delay(500) }
        if (samples.isEmpty()) status.value = "Not connected to Wi-Fi (or Android hid the signal level), so nothing was recorded."
        else {
            val avg = samples.map { it.rssi }.average().toInt()
            dao.insertPoint(HeatPoint(planId = planId, x = x, y = y, rssi = avg, ssid = samples.first().ssid, bssid = samples.first().bssid, ts = System.currentTimeMillis()))
            status.value = "Recorded $avg dBm (average of ${samples.size} readings) at (%.1f, %.1f) m.".format(x, y)
        }
        busy.value = false
    }
}

object HeatRender {
    fun bitmap(plan: FloorPlan, g: Heatmap.Grid, pts: List<HeatPoint>, ppm: Int = 60): Bitmap {
        val w = (plan.widthM * ppm).toInt().coerceAtLeast(1); val h = (plan.heightM * ppm).toInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(w, h + 40, Bitmap.Config.ARGB_8888)
        val cv = ACanvas(bmp); cv.drawColor(0xFF111A2E.toInt())
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        for (r in 0 until g.rows) for (c in 0 until g.cols) {
            val v = g.at(c, r) ?: continue
            p.color = Heatmap.color(v)
            cv.drawRect((c * g.cellM * ppm).toFloat(), (r * g.cellM * ppm).toFloat(),
                minOf(((c + 1) * g.cellM * ppm).toFloat(), w.toFloat()), minOf(((r + 1) * g.cellM * ppm).toFloat(), h.toFloat()), p)
        }
        p.textSize = 14f
        pts.forEach { pt ->
            p.color = android.graphics.Color.WHITE; cv.drawCircle((pt.x * ppm).toFloat(), (pt.y * ppm).toFloat(), 6f, p)
            cv.drawText("${pt.rssi}", (pt.x * ppm).toFloat() + 8f, (pt.y * ppm).toFloat() - 8f, p)
        }
        p.color = android.graphics.Color.WHITE; p.textSize = 15f
        cv.drawText("${plan.name} ${plan.widthM}x${plan.heightM} m - ${pts.size} measured points; dark = no data (>${Heatmap.MAX_RANGE_M} m from a measurement)", 6f, h + 26f, p)
        return bmp
    }
}

@Composable
fun HeatmapScreen(vm: HeatmapViewModel = viewModel()) {
    PermissionGate(Perms.location,
        "Android requires location permission before it will tell an app the signal level and name of the Wi-Fi network you are connected to. Measurements stay on this device and your GPS position is not read.") {
        HeatmapContent(vm)
    }
}

@Composable
private fun HeatmapContent(vm: HeatmapViewModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val plans by vm.plans.collectAsStateWithLifecycle()
    val selId by vm.selectedId.collectAsStateWithLifecycle()
    val points by vm.points.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val plan = plans.firstOrNull { it.id == selId }
    var name by rememberSaveable { mutableStateOf("") }
    var wTxt by rememberSaveable { mutableStateOf("") }
    var hTxt by rememberSaveable { mutableStateOf("") }
    var formError by remember { mutableStateOf<String?>(null) }
    var sel by remember(selId) { mutableStateOf<Offset?>(null) } // metres

    val pts = remember(points) { points.map { Heatmap.P(it.x, it.y, it.rssi) } }
    val grid = remember(plan, pts) { plan?.let { Heatmap.grid(it.widthM, it.heightM, pts) } }
    val stats = remember(grid) { grid?.let { Heatmap.stats(it) } }
    val suggestion = remember(plan, pts, grid) { if (plan != null && grid != null) Heatmap.suggest(plan.widthM, plan.heightM, pts, grid) else null }

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        if (uri != null && plan != null && grid != null) scope.launch(Dispatchers.IO) {
            val b = HeatRender.bitmap(plan, grid, points)
            ctx.contentResolver.openOutputStream(uri)?.use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    ScreenColumn {
        SectionCard("Floor plans") {
            if (plans.isEmpty()) Note("No plans yet. Create one below, then walk the room and record real readings.")
            plans.forEach { p -> FilterChip(p.id == selId, { vm.select(p.id) }, label = { Text("${p.name} (${p.widthM} x ${p.heightM} m)") }) }
            OutlinedTextField(name, { name = it }, label = { Text("Plan name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(wTxt, { wTxt = it }, label = { Text("Width (m)") }, singleLine = true, modifier = Modifier.weight(1f))
                OutlinedTextField(hTxt, { hTxt = it }, label = { Text("Length (m)") }, singleLine = true, modifier = Modifier.weight(1f))
            }
            formError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button(onClick = {
                val w = wTxt.toDoubleOrNull(); val h = hTxt.toDoubleOrNull()
                formError = Heatmap.validPlan(name, w, h)
                if (formError == null) { vm.createPlan(name, w!!, h!!); name = ""; wTxt = ""; hTxt = "" }
            }) { Text("Create plan") }
        }
        if (plan != null && grid != null && stats != null) {
            SectionCard("Heatmap: ${plan.name}") {
                Note("Tap the plan where you are standing, then press Record. Colours are estimated from your real readings only within ${Heatmap.MAX_RANGE_M} m of a measurement; dark areas have no data.")
                Canvas(Modifier.fillMaxWidth().aspectRatio((plan.widthM / plan.heightM).toFloat())
                    .pointerInput(plan.id) { detectTapGestures { o -> sel = Offset((o.x / size.width * plan.widthM).toFloat(), (o.y / size.height * plan.heightM).toFloat()) } }) {
                    val sx = size.width / plan.widthM.toFloat(); val sy = size.height / plan.heightM.toFloat()
                    drawRect(Color(0xFF0A1020), size = size)
                    for (r in 0 until grid.rows) for (c in 0 until grid.cols) {
                        val v = grid.at(c, r) ?: continue
                        val x0 = (c * grid.cellM).toFloat() * sx; val y0 = (r * grid.cellM).toFloat() * sy
                        drawRect(Color(Heatmap.color(v)), Offset(x0, y0), Size(minOf(grid.cellM.toFloat() * sx, size.width - x0), minOf(grid.cellM.toFloat() * sy, size.height - y0)))
                    }
                    points.forEach { drawCircle(Color.White, 7f, Offset(it.x.toFloat() * sx, it.y.toFloat() * sy)); drawCircle(Color.Black, 7f, Offset(it.x.toFloat() * sx, it.y.toFloat() * sy), style = Stroke(2f)) }
                    sel?.let { drawCircle(Color(0xFF22D3EE), 14f, Offset(it.x * sx, it.y * sy), style = Stroke(4f)) }
                    suggestion?.let { s -> if (s.x != null && s.y != null) drawCircle(Color(0xFFA78BFA), 16f, Offset(s.x.toFloat() * sx, s.y.toFloat() * sy), style = Stroke(5f)) }
                }
                Note("Green strong (≥ ${Heatmap.STRONG_DBM} dBm) → red weak (≤ -85 dBm). White dots = real measurements. Cyan ring = selected position. Violet ring = suggested router area.")
                Button(onClick = { sel?.let { vm.record(plan.id, it.x.toDouble(), it.y.toDouble()) } }, enabled = sel != null && !busy) { Text(if (busy) "Measuring…" else "Record measurement here") }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                status?.let { Text(it) }
            }
            SectionCard("Coverage summary") {
                if (points.isEmpty()) Note("No measurements yet.") else {
                    KeyValue("Measurements", "${points.size}")
                    KeyValue("Area with data", "%.0f %%".format(stats.dataCoveragePct))
                    KeyValue("Average estimate", stats.avgRssi?.let { "%.0f dBm".format(it) } ?: "-")
                    KeyValue("Weak cells (< ${Heatmap.WEAK_DBM} dBm)", "${stats.weakCells}"); KeyValue("Strong cells", "${stats.strongCells}")
                }
            }
            suggestion?.let { SectionCard("Router placement suggestion") { Text(it.message) } }
            SectionCard("Measurements") {
                points.forEach { p ->
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text("(%.1f, %.1f) m · ${p.rssi} dBm · ${p.ssid ?: "?"} · ${fmtTime(p.ts)}".format(p.x, p.y), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { vm.deletePoint(p.id) }) { Text("Delete") }
                    }
                }
                Button(onClick = { exporter.launch("heatmap-${plan.name.filter { it.isLetterOrDigit() }.take(20)}.png") }, enabled = points.isNotEmpty()) { Text("Export heatmap image (PNG)") }
                OutlinedButton(onClick = { vm.deletePlan(plan.id) }) { Text("Delete this plan and its measurements") }
            }
        } else if (plans.isNotEmpty()) Note("Select a plan to begin.")
    }
}
