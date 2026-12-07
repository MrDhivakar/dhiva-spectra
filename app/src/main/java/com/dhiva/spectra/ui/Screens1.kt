package com.dhiva.spectra.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.dhiva.spectra.AppContainer
import com.dhiva.spectra.R
import com.dhiva.spectra.core.*
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

@Composable
fun OnboardingScreen(c: AppContainer) {
    val scope = rememberCoroutineScope()
    ScreenColumn {
        Text("DHIVA SPECTRA", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
        Text(stringResource(R.string.tagline))
        SectionCard("What this app does") {
            Text("It shows what your own phone can really measure: cellular status, Wi-Fi scans, Bluetooth LE advertisements, IP and DNS tools, and simple security indicators.")
        }
        SectionCard("What it does not do") {
            Text("It never invents results. If your phone, Android version or a permission blocks something, the screen says so. A normal phone cannot see all nearby radio signals, find every device, or sense people through walls.")
        }
        SectionCard("Privacy") {
            Text("Data stays on this device. No account, ads or analytics. Internet lookups (public IP, geolocation) happen only after you allow them. Permissions are requested only when you open a feature that needs one, with an explanation first.")
        }
        Button(onClick = { scope.launch { c.settings.set(com.dhiva.spectra.data.SettingsStore.K.onboarded, true) } }, Modifier.fillMaxWidth()) { Text("Get started") }
    }
}

@Composable
fun HomeScreen(c: AppContainer) {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    val statuses = remember(tick) { Statuses.all(ctx) }
    val count by remember { c.db.dao().count() }.collectAsStateWithLifecycle(0)
    ScreenColumn {
        Text("DHIVA SPECTRA", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
        Text(stringResource(R.string.tagline), color = MaterialTheme.colorScheme.onSurfaceVariant)
        statuses.forEach { s -> SectionCard(s.name) { StatusChip(s.av); Note(s.note) } }
        SectionCard("Local data") {
            KeyValue("Saved observations", "$count")
            Note("Everything shown comes from this phone's APIs or from lookups you approved. This build has no demo data.")
        }
        OutlinedButton(onClick = { tick++ }) { Text("Refresh status") }
    }
}

@Composable
fun CellularScreen(vm: CellularViewModel = viewModel()) {
    PermissionGate(Perms.cellular,
        "Phone-state permission lets Android tell this app your network type, operator and SIM slots. " +
            "Android also requires location permission before it reveals cell identity and per-cell signal. This app does not read your GPS position.") {
        val ui by vm.ui.collectAsStateWithLifecycle()
        val s = ui.snap
        ScreenColumn {
            if (s == null) { CircularProgressIndicator(); Note("Reading cellular state…") } else {
                SectionCard("Network") {
                    StatusChip(s.status)
                    KeyValue("Network type", s.generation ?: "Unavailable")
                    KeyValue("Network operator", s.operatorName ?: "Unavailable")
                    KeyValue("SIM operator", s.simOperator ?: "Unavailable")
                    KeyValue("Roaming", s.roaming?.let { if (it) "Yes" else "No" } ?: "Unavailable")
                    KeyValue("Data connection", s.dataState ?: "Unavailable")
                    if (s.subscriptions.isNotEmpty()) s.subscriptions.forEach { KeyValue("SIM", it) } else KeyValue("SIM slots", "Unavailable")
                    s.notes.forEach { Note("• $it") }
                }
                s.cells.forEach { c ->
                    SectionCard("${c.tech} · ${if (c.registered) "serving" else "neighbour"}") {
                        KeyValue("Signal", c.dbm.fmt("dBm")); KeyValue("RSRP", c.rsrp.fmt("dBm")); KeyValue("RSRQ", c.rsrq.fmt("dB"))
                        KeyValue("RSSI", c.rssi.fmt("dBm")); KeyValue("SINR", c.sinr.fmt("dB"))
                        KeyValue("MCC / MNC", "${c.mcc ?: "?"} / ${c.mnc ?: "?"}")
                        KeyValue("Cell ID", c.cellId ?: "Unavailable"); KeyValue("TAC / LAC", c.area ?: "Unavailable")
                    }
                }
                SectionCard("Serving-cell signal history") { LineChart(ui.history) }
                SectionCard("Cell and network changes (this session)") {
                    if (ui.events.isEmpty()) Note("No changes observed yet.") else ui.events.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
                SectionCard("Tower location") {
                    Note("Not shown. This build has no verified tower database and does not query one, and it never estimates or invents coordinates. Cell ID, TAC and MCC/MNC above are the raw identifiers.")
                }
            }
        }
    }
}

@Composable
fun RadarScreen(c: AppContainer) {
    val ctx = LocalContext.current
    val wifi by c.hub.wifi.collectAsStateWithLifecycle(); val ble by c.hub.ble.collectAsStateWithLifecycle()
    val wTime by c.hub.wifiTime.collectAsStateWithLifecycle(); val bTime by c.hub.bleTime.collectAsStateWithLifecycle()
    val wScan by c.hub.wifiScanning.collectAsStateWithLifecycle(); val bScan by c.hub.bleScanning.collectAsStateWithLifecycle()
    val gen by c.hub.cellGen.collectAsStateWithLifecycle()
    val active = wScan || bScan
    val sweepDeg = if (active) rememberInfiniteTransition(label = "sweep").animateFloat(0f, 360f,
        infiniteRepeatable(tween(3000, easing = LinearEasing)), label = "deg").value else 0f
    val ring = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
    val wifiTop = wifi.take(25); val bleTop = ble.take(25)
    ScreenColumn {
        Canvas(Modifier.fillMaxWidth().aspectRatio(1f)) {
            val r = min(size.width, size.height) / 2f - 8f; val ctr = Offset(size.width / 2, size.height / 2)
            for (i in 1..4) drawCircle(ring, r * i / 4f, ctr, style = Stroke(2f))
            if (active) {
                val rad = Math.toRadians(sweepDeg.toDouble())
                drawLine(Cyan, ctr, Offset(ctr.x + r * cos(rad).toFloat(), ctr.y + r * sin(rad).toFloat()), strokeWidth = 4f)
            }
            fun place(i: Int, n: Int, rssi: Int): Offset {
                val dist = r * (1f - WifiMath.quality(rssi) / 100f * 0.9f)
                val a = 2 * Math.PI * i / n.coerceAtLeast(1)
                return Offset(ctr.x + dist * cos(a).toFloat(), ctr.y + dist * sin(a).toFloat())
            }
            wifiTop.forEachIndexed { i, o -> drawCircle(Cyan, 9f, place(i, wifiTop.size, o.rssi)) }
            bleTop.forEachIndexed { i, o ->
                val p = place(i, bleTop.size, o.rssi) + Offset(0f, 0f)
                drawRect(Color(0xFFFBBF24), Offset(p.x - 8f, p.y - 8f), Size(16f, 16f))
            }
        }
        Note("Distance from the centre reflects signal strength only (closer to the centre = stronger RSSI). The angle is just spacing to avoid overlap and carries NO direction information. The sweep animates only while a real scan is running.")
        SectionCard("Legend and sources") {
            Text("● Cyan circles: Wi-Fi access points (${wifi.size})"); Text("■ Amber squares: Bluetooth LE advertisers (${ble.size})")
            KeyValue("Wi-Fi last scan", wTime?.let { fmtTime(it) } ?: "Not scanned yet (use the Wi-Fi tab)")
            KeyValue("Bluetooth last result", bTime?.let { fmtTime(it) } ?: "Not scanned yet (use the Devices tab)")
            KeyValue("Cellular", gen ?: "No reading yet (open the Cellular tab)")
            Statuses.wifi(ctx).let { if (it.av != Availability.AVAILABLE) Note("Wi-Fi: ${it.av.label} - ${it.note}") }
            Statuses.bluetooth(ctx).let { if (it.av != Availability.AVAILABLE) Note("Bluetooth: ${it.av.label} - ${it.note}") }
        }
        if (wifi.isEmpty() && ble.isEmpty()) Note("Nothing to plot. The radar only shows real observations, never placeholders.")
        wifiTop.forEach { Text("Wi-Fi ${it.ssid} · ${it.rssi} dBm · ${fmtTime(it.ts)}", style = MaterialTheme.typography.bodySmall) }
        bleTop.forEach { Text("BLE ${it.name ?: it.address} · ${it.rssi} dBm · ${fmtTime(it.ts)}", style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
fun RadioScreen() {
    val ctx = LocalContext.current
    val st = remember { Statuses.rtl(ctx) }
    val usb = remember { Statuses.usbDevices(ctx) }
    ScreenColumn {
        SectionCard("Radio frequency analysis") { StatusChip(st.av); Text(st.note) }
        SectionCard("Spectrum and waterfall") {
            Note("No data source is connected, so no spectrum or waterfall is drawn. Charts will only appear for real samples from a supported receiver; nothing is simulated.")
        }
        SectionCard("Hardware compatibility check") {
            if (usb.isEmpty()) Note("No USB devices attached (or this phone has no USB host).")
            usb.forEach { (name, ids, known) -> KeyValue(ids, if (known) "RTL-SDR family" else "Not a known SDR"); Note(name) }
            Note("Frequency range, sample rate and gain would be read from the connected tuner. Supporting RTL-SDR needs a USB driver library that this build does not include.")
        }
        SectionCard("What a phone cannot do") {
            Text("The phone's cellular modem does not expose nearby radio transmissions to apps. This app does not intercept, decode or decrypt anyone's communications.")
        }
    }
}

@Composable
fun SensingScreen() = ScreenColumn {
    StatusChip(Availability.HARDWARE_REQUIRED)
    SectionCard("Wi-Fi CSI sensing (experimental)") {
        Text("Channel State Information describes how a Wi-Fi signal changes across subcarriers. Android does not give apps CSI. It needs a compatible external device (for example certain ESP32 or specially patched Wi-Fi chipsets) streaming data to the phone.")
    }
    SectionCard("Status of this build") {
        Note("No CSI input is implemented, so there are no graphs and no motion/no-motion estimate. Nothing is simulated.")
        Note("Ordinary Wi-Fi scanning (signal strength) cannot detect people, count them, identify them or locate them in a room. This app does not provide through-wall or covert sensing.")
        Note("Any future laboratory test mode would be limited to your own test area with consent from everyone present.")
    }
}
