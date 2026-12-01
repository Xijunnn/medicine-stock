package com.yaopin.kucun.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddBox
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.LocalShipping
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.yaopin.kucun.ui.screens.AnalysisScreen
import com.yaopin.kucun.ui.screens.ExpiryScreen
import com.yaopin.kucun.ui.screens.HistoryScreen
import com.yaopin.kucun.ui.screens.InventoryScreen
import com.yaopin.kucun.ui.screens.ProductDetailScreen
import com.yaopin.kucun.ui.screens.SettingsScreen
import com.yaopin.kucun.ui.screens.StockInScreen
import com.yaopin.kucun.ui.screens.StockOutScreen
import com.yaopin.kucun.update.UpdateInfo
import com.yaopin.kucun.update.Updater
import kotlinx.coroutines.launch

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab("inventory", "库存", Icons.Default.Inventory2),
    Tab("out", "出库", Icons.Default.LocalShipping),
    Tab("in", "入库", Icons.Default.AddBox),
    Tab("analysis", "分析", Icons.Default.BarChart),
    Tab("settings", "设置", Icons.Default.Settings),
)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val dark = isSystemInDarkTheme()
    val scheme = when {
        android.os.Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> darkColorScheme()
        else -> lightColorScheme(primary = Color(0xFF00796B), secondary = Color(0xFF26A69A))
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

@Composable
fun AppRoot() = AppTheme {
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val current = backStack?.destination?.route
    val shared by ShareInbox.pending.collectAsState()
    val openRoute by ShareInbox.openRoute.collectAsState()

    fun goTab(route: String) = nav.navigate(route) {
        popUpTo(nav.graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }

    LaunchedEffect(shared) { if (shared != null) goTab("out") }
    LaunchedEffect(openRoute) {
        openRoute?.let { nav.navigate(it) { launchSingleTop = true }; ShareInbox.openRoute.value = null }
    }

    AutoUpdatePrompt()

    Scaffold(
        bottomBar = {
            if (tabs.any { it.route == current }) {
                NavigationBar {
                    tabs.forEach { t ->
                        NavigationBarItem(
                            selected = current == t.route,
                            onClick = { goTab(t.route) },
                            icon = { Icon(t.icon, null) },
                            label = { Text(t.label) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        NavHost(nav, startDestination = "inventory", modifier = Modifier.padding(padding)) {
            composable("inventory") {
                InventoryScreen(
                    onOpenProduct = { nav.navigate("product/$it") },
                    onOpenExpiry = { nav.navigate("expiry") },
                    onOpenHistory = { nav.navigate("history") },
                )
            }
            composable("out") { StockOutScreen(onOpenHistory = { nav.navigate("history") }) }
            composable("in") { StockInScreen(onOpenHistory = { nav.navigate("history") }) }
            composable("analysis") { AnalysisScreen(onOpenProduct = { nav.navigate("product/$it") }) }
            composable("settings") { SettingsScreen() }
            composable("history") { HistoryScreen(onBack = { nav.popBackStack() }) }
            composable("expiry") { ExpiryScreen(onBack = { nav.popBackStack() }, onOpenProduct = { nav.navigate("product/$it") }) }
            composable("product/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { e ->
                ProductDetailScreen(e.arguments!!.getLong("id"), onBack = { nav.popBackStack() })
            }
        }
    }
}

/** Checks GitHub once a day on launch and offers the update. */
@Composable
private fun AutoUpdatePrompt() {
    val app = rememberApp()
    var info by remember { mutableStateOf<UpdateInfo?>(null) }
    LaunchedEffect(Unit) {
        val now = System.currentTimeMillis()
        if (now - app.prefs.lastUpdateCheck < 6 * 3600_000L) return@LaunchedEffect
        runCatching { Updater(app, app.prefs.githubToken).check() }.onSuccess {
            app.prefs.lastUpdateCheck = now
            info = it
        }
    }
    info?.let { UpdateDialog(it, onDismiss = { info = null }) }
}

@Composable
fun UpdateDialog(info: UpdateInfo, onDismiss: () -> Unit) {
    val app = rememberApp()
    val scope = rememberCoroutineScope()
    var progress by remember { mutableStateOf<Float?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (progress == null) onDismiss() },
        title = { Text("发现新版本 ${info.version}") },
        text = {
            androidx.compose.foundation.layout.Column {
                if (info.notes.isNotBlank()) Text(info.notes.take(500))
                progress?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.padding(top = 12.dp)) }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(enabled = progress == null, onClick = {
                val updater = Updater(app, app.prefs.githubToken)
                if (!updater.canInstall()) {
                    error = "请允许“安装未知应用”，然后再点一次更新"
                    updater.openInstallPermissionSettings()
                    return@TextButton
                }
                scope.launch {
                    error = null
                    progress = 0f
                    runCatching { updater.download(info.asset) { progress = it } }
                        .onSuccess { updater.install(it); onDismiss() }
                        .onFailure { error = it.message; progress = null }
                }
            }) { Text("立即更新") }
        },
        dismissButton = { TextButton(enabled = progress == null, onClick = onDismiss) { Text("以后再说") } },
    )
}

