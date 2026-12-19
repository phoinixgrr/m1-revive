package app.m1revive.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.drawscope.Stroke
import app.m1revive.camera.ConnectStep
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
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import android.content.res.Configuration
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
            PulsingLogo(active = state is ConnState.Connecting || watching)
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
                    StepList(state.step)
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

/** The app icon, with rings that pulse outwards while the app is looking for or joining the camera. */
@Composable
private fun PulsingLogo(active: Boolean) {
    val transition = rememberInfiniteTransition(label = "pulse")
    val phase by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1800, easing = LinearEasing)), label = "phase",
    )
    Box(Modifier.size(168.dp), contentAlignment = Alignment.Center) {
        if (active) {
            Canvas(Modifier.fillMaxSize()) {
                for (offset in listOf(0f, 0.5f)) {
                    val t = (phase + offset) % 1f
                    drawCircle(
                        color = Amber.copy(alpha = (1f - t) * 0.5f),
                        radius = size.minDimension / 2f * (0.58f + 0.42f * t),
                        style = Stroke(width = 2.dp.toPx()),
                    )
                }
            }
        }
        Box(Modifier.size(96.dp).clip(RoundedCornerShape(28.dp)).background(MaterialTheme.colorScheme.surface)) {
            Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = null, modifier = Modifier.fillMaxSize())
        }
    }
}

private val connectSteps = listOf(
    ConnectStep.SEARCHING, ConnectStep.BLUETOOTH, ConnectStep.ACCEPT_ON_CAMERA, ConnectStep.AUTHENTICATING,
    ConnectStep.WIFI_ON, ConnectStep.JOINING_WIFI, ConnectStep.STARTING,
)

/** Where the connection is up to: finished steps ticked, the current one in bold. */
@Composable
private fun StepList(current: ConnectStep) {
    val at = connectSteps.indexOf(current)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        connectSteps.forEachIndexed { i, step ->
            // The "press Accept" step only appears when the camera is actually asking.
            if (step == ConnectStep.ACCEPT_ON_CAMERA && current != step) return@forEachIndexed
            val done = i < at
            val now = i == at
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                    when {
                        done -> Text("✓", color = Amber, fontWeight = FontWeight.Bold)
                        now -> CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        else -> Box(Modifier.size(7.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant))
                    }
                }
                Text(
                    step.text,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (now) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (now) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (done) 0.8f else 0.5f),
                )
            }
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
    LaunchedEffect(Unit) {
        vm.messages.collect {
            snackbar.showSnackbar(it, duration = if (it.length > 60) SnackbarDuration.Long else SnackbarDuration.Short)
        }
    }
    val context = LocalContext.current
    LaunchedEffect(Unit) { vm.intents.collect { context.startActivity(it) } }

    // The screen stays on in every tab while connected: downloads and merges in Photos take minutes.
    val keepAwake by vm.prefs.keepAwake.flow.collectAsStateWithLifecycle()
    val view = LocalView.current
    DisposableEffect(keepAwake) {
        view.keepScreenOn = keepAwake
        onDispose { view.keepScreenOn = false }
    }

    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val destinations = listOf<Triple<String, androidx.compose.ui.graphics.vector.ImageVector, Int>>(
        Triple("Remote", M1Icons.Camera, 0), Triple("Photos", M1Icons.Photos, 1), Triple("Settings", Icons.Filled.Settings, 2),
    )
    val content = @Composable {
        when (tab) {
            0 -> RemoteScreen(vm, onOpenPhotos = { tab = 1 })
            1 -> GalleryScreen(vm)
            else -> SettingsScreen(vm)
        }
    }

    if (landscape) {
        // Wide and short: a slim rail on the side leaves the whole height to the picture.
        Row(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()) {
            NavigationRail(
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                header = {
                    IconButton(onClick = vm::disconnect) { Icon(Icons.Filled.Close, contentDescription = "Disconnect") }
                },
            ) {
                destinations.forEach { (label, icon, index) ->
                    NavigationRailItem(selected = tab == index, onClick = { tab = index }, icon = { Icon(icon, null) }, label = { Text(label) })
                }
            }
            Box(Modifier.weight(1f).fillMaxSize()) {
                content()
                SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
            }
        }
        return
    }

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
                NavigationBarItem(
                    selected = tab == 2, onClick = { tab = 2 },
                    icon = { Icon(Icons.Filled.Settings, null) }, label = { Text("Settings") },
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            content()
        }
    }
}
