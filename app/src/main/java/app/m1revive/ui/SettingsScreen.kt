package app.m1revive.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.m1revive.BuildConfig
import app.m1revive.CameraViewModel
import app.m1revive.ConnState
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment

@Composable
fun SettingsScreen(vm: CameraViewModel) {
    val autoConnect by vm.prefs.autoConnect.flow.collectAsStateWithLifecycle()
    val autoSave by vm.prefs.autoSave.flow.collectAsStateWithLifecycle()
    val geotag by vm.prefs.geotag.flow.collectAsStateWithLifecycle()
    val sound by vm.prefs.shutterSound.flow.collectAsStateWithLifecycle()
    val keepAwake by vm.prefs.keepAwake.flow.collectAsStateWithLifecycle()
    var confirmForget by remember { mutableStateOf(false) }
    val conn by vm.conn.collectAsStateWithLifecycle()

    // Location is only asked for when the switch is turned on, and the switch stays off if declined.
    val askLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        vm.prefs.geotag.value = granted.values.any { it }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        (conn as? ConnState.Connected)?.let { c ->
            Header("Camera")
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(c.cameraLabel, style = MaterialTheme.typography.titleMedium)
                    Text(
                        listOfNotNull("Firmware ${c.firmware}", c.lens).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                OutlinedButton(onClick = vm::disconnect) { Text("Disconnect") }
            }
        }
        Header("Connection")
        SwitchRow(
            "Connect automatically", "When the app is open and the camera is switched on",
            autoConnect, vm::setAutoConnect,
        )

        Header("Shooting")
        SwitchRow("Shutter sound", "A click when you take a photo from the phone", sound, { vm.prefs.shutterSound.value = it })
        SwitchRow("Keep the screen on", "While connected, in every tab", keepAwake, { vm.prefs.keepAwake.value = it })

        Header("Photos")
        SwitchRow(
            "Save to phone after each shot", "New photos are copied to DCIM/M1 Revive",
            autoSave, { vm.prefs.autoSave.value = it },
        )
        SwitchRow(
            "Add location to photos", "Writes where you were into photos saved to the phone. The camera has no GPS of its own.",
            geotag,
            { on ->
                if (!on) vm.prefs.geotag.value = false
                else if (vm.hasLocationPermission()) vm.prefs.geotag.value = true
                else askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            },
        )

        Spacer(Modifier.height(12.dp))
        HorizontalDivider()
        Header("Pairing")
        OutlinedButton(onClick = { confirmForget = true }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
            Text("Forget this camera")
        }
        Text(
            "Use this to pair with a different camera, or if the camera stops accepting this phone.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )

        if (BuildConfig.DEBUG) {
            Header("Lens ring experiments")
            Text(
                "Only in test builds. After an autofocus run the lens ring dies in MF. Send one of these, then try the ring.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            CameraViewModel.LensFix.entries.forEach { fix ->
                OutlinedButton(onClick = { vm.tryLensFix(fix) }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
                    Text("${fix.label}  ·  ${fix.hint}", maxLines = 1)
                }
            }
        }

        Header("About")
        Text("M1 Revive ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyLarge)
        Text(
            "Free and open source. Not affiliated with YI Technology.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(24.dp))
    }

    if (confirmForget) {
        AlertDialog(
            onDismissRequest = { confirmForget = false },
            title = { Text("Forget this camera?") },
            text = { Text("You will need to press Accept on the camera again the next time you connect.") },
            confirmButton = { TextButton(onClick = { confirmForget = false; vm.forgetCamera() }) { Text("Forget") } },
            dismissButton = { TextButton(onClick = { confirmForget = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Header(text: String) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        color = Amber,
        modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
    )
}
