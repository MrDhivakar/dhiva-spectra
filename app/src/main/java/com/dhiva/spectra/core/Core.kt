package com.dhiva.spectra.core

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat

/** Status labels shown across the UI. */
enum class Availability(val label: String) {
    AVAILABLE("Available"),
    UNSUPPORTED("Unsupported"),
    PERMISSION_REQUIRED("Permission Required"),
    HARDWARE_REQUIRED("Hardware Required"),
    OFFLINE("Offline"),
    DISABLED("Turned Off"),
}

object Perms {
    val location = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    val phone = arrayOf(Manifest.permission.READ_PHONE_STATE)
    val camera = arrayOf(Manifest.permission.CAMERA)
    val cellular = location + phone
    val bluetooth: Array<String>
        get() = if (Build.VERSION.SDK_INT >= 31)
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        else location

    fun has(ctx: Context, perms: Array<String>): Boolean =
        perms.all { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }
}

data class WifiObs(
    val ssid: String, val bssid: String, val freq: Int, val channel: Int?, val band: String,
    val rssi: Int, val security: String, val ts: Long,
)

data class BleObs(val address: String, val name: String?, val rssi: Int, val ts: Long)

object WifiMath {
    fun channel(freq: Int): Int? = when {
        freq in 2412..2472 -> (freq - 2407) / 5
        freq == 2484 -> 14
        freq in 5160..5885 -> (freq - 5000) / 5
        freq in 5955..7115 -> (freq - 5950) / 5
        else -> null
    }

    fun band(freq: Int): String = when {
        freq in 2400..2500 -> "2.4 GHz"
        freq in 5100..5925 -> "5 GHz"
        freq in 5926..7125 -> "6 GHz"
        else -> "Unknown"
    }

    fun security(capabilities: String): String {
        val c = capabilities.uppercase()
        return when {
            "OWE" in c -> "OWE (open, encrypted)"
            "SAE" in c && "PSK" !in c -> "WPA3"
            "SAE" in c -> "WPA2/WPA3"
            "WPA2" in c || "RSN" in c -> "WPA2"
            "WPA" in c -> "WPA (legacy)"
            "WEP" in c -> "WEP"
            else -> "Open"
        }
    }

    /** Rough 0-100 quality figure derived only from RSSI. */
    fun quality(rssi: Int): Int = (2 * (rssi + 100)).coerceIn(0, 100)

    /** Number of visible access points per (band, channel). Higher means more crowded. */
    fun congestion(list: List<WifiObs>): Map<Pair<String, Int>, Int> =
        list.filter { it.channel != null }.groupingBy { it.band to it.channel!! }.eachCount()
}

data class LatencyStats(
    val sent: Int, val received: Int, val minMs: Long?, val avgMs: Double?, val maxMs: Long?,
) {
    val lossPercent: Double get() = if (sent == 0) 0.0 else (sent - received) * 100.0 / sent

    companion object {
        fun from(samples: List<Long?>): LatencyStats {
            val ok = samples.filterNotNull()
            return LatencyStats(
                samples.size, ok.size, ok.minOrNull(),
                if (ok.isEmpty()) null else ok.average(), ok.maxOrNull(),
            )
        }
    }
}

object NetType {
    fun generation(type: Int): String = when (type) {
        TelephonyManager.NETWORK_TYPE_GSM, TelephonyManager.NETWORK_TYPE_GPRS,
        TelephonyManager.NETWORK_TYPE_EDGE, TelephonyManager.NETWORK_TYPE_CDMA,
        TelephonyManager.NETWORK_TYPE_1xRTT, TelephonyManager.NETWORK_TYPE_IDEN -> "2G"
        TelephonyManager.NETWORK_TYPE_UMTS, TelephonyManager.NETWORK_TYPE_EVDO_0,
        TelephonyManager.NETWORK_TYPE_EVDO_A, TelephonyManager.NETWORK_TYPE_EVDO_B,
        TelephonyManager.NETWORK_TYPE_HSDPA, TelephonyManager.NETWORK_TYPE_HSUPA,
        TelephonyManager.NETWORK_TYPE_HSPA, TelephonyManager.NETWORK_TYPE_EHRPD,
        TelephonyManager.NETWORK_TYPE_HSPAP, TelephonyManager.NETWORK_TYPE_TD_SCDMA -> "3G"
        TelephonyManager.NETWORK_TYPE_LTE -> "4G"
        TelephonyManager.NETWORK_TYPE_NR -> "5G"
        else -> "Unknown"
    }

    fun rank(gen: String?): Int = when (gen) { "2G" -> 2; "3G" -> 3; "4G" -> 4; "5G" -> 5; else -> 0 }
}

enum class Severity { INFO, WARN, HIGH }
data class Finding(val severity: Severity, val title: String, val detail: String)

/** Transparent, rule-based indicators. None of these is proof of an attack. */
object SecurityAnalyzer {
    fun normalize(s: String): String = s.lowercase()
        .map { when (it) { '0' -> 'o'; '1' -> 'l'; '5' -> 's'; else -> it } }
        .filter { it.isLetterOrDigit() }.joinToString("")

    fun wifi(list: List<WifiObs>): List<Finding> {
        val out = mutableListOf<Finding>()
        val named = list.filter { it.ssid.isNotBlank() && it.ssid != "<hidden>" }
        named.groupBy { it.ssid }.forEach { (ssid, aps) ->
            val secs = aps.map { it.security }.distinct()
            if ("Open" in secs) out += Finding(Severity.WARN, "Open network: $ssid",
                "No encryption. Other people on the same network may be able to read unprotected traffic.")
            if ("WEP" in secs) out += Finding(Severity.HIGH, "WEP security: $ssid",
                "WEP is broken and offers almost no protection. The router should use WPA2/WPA3.")
            if ("WPA (legacy)" in secs) out += Finding(Severity.WARN, "Legacy WPA: $ssid",
                "Original WPA is outdated. WPA2 (AES) or WPA3 is recommended.")
            if (secs.size > 1) out += Finding(Severity.WARN, "Mixed security for \"$ssid\"",
                "Access points advertise different security (${secs.joinToString()}). This is common with transition modes " +
                    "or mixed gear, but is also what a look-alike network could look like. Warning only, not proof.")
        }
        named.map { it.ssid }.distinct().groupBy { normalize(it) }.filter { it.key.isNotEmpty() && it.value.size > 1 }
            .forEach { (_, names) ->
                out += Finding(Severity.INFO, "Similar network names",
                    "${names.joinToString(" / ") { "\"$it\"" }} look alike. This can be harmless; check which one is yours.")
            }
        return out
    }

    fun cellular(previousGen: String?, currentGen: String?): List<Finding> {
        if (NetType.rank(previousGen) > 0 && NetType.rank(currentGen) in 1 until NetType.rank(previousGen))
            return listOf(Finding(Severity.WARN, "Network downgrade: $previousGen to $currentGen",
                "Downgrades usually come from weak coverage or congestion. Repeated unexplained downgrades in a place " +
                    "with good coverage are worth noting, but this is not proof of interception and this app cannot detect IMSI catchers."))
        return emptyList()
    }
}

data class IpInfo(
    val ip: String, val country: String?, val region: String?, val city: String?,
    val timezone: String?, val isp: String?, val asn: String?, val fetchedAt: Long,
)

object IpParse {
    fun ipwho(json: String, now: Long): IpInfo? {
        val o = try { org.json.JSONObject(json) } catch (e: Exception) { return null }
        if (!o.optBoolean("success", true)) return null
        val ip = o.optString("ip").ifBlank { return null }
        val conn = o.optJSONObject("connection")
        fun s(v: String?) = v?.takeIf { it.isNotBlank() }
        return IpInfo(
            ip, s(o.optString("country")), s(o.optString("region")), s(o.optString("city")),
            s(o.optJSONObject("timezone")?.optString("id")), s(conn?.optString("isp")),
            s(conn?.optInt("asn")?.takeIf { it != 0 }?.let { "AS$it" }), now,
        )
    }
    val validIp = Regex("^[0-9A-Fa-f:.]{2,45}$")
}

object LanMath {
    fun isPrivateV4(ip: String): Boolean {
        val p = ip.split(".").mapNotNull { it.toIntOrNull() }
        if (p.size != 4) return false
        return p[0] == 10 || (p[0] == 172 && p[1] in 16..31) || (p[0] == 192 && p[1] == 168)
    }
    fun base24(ip: String): String = ip.substringBeforeLast('.')
}

object RtlSdr {
    private val known = setOf(0x0bda to 0x2832, 0x0bda to 0x2838)
    fun isKnown(vid: Int, pid: Int) = (vid to pid) in known
}
