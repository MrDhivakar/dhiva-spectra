package com.dhiva.spectra.ui

import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.usb.UsbManager
import android.telephony.TelephonyManager
import com.dhiva.spectra.core.*
import com.dhiva.spectra.data.BleScanner
import com.dhiva.spectra.data.NetRepository
import com.dhiva.spectra.data.WifiRepository

data class Status(val name: String, val av: Availability, val note: String)

object Statuses {
    fun usbDevices(ctx: Context): List<Triple<String, String, Boolean>> = try {
        ctx.getSystemService(UsbManager::class.java)?.deviceList?.values.orEmpty().map {
            Triple(it.deviceName, "VID %04x / PID %04x".format(it.vendorId, it.productId), RtlSdr.isKnown(it.vendorId, it.productId))
        }
    } catch (e: Exception) { emptyList() }

    fun cellular(ctx: Context): Status {
        val tm = ctx.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        return when {
            tm == null || !ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY) -> Status("Cellular", Availability.UNSUPPORTED, "No telephony hardware.")
            tm.simState == TelephonyManager.SIM_STATE_ABSENT -> Status("Cellular", Availability.UNSUPPORTED, "No SIM detected.")
            !Perms.has(ctx, Perms.cellular) -> Status("Cellular", Availability.PERMISSION_REQUIRED, "Phone-state and location permission needed.")
            else -> Status("Cellular", Availability.AVAILABLE, "Open the Cellular tab for live readings.")
        }
    }

    fun wifi(ctx: Context): Status {
        val r = WifiRepository(ctx)
        return when {
            !r.supported() -> Status("Wi-Fi", Availability.UNSUPPORTED, "No Wi-Fi hardware.")
            !r.enabled() -> Status("Wi-Fi", Availability.DISABLED, "Wi-Fi is turned off.")
            !Perms.has(ctx, Perms.location) -> Status("Wi-Fi", Availability.PERMISSION_REQUIRED, "Location permission is required by Android for scan results.")
            else -> Status("Wi-Fi", Availability.AVAILABLE, "Scans are throttled by Android.")
        }
    }

    fun bluetooth(ctx: Context): Status { val (a, n) = BleScanner(ctx).status(); return Status("Bluetooth LE", a, n) }

    fun internet(ctx: Context): Status =
        if (NetRepository(ctx).online()) Status("Internet", Availability.AVAILABLE, "Online. External lookups still need your consent each time you first use them.")
        else Status("Internet", Availability.OFFLINE, "Offline. Core local features still work.")

    fun rtl(ctx: Context): Status {
        if (!ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_USB_HOST)) return Status("RTL-SDR", Availability.UNSUPPORTED, "This phone has no USB host support.")
        val found = usbDevices(ctx).any { it.third }
        return Status("RTL-SDR", Availability.HARDWARE_REQUIRED,
            if (found) "RTL-SDR-class USB device detected, but this build bundles no SDR driver, so no spectrum data is available."
            else "No compatible receiver connected.")
    }

    fun csi() = Status("Wi-Fi CSI sensing", Availability.HARDWARE_REQUIRED, "Needs an external CSI-capable device; no data input is implemented in this build.")

    fun all(ctx: Context) = listOf(cellular(ctx), wifi(ctx), bluetooth(ctx), internet(ctx), rtl(ctx), csi())
}
