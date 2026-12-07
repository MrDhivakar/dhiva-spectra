package com.dhiva.spectra.data

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.*
import android.content.*
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.telephony.*
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import com.dhiva.spectra.core.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.net.*

// ---------------------------------------------------------------- Cellular

data class CellReading(
    val tech: String, val registered: Boolean, val dbm: Int?, val rsrp: Int?, val rsrq: Int?, val rssi: Int?,
    val sinr: Int?, val cellId: String?, val area: String?, val mcc: String?, val mnc: String?,
)

data class CellSnapshot(
    val status: Availability, val generation: String?, val operatorName: String?, val simOperator: String?,
    val roaming: Boolean?, val dataState: String?, val subscriptions: List<String>,
    val cells: List<CellReading>, val notes: List<String>, val ts: Long = System.currentTimeMillis(),
)

private fun Int.ok(): Int? = if (this == Int.MAX_VALUE) null else this

class CellularRepository(private val ctx: Context) {
    private val tm = ctx.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager

    fun snapshots(): Flow<CellSnapshot> = flow { while (true) { emit(read()); delay(3000) } }.flowOn(Dispatchers.IO)

    private fun empty(a: Availability, note: String) =
        CellSnapshot(a, null, null, null, null, null, emptyList(), emptyList(), listOf(note))

    @SuppressLint("MissingPermission")
    fun read(): CellSnapshot {
        val t = tm
        if (t == null || !ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY))
            return empty(Availability.UNSUPPORTED, "This device has no telephony hardware.")
        if (!Perms.has(ctx, Perms.phone))
            return empty(Availability.PERMISSION_REQUIRED, "Phone-state permission is needed to read network type and operator.")
        val notes = mutableListOf<String>()
        if (t.simState == TelephonyManager.SIM_STATE_ABSENT) notes += "No SIM card detected; carrier fields may be empty."
        var gen: String? = null
        try { gen = NetType.generation(t.dataNetworkType) } catch (e: SecurityException) { notes += "Android blocked reading the network type." }

        var cells = emptyList<CellReading>()
        if (Perms.has(ctx, Perms.location)) {
            val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            if (lm != null && !LocationManagerCompat.isLocationEnabled(lm))
                notes += "Location services are off; Android hides cell information while they are off."
            try {
                cells = t.allCellInfo.orEmpty().mapNotNull { toReading(it) }
                if (cells.isEmpty()) notes += "Android returned no cell information (no signal, airplane mode, or the modem does not expose it)."
            } catch (e: SecurityException) { notes += "Android blocked reading cell information." }
        } else notes += "Cell ID and per-cell signal need location permission (Android policy)."
        notes += "Band and frequency are not shown: Android does not expose them reliably across devices."

        val subs = try {
            (ctx.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as SubscriptionManager)
                .activeSubscriptionInfoList.orEmpty().map { "Slot ${it.simSlotIndex + 1}: ${it.carrierName}" }
        } catch (e: Exception) { emptyList() }

        val ds = try {
            when (t.dataState) {
                TelephonyManager.DATA_CONNECTED -> "Connected"
                TelephonyManager.DATA_CONNECTING -> "Connecting"
                TelephonyManager.DATA_SUSPENDED -> "Suspended"
                else -> "Disconnected"
            }
        } catch (e: Exception) { null }

        return CellSnapshot(
            Availability.AVAILABLE, gen, t.networkOperatorName.takeIf { it.isNotBlank() },
            t.simOperatorName.takeIf { it.isNotBlank() }, t.isNetworkRoaming, ds, subs, cells, notes,
        )
    }

    private fun mcc(modern: () -> String?, legacy: Int): String? =
        if (Build.VERSION.SDK_INT >= 28) modern() else legacy.ok()?.toString()

    @Suppress("DEPRECATION")
    private fun toReading(ci: CellInfo): CellReading? {
        if (Build.VERSION.SDK_INT >= 29 && ci is CellInfoNr) return nr(ci)
        return when (ci) {
            is CellInfoLte -> {
                val id = ci.cellIdentity; val s = ci.cellSignalStrength
                CellReading("LTE", ci.isRegistered, s.dbm.ok(), s.rsrp.ok(), s.rsrq.ok(),
                    if (Build.VERSION.SDK_INT >= 29) s.rssi.ok() else null, s.rssnr.ok(),
                    id.ci.ok()?.toString(), id.tac.ok()?.toString(),
                    mcc({ id.mccString }, id.mcc), mcc({ id.mncString }, id.mnc))
            }
            is CellInfoWcdma -> {
                val id = ci.cellIdentity
                CellReading("WCDMA (3G)", ci.isRegistered, ci.cellSignalStrength.dbm.ok(), null, null, ci.cellSignalStrength.dbm.ok(), null,
                    id.cid.ok()?.toString(), id.lac.ok()?.toString(), mcc({ id.mccString }, id.mcc), mcc({ id.mncString }, id.mnc))
            }
            is CellInfoGsm -> {
                val id = ci.cellIdentity
                CellReading("GSM (2G)", ci.isRegistered, ci.cellSignalStrength.dbm.ok(), null, null, ci.cellSignalStrength.dbm.ok(), null,
                    id.cid.ok()?.toString(), id.lac.ok()?.toString(), mcc({ id.mccString }, id.mcc), mcc({ id.mncString }, id.mnc))
            }
            else -> null
        }
    }

    @Suppress("NewApi")
    private fun nr(ci: CellInfoNr): CellReading? {
        val id = ci.cellIdentity as? CellIdentityNr ?: return null
        val s = ci.cellSignalStrength as? CellSignalStrengthNr ?: return null
        return CellReading("NR (5G)", ci.isRegistered, s.dbm.ok(), s.ssRsrp.ok(), s.ssRsrq.ok(), null, s.ssSinr.ok(),
            id.nci.takeIf { it != Long.MAX_VALUE }?.toString(), id.tac.ok()?.toString(), id.mccString, id.mncString)
    }
}

// ---------------------------------------------------------------- Wi-Fi

data class WifiScanUpdate(val results: List<WifiObs>, val fresh: Boolean, val throttled: Boolean)

data class ConnectedWifi(val ssid: String, val bssid: String?, val rssi: Int)

class WifiRepository(private val ctx: Context) {
    private val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? android.net.wifi.WifiManager

    fun supported() = wm != null

    /** RSSI of the currently connected network, or null if not connected / hidden by Android. */
    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun connected(): ConnectedWifi? = try {
        val i = wm?.connectionInfo
        if (i == null || wm?.isWifiEnabled != true || i.networkId == -1 || i.rssi <= -127) null
        else ConnectedWifi(i.ssid.orEmpty().trim('"'), i.bssid, i.rssi)
    } catch (e: SecurityException) { null }
    fun enabled() = wm?.isWifiEnabled == true

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun current(): List<WifiObs> = try {
        val now = System.currentTimeMillis()
        wm?.scanResults.orEmpty().map {
            WifiObs(it.SSID.orEmpty().ifBlank { "<hidden>" }, it.BSSID.orEmpty(), it.frequency, WifiMath.channel(it.frequency),
                WifiMath.band(it.frequency), it.level, WifiMath.security(it.capabilities.orEmpty()), now)
        }
    } catch (e: SecurityException) { emptyList() }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun scan(): Flow<WifiScanUpdate> = callbackFlow {
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) { trySend(WifiScanUpdate(current(), true, false)) }
        }
        ContextCompat.registerReceiver(ctx, r, IntentFilter(android.net.wifi.WifiManager.SCAN_RESULTS_AVAILABLE_ACTION),
            ContextCompat.RECEIVER_NOT_EXPORTED)
        trySend(WifiScanUpdate(current(), false, false)) // cached results from Android's last scan
        val accepted = try { wm?.startScan() ?: false } catch (e: SecurityException) { false }
        if (!accepted) trySend(WifiScanUpdate(current(), false, true))
        awaitClose { ctx.unregisterReceiver(r) }
    }
}

// ---------------------------------------------------------------- Bluetooth LE

class BleScanner(private val ctx: Context) {
    private val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    fun status(): Pair<Availability, String> = when {
        adapter == null || !ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE) ->
            Availability.UNSUPPORTED to "This device has no Bluetooth LE hardware."
        adapter.isEnabled.not() -> Availability.DISABLED to "Bluetooth is turned off."
        !Perms.has(ctx, Perms.bluetooth) -> Availability.PERMISSION_REQUIRED to "Bluetooth scan permission is required."
        else -> Availability.AVAILABLE to "Ready to scan."
    }

    @SuppressLint("MissingPermission")
    fun scan(): Flow<BleObs> = callbackFlow {
        val scanner = adapter?.bluetoothLeScanner
        if (scanner == null) { close(IllegalStateException("Bluetooth LE scanner unavailable (Bluetooth may be off).")); return@callbackFlow }
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, r: ScanResult) {
                val name = try { r.device.name } catch (e: SecurityException) { null }
                trySend(BleObs(r.device.address, name, r.rssi, System.currentTimeMillis()))
            }
            override fun onScanFailed(errorCode: Int) { close(IllegalStateException("BLE scan failed (code $errorCode).")) }
        }
        try {
            scanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_BALANCED).build(), cb)
        } catch (e: SecurityException) { close(e); return@callbackFlow }
        awaitClose { try { scanner.stopScan(cb) } catch (_: SecurityException) { } }
    }
}

// ---------------------------------------------------------------- IP / network tools

data class DnsDiag(val servers: List<String>, val privateDns: Boolean?, val privateDnsName: String?, val note: String?)

class NetRepository(private val ctx: Context) {
    fun online(): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return false) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    fun localAddresses(): Pair<List<String>, List<String>> = try {
        val all = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { it.isUp && !it.isLoopback }.flatMap { it.inetAddresses.toList() }
        all.filterIsInstance<Inet4Address>().mapNotNull { it.hostAddress } to
            all.filterIsInstance<Inet6Address>().mapNotNull { it.hostAddress?.substringBefore('%') }
    } catch (e: SocketException) { emptyList<String>() to emptyList() }

    fun dnsDiag(): DnsDiag {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return DnsDiag(emptyList(), null, null, "No connectivity service.")
        val n = cm.activeNetwork ?: return DnsDiag(emptyList(), null, null, "No active network.")
        val lp = cm.getLinkProperties(n) ?: return DnsDiag(emptyList(), null, null, "Link properties unavailable.")
        return DnsDiag(lp.dnsServers.map { it.hostAddress.orEmpty() },
            if (Build.VERSION.SDK_INT >= 28) lp.isPrivateDnsActive else null,
            if (Build.VERSION.SDK_INT >= 28) lp.privateDnsServerName else null, null)
    }

    private suspend fun http(url: String): String = withContext(Dispatchers.IO) {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 6000; c.readTimeout = 6000
        try { c.inputStream.bufferedReader().readText() } finally { c.disconnect() }
    }

    /** Sends a request to ipwho.is. Caller must have obtained user consent. Returns raw JSON. */
    suspend fun lookupRaw(ip: String?): String = http("https://ipwho.is/" + (ip ?: ""))

    suspend fun dns(host: String): List<String> = withContext(Dispatchers.IO) {
        InetAddress.getAllByName(host).mapNotNull { it.hostAddress }
    }

    /** TCP connect timing; unprivileged apps cannot send ICMP echo, so this is a latency proxy. */
    suspend fun tcpLatency(host: String, port: Int = 443, count: Int = 5): LatencyStats = withContext(Dispatchers.IO) {
        val samples = mutableListOf<Long?>()
        repeat(count) {
            val t0 = System.nanoTime()
            samples += try {
                Socket().use { it.connect(InetSocketAddress(host, port), 3000) }
                (System.nanoTime() - t0) / 1_000_000
            } catch (e: Exception) { null }
            delay(200)
        }
        LatencyStats.from(samples)
    }

    /** Best-effort reachability sweep of the user's own /24, started explicitly by the user. */
    suspend fun sweep(base: String, onFound: (String, String?) -> Unit) = coroutineScope {
        val sem = Semaphore(24)
        (1..254).map { i ->
            async(Dispatchers.IO) {
                sem.withPermit {
                    val ip = "$base.$i"
                    try {
                        val a = InetAddress.getByName(ip)
                        if (a.isReachable(400)) onFound(ip, a.canonicalHostName.takeIf { it != ip })
                    } catch (_: Exception) { }
                }
            }
        }.awaitAll()
    }

    suspend fun reachable(ip: String): Pair<Boolean, String?> = withContext(Dispatchers.IO) {
        try { val a = InetAddress.getByName(ip); a.isReachable(1000) to a.canonicalHostName.takeIf { it != ip } }
        catch (e: Exception) { false to null }
    }
}
