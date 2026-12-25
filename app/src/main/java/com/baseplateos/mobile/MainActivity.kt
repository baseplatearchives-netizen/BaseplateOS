package com.baseplateos.mobile

import android.os.Bundle
import android.app.Activity
import android.content.Context
import android.content.ClipData
import android.content.ClipboardManager
import android.view.inputmethod.InputMethodManager
import android.webkit.WebSettings
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Gamepad
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.baseplateos.mobile.runtime.RootfsEntry
import com.baseplateos.mobile.runtime.RootfsFileRepository
import com.baseplateos.mobile.runtime.RuntimeManager
import com.termux.terminal.TerminalSession
import com.termux.view.TerminalView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Ink = Color(0xFF10131B)
private val Panel = Color(0xFF1A2030)
private val PanelRaised = Color(0xFF242D40)
private val Accent = Color(0xFF9B8CFF)
private val Muted = Color(0xFF9AA6BC)
private val Good = Color(0xFF79D6C5)
private val Warning = Color(0xFFFFC66D)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Accent,
                    secondary = Good,
                    background = Ink,
                    surface = Panel,
                    onPrimary = Ink,
                    onBackground = Color(0xFFF4F5FA),
                    onSurface = Color(0xFFF4F5FA)
                )
            ) {
                val model: BaseplateViewModel = viewModel()
                val state by model.state.collectAsStateWithLifecycle()
                BaseplateApp(state = state, model = model)
            }
        }
    }
}

private data class DesktopApp(
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val destination: String
)

private val desktopApps = listOf(
    DesktopApp("Desktop", "LXQt graphical workspace", Icons.Rounded.Computer, "Desktop"),
    DesktopApp("Terminal", "Linux command line", Icons.Rounded.Terminal, "Terminal"),
    DesktopApp("Files", "Browse Debian files", Icons.Rounded.Folder, "Files"),
    DesktopApp("App Center", "Linux packages", Icons.Rounded.Apps, "App Center"),
    DesktopApp("System", "Device and runtime", Icons.Rounded.Memory, "System"),
    DesktopApp("Game Center", "Compatibility status", Icons.Rounded.Gamepad, "Game Center")
)

@Composable
private fun BaseplateApp(state: LauncherState, model: BaseplateViewModel) {
    var screen by rememberSaveable { mutableStateOf("Home") }
    val machineFullscreen = state.desktopRunning && screen == "Desktop"
    val activity = LocalView.current.context as? Activity
    BackHandler(enabled = screen != "Home" && !state.desktopRunning) {
        screen = "Home"
    }

    DisposableEffect(activity?.window, machineFullscreen) {
        val window = activity?.window
        if (window != null) {
            WindowCompat.setDecorFitsSystemWindows(window, !machineFullscreen)
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            if (machineFullscreen) {
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose {
            if (window != null) {
                WindowCompat.setDecorFitsSystemWindows(window, true)
                WindowCompat.getInsetsController(window, window.decorView)
                    .show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = Ink) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (machineFullscreen) Modifier
                    else Modifier.systemBarsPadding().imePadding().padding(horizontal = 18.dp, vertical = 18.dp)
                )
        ) {
            if (!machineFullscreen) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column {
                            Text("BASEPLATE", color = Accent, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                            Text("OS", color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.ExtraBold)
                        }
                        Spacer(Modifier.size(12.dp))
                        Text(
                            "ANDROID EDITION",
                            color = Muted,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.background(PanelRaised, CircleShape).padding(horizontal = 10.dp, vertical = 7.dp)
                        )
                    }
                    val linuxOperationBusy = state.terminalBusy || state.packageBusy || state.desktopInstalling
                    TextButton(
                        onClick = {
                            if (linuxOperationBusy) model.cancelLinuxOperation() else model.refresh()
                        },
                        enabled = linuxOperationBusy || (!state.isPreparing && !state.isInstalling)
                    ) {
                        Text(if (linuxOperationBusy) "Stop task" else "Refresh", color = Accent, fontSize = 12.sp)
                    }
                }

                Spacer(Modifier.height(14.dp))

                if (screen != "Home") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = { screen = "Home" },
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Icon(Icons.Rounded.ArrowBack, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(6.dp))
                            Text("Back to Home")
                        }
                        Text(screen.uppercase(), color = Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                    }
                    Spacer(Modifier.height(10.dp))
                }

                if (screen != "Home" && state.isInstalling) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = Panel)
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Debian installation is running", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                Text(if (state.installPhase == "Extracting") "Unpacking" else "${state.installProgress}%", color = Accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                            Spacer(Modifier.height(7.dp))
                            if (state.installPhase == "Extracting") {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Accent, trackColor = PanelRaised)
                            } else {
                                LinearProgressIndicator(progress = { state.installProgress / 100f }, modifier = Modifier.fillMaxWidth(), color = Accent, trackColor = PanelRaised)
                            }
                            Spacer(Modifier.height(5.dp))
                            Text(state.installDetail, color = Muted, fontSize = 10.sp)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }
            }

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when (screen) {
                    "Home" -> HomeScreen(state, model) { screen = it }
                    "Apps" -> AppsScreen { screen = it }
                    "System" -> SystemScreen(state)
                    "Files" -> FilesScreen(state)
                    "Terminal" -> TerminalScreen(state, model)
                    "Desktop" -> DesktopScreen(state, model) { screen = "Home" }
                    "App Center" -> AppCenterScreen(state, model)
                    "Game Center" -> StatusScreen(
                        title = "Game Center",
                        subtitle = "BaseplateOS will report real device and graphics capabilities before showing game compatibility.",
                        status = "Linux userspace support does not automatically mean PC games, Roblox, x86 apps or GPU acceleration will work. Graphics bridge testing is still required.",
                        icon = Icons.Rounded.Gamepad
                    )
                    else -> HomeScreen(state, model) { screen = it }
                }
            }

            if (!machineFullscreen) {
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(20.dp)).padding(7.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    DockItem("Home", Icons.Rounded.Widgets, screen == "Home") { screen = "Home" }
                    DockItem("Apps", Icons.Rounded.Apps, screen == "Apps") { screen = "Apps" }
                    DockItem("System", Icons.Rounded.Memory, screen == "System") { screen = "System" }
                }
            }
        }
    }
}

@Composable
private fun HomeScreen(state: LauncherState, model: BaseplateViewModel, open: (String) -> Unit) {
    Column(modifier = Modifier.fillMaxSize()) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(25.dp),
            colors = CardDefaults.cardColors(containerColor = Panel)
        ) {
            Column(Modifier.padding(18.dp)) {
                Text(
                    "YOUR LINUX WORKSPACE",
                    color = Muted,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.4.sp
                )
                Spacer(Modifier.height(7.dp))
                Text(
                    if (state.runtime?.debianInstalled == true) "Debian is ready."
                    else "Choose how BaseplateOS should be installed.",
                    color = Color.White,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(12.dp))
                StatusLine(
                    good = state.runtime?.debianInstalled == true,
                    text = when {
                        state.runtime?.debianInstalled == true ->
                            "Debian " + (state.runtime?.debianVersion ?: "") + " installed"
                        state.runtime?.workspaceReady == true ->
                            "Workspace prepared · Debian not installed"
                        state.isPreparing -> "Preparing Linux workspace…"
                        else -> "Linux workspace not installed"
                    }
                )
                Spacer(Modifier.height(12.dp))

                when {
                    state.isInstalling -> {
                        if (state.installPhase == "Extracting") {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth(),
                                color = Accent,
                                trackColor = PanelRaised
                            )
                        } else {
                            LinearProgressIndicator(
                                progress = { state.installProgress / 100f },
                                modifier = Modifier.fillMaxWidth(),
                                color = Accent,
                                trackColor = PanelRaised
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            if (state.installPhase == "Extracting") "Extracting Debian…"
                            else state.installPhase + " · " + state.installProgress + "%",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(state.installDetail, color = Muted, fontSize = 11.sp)
                    }

                    state.desktopInstalling -> {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                            color = Accent,
                            trackColor = PanelRaised
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Installing the graphical desktop…",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            "Debian is ready. BaseplateOS is now adding LXQt and the local display components.",
                            color = Muted,
                            fontSize = 11.sp,
                            lineHeight = 16.sp
                        )
                        if (state.desktopInstallOutput.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                state.desktopInstallOutput.takeLast(1_200),
                                color = Muted,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 8.sp,
                                lineHeight = 10.sp
                            )
                        }
                    }

                    state.runtime?.debianInstalled == true -> {
                        Text(
                            "The Debian ARM64 system is installed. Terminal is ready to use.",
                            color = Muted,
                            fontSize = 12.sp,
                            lineHeight = 17.sp
                        )
                        Spacer(Modifier.height(10.dp))
                        if (!state.desktopInstalled) {
                            Button(
                                onClick = { model.installDesktopEnvironment() },
                                enabled = !state.isPreparing && !state.packageBusy && !state.terminalBusy,
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Accent,
                                    contentColor = Ink
                                )
                            ) {
                                Text("Download Desktop + Terminal", fontWeight = FontWeight.Bold)
                            }
                            Text(
                                "Adds LXQt and the graphics bridge without reinstalling Debian.",
                                color = Muted,
                                fontSize = 10.sp
                            )
                        } else {
                            StatusLine(good = true, text = "Desktop components installed · Terminal included")
                        }
                    }

                    else -> {
                        Text(
                            "Pick one setup. Terminal uses the smaller Debian installation. Desktop includes Terminal and downloads the extra graphical environment.",
                            color = Muted,
                            fontSize = 12.sp,
                            lineHeight = 18.sp
                        )
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = { model.installDebian(installDesktopAfter = false) },
                            enabled = !state.isPreparing && !state.isInstalling,
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Accent,
                                contentColor = Ink
                            )
                        ) {
                            if (state.isPreparing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = Ink
                                )
                                Spacer(Modifier.size(8.dp))
                            }
                            Text("Install Terminal only", fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = { model.installDebian(installDesktopAfter = true) },
                            enabled = !state.isPreparing && !state.isInstalling,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Install Desktop + Terminal", fontWeight = FontWeight.Bold)
                        }
                        Text(
                            "Desktop needs more storage and a larger download. You can start with Terminal and add Desktop later.",
                            color = Muted,
                            fontSize = 10.sp,
                            lineHeight = 14.sp
                        )
                    }
                }

                state.error?.let {
                    Spacer(Modifier.height(10.dp))
                    Text(it, color = Color(0xFFFF9B9B), fontSize = 12.sp)
                }
                state.desktopError?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, color = Color(0xFFFF9B9B), fontSize = 11.sp)
                }
                state.notice?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, color = Good, fontSize = 12.sp)
                }
            }
        }

        if (state.runtime?.debianInstalled == true) {
            Spacer(Modifier.height(16.dp))
            Text(
                "WORKSPACE",
                color = Muted,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.5.sp
            )
            Spacer(Modifier.height(10.dp))
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(desktopApps) { app -> AppTile(app) { open(app.destination) } }
            }
        }
    }
}
@Composable
private fun AppsScreen(open: (String) -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Text("Applications", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold)
        Text("Tools included in the BaseplateOS workspace.", color = Muted, fontSize = 12.sp)
        Spacer(Modifier.height(15.dp))
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(desktopApps) { app -> AppTile(app) { open(app.destination) } }
        }
    }
}

@Composable
private fun SystemScreen(state: LauncherState) {
    val total = formatBytes(state.totalMemoryBytes)
    val available = formatBytes(state.availableMemoryBytes)
    val storage = formatBytes(state.appStorageAvailableBytes)
    val status = state.runtime
    Column(Modifier.fillMaxSize()) {
        Text("System", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold)
        Text("Live information from the Android host and BaseplateOS workspace.", color = Muted, fontSize = 12.sp)
        Spacer(Modifier.height(16.dp))
        InfoCard("DEVICE MEMORY", "$available available / $total total")
        InfoCard("FREE DEVICE STORAGE", storage)
        InfoCard("LINUX DISTRIBUTION", if (status?.debianInstalled == true) "Debian " + (status.debianVersion ?: "installed") else "Not installed")
        InfoCard(
            "NATIVE RUNTIME",
            if (status?.prootAvailable == true) "PRoot ARM64 files detected"
            else "Missing: " + (status?.missingNativeFiles.orEmpty().joinToString().ifBlank { "not checked" })
        )
        InfoCard("ROOTFS SIZE", formatBytes(status?.rootfsBytes ?: 0L))
        InfoCard("WORKSPACE LOCATION", status?.storagePath ?: "Not prepared")
        Text(
            "The memory figure is reported by Android for the whole device, not a private BaseplateOS memory limit.",
            color = Muted,
            fontSize = 11.sp,
            lineHeight = 16.sp,
            modifier = Modifier.padding(top = 8.dp)
        )
    }
}

@Composable
private fun FilesScreen(state: LauncherState) {
    val context = LocalContext.current
    val manager = remember(context) { RuntimeManager(context) }
    val repository = remember(manager) { RootfsFileRepository(manager.rootfsDirectory) }
    var path by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf<List<RootfsEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<Pair<String, String>?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(path, state.runtime?.debianInstalled) {
        if (state.runtime?.debianInstalled == true) {
            loading = true
            val result = withContext(Dispatchers.IO) { runCatching { repository.list(path) } }
            entries = result.getOrDefault(emptyList())
            error = result.exceptionOrNull()?.message
            loading = false
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (path.isNotEmpty()) {
                OutlinedButton(onClick = {
                    path = path.substringBeforeLast('/', "")
                    preview = null
                }) {
                    Icon(Icons.Rounded.ArrowBack, contentDescription = "Parent directory")
                    Text(" Back")
                }
                Spacer(Modifier.size(8.dp))
            }
            Column {
                Text("Linux Files", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text(if (path.isBlank()) "/ (Debian root)" else "/$path", color = Muted, fontSize = 11.sp)
            }
        }
        Spacer(Modifier.height(8.dp))

        if (state.runtime?.debianInstalled != true) {
            Text("Install Debian before browsing its files.", color = Muted, fontSize = 13.sp)
        } else if (loading) {
            CircularProgressIndicator(color = Accent)
        } else {
            error?.let { Text(it, color = Color(0xFFFF9B9B), fontSize = 12.sp) }
            preview?.let { (name, body) ->
                Card(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    colors = CardDefaults.cardColors(containerColor = Panel)
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(name, color = Accent, fontWeight = FontWeight.Bold)
                        Text(body, color = Color.White, fontSize = 11.sp, lineHeight = 16.sp)
                        TextButton(onClick = { preview = null }) { Text("Close preview", color = Accent) }
                    }
                }
            }
            LazyColumn(modifier = Modifier.weight(1f)) {
                items(entries) { entry ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable {
                            if (entry.isDirectory) {
                                path = entry.relativePath
                                preview = null
                            } else {
                                scope.launch {
                                    val content = withContext(Dispatchers.IO) {
                                        runCatching { repository.readSmallTextFile(entry.relativePath) }
                                    }
                                    preview = entry.name to (content.getOrElse { it.message ?: "Preview unavailable." })
                                }
                            }
                        }.padding(vertical = 10.dp, horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            if (entry.isDirectory) Icons.Rounded.Folder else Icons.Rounded.Apps,
                            contentDescription = null,
                            tint = if (entry.isDirectory) Accent else Muted
                        )
                        Column(Modifier.padding(start = 12.dp)) {
                            Text(entry.name, color = Color.White, fontSize = 13.sp)
                            Text(if (entry.isDirectory) "Folder" else formatBytes(entry.sizeBytes), color = Muted, fontSize = 10.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TerminalScreen(state: LauncherState, model: BaseplateViewModel) {
    val runtimeReady = state.runtime?.debianInstalled == true &&
        state.runtime?.prootAvailable == true
    val session = remember(runtimeReady, state.terminalGeneration) {
        if (runtimeReady) {
            runCatching { model.getOrCreateInteractiveTerminal() }.getOrNull()
        } else null
    }
    var controlDown by remember { mutableStateOf(false) }
    var altDown by remember { mutableStateOf(false) }
    var terminalView by remember(session) { mutableStateOf<TerminalView?>(null) }

    DisposableEffect(session) {
        onDispose {
            terminalView?.let(model::detachTerminalView)
            terminalView = null
            model.setTerminalModifiers(false, false)
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f)) {
                Text("Terminal", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                Text(
                    state.terminalTitle + if (state.terminalBusy) " · running" else " · stopped",
                    color = if (state.terminalBusy) Good else Muted,
                    fontSize = 11.sp
                )
            }
            if (state.terminalBusy) {
                OutlinedButton(onClick = { model.cancelLinuxOperation() }) {
                    Text("Stop")
                }
            } else {
                OutlinedButton(
                    onClick = { model.restartInteractiveTerminal() },
                    enabled = runtimeReady && !state.packageBusy && !state.isInstalling
                ) {
                    Text("Restart")
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        if (!runtimeReady) {
            val missing = state.runtime?.missingNativeFiles.orEmpty()
            InfoCard(
                "LINUX RUNTIME NOT READY",
                when {
                    state.runtime?.debianInstalled != true ->
                        "Install the Debian ARM64 filesystem before opening the interactive terminal."
                    missing.isNotEmpty() ->
                        "Missing Android native runtime files: " + missing.joinToString() +
                            ". Build BaseplateOS for ARM64 so the native runtime is included."
                    else ->
                        "The native runtime is present, but interactive shell startup still requires testing on this Android device."
                }
            )
        } else if (session == null) {
            InfoCard(
                "TERMINAL UNAVAILABLE",
                state.error ?: state.notice ?: "The Debian shell could not be created. Refresh the system status and retry."
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = {
                        controlDown = !controlDown
                        model.setTerminalModifiers(controlDown, altDown)
                    }
                ) { Text(if (controlDown) "CTRL ✓" else "CTRL") }
                OutlinedButton(
                    onClick = {
                        altDown = !altDown
                        model.setTerminalModifiers(controlDown, altDown)
                    }
                ) { Text(if (altDown) "ALT ✓" else "ALT") }
                OutlinedButton(
                    onClick = {
                        terminalView?.let { view ->
                            view.isFocusableInTouchMode = true
                            view.requestFocus()
                            view.post {
                                val input = view.context.getSystemService(Context.INPUT_METHOD_SERVICE)
                                    as? InputMethodManager
                                input?.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
                            }
                        }
                    }
                ) { Text("KEYBOARD") }
                OutlinedButton(onClick = { model.sendTerminalInput("\u001b") }) { Text("ESC") }
                OutlinedButton(onClick = { model.sendTerminalInput("\t") }) { Text("TAB") }
                OutlinedButton(onClick = { model.sendTerminalInput("\u0003") }) { Text("CTRL+C") }
                OutlinedButton(onClick = { model.sendTerminalInput("\u0004") }) { Text("CTRL+D") }
                OutlinedButton(onClick = { model.sendTerminalInput("\u000c") }) { Text("CLEAR") }
            }

            Spacer(Modifier.height(8.dp))

            AndroidView(
                factory = { context ->
                    TerminalView(context, null).also { view ->
                        view.isFocusable = true
                        view.isFocusableInTouchMode = true
                        terminalView = view
                        model.attachTerminalView(view, session)
                        view.requestFocus()
                    }
                },
                update = { view ->
                    if (terminalView !== view) terminalView = view
                    model.attachTerminalView(view, session)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF090C12))
            )
            Text(
                "Tap inside the terminal to open the Android keyboard. Sessions use a real PTY and retain shell state while you switch BaseplateOS sections.",
                color = Muted,
                fontSize = 10.sp,
                lineHeight = 14.sp,
                modifier = Modifier.padding(top = 7.dp)
            )
        }

        if (!state.notice.isNullOrBlank()) {
            Text(
                state.notice,
                color = Muted,
                fontSize = 10.sp,
                lineHeight = 14.sp,
                modifier = Modifier.padding(top = 5.dp)
            )
        }
        if (!state.error.isNullOrBlank() && runtimeReady) {
            Text(
                state.error,
                color = Color(0xFFFF9B9B),
                fontSize = 11.sp,
                modifier = Modifier.padding(top = 5.dp)
            )
        }
        if (state.terminalExitCode != null) {
            Text(
                "Shell exited with code " + state.terminalExitCode + ". Press Restart to open a new session.",
                color = Warning,
                fontSize = 10.sp,
                modifier = Modifier.padding(top = 5.dp)
            )
        }
    }
}

@Composable
private fun DesktopScreen(state: LauncherState, model: BaseplateViewModel) {
    val context = LocalContext.current
    val runtimeReady = state.runtime?.debianInstalled == true &&
        state.runtime?.prootAvailable == true
    var confirmInstall by remember { mutableStateOf(false) }
    var desktopWebView by remember { mutableStateOf<WebView?>(null) }
    val desktopContentModifier = if (state.desktopRunning) {
        Modifier.fillMaxSize()
    } else {
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
    }

    DisposableEffect(Unit) {
        onDispose {
            desktopWebView?.let { view ->
                runCatching {
                    view.stopLoading()
                    view.loadUrl("about:blank")
                    view.destroy()
                }
            }
            desktopWebView = null
        }
    }

    Column(desktopContentModifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f)) {
                Text("Linux Desktop", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text(
                    when {
                        state.desktopReady -> "LXQt · display connected"
                        state.desktopRunning -> "Starting Linux display…"
                        state.desktopInstalled -> "Lightweight LXQt environment"
                        else -> "Optional graphical environment"
                    },
                    color = if (state.desktopReady) Good else Muted,
                    fontSize = 11.sp
                )
            }
            if (state.desktopRunning) {
                OutlinedButton(onClick = { model.stopDesktop() }) { Text("Stop") }
            } else if (state.desktopInstalled && !state.desktopInstalling) {
                Button(
                    onClick = { model.startDesktop() },
                    enabled = runtimeReady && !state.packageBusy && !state.terminalBusy && !state.isPreparing,
                    colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Ink)
                ) { Text("Start") }
            }
        }

        Spacer(Modifier.height(8.dp))

        when {
            !runtimeReady -> InfoCard(
                "DEBIAN NOT READY",
                if (state.runtime?.debianInstalled != true) {
                    "Install Debian ARM64 first. The Desktop option also includes the Linux terminal."
                } else {
                    "The ARM64 PRoot runtime is not ready. Refresh System status and check the native files."
                }
            )

            state.desktopInstalling -> {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = Accent,
                    trackColor = PanelRaised
                )
                Spacer(Modifier.height(8.dp))
                Text("Installing LXQt and the graphical display…", color = Color.White, fontSize = 12.sp)
                Text(
                    "Refreshing Debian's package metadata, then installing the desktop and display bridge.",
                    color = Muted,
                    fontSize = 10.sp,
                    lineHeight = 14.sp
                )
                Spacer(Modifier.height(8.dp))
                Card(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 110.dp, max = 250.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF090C12))
                ) {
                    Text(
                        state.desktopInstallOutput.takeLast(7_000),
                        color = Muted,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 9.sp,
                        lineHeight = 12.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(10.dp)
                    )
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { model.cancelLinuxOperation() }) {
                    Text("Cancel installation")
                }
            }

            state.desktopRunning -> {
                if (state.desktopReady) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = {
                                desktopWebView?.requestFocus()
                                val input = context.getSystemService(Context.INPUT_METHOD_SERVICE)
                                    as? InputMethodManager
                                desktopWebView?.let {
                                    input?.showSoftInput(it, InputMethodManager.SHOW_IMPLICIT)
                                }
                            }
                        ) { Text("Keyboard") }
                        OutlinedButton(onClick = { desktopWebView?.reload() }) { Text("Reconnect") }
                    }

                    state.desktopPassword?.let { password ->
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = Panel)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text("LOCAL DESKTOP PASSWORD", color = Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                    Text(password, color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 15.sp)
                                }
                                OutlinedButton(
                                    onClick = {
                                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE)
                                            as? ClipboardManager
                                        clipboard?.setPrimaryClip(
                                            ClipData.newPlainText("BaseplateOS desktop password", password)
                                        )
                                    }
                                ) { Text("Copy") }
                            }
                        }
                        Text(
                            "Enter this temporary password in the noVNC connection prompt. It is cleared when Desktop stops.",
                            color = Muted,
                            fontSize = 10.sp,
                            lineHeight = 14.sp
                        )
                    }

                    Spacer(Modifier.height(6.dp))
                    AndroidView(
                        factory = { viewContext ->
                            WebView(viewContext).apply {
                                isFocusable = true
                                isFocusableInTouchMode = true
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.allowFileAccess = false
                                settings.allowContentAccess = false
                                settings.loadsImagesAutomatically = true
                                settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(
                                        view: WebView,
                                        request: WebResourceRequest
                                    ): Boolean {
                                        val uri = request.url
                                        return !(uri.scheme == "http" &&
                                            uri.host == "localhost" &&
                                            uri.port == 6080)
                                    }
                                }
                                loadUrl(
                                    "http://localhost:6080/vnc.html?host=localhost&port=6080&autoconnect=true&resize=scale"
                                )
                                desktopWebView = this
                            }
                        },
                        update = { view ->
                            if (desktopWebView !== view) desktopWebView = view
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF090C12))
                    )
                } else {
                    Box(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color = Accent)
                            Spacer(Modifier.height(10.dp))
                            Text("Starting X11, LXQt and the local noVNC server…", color = Muted, fontSize = 12.sp)
                            Text(
                                "The desktop will appear here after all three components are ready.",
                                color = Muted,
                                fontSize = 10.sp,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                            )
                        }
                    }
                }
            }

            !state.desktopInstalled -> {
                InfoCard(
                    "OPTIONAL LINUX DESKTOP",
                    "Installs LXQt, a file manager, QTerminal, TigerVNC and noVNC into the existing Debian system. The desktop runs locally in BaseplateOS; it is not a separate Android app."
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = { confirmInstall = true },
                    enabled = !state.packageBusy && !state.terminalBusy && !state.isPreparing,
                    colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Ink)
                ) { Text(if (state.desktopInstallOutput.isNotBlank()) "Retry Desktop Install" else "Install LXQt Desktop") }

                if (state.desktopInstallOutput.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Card(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 90.dp, max = 250.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF090C12))
                    ) {
                        Text(
                            state.desktopInstallOutput.takeLast(7_000),
                            color = Muted,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 9.sp,
                            lineHeight = 12.sp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .padding(10.dp)
                        )
                    }
                }
            }

            else -> {
                InfoCard(
                    "LXQT READY",
                    "The graphical packages passed the installation check. Start Desktop to launch the X11 display and local noVNC bridge."
                )
                Button(
                    onClick = { model.startDesktop() },
                    enabled = !state.packageBusy && !state.terminalBusy && !state.isPreparing,
                    colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Ink)
                ) { Text("Start Desktop") }
            }
        }

        state.desktopError?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, color = Color(0xFFFF9B9B), fontSize = 11.sp, lineHeight = 15.sp)
        }
        if (!state.notice.isNullOrBlank() && !state.desktopInstalling) {
            Text(state.notice, color = Muted, fontSize = 10.sp, modifier = Modifier.padding(top = 5.dp))
        }
    }

    if (confirmInstall) {
        AlertDialog(
            onDismissRequest = { confirmInstall = false },
            title = { Text("Install LXQt Desktop?") },
            text = {
                Text(
                    "This adds LXQt, a Linux file manager and terminal, TigerVNC and noVNC to your existing Debian installation. It may download several hundred megabytes. A temporary password protects the local desktop session."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmInstall = false
                    model.installDesktopEnvironment()
                }) { Text("Install", color = Accent) }
            },
            dismissButton = {
                TextButton(onClick = { confirmInstall = false }) { Text("Not now") }
            }
        )
    }
}
@Composable
private fun AppCenterScreen(state: LauncherState, model: BaseplateViewModel) {
    var query by remember { mutableStateOf("") }
    var showInstalled by remember { mutableStateOf(false) }
    var pendingRemoval by remember { mutableStateOf<PackageSearchItem?>(null) }
    val runtimeReady = state.runtime?.debianInstalled == true && state.runtime?.prootAvailable == true
    val visiblePackages = if (showInstalled) state.installedPackageItems else state.packageItems

    Column(Modifier.fillMaxSize()) {
        Text("App Center", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold)
        Text("Install and manage packages in the Debian userspace.", color = Muted, fontSize = 12.sp)
        Spacer(Modifier.height(10.dp))

        if (!runtimeReady) {
            InfoCard(
                "LINUX RUNTIME NOT READY",
                if (state.runtime?.debianInstalled != true) {
                    "Install Debian ARM64 before using the package manager."
                } else {
                    "Missing native files: " + state.runtime?.missingNativeFiles.orEmpty().joinToString() +
                        ". APT stays disabled until the ARM64 runtime is available."
                }
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (showInstalled) {
                Button(
                    onClick = { showInstalled = false },
                    enabled = !state.packageBusy,
                    colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Ink)
                ) { Text("Browse") }
                OutlinedButton(
                    onClick = { model.loadInstalledPackages() },
                    enabled = runtimeReady && !state.packageBusy
                ) { Text("Refresh list") }
            } else {
                Button(
                    onClick = { showInstalled = true; model.loadInstalledPackages() },
                    enabled = runtimeReady && !state.packageBusy,
                    colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Ink)
                ) { Text("Installed") }
                OutlinedButton(
                    onClick = { model.updatePackageIndex() },
                    enabled = runtimeReady && !state.packageBusy
                ) { Text("Update APT") }
            }
        }

        if (!showInstalled) {
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it.take(80) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Search Debian packages") },
                enabled = runtimeReady && !state.packageBusy
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { model.searchPackages(query) },
                    enabled = runtimeReady && query.isNotBlank() && !state.packageBusy,
                    colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Ink)
                ) {
                    Text("Search")
                }
                if (state.packageBusy) {
                    OutlinedButton(onClick = { model.cancelLinuxOperation() }) {
                        Text("Cancel")
                    }
                }
            }
        } else if (state.packageBusy) {
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = { model.cancelLinuxOperation() }) {
                Text("Cancel")
            }
        }

        if (state.packageBusy) {
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth(),
                color = Accent,
                trackColor = PanelRaised
            )
        }

        if (state.packageOutput.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF090C12))
            ) {
                Text(
                    state.packageOutput.takeLast(1800),
                    color = Muted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    modifier = Modifier.padding(10.dp)
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        Text(
            if (showInstalled) "INSTALLED PACKAGES" else "SEARCH RESULTS",
            color = Muted,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.2.sp
        )
        Spacer(Modifier.height(6.dp))
        LazyColumn(modifier = Modifier.weight(1f)) {
            items(visiblePackages) { item ->
                Card(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    shape = RoundedCornerShape(15.dp),
                    colors = CardDefaults.cardColors(containerColor = Panel)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(item.name, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Text(item.description, color = Muted, fontSize = 10.sp, lineHeight = 14.sp)
                        }
                        TextButton(
                            onClick = {
                                if (showInstalled) pendingRemoval = item else model.installPackage(item.name)
                            },
                            enabled = runtimeReady && !state.packageBusy
                        ) {
                            Text(if (showInstalled) "Remove" else "Install", color = if (showInstalled) Warning else Accent)
                        }
                    }
                }
            }
            if (visiblePackages.isEmpty()) {
                item {
                    Text(
                        when {
                            !runtimeReady -> "The Debian package database is not available yet."
                            showInstalled -> "No installed packages are listed. Refresh to query dpkg."
                            else -> "Search Debian's package index to see available software."
                        },
                        color = Muted,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                }
            }
        }
    }

    pendingRemoval?.let { item ->
        AlertDialog(
            onDismissRequest = { pendingRemoval = null },
            title = { Text("Remove " + item.name + "?") },
            text = {
                Text("This asks Debian APT to remove the selected package. Other packages that depend on it may be affected.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        model.removePackage(item.name)
                        pendingRemoval = null
                    }
                ) { Text("Remove", color = Warning) }
            },
            dismissButton = {
                TextButton(onClick = { pendingRemoval = null }) { Text("Keep package") }
            }
        )
    }
}

@Composable
private fun StatusScreen(title: String, subtitle: String, status: String, icon: ImageVector) {
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = Accent, modifier = Modifier.size(28.dp))
            Spacer(Modifier.size(10.dp))
            Text(title, color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(10.dp))
        Text(subtitle, color = Muted, fontSize = 13.sp, lineHeight = 19.sp)
        Spacer(Modifier.height(16.dp))
        InfoCard("STATUS", status)
    }
}

@Composable
private fun InfoCard(title: String, value: String) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
        shape = RoundedCornerShape(17.dp),
        colors = CardDefaults.cardColors(containerColor = Panel)
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(title, color = Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
            Spacer(Modifier.height(5.dp))
            Text(value, color = Color.White, fontSize = 13.sp)
        }
    }
}

@Composable
private fun StatusLine(good: Boolean, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(if (good) Good else Warning, CircleShape))
        Text("  $text", color = if (good) Good else Warning, fontSize = 11.sp)
    }
}

@Composable
private fun AppTile(app: DesktopApp, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().height(118.dp).clickable(onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Panel)
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Icon(app.icon, contentDescription = null, tint = Accent, modifier = Modifier.size(25.dp))
            Column {
                Text(app.title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Text(app.subtitle, color = Muted, fontSize = 10.sp)
            }
        }
    }
}

@Composable
private fun DockItem(title: String, icon: ImageVector, active: Boolean, onClick: () -> Unit) {
    Column(
        modifier = Modifier.clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, contentDescription = title, tint = if (active) Accent else Muted)
        Text(title, color = if (active) Color.White else Muted, fontSize = 10.sp)
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val mb = bytes / (1024L * 1024L)
    return if (mb >= 1024L) String.format("%.1f GB", mb / 1024.0) else "$mb MB"
}
