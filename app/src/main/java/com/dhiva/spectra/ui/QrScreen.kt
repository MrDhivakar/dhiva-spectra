package com.dhiva.spectra.ui

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color as AColor
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSuggestion
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.dhiva.spectra.core.*
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

object QrImage {
    fun bitmap(text: String, px: Int = 720): Bitmap {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, px, px, mapOf(EncodeHintType.MARGIN to 2))
        val pixels = IntArray(px * px) { if (m.get(it % px, it / px)) AColor.BLACK else AColor.WHITE }
        return Bitmap.createBitmap(pixels, px, px, Bitmap.Config.ARGB_8888)
    }
}

private class QrAnalyzer(private val onText: (String) -> Unit) : ImageAnalysis.Analyzer {
    private val scanner = BarcodeScanning.getClient(BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build())

    @androidx.annotation.OptIn(ExperimentalGetImage::class)
    override fun analyze(proxy: ImageProxy) {
        val img = proxy.image
        if (img == null) { proxy.close(); return }
        scanner.process(InputImage.fromMediaImage(img, proxy.imageInfo.rotationDegrees))
            .addOnSuccessListener { list -> list.firstOrNull()?.rawValue?.let(onText) }
            .addOnCompleteListener { proxy.close() }
    }
}

@RequiresApi(29)
private fun suggestion(c: WifiQrConfig): WifiNetworkSuggestion? {
    val b = WifiNetworkSuggestion.Builder().setSsid(c.ssid).setIsHiddenSsid(c.hidden)
    when (c.security) {
        QrSecurity.OPEN -> {}
        QrSecurity.WPA -> b.setWpa2Passphrase(c.password ?: return null)
        QrSecurity.SAE -> b.setWpa3Passphrase(c.password ?: return null)
        QrSecurity.WEP -> return null // not supported by Android's suggestion API
    }
    return b.build()
}

@Composable
fun QrScreen() {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(tab == 0, { tab = 0 }, label = { Text("Scan") })
            FilterChip(tab == 1, { tab = 1 }, label = { Text("Generate") })
        }
        Box(Modifier.weight(1f)) {
            if (tab == 0) PermissionGate(Perms.camera,
                "The camera is used only to read a Wi-Fi QR code on this device. Camera frames are analysed on-device by a bundled scanner and are never saved or uploaded.") { ScanSection() }
            else GenerateSection()
        }
    }
}

@Composable
private fun ScanSection() {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var result by remember { mutableStateOf<QrParse?>(null) }
    var showPw by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    val handler = rememberUpdatedState<(String) -> Unit> { t -> if (result == null) result = WifiQr.parse(t) }

    val addLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        status = if (it.resultCode == Activity.RESULT_OK) "Android saved the network. Join it from Wi-Fi settings if it does not connect automatically."
        else "Cancelled, or Android did not save the network."
    }

    DisposableEffect(Unit) { onDispose { try { ProcessCameraProvider.getInstance(ctx).get().unbindAll() } catch (_: Exception) { } } }

    ScreenColumn {
        if (result == null) {
            AndroidView(factory = { c ->
                PreviewView(c).also { pv ->
                    val f = ProcessCameraProvider.getInstance(c)
                    f.addListener({
                        try {
                            val p = f.get()
                            val preview = Preview.Builder().build().also { it.setSurfaceProvider(pv.surfaceProvider) }
                            val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                                .also { it.setAnalyzer(ContextCompat.getMainExecutor(c), QrAnalyzer { t -> handler.value(t) }) }
                            p.unbindAll()
                            p.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                        } catch (e: Exception) { cameraError = e.message ?: "Camera could not start." }
                    }, ContextCompat.getMainExecutor(c))
                }
            }, modifier = Modifier.fillMaxWidth().height(320.dp))
            cameraError?.let { Note("Camera error: $it") } ?: Note("Point the camera at a Wi-Fi QR code (a router label, or one generated by this app or Android).")
        }
        when (val r = result) {
            is QrParse.Invalid -> SectionCard("Cannot use this QR code") { Text(r.reason); Button(onClick = { result = null; status = null }) { Text("Scan again") } }
            is QrParse.Ok -> {
                val c = r.config
                SectionCard("Wi-Fi network found") {
                    KeyValue("Network name (SSID)", c.ssid); KeyValue("Security", c.security.label); KeyValue("Hidden network", if (c.hidden) "Yes" else "No")
                    if (c.security == QrSecurity.OPEN) KeyValue("Password", "None (open network)")
                    else {
                        KeyValue("Password", if (showPw) c.password.orEmpty() else "•".repeat(minOf(c.password?.length ?: 0, 16)))
                        TextButton(onClick = { showPw = !showPw }) { Text(if (showPw) "Hide password" else "Show password") }
                    }
                    if (c.security == QrSecurity.OPEN || c.security == QrSecurity.WEP) Note("Warning: ${if (c.security == QrSecurity.OPEN) "open networks are unencrypted" else "WEP is broken"}; avoid sensitive activity on it.")
                    Note("Only connect to networks you own or are authorised to use.")
                    when {
                        c.security == QrSecurity.WEP -> Note("Android does not let apps add WEP networks. Add it manually in Wi-Fi settings.")
                        Build.VERSION.SDK_INT >= 30 -> Button(onClick = {
                            val s = suggestion(c)
                            if (s != null) addLauncher.launch(Intent(Settings.ACTION_WIFI_ADD_NETWORKS).putParcelableArrayListExtra(Settings.EXTRA_WIFI_NETWORK_LIST, arrayListOf(s)))
                        }) { Text("Save network (Android will ask you)") }
                        Build.VERSION.SDK_INT == 29 -> Button(onClick = {
                            val s = suggestion(c)
                            val wm = ctx.applicationContext.getSystemService(Context_WIFI) as WifiManager
                            status = if (s != null && wm.addNetworkSuggestions(listOf(s)) == WifiManager.STATUS_NETWORK_SUGGESTIONS_SUCCESS)
                                "Suggestion added. Android will notify you to approve connecting." else "Android refused the suggestion (it may already exist or the Wi-Fi permission is missing)."
                        }) { Text("Suggest network to Android") }
                        else -> Note("This Android version (8-9) does not allow apps to add networks. Join it manually in Wi-Fi settings using the details above.")
                    }
                    status?.let { Text(it) }
                    OutlinedButton(onClick = { result = null; status = null; showPw = false }) { Text("Scan another") }
                }
            }
            null -> {}
        }
    }
}

private const val Context_WIFI = android.content.Context.WIFI_SERVICE

@Composable
private fun GenerateSection() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var ssid by rememberSaveable { mutableStateOf("") }
    var pw by rememberSaveable { mutableStateOf("") }
    var sec by rememberSaveable { mutableStateOf(QrSecurity.WPA) }
    var hidden by rememberSaveable { mutableStateOf(false) }
    var showPw by remember { mutableStateOf(false) }
    var bmp by remember { mutableStateOf<Bitmap?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf<String?>(null) }

    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        val b = bmp
        if (uri != null && b != null) scope.launch(Dispatchers.IO) {
            val ok = try { ctx.contentResolver.openOutputStream(uri)?.use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } == true } catch (e: Exception) { false }
            saved = if (ok) "QR image saved." else "Could not save the image."
        }
    }

    ScreenColumn {
        SectionCard("Wi-Fi QR generator") {
            Note("Only for networks you own or are authorised to share. This app cannot read saved passwords from Android; you type the password yourself.")
            OutlinedTextField(ssid, { ssid = it; bmp = null }, label = { Text("Network name (SSID)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QrSecurity.values().forEach { s -> FilterChip(sec == s, { sec = s; bmp = null }, label = { Text(s.label) }) }
            }
            if (sec != QrSecurity.OPEN) {
                OutlinedTextField(pw, { pw = it; bmp = null }, label = { Text("Password") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    visualTransformation = if (showPw) VisualTransformation.None else PasswordVisualTransformation())
                TextButton(onClick = { showPw = !showPw }) { Text(if (showPw) "Hide password" else "Show password") }
            }
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("Hidden network", Modifier.weight(1f)); Switch(hidden, { hidden = it; bmp = null })
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button(onClick = {
                val cfg = WifiQrConfig(ssid, pw.takeIf { sec != QrSecurity.OPEN }, sec, hidden)
                error = WifiQr.validate(cfg)
                bmp = if (error == null) QrImage.bitmap(WifiQr.encode(cfg)) else null
                saved = null
            }) { Text("Generate QR") }
        }
        bmp?.let { b ->
            SectionCard("Your QR code") {
                Image(b.asImageBitmap(), "Wi-Fi QR code", Modifier.fillMaxWidth().aspectRatio(1f))
                Note("Anyone who can see this code can join the network. Keep it private; saving it writes the image to the location you choose.")
                Button(onClick = { saver.launch("wifi-qr-${ssid.filter { it.isLetterOrDigit() }.take(20)}.png") }) { Text("Save as PNG") }
                saved?.let { Text(it) }
            }
        }
    }
}
