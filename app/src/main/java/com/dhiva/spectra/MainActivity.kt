package com.dhiva.spectra

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.dhiva.spectra.data.Settings
import com.dhiva.spectra.ui.*

data class Dest(val route: String, @StringRes val label: Int)

val destinations = listOf(
    Dest("home", R.string.nav_home), Dest("radar", R.string.nav_radar), Dest("cellular", R.string.nav_cellular),
    Dest("radio", R.string.nav_radio), Dest("wifi", R.string.nav_wifi), Dest("qr", R.string.nav_qr), Dest("heatmap", R.string.nav_heatmap), Dest("devices", R.string.nav_devices),
    Dest("ip", R.string.nav_ip), Dest("sensing", R.string.nav_sensing), Dest("security", R.string.nav_security),
    Dest("reports", R.string.nav_reports), Dest("settings", R.string.nav_settings),
)

class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        val c = (application as DhivaApp).container
        setContent {
            val s by c.settings.flow.collectAsStateWithLifecycle(initialValue = null as Settings?)
            val cur = s
            DhivaTheme(cur?.theme ?: "system") {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    if (cur != null) { if (!cur.onboarded) OnboardingScreen(c) else MainScaffold(c, cur) }
                }
            }
        }
    }
}

@Composable
fun MainScaffold(c: AppContainer, s: Settings) {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route ?: destinations.first().route
    val idx = destinations.indexOfFirst { it.route == route }.coerceAtLeast(0)
    LaunchedEffect(s.retentionDays) { c.db.dao().deleteOlderThan(System.currentTimeMillis() - s.retentionDays * 86_400_000L) }
    Scaffold(topBar = {
        Column(Modifier.statusBarsPadding()) {
            Text("DHIVA SPECTRA", Modifier.padding(start = 16.dp, top = 8.dp), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
            ScrollableTabRow(selectedTabIndex = idx, edgePadding = 8.dp) {
                destinations.forEachIndexed { i, d ->
                    Tab(selected = i == idx, onClick = {
                        nav.navigate(d.route) { popUpTo(nav.graph.findStartDestination().id) { saveState = true }; launchSingleTop = true; restoreState = true }
                    }, text = { Text(stringResource(d.label), maxLines = 1) })
                }
            }
        }
    }) { pad ->
        NavHost(nav, startDestination = destinations.first().route, modifier = Modifier.padding(pad)) {
            composable("home") { HomeScreen(c) }
            composable("radar") { RadarScreen(c) }
            composable("cellular") { CellularScreen() }
            composable("radio") { RadioScreen() }
            composable("wifi") { WifiScreen() }
            composable("qr") { QrScreen() }
            composable("heatmap") { HeatmapScreen() }
            composable("devices") { DevicesScreen() }
            composable("ip") { IpToolsScreen(c) }
            composable("sensing") { SensingScreen() }
            composable("security") { SecurityScreen() }
            composable("reports") { ReportsScreen(c) }
            composable("settings") { SettingsScreen(c, s) }
        }
    }
}
