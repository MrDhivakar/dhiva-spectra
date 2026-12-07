package com.dhiva.spectra.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.dhiva.spectra.AppContainer
import com.dhiva.spectra.DhivaApp
import com.dhiva.spectra.core.*
import com.dhiva.spectra.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun fmtTime(ts: Long): String = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(ts))

abstract class BaseVm(app: Application) : AndroidViewModel(app) {
    protected val c: AppContainer = (app as DhivaApp).container
}

// ------------------------------------------------------------ Cellular

data class CellUi(
    val snap: CellSnapshot? = null, val history: List<Int> = emptyList(), val events: List<String> = emptyList(),
    val toSave: Observation? = null,
) {
    fun next(s: CellSnapshot): CellUi {
        val reg = s.cells.firstOrNull { it.registered }
        val prev = snap?.cells?.firstOrNull { it.registered }
        val ev = events.toMutableList()
        if (prev != null && reg != null && prev.cellId != reg.cellId)
            ev.add(0, "${fmtTime(s.ts)}  Serving cell changed: ${prev.cellId ?: "?"} to ${reg.cellId ?: "?"}")
        if (snap?.generation != null && s.generation != null && snap.generation != s.generation)
            ev.add(0, "${fmtTime(s.ts)}  Network type changed: ${snap.generation} to ${s.generation}")
        val dbm = reg?.dbm
        val hist = if (dbm != null) (history + dbm).takeLast(90) else history
        val changed = dbm != null && (prev?.dbm != dbm || prev.cellId != reg.cellId)
        val save = if (changed) Observation(ts = s.ts, source = "CELL", name = s.operatorName,
            ident = reg?.cellId, rssi = dbm, detail = "${reg?.tech} gen=${s.generation} rsrp=${reg?.rsrp} rsrq=${reg?.rsrq} tac/lac=${reg?.area}") else null
        return copy(snap = s, history = hist, events = ev.take(30), toSave = save)
    }
}

class CellularViewModel(app: Application) : BaseVm(app) {
    private val repo = CellularRepository(app)
    val ui: StateFlow<CellUi> = repo.snapshots()
        .scan(CellUi()) { acc, s -> acc.next(s) }
        .onEach { u ->
            u.toSave?.let { c.db.dao().insert(it) }
            c.hub.cellGen.value = u.snap?.generation
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), CellUi())

    private var lastGen: String? = null
    init {
        viewModelScope.launch {
            ui.collect { u ->
                val g = u.snap?.generation
                if (g != null) {
                    val f = SecurityAnalyzer.cellular(lastGen, g)
                    if (f.isNotEmpty()) c.hub.cellFindings.value = (f + c.hub.cellFindings.value).take(10)
                    lastGen = g
                }
            }
        }
    }
}

// ------------------------------------------------------------ Wi-Fi

data class WifiUi(
    val results: List<WifiObs> = emptyList(), val scanning: Boolean = false, val throttled: Boolean = false,
    val lastScan: Long? = null, val history: Map<String, List<Int>> = emptyMap(), val selected: String? = null,
    val enabled: Boolean = true, val supported: Boolean = true,
)

class WifiViewModel(app: Application) : BaseVm(app) {
    private val repo = WifiRepository(app)
    private val _ui = MutableStateFlow(WifiUi(enabled = repo.enabled(), supported = repo.supported()))
    val ui: StateFlow<WifiUi> = _ui
    private var job: Job? = null
    private val saved = mutableSetOf<String>()

    fun select(bssid: String?) = _ui.update { it.copy(selected = bssid) }

    fun scan() {
        job?.cancel()
        job = viewModelScope.launch {
            _ui.update { it.copy(scanning = true, enabled = repo.enabled(), supported = repo.supported(), throttled = false) }
            c.hub.wifiScanning.value = true
            if (repo.enabled()) {
                withTimeoutOrNull(12_000) {
                    repo.scan().onEach { publish(it) }.first { it.fresh || it.throttled }
                }
            }
            c.hub.wifiScanning.value = false
            _ui.update { it.copy(scanning = false) }
        }
    }

    private suspend fun publish(u: WifiScanUpdate) {
        val sorted = u.results.sortedByDescending { it.rssi }
        _ui.update { st ->
            val h = st.history.toMutableMap()
            if (u.fresh) sorted.forEach { h[it.bssid] = ((h[it.bssid] ?: emptyList()) + it.rssi).takeLast(30) }
            st.copy(results = sorted, throttled = u.throttled, lastScan = if (u.fresh) System.currentTimeMillis() else st.lastScan, history = h)
        }
        c.hub.wifi.value = sorted
        if (u.fresh) {
            c.hub.wifiTime.value = System.currentTimeMillis()
            c.db.dao().insertAll(sorted.map {
                Observation(ts = it.ts, source = "WIFI", name = it.ssid, ident = it.bssid, rssi = it.rssi,
                    detail = "${it.band} ch${it.channel} ${it.security}")
            })
        }
    }

    override fun onCleared() { c.hub.wifiScanning.value = false }
}

// ------------------------------------------------------------ Bluetooth LE

data class DevicesUi(
    val devices: Map<String, BleObs> = emptyMap(), val scanning: Boolean = false, val error: String? = null,
    val lastScan: Long? = null,
)

class DevicesViewModel(app: Application) : BaseVm(app) {
    val scanner = BleScanner(app)
    private val _ui = MutableStateFlow(DevicesUi())
    val ui: StateFlow<DevicesUi> = _ui
    private var job: Job? = null

    fun start() {
        if (job?.isActive == true) return
        _ui.value = DevicesUi(scanning = true)
        c.hub.bleScanning.value = true
        job = viewModelScope.launch {
            val seen = mutableSetOf<String>()
            try {
                withTimeoutOrNull(30_000) { // auto-stop after 30 s to save battery
                    scanner.scan().collect { o ->
                        _ui.update { it.copy(devices = it.devices + (o.address to o), lastScan = o.ts) }
                        c.hub.ble.value = _ui.value.devices.values.sortedByDescending { it.rssi }
                        c.hub.bleTime.value = o.ts
                        if (seen.add(o.address)) c.db.dao().insert(Observation(ts = o.ts, source = "BLE", name = o.name, ident = o.address, rssi = o.rssi, detail = "BLE advertisement"))
                    }
                }
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { _ui.update { it.copy(error = e.message ?: "Scan failed") } }
            finish()
        }
    }

    fun stop() { job?.cancel(); finish() }
    private fun finish() { c.hub.bleScanning.value = false; _ui.update { it.copy(scanning = false) } }
    override fun onCleared() { c.hub.bleScanning.value = false }
}

// ------------------------------------------------------------ IP tools

data class IpUi(
    val local4: List<String> = emptyList(), val local6: List<String> = emptyList(),
    val online: Boolean = true, val busy: Boolean = false, val info: IpInfo? = null, val error: String? = null,
    val dns: String? = null, val latency: LatencyStats? = null, val latencyHost: String? = null,
    val lan: List<Pair<String, String?>> = emptyList(), val lanScanning: Boolean = false, val lanNote: String? = null,
    val checkResult: String? = null,
)

class IpViewModel(app: Application) : BaseVm(app) {
    private val repo = NetRepository(app)
    private val _ui = MutableStateFlow(IpUi())
    val ui: StateFlow<IpUi> = _ui
    private var lanJob: Job? = null

    init {
        refreshLocal()
        viewModelScope.launch {
            c.settings.flow.first().ipCache?.let { raw -> IpParse.ipwho(raw, 0)?.let { i -> _ui.update { it.copy(info = i) } } }
        }
    }

    fun refreshLocal() {
        val (v4, v6) = repo.localAddresses()
        _ui.update { it.copy(local4 = v4, local6 = v6, online = repo.online()) }
    }

    /** Call only after the user consented to external lookups. */
    fun lookup(ip: String?) = viewModelScope.launch {
        if (ip != null && !IpParse.validIp.matches(ip)) { _ui.update { it.copy(error = "That does not look like an IP address.") }; return@launch }
        _ui.update { it.copy(busy = true, error = null) }
        try {
            val raw = repo.lookupRaw(ip)
            val info = IpParse.ipwho(raw, System.currentTimeMillis())
            if (info == null) _ui.update { it.copy(busy = false, error = "Lookup service returned no result.") }
            else {
                if (ip == null) c.settings.set(SettingsStore.K.ipCache, raw)
                _ui.update { it.copy(busy = false, info = info) }
            }
        } catch (e: Exception) { _ui.update { it.copy(busy = false, error = "Lookup failed: ${e.message ?: "offline?"}") } }
    }

    fun dns(host: String) = viewModelScope.launch {
        if (host.isBlank()) return@launch
        _ui.update { it.copy(dns = "Resolving…") }
        val r = try { repo.dns(host.trim()).joinToString("\n") } catch (e: Exception) { "Could not resolve: ${e.message}" }
        _ui.update { it.copy(dns = r) }
    }

    fun latency(host: String) = viewModelScope.launch {
        if (host.isBlank()) return@launch
        _ui.update { it.copy(busy = true, latency = null, latencyHost = host.trim()) }
        val r = repo.tcpLatency(host.trim())
        _ui.update { it.copy(busy = false, latency = r) }
    }

    fun startLan() {
        refreshLocal()
        val ip = _ui.value.local4.firstOrNull { LanMath.isPrivateV4(it) }
        if (ip == null) { _ui.update { it.copy(lanNote = "No private IPv4 address on this device (is Wi-Fi connected?). Discovery was not started.") }; return }
        lanJob?.cancel()
        _ui.update { it.copy(lan = emptyList(), lanScanning = true, lanNote = "Scanning ${LanMath.base24(ip)}.1-254 (assumes a /24 network)…") }
        lanJob = viewModelScope.launch {
            repo.sweep(LanMath.base24(ip)) { found, host -> _ui.update { st -> st.copy(lan = (st.lan + (found to host)).sortedBy { p -> p.first.substringAfterLast('.').toInt() }) } }
            _ui.update { it.copy(lanScanning = false, lanNote = "Finished. Devices that block pings, or networks with client isolation, will not appear. MAC addresses are not available to apps on modern Android.") }
        }
    }

    fun stopLan() { lanJob?.cancel(); _ui.update { it.copy(lanScanning = false, lanNote = "Stopped.") } }

    fun check(ip: String) = viewModelScope.launch {
        if (!IpParse.validIp.matches(ip.trim())) { _ui.update { it.copy(checkResult = "Enter a valid IP address.") }; return@launch }
        val (ok, host) = repo.reachable(ip.trim())
        _ui.update { it.copy(checkResult = (if (ok) "Reachable" else "No response (it may block pings, or be isolated)") + (host?.let { h -> " · $h" } ?: "")) }
    }
}

// ------------------------------------------------------------ Security

data class SecUi(val dns: DnsDiag? = null, val wifi: List<Finding> = emptyList(), val cell: List<Finding> = emptyList(), val gen: String? = null)

class SecurityViewModel(app: Application) : BaseVm(app) {
    private val repo = NetRepository(app)
    private val dns = MutableStateFlow<DnsDiag?>(repo.dnsDiag())
    fun refresh() { dns.value = repo.dnsDiag() }
    val ui: StateFlow<SecUi> = combine(dns, c.hub.wifi, c.hub.cellFindings, c.hub.cellGen) { d, w, cf, g ->
        SecUi(d, SecurityAnalyzer.wifi(w), cf, g)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SecUi())
}

// ------------------------------------------------------------ Reports

class ReportsViewModel(app: Application) : BaseVm(app) {
    val filter = MutableStateFlow("ALL")
    @OptIn(ExperimentalCoroutinesApi::class)
    val rows: StateFlow<List<Observation>> = filter.flatMapLatest {
        if (it == "ALL") c.db.dao().recent(300) else c.db.dao().bySource(it, 300)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    suspend fun csv(): String = ReportWriter.csv(c.db.dao().all())
    suspend fun pdfLines(): List<String> = ReportWriter.lines(c.db.dao().all())
    fun securityLines(): List<String> {
        val f = SecurityAnalyzer.wifi(c.hub.wifi.value) + c.hub.cellFindings.value
        return listOf("DHIVA SPECTRA - security report", "Based on the most recent scan in this session. Indicators are warnings, not proof of attack.", "") +
            (if (f.isEmpty()) listOf("No findings (or no Wi-Fi scan has been run yet).") else f.flatMap { listOf("[${it.severity}] ${it.title}", "    ${it.detail}") })
    }
    fun deleteAll() = viewModelScope.launch { c.db.dao().deleteAll() }
}
