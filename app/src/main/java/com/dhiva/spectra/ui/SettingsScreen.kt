package com.dhiva.spectra.ui

import android.os.Build
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import com.dhiva.spectra.AppContainer
import com.dhiva.spectra.core.*
import com.dhiva.spectra.data.*
import kotlinx.coroutines.launch
import android.content.pm.PackageManager

const val PRIVACY_TEXT = """DHIVA SPECTRA stores scan records only on this device. It has no account, no advertising and no analytics. 
It sends data off the device only when you press a lookup button and allow it: the public-IP lookup contacts ipwho.is, which sees your public IP address (or the IP you typed). 
Scan results are never uploaded. You can export or delete all local data at any time from Reports and Settings. Permissions: location (required by Android for Wi-Fi scan results and cell identity; GPS is not read), phone state (network type, operator), Bluetooth (nearby LE scanning), internet (user-approved lookups). See PRIVACY.md for the full template."""

val TROUBLESHOOTING = listOf(
    "No Wi-Fi results: turn on Wi-Fi and location services, grant location permission, and wait - Android throttles scans.",
    "Cellular fields say Unavailable: your phone or modem may not expose them; some need location services on.",
    "No Bluetooth devices: turn on Bluetooth, grant the permission, and remember many devices do not advertise.",
    "Permission prompt never appears: you probably denied it twice; open app settings and allow it there.",
    "Lookups fail: you are offline, behind a VPN or firewall, or declined consent in Settings.",
)

@Composable
fun SettingsScreen(c: AppContainer, s: Settings) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirmDelete by remember { mutableStateOf(false) }
    var showPrivacy by remember { mutableStateOf(false) }
    val tamil = AppCompatDelegate.getApplicationLocales().toLanguageTags().startsWith("ta")

    if (confirmDelete) AlertDialog(onDismissRequest = { confirmDelete = false }, title = { Text("Delete all local data?") },
        text = { Text("Removes all saved observations, floor plans and heatmap measurements, and resets settings (including onboarding and consent).") },
        confirmButton = { TextButton(onClick = { scope.launch { c.db.dao().deleteAll(); c.db.heat().deleteAllPoints(); c.db.heat().deleteAllPlans(); c.settings.clearAll() }; confirmDelete = false }) { Text("Delete everything") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } })

    ScreenColumn {
        SectionCard("Theme") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("system" to "System", "dark" to "Dark", "light" to "Light").forEach { (k, l) ->
                    FilterChip(s.theme == k, { scope.launch { c.settings.set(SettingsStore.K.theme, k) } }, label = { Text(l) })
                }
            }
        }
        SectionCard("Language") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!tamil, { AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("en")) }, label = { Text("English") })
                FilterChip(tamil, { AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("ta")) }, label = { Text("தமிழ்") })
            }
            Note("Tamil currently covers the app name, tagline and navigation; other text is English.")
        }
        SectionCard("Privacy and consent") {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("Allow external lookups (ipwho.is)", Modifier.weight(1f))
                Switch(s.consentExternal, { scope.launch { c.settings.set(SettingsStore.K.consent, it) } })
            }
            OutlinedButton(onClick = { showPrivacy = !showPrivacy }) { Text(if (showPrivacy) "Hide privacy policy" else "Show privacy policy") }
            if (showPrivacy) Text(PRIVACY_TEXT, style = MaterialTheme.typography.bodySmall)
        }
        SectionCard("Data retention") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(7, 30, 90, 365).forEach { d -> FilterChip(s.retentionDays == d, { scope.launch { c.settings.set(SettingsStore.K.retention, d) } }, label = { Text("${d}d") }) }
            }
            Note("Older records are removed automatically when the app starts.")
            OutlinedButton(onClick = { scope.launch { c.db.dao().deleteOlderThan(System.currentTimeMillis() - s.retentionDays * 86_400_000L) } }) { Text("Clean up now") }
            Button(onClick = { confirmDelete = true }) { Text("Delete all local data") }
        }
        SectionCard("Permission status") {
            val rows = listOf(
                Triple("Location", Perms.location, "Wi-Fi scan results, cell identity"),
                Triple("Phone state", Perms.phone, "Network type, operator, SIM slots"),
                Triple("Bluetooth", Perms.bluetooth, "Nearby BLE scanning"),
                Triple("Camera", Perms.camera, "Scanning Wi-Fi QR codes (images never leave the device)"),
            )
            rows.forEach { (n, p, why) -> KeyValue(n, if (Perms.has(ctx, p)) "Granted" else "Not granted"); Note(why) }
            OutlinedButton(onClick = { openAppSettings(ctx) }) { Text("Open app settings") }
        }
        SectionCard("Hardware compatibility") {
            val pm = ctx.packageManager
            listOf("Telephony" to PackageManager.FEATURE_TELEPHONY, "Wi-Fi" to PackageManager.FEATURE_WIFI,
                "Bluetooth LE" to PackageManager.FEATURE_BLUETOOTH_LE, "USB host (RTL-SDR)" to PackageManager.FEATURE_USB_HOST,
                "Wi-Fi RTT" to PackageManager.FEATURE_WIFI_RTT).forEach { (n, f) -> KeyValue(n, if (pm.hasSystemFeature(f)) "Present" else "Not present") }
            Note("ARCore/depth, mmWave and CSI hardware are not integrated in this build.")
        }
        SectionCard("Troubleshooting") { TROUBLESHOOTING.forEach { Note("• $it") } }
        SectionCard("About") {
            val v = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName } catch (e: Exception) { "?" }
            KeyValue("Version", v ?: "?"); KeyValue("Android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            Note("DHIVA SPECTRA - Ultimate Network & Radio Intelligence")
        }
    }
}
