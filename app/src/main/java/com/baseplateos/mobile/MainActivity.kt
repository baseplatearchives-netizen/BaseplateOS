package com.baseplateos.mobile

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.weight
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.baseplateos.mobile.runtime.RuntimeManager

private val Ink = Color(0xFF10131B)
private val Panel = Color(0xFF1A2030)
private val PanelRaised = Color(0xFF242D40)
private val Accent = Color(0xFF9B8CFF)
private val Muted = Color(0xFF9AA6BC)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Accent,
                    secondary = Color(0xFF79D6C5),
                    background = Ink,
                    surface = Panel,
                    onPrimary = Ink,
                    onBackground = Color(0xFFF4F5FA),
                    onSurface = Color(0xFFF4F5FA)
                )
            ) {
                BaseplateHome()
            }
        }
    }
}

private data class DesktopApp(
    val title: String,
    val subtitle: String,
    val icon: ImageVector
)

@Composable
private fun BaseplateHome() {
    val context = LocalContext.current
    val runtime = remember(context) { RuntimeManager(context) }
    val runtimeStatus = remember { mutableStateOf(runtime.status()) }
    val selected = remember { mutableStateOf("Home") }
    val apps = listOf(
        DesktopApp("Terminal", "Linux command line", Icons.Rounded.Terminal),
        DesktopApp("Files", "Linux and device files", Icons.Rounded.Folder),
        DesktopApp("App Center", "Manage Linux apps", Icons.Rounded.Apps),
        DesktopApp("System", "Runtime and resources", Icons.Rounded.Memory)
    )

    Surface(modifier = Modifier.fillMaxSize(), color = Ink) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 24.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text("BASEPLATE", color = Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                    Text("OS", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold)
                }
                Box(
                    modifier = Modifier.background(PanelRaised, CircleShape).padding(horizontal = 14.dp, vertical = 9.dp)
                ) {
                    Text("ANDROID EDITION", color = Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }

            Spacer(Modifier.height(25.dp))

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(26.dp),
                colors = CardDefaults.cardColors(containerColor = Panel)
            ) {
                Column(Modifier.padding(20.dp)) {
                    Text("Your Linux workspace", color = Muted, fontSize = 13.sp)
                    Spacer(Modifier.height(7.dp))
                    Text(
                        "A real Linux environment.\\nDesigned for your phone.",
                        color = Color.White,
                        fontSize = 23.sp,
                        lineHeight = 29.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(16.dp))
                    val ready = runtimeStatus.value.workspaceReady
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(9.dp).background(
                                if (ready) Color(0xFF79D6C5) else Color(0xFFFFC66D),
                                CircleShape
                            )
                        )
                        Text(
                            if (runtimeStatus.value.debianInstalled) "  Debian installed"
                            else if (ready) "  Linux workspace prepared · Debian pending"
                            else "  Linux workspace not prepared",
                            color = if (ready) Color(0xFF9BE5D8) else Color(0xFFFFD89B),
                            fontSize = 12.sp
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "BaseplateOS stores its future Linux environment in app-private storage. Preparing this workspace does not install Debian yet.",
                        color = Muted,
                        fontSize = 12.sp,
                        lineHeight = 18.sp
                    )
                    Spacer(Modifier.height(16.dp))
                    Button(
                        onClick = { runtimeStatus.value = runtime.prepareWorkspace() },
                        enabled = !ready,
                        colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Ink)
                    ) {
                        Text(if (ready) "Workspace ready" else "Prepare Linux workspace", fontWeight = FontWeight.Bold)
                    }
                }
            }

            Spacer(Modifier.height(23.dp))
            Text("WORKSPACE", color = Muted, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
            Spacer(Modifier.height(12.dp))

            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(apps) { app ->
                    AppTile(app = app, onClick = { selected.value = app.title })
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(20.dp)).padding(8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                DockItem("Home", Icons.Rounded.Widgets, selected.value == "Home") { selected.value = "Home" }
                DockItem("Apps", Icons.Rounded.Apps, selected.value == "Apps") { selected.value = "Apps" }
                DockItem("System", Icons.Rounded.Memory, selected.value == "System") { selected.value = "System" }
            }
        }
    }
}

@Composable
private fun AppTile(app: DesktopApp, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().height(132.dp).clickable(onClick = onClick),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = Panel)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Icon(app.icon, contentDescription = null, tint = Accent, modifier = Modifier.size(27.dp))
            Column {
                Text(app.title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                Text(app.subtitle, color = Muted, fontSize = 10.sp)
            }
        }
    }
}

@Composable
private fun DockItem(title: String, icon: ImageVector, active: Boolean, onClick: () -> Unit) {
    Column(
        modifier = Modifier.clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, contentDescription = title, tint = if (active) Accent else Muted)
        Text(title, color = if (active) Color.White else Muted, fontSize = 10.sp)
    }
}
