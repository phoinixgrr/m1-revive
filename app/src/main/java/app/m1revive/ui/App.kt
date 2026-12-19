package app.m1revive.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Switch
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.m1revive.BuildConfig
import app.m1revive.CameraViewModel
import app.m1revive.ConnState
import app.m1revive.R

@Composable
fun M1App(vm: CameraViewModel, onConnect: () -> Unit) {
    val conn by vm.conn.collectAsStateWithLifecycle()
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        when (val c = conn) {
            is ConnState.Connected -> ConnectedScreen(vm, c)
            else -> {
                val watching by vm.autoWatching.collectAsStateWithLifecycle()
                val autoConnect by vm.prefs.autoConnect.flow.collectAsStateWithLifecycle()
                ConnectScreen(
                    state = c,
                    hasSavedCamera = vm.hasSavedCamera,
                    watching = watching,
                    autoConnect = autoConnect,
                    onAutoConnect = vm::setAutoConnect,
                    onConnect = onConnect,
                    onCancel = vm::cancelConnect,
                    onForget = vm::forgetCamera,
                )
            }
        }
    }
}

@Composable
private fun ConnectScreen(
    state: ConnState,
    hasSavedCamera: Boolean,
    watching: Boolean,
    autoConnect: Boolean,
    onAutoConnect: (Boolean) -> Unit,
    onConnect: () -> Unit,
    onCancel: () -> Unit,
    onForget: () -> Unit,
) {
    Box(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.widthIn(max = 420.dp),
        ) {
            Box(
                Modifier.size(96.dp).clip(RoundedCornerShape(28.dp)).background(MaterialTheme.colorScheme.surface),
            ) {
                Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = null, modifier = Modifier.fillMaxSize())
            }
            Text("M1 Revive", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text(
                "Live view, remote shutter and photo transfer for the YI M1.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))

            when (state) {
                is ConnState.Connecting -> {
                    CircularProgressIndicator()
                    Text(state.step.text, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                    TextButton(onClick = onCancel) { Text("Cancel") }
                }

                is ConnState.Failed -> {
                    Text(
                        state.message,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Button(onClick = onConnect, modifier = Modifier.fillMaxWidth().height(56.dp)) { Text("Try again") }
                    if (watching) WatchingHint("Will reconnect when the camera is switched on.")
                    if (state.offerForget) {
                        OutlinedButton(onClick = onForget, modifier = Modifier.fillMaxWidth()) {
                            Text("Forget camera and pair again")
                        }
                    }
                    Tips()
                }

                else -> {
                    Button(onClick = onConnect, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                        Text("Connect to camera", style = MaterialTheme.typography.titleMedium)
                    }
                    if (watching) WatchingHint("Looking for your camera. Switch it on and it connects by itself.")
                    else Tips()
                }
            }

            if (hasSavedCamera && state !is ConnState.Connecting) {
                Row(
                    Modifier.fillMaxWidth().toggleable(value = autoConnect, role = Role.Switch, onValueChange = onAutoConnect),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Connect automatically", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "When the app is open and the camera is switched on",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = autoConnect, onCheckedChange = null)
                }
            }

            if (hasSavedCamera && state !is ConnState.Connecting) {
                TextButton(onClick = onForget) { Text("Forget saved camera") }
            }
            Text(
                "v${BuildConfig.VERSION_NAME} · not affiliated with YI Technology",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun WatchingHint(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Tips() {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        listOf(
            "Switch the camera on (firmware 3.x recommended).",
            "First time only: press Accept on the camera when it asks.",
            "When Android offers to connect to YI_M1_…, tap Connect.",
            "Close the old YI Mirrorless app: the camera talks to one phone at a time.",
        ).forEach {
            Text("• $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConnectedScreen(vm: CameraViewModel, state: ConnState.Connected) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
    val context = LocalContext.current
    LaunchedEffect(Unit) { vm.intents.collect { context.startActivity(it) } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(state.cameraLabel, style = MaterialTheme.typography.titleMedium)
                        Text(
                            listOfNotNull("Firmware ${state.firmware}", state.lens).joinToString(" · "),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    IconButton(onClick = vm::disconnect) { Icon(Icons.Filled.Close, contentDescription = "Disconnect") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                NavigationBarItem(
                    selected = tab == 0, onClick = { tab = 0 },
                    icon = { Icon(M1Icons.Camera, null) }, label = { Text("Remote") },
                )
                NavigationBarItem(
                    selected = tab == 1, onClick = { tab = 1 },
                    icon = { Icon(M1Icons.Photos, null) }, label = { Text("Photos") },
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            if (tab == 0) RemoteScreen(vm, onOpenPhotos = { tab = 1 }) else GalleryScreen(vm)
        }
    }
}
