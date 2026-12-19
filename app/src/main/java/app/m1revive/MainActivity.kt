package app.m1revive

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import app.m1revive.ui.M1App
import app.m1revive.ui.M1Theme

class MainActivity : ComponentActivity() {

    private val vm: CameraViewModel by viewModels()
    private var afterPermissions: (() -> Unit)? = null

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            if (result.values.all { it }) afterPermissions?.invoke()
            else vm.permissionsDenied()
            afterPermissions = null
        }

    private val enableBluetooth =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (vm.isBluetoothOn) vm.connect() else vm.bluetoothOff()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            M1Theme {
                M1App(vm = vm, onConnect = ::connectWithPermissions)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        vm.setForeground(true)
    }

    override fun onStop() {
        vm.setForeground(false)
        super.onStop()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val volume = keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN ||
            keyCode == KeyEvent.KEYCODE_CAMERA
        if (volume && event.repeatCount == 0 && vm.onShutterKey()) return true
        if (volume && vm.conn.value is ConnState.Connected && event.repeatCount > 0) return true
        return super.onKeyDown(keyCode, event)
    }

    private fun connectWithPermissions() {
        val missing = requiredPermissions().filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            afterPermissions = ::connectWithBluetooth
            permissionLauncher.launch(missing.toTypedArray())
        } else {
            connectWithBluetooth()
        }
    }

    private fun connectWithBluetooth() {
        if (vm.isBluetoothOn) vm.connect()
        else runCatching { enableBluetooth.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
            .onFailure { vm.bluetoothOff() }
    }
}
