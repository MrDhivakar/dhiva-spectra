package com.dhiva.spectra.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.dhiva.spectra.AppContainer
import com.dhiva.spectra.core.*
import com.dhiva.spectra.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun WifiScreen(vm: WifiViewModel = viewModel()) {
    PermissionGate(Perms.location,
        "Android treats nearby Wi-Fi names as location-revealing, so it requires location permission before returning scan results. This app does not read your GPS position or send scan results anywhere.") {
        val ui by vm.ui.collectAsStateWithLifecycle()
        ScreenColumn {
            when {
                !ui.supported -> StatusChip(Availability.UNSUPPORTED)
                !ui.enabled -> { StatusChip(Availability.DISABLED); Note("Wi-Fi is off. Turn it on in system settings, then scan.") }
                else -> StatusChip(Availability.AVAILABLE)
            }
            Button(onClick = { vm.scan() }, enabled = !ui.scanning && ui.supported) { Text(if (ui.scanning) "Scanning…" else "Scan now") }
            Note("Android limits how often apps may scan (about 4 scans per 2 minutes in the foreground from Android 9). Results can come from Android's cache.")
            if (ui.throttled) Note("Android declined a new scan (throttled). Showing the most recent cached results.")
            ui.lastScan?.let { Note("Last fresh scan: ${fmtTime(it)}") }
            if (ui.results.isEmpty() && !ui.scanning) Note("No networks to show yet. Press Scan now; if still empty, check that location services are on.")

            if (ui.results.isNotEmpty()) {
                SectionCard("Channel congestion (access points per channel)") {
                    WifiMath.congestion(ui.results).entries.sortedByDescending { it.value }.take(8).forEach { (k, v) ->
                        KeyValue("${k.first} · ch ${k.second}", "$v AP${if (v > 1) "s" else ""}")
                    }
                    Note("Estimate based only on the access points this scan could see; it ignores traffic load and non-Wi-Fi interference.")
                }
                ui.results.forEach { o ->
                    Card(Modifier.fillMaxWidth().clickable { vm.select(if (ui.selected == o.bssid) null else o.bssid) },
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(o.ssid, style = MaterialTheme.typography.titleSmall)
                            Text("${o.rssi} dBm · quality ${WifiMath.quality(o.rssi)}% · ${o.band} · ch ${o.channel ?: "?"} · ${o.security}", style = MaterialTheme.typography.bodySmall)
                            LinearProgressIndicator(progress = { WifiMath.quality(o.rssi) / 100f }, Modifier.fillMaxWidth())
                            if (ui.selected == o.bssid) {
                                KeyValue("BSSID", o.bssid.ifBlank { "Not provided by Android" }); KeyValue("Frequency", "${o.freq} MHz")
                                LineChart(ui.history[o.bssid].orEmpty())
                            }
                        }
                    }
                }
                Note("Tap a network to see its signal history for this session.")
            }
        }
    }
}

@Composable
fun DevicesScreen(vm: DevicesViewModel = viewModel()) {
    PermissionGate(Perms.bluetooth,
        "Android requires Bluetooth scan permission to discover nearby Bluetooth LE advertisements and connect permission to read device names. " +
            "On Android 11 and older, location permission is required instead.") {
        val ui by vm.ui.collectAsStateWithLifecycle()
        val (av, note) = remember(ui.scanning) { vm.scanner.status() }
        ScreenColumn {
            StatusChip(av); Note(note)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.start() }, enabled = !ui.scanning && av == Availability.AVAILABLE) { Text("Start scan") }
                OutlinedButton(onClick = { vm.stop() }, enabled = ui.scanning) { Text("Stop") }
            }
            if (ui.scanning) { LinearProgressIndicator(Modifier.fillMaxWidth()); Note("Scanning… stops automatically after 30 seconds to save battery.") }
            ui.error?.let { Note("Error: $it") }
            Note("Only Bluetooth LE advertisements are listed. Many devices (and phones using address randomisation) are not discoverable, so this is not a list of every nearby device. Bluetooth Classic discovery is not implemented in this build.")
            if (ui.devices.isEmpty() && !ui.scanning) Note("No devices seen yet.")
            ui.devices.values.sortedByDescending { it.rssi }.forEach {
                SectionCard(it.name ?: "Unnamed device") {
                    KeyValue("Address (as advertised)", it.address); KeyValue("RSSI", "${it.rssi} dBm"); KeyValue("Last seen", fmtTime(it.ts))
                }
            }
        }
    }
}

@Composable
fun IpToolsScreen(c: AppContainer, vm: IpViewModel = viewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val settings by c.settings.flow.collectAsStateWithLifecycle(Settings())
    val scope = rememberCoroutineScope()
    var consentFor by remember { mutableStateOf<(() -> Unit)?>(null) }
    var dnsHost by rememberSaveable { mutableStateOf("") }
    var latHost by rememberSaveable { mutableStateOf("") }
    var lookupIp by rememberSaveable { mutableStateOf("") }
    var checkIp by rememberSaveable { mutableStateOf("") }

    fun needConsent(action: () -> Unit) { if (settings.consentExternal) action() else consentFor = action }

    consentFor?.let { act ->
        ConsentDialog("This sends a request to the public service ipwho.is. That service will see your public IP address (or the IP you typed) and your network connection. Nothing else from this app is sent. You can revoke consent in Settings.",
            onYes = { scope.launch { c.settings.set(SettingsStore.K.consent, true) }; consentFor = null; act() }, onNo = { consentFor = null })
    }

    ScreenColumn {
        if (!ui.online) { StatusChip(Availability.OFFLINE); Note("Offline: local addresses and LAN tools still work; lookups need internet.") }
        SectionCard("Local addresses (this phone)") {
            if (ui.local4.isEmpty() && ui.local6.isEmpty()) Note("No active network interface with an address.")
            ui.local4.forEach { KeyValue("IPv4", it) }; ui.local6.forEach { KeyValue("IPv6", it) }
            OutlinedButton(onClick = { vm.refreshLocal() }) { Text("Refresh") }
        }
        SectionCard("Public IP, ISP and approximate location") {
            Button(onClick = { needConsent { vm.lookup(null) } }, enabled = !ui.busy) { Text("Look up my public IP") }
            OutlinedTextField(lookupIp, { lookupIp = it }, label = { Text("Or look up another IP") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedButton(onClick = { needConsent { vm.lookup(lookupIp.trim()) } }, enabled = !ui.busy && lookupIp.isNotBlank()) { Text("Look up this IP") }
            if (ui.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            ui.error?.let { Note(it) }
            ui.info?.let { i ->
                KeyValue("IP", i.ip); KeyValue("Country", i.country ?: "Unknown"); KeyValue("Region", i.region ?: "Unknown")
                KeyValue("City", i.city ?: "Unknown"); KeyValue("Time zone", i.timezone ?: "Unknown")
                KeyValue("ISP", i.isp ?: "Unknown"); KeyValue("ASN", i.asn ?: "Unknown")
                Note("Source: ipwho.is. IP geolocation is approximate, often points to the ISP's hub rather than the user, and never reveals an exact address or GPS position. No map is shown in this build.")
            }
        }
        SectionCard("DNS lookup") {
            OutlinedTextField(dnsHost, { dnsHost = it }, label = { Text("Host name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Button(onClick = { vm.dns(dnsHost) }, enabled = dnsHost.isNotBlank()) { Text("Resolve (IPv4 + IPv6)") }
            ui.dns?.let { Text(it) }
            Note("Uses your current network's DNS resolver; works offline only for names already reachable on your network.")
        }
        SectionCard("Latency and packet loss (TCP 443)") {
            OutlinedTextField(latHost, { latHost = it }, label = { Text("Host name or IP") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Button(onClick = { vm.latency(latHost) }, enabled = latHost.isNotBlank() && !ui.busy) { Text("Measure (5 attempts)") }
            ui.latency?.let { l ->
                KeyValue("Target", ui.latencyHost ?: ""); KeyValue("Sent / received", "${l.sent} / ${l.received}")
                KeyValue("Loss", "%.0f %%".format(l.lossPercent))
                KeyValue("Min / avg / max", "${l.minMs ?: "-"} / ${l.avgMs?.let { "%.0f".format(it) } ?: "-"} / ${l.maxMs ?: "-"} ms")
            }
            Note("Android apps cannot send ICMP ping or raw-socket traceroute, so this times TCP connections to port 443. Traceroute and speed tests are not implemented in this build.")
        }
        SectionCard("Local network discovery (your own network)") {
            Note("Only run this on a network you own or are authorised to test. It sends a short reachability probe to each address in your /24, once, when you press Start.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.startLan() }, enabled = !ui.lanScanning) { Text("Start") }
                OutlinedButton(onClick = { vm.stopLan() }, enabled = ui.lanScanning) { Text("Stop") }
            }
            if (ui.lanScanning) LinearProgressIndicator(Modifier.fillMaxWidth())
            ui.lanNote?.let { Note(it) }
            ui.lan.forEach { (ip, host) -> KeyValue(ip, host ?: "hostname unavailable") }
            OutlinedTextField(checkIp, { checkIp = it }, label = { Text("Check one authorised IP") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedButton(onClick = { vm.check(checkIp) }, enabled = checkIp.isNotBlank()) { Text("Check reachability") }
            ui.checkResult?.let { Text(it) }
        }
    }
}

@Composable
fun SecurityScreen(vm: SecurityViewModel = viewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    ScreenColumn {
        SectionCard("Cellular indicators") {
            KeyValue("Current network type", ui.gen ?: "No reading (open the Cellular tab)")
            if (ui.cell.isEmpty()) Note("No downgrade or unusual change recorded this session.") else ui.cell.forEach { FindingRow(it) }
            Note("Indicators such as downgrades or cell changes have many harmless causes. They are not proof of interception, and this app cannot detect IMSI catchers.")
        }
        SectionCard("Wi-Fi findings (from your last Wi-Fi scan)") {
            if (ui.wifi.isEmpty()) Note("No findings. If you have not scanned yet, run a scan on the Wi-Fi tab first.") else ui.wifi.forEach { FindingRow(it) }
        }
        SectionCard("DNS diagnostics") {
            val d = ui.dns
            if (d == null) Note("Not read yet.") else {
                d.note?.let { Note(it) }
                if (d.servers.isEmpty()) KeyValue("DNS servers", "None reported") else d.servers.forEach { KeyValue("DNS server", it) }
                KeyValue("Private DNS (DoT)", d.privateDns?.let { if (it) "Active ${d.privateDnsName ?: ""}" else "Not active" } ?: "Unavailable on this Android version")
                Note("DNS servers handed out by an unknown network can redirect lookups. Compare them with your router's settings.")
            }
            OutlinedButton(onClick = { vm.refresh() }) { Text("Refresh") }
        }
        SectionCard("Router security checklist") {
            listOf("Change the default admin password.", "Use WPA3, or WPA2 with AES. Avoid WEP, WPA and TKIP.",
                "Use a long, unique Wi-Fi passphrase.", "Turn off WPS.", "Keep router firmware updated.",
                "Disable remote administration.", "Put guests and smart-home devices on a guest network.").forEach { Text("☐ $it") }
            Note("If you forgot your own router's password, check the label on the router or reset it to factory settings and set it up again. This app never recovers or reveals other people's Wi-Fi passwords.")
        }
    }
}

@Composable
fun FindingRow(f: Finding) {
    Column {
        Text("[${f.severity}] ${f.title}", style = MaterialTheme.typography.titleSmall)
        Note(f.detail)
    }
}

@Composable
fun ReportsScreen(c: AppContainer, vm: ReportsViewModel = viewModel()) {
    val ctx = LocalContext.current
    val rows by vm.rows.collectAsStateWithLifecycle()
    val filter by vm.filter.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf(false) }

    val csvLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) scope.launch(Dispatchers.IO) { val t = vm.csv(); ctx.contentResolver.openOutputStream(uri)?.use { it.write(t.toByteArray()) } }
    }
    val pdfLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) scope.launch(Dispatchers.IO) { val l = vm.pdfLines(); ctx.contentResolver.openOutputStream(uri)?.use { ReportWriter.pdf(l, it) } }
    }
    val secLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) scope.launch(Dispatchers.IO) { val l = vm.securityLines(); ctx.contentResolver.openOutputStream(uri)?.use { ReportWriter.pdf(l, it) } }
    }

    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("Delete all history?") },
        text = { Text("This permanently deletes every saved observation on this device.") },
        confirmButton = { TextButton(onClick = { vm.deleteAll(); confirm = false }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } })

    ScreenColumn {
        SectionCard("Export") {
            Button(onClick = { csvLauncher.launch("dhiva-spectra-history.csv") }) { Text("Export history as CSV") }
            Button(onClick = { pdfLauncher.launch("dhiva-spectra-history.pdf") }) { Text("Export history as PDF") }
            OutlinedButton(onClick = { secLauncher.launch("dhiva-spectra-security.pdf") }) { Text("Export security report (PDF)") }
            Note("Files are written only to the location you choose. Nothing is uploaded.")
        }
        SectionCard("History (latest 300)") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("ALL", "CELL", "WIFI", "BLE").forEach { f -> FilterChip(filter == f, { vm.filter.value = f }, label = { Text(f) }) }
            }
            if (filter == "CELL") LineChart(rows.mapNotNull { it.rssi }.reversed())
            if (rows.isEmpty()) Note("Nothing saved yet. Records appear after you run scans.")
            rows.take(100).forEach { Text("${fmtTime(it.ts)}  ${it.source}  ${it.name ?: "-"}  ${it.rssi ?: "-"} dBm", style = MaterialTheme.typography.bodySmall) }
            OutlinedButton(onClick = { confirm = true }) { Text("Delete all history") }
        }
    }
}
