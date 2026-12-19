package app.m1revive

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import android.util.LruCache
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.m1revive.camera.BleException
import app.m1revive.camera.keepAliveTag
import app.m1revive.camera.CameraConnection
import app.m1revive.camera.CameraConnector
import app.m1revive.camera.FaceBox
import app.m1revive.camera.FaceTracker
import app.m1revive.camera.MotionDetector
import app.m1revive.camera.SubjectTracker
import app.m1revive.camera.TrackState
import app.m1revive.camera.CameraError
import app.m1revive.camera.CameraFile
import app.m1revive.camera.CameraHttp
import app.m1revive.camera.CameraSetting
import app.m1revive.camera.ConnectStep
import app.m1revive.camera.LiveFrame
import app.m1revive.camera.LiveViewReceiver
import app.m1revive.camera.M1
import app.m1revive.camera.PairingDeniedException
import app.m1revive.camera.PairingStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import kotlin.math.abs

private const val TAG = "M1VM"

sealed interface ConnState {
    data object Idle : ConnState
    data class Connecting(val step: ConnectStep) : ConnState
    data class Connected(val cameraLabel: String, val firmware: String, val lens: String?) : ConnState
    data class Failed(val message: String, val offerForget: Boolean = false) : ConnState
}

data class Gallery(
    val files: List<CameraFile> = emptyList(),
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val error: String? = null,
    val saved: Set<String> = emptySet(),
    val saving: SaveProgress? = null,
)

data class SaveProgress(val done: Int, val total: Int, val current: String, val megabytesPerSecond: Float = 0f)

/** A running multi-shot job, shown as a banner over live view. */
sealed interface Sequence {
    val done: Int
    val total: Int

    data class TimeLapse(override val done: Int, override val total: Int, val nextInSeconds: Int) : Sequence
    data class Bracket(override val done: Int, override val total: Int, val ev: String) : Sequence
    data class Timer(val secondsLeft: Int) : Sequence {
        override val done = 0
        override val total = 1
    }
}

class CameraViewModel(app: Application) : AndroidViewModel(app) {

    val prefs = Prefs(app)
    private val photos = PhotoStore(app)
    private val geotagger = Geotagger(app)
    private val shutterClick = android.media.MediaActionSound().apply { load(android.media.MediaActionSound.SHUTTER_CLICK) }

    private val _scenes = MutableStateFlow(Scenes.parse(prefs.scenes.value))

    /** The user's own scenes (the built-in ones are in [Scenes.builtIn]). */
    val scenes: StateFlow<List<Scene>> = _scenes.asStateFlow()
    private val store = PairingStore(app)
    private val connector = CameraConnector(app, store)

    private val _conn = MutableStateFlow<ConnState>(ConnState.Idle)
    val conn: StateFlow<ConnState> = _conn.asStateFlow()

    private val _frame = MutableStateFlow<LiveFrame?>(null)
    val frame: StateFlow<LiveFrame?> = _frame.asStateFlow()

    /** Few live-view pictures are getting through (see [LiveViewReceiver.linkBusy]). */
    private val _linkBusy = MutableStateFlow(false)
    val linkBusy: StateFlow<Boolean> = _linkBusy.asStateFlow()

    private val _status = MutableStateFlow<Map<String, String>>(emptyMap())
    val status: StateFlow<Map<String, String>> = _status.asStateFlow()

    private val _gallery = MutableStateFlow(Gallery())
    val gallery: StateFlow<Gallery> = _gallery.asStateFlow()

    private val _shooting = MutableStateFlow(false)
    val shooting: StateFlow<Boolean> = _shooting.asStateFlow()

    private val _sequence = MutableStateFlow<Sequence?>(null)
    val sequence: StateFlow<Sequence?> = _sequence.asStateFlow()

    private val _lastShot = MutableStateFlow<Pair<CameraFile, Bitmap?>?>(null)
    val lastShot: StateFlow<Pair<CameraFile, Bitmap?>?> = _lastShot.asStateFlow()

    private val _busy = MutableStateFlow<String?>(null)

    /** A short-lived "preparing…" message for share/export work. */
    val busy: StateFlow<String?> = _busy.asStateFlow()

    private val _intents = MutableSharedFlow<android.content.Intent>(extraBufferCapacity = 2)

    /** Share sheets for the activity to launch. */
    val intents: SharedFlow<android.content.Intent> = _intents

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages

    val hasSavedCamera: Boolean get() = store.load() != null
    val isBluetoothOn: Boolean get() = connector.isBluetoothOn

    private var connection: CameraConnection? = null
    private var live: LiveViewReceiver? = null
    private var connectJob: Job? = null
    private var sequenceJob: Job? = null
    private val sessionJobs = mutableListOf<Job>()
    private val liveJobs = mutableListOf<Job>()
    private var remoteWanted = false

    /** Debug experiment: 0 off, 1 GetCameraStatus every 1 s, 2 RCStartRemoteCtl every 3 s, during live view. */
    @Volatile var keepAliveMode = 0

    // Auto-connect: while the app is in the foreground and not connected, wait for the paired
    // camera's Bluetooth advertising and connect when it appears.
    private var foreground = false
    private var autoJob: Job? = null
    private var autoHeld = false // after Disconnect/Cancel, until the app is next opened
    private var autoRetryAt = 0L // after a failed automatic attempt

    private val _autoWatching = MutableStateFlow(false)

    /** True while waiting for the paired camera to be switched on. */
    val autoWatching: StateFlow<Boolean> = _autoWatching.asStateFlow()

    private val thumbs = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val thumbGate = Semaphore(2)
    private val saveLock = Mutex()
    private var saveJob: Job? = null
    @Volatile private var cancelSave = false

    // What we know about the card, to spot new shots without re-reading everything.
    private val cardLock = Mutex()
    private val knownPaths = mutableSetOf<String>()
    private var cardIndexed = false

    // ---------------- Connection ----------------

    fun setForeground(on: Boolean) {
        if (on && !foreground) autoHeld = false
        foreground = on
        updateAutoConnect()
    }

    fun setAutoConnect(on: Boolean) {
        prefs.autoConnect.value = on
        if (on) autoHeld = false
        updateAutoConnect()
    }

    private fun updateAutoConnect() {
        val ctx = getApplication<Application>()
        val idle = connection == null && connectJob?.isActive != true
        val want = foreground && idle && !autoHeld && prefs.autoConnect.value && hasSavedCamera &&
            isBluetoothOn && ctx.hasRequiredPermissions()
        if (!want) {
            autoJob?.cancel()
            autoJob = null
            _autoWatching.value = false
            return
        }
        if (autoJob?.isActive == true) return
        autoJob = viewModelScope.launch {
            _autoWatching.value = true
            try {
                delay((autoRetryAt - SystemClock.uptimeMillis()).coerceAtLeast(0))
                connector.waitForSavedCamera()
                Log.i(TAG, "auto-connect: camera seen")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.w(TAG, "auto-connect scan", e)
                return@launch
            } finally {
                _autoWatching.value = false
            }
            autoJob = null
            connect(auto = true)
        }
    }

    fun connect() = connect(auto = false)

    private fun connect(auto: Boolean) {
        if (connectJob?.isActive == true || connection != null) return
        Log.i(TAG, if (auto) "connect: automatic" else "connect: requested")
        autoJob?.cancel()
        autoJob = null
        _autoWatching.value = false
        connectJob = viewModelScope.launch {
            try {
                val c = connector.connect { step -> _conn.value = ConnState.Connecting(step) }
                connection = c
                _conn.value = ConnState.Connected(
                    cameraLabel = c.ssid.removePrefix("YI_").replace('_', ' '),
                    firmware = c.firmware.body,
                    lens = c.lens,
                )
                watchSession(c)
                if (remoteWanted) startRemote()
                sessionJobs += viewModelScope.launch { runCatching { indexCard(c) } }
            } catch (e: Throwable) {
                if (e is CancellationException && e !is TimeoutCancellationException) {
                    _conn.value = ConnState.Idle
                    throw e
                }
                Log.w(TAG, "connect failed", e)
                _conn.value = ConnState.Failed(friendly(e), offerForget = e is BleException && hasSavedCamera)
                if (auto) autoRetryAt = SystemClock.uptimeMillis() + 30_000
            } finally {
                connectJob = null
                if (connection == null) updateAutoConnect()
            }
        }
    }

    fun permissionsDenied() {
        _conn.value = ConnState.Failed("M1 Revive needs Bluetooth and Nearby devices permission to reach the camera.")
    }

    fun bluetoothOff() {
        _conn.value = ConnState.Failed("Turn on Bluetooth to find the camera.")
    }

    fun cancelConnect() {
        autoHeld = true
        connectJob?.cancel()
        connectJob = null
        _conn.value = ConnState.Idle
        updateAutoConnect()
    }

    fun disconnect() {
        val c = connection ?: return
        autoHeld = true
        viewModelScope.launch {
            stopSequence()
            stopLiveView()
            c.http.stopRemote()
            teardown(ConnState.Idle)
        }
    }

    fun forgetCamera() {
        disconnect()
        connector.forget()
        _conn.value = ConnState.Idle
        updateAutoConnect()
    }

    private fun watchSession(c: CameraConnection) {
        sessionJobs += viewModelScope.launch {
            c.wifi.lost.first { it }
            teardown(ConnState.Failed("Lost the camera's Wi-Fi"))
        }
    }

    private fun teardown(next: ConnState) {
        sequenceJob?.cancel()
        _sequence.value = null
        stopLiveView()
        sessionJobs.forEach { it.cancel() }
        sessionJobs.clear()
        connection?.close()
        connection = null
        _frame.value = null
        _lastShot.value = null
        _gallery.value = Gallery()
        knownPaths.clear()
        cardIndexed = false
        thumbs.evictAll()
        _conn.value = next
        updateAutoConnect()
    }

    private fun friendly(e: Throwable): String = when (e) {
        is PairingDeniedException -> "Pairing was declined on the camera. Try again and press Accept."
        is TimeoutCancellationException -> when ((_conn.value as? ConnState.Connecting)?.step) {
            ConnectStep.SEARCHING -> "Couldn't find the camera. Is it switched on and close by?"
            ConnectStep.ACCEPT_ON_CAMERA -> "No answer from the camera. Press Accept when it asks."
            ConnectStep.JOINING_WIFI -> "Couldn't join the camera's Wi-Fi."
            else -> "The camera stopped answering. Switch it off and on, then try again."
        }
        is CameraError -> e.message ?: "The camera returned an error"
        else -> e.message ?: e.javaClass.simpleName
    }

    // ---------------- Live view & remote control ----------------

    fun setRemoteWanted(wanted: Boolean) {
        remoteWanted = wanted
        if (connection == null) return
        if (wanted) startRemote()
        else if (sequenceJob?.isActive != true) {
            viewModelScope.launch { stopLiveView(); connection?.http?.stopRemote() }
        }
    }

    /** 0 off, 1 exposure meter. */
    fun setScope(mode: Int) {
        prefs.scope.value = mode
        applyAssist()
    }

    fun setFalseColor(on: Boolean) {
        prefs.falseColor.value = on
        applyAssist()
    }

    /** Pushes the assist preferences to the running live view. */
    fun applyAssist() {
        live?.let {
            it.peaking = prefs.peaking.value
            it.zebra = prefs.zebra.value
            it.falseColor = prefs.falseColor.value
            it.peakColor = PEAK_COLORS[prefs.peakColor.value.coerceIn(PEAK_COLORS.indices)]
            it.computeHistogram = prefs.scope.value != 0
        }
    }

    // ---------------- Faces ----------------

    private val faceTracker = FaceTracker()

    /** Faces found in the live view while face detection is on. */
    val faces: StateFlow<List<FaceBox>> = faceTracker.faces

    private val _faceAf = MutableStateFlow(false)
    private val _smileShutter = MutableStateFlow(false)

    /** Keep the focus point on the biggest face. Not remembered between visits to the Remote tab. */
    val faceAf: StateFlow<Boolean> = _faceAf.asStateFlow()

    /** Take a photo by itself when everybody in view smiles. Not remembered, so it never surprises you. */
    val smileShutter: StateFlow<Boolean> = _smileShutter.asStateFlow()

    // ---------------- Subject tracking ----------------

    private val subjectTracker = SubjectTracker()

    /** The subject being followed, if any. Long-press the live view to pick one. */
    val track: StateFlow<TrackState?> = subjectTracker.state

    private var lastTrackAf = 0L
    private var lastTrackPoint: Pair<Float, Float>? = null

    fun startTracking(nx: Float, ny: Float) {
        lastTrackPoint = null
        subjectTracker.start(nx, ny)
        focusAt(nx, ny)
        _messages.tryEmit("Tracking. Tap the picture to stop")
    }

    fun stopTracking() {
        subjectTracker.stop()
    }

    private fun onTrack(s: TrackState?) {
        if (s == null) return
        if (s.lost) {
            _messages.tryEmit("Lost the subject")
            viewModelScope.launch { delay(1_200); subjectTracker.stop() }
            return
        }
        live?.let { it.meterX = s.x; it.meterY = s.y } // the focus meter follows the subject
        val now = SystemClock.uptimeMillis()
        val last = lastTrackPoint
        val moved = last == null || kotlin.math.hypot(s.x - last.first, s.y - last.second) > 0.05f
        if (moved && now - lastTrackAf > 1_200 && !_shooting.value && sequenceJob?.isActive != true) {
            lastTrackAf = now
            lastTrackPoint = s.x to s.y
            focusAt(s.x, s.y)
        }
    }

    // ---------------- Motion shutter ----------------

    private val motion = MotionDetector()
    private val _motionShutter = MutableStateFlow(false)

    /** Take a photo when something moves in view (a trail-camera mode). Not remembered between visits. */
    val motionShutter: StateFlow<Boolean> = _motionShutter.asStateFlow()
    private var lastMotionShot = 0L

    fun setMotionShutter(on: Boolean) {
        motion.reset()
        lastMotionShot = SystemClock.uptimeMillis()
        _motionShutter.value = on
    }

    private fun onMotionScore(score: Float) {
        val needed = when (prefs.motionLevel.value) { 0 -> 0.08f; 2 -> 0.02f; else -> 0.04f }
        val now = SystemClock.uptimeMillis()
        if (score >= needed && now - lastMotionShot > 5_000 && !_shooting.value && sequenceJob?.isActive != true) {
            lastMotionShot = now
            _messages.tryEmit("Motion!")
            shoot()
        }
    }

    private var lastFaceAf = 0L
    private var lastFaceAfPoint: Pair<Float, Float>? = null
    private var smileStreak = 0
    private var lastSmileShot = 0L

    fun setFaces(on: Boolean) {
        prefs.faces.value = on
        faceTracker.enabled = on
        if (!on) {
            _faceAf.value = false
            _smileShutter.value = false
        }
    }

    fun setFaceAf(on: Boolean) {
        if (on && !prefs.faces.value) setFaces(true)
        lastFaceAfPoint = null
        _faceAf.value = on
    }

    fun setSmileShutter(on: Boolean) {
        if (on && !prefs.faces.value) setFaces(true)
        smileStreak = 0
        lastSmileShot = SystemClock.uptimeMillis() // give a moment to get ready
        _smileShutter.value = on
    }

    private fun onFaces(found: List<FaceBox>) {
        if (found.isEmpty()) {
            smileStreak = 0
            return
        }
        val now = SystemClock.uptimeMillis()
        val idle = !_shooting.value && sequenceJob?.isActive != true
        if (_faceAf.value && idle) {
            val face = found.maxByOrNull { it.area }!!
            val last = lastFaceAfPoint
            val moved = last == null || kotlin.math.hypot(face.centerX - last.first, face.centerY - last.second) > 0.07f
            if (moved && now - lastFaceAf > 1_500) {
                lastFaceAf = now
                lastFaceAfPoint = face.centerX to face.centerY
                focusAt(face.centerX, face.centerY)
            }
        }
        if (_smileShutter.value) {
            val smiling = found.all { (it.smile ?: 0f) >= 0.8f && (it.eyesOpen ?: 1f) >= 0.5f }
            smileStreak = if (smiling) smileStreak + 1 else 0
            if (smileStreak >= 3 && now - lastSmileShot > 5_000 && idle) {
                smileStreak = 0
                lastSmileShot = now
                _messages.tryEmit("Smile!")
                shoot()
            }
        }
    }

    private fun startRemote() {
        val c = connection ?: return
        if (live != null || resettingOn === c) return
        val receiver = LiveViewReceiver(c.network)
        live = receiver
        applyAssist()
        faceTracker.enabled = prefs.faces.value
        receiver.onFrame = { bmp ->
            faceTracker.submit(bmp)
            subjectTracker.submit(bmp)
            if (_motionShutter.value) {
                val score = motion.score(bmp)
                if (score > 0f) viewModelScope.launch { onMotionScore(score) }
            }
        }
        receiver.start(viewModelScope)
        liveJobs += viewModelScope.launch { receiver.frame.collect { if (it != null) _frame.value = it } }
        liveJobs += viewModelScope.launch { faceTracker.faces.collect { onFaces(it) } }
        liveJobs += viewModelScope.launch { subjectTracker.state.collect { onTrack(it) } }
        liveJobs += viewModelScope.launch { receiver.status.collect { if (it.isNotEmpty()) _status.value = it } }
        liveJobs += viewModelScope.launch { receiver.linkBusy.collect { _linkBusy.value = it } }
        liveJobs += viewModelScope.launch {
            // Start remote control, and kick it again if frames stop (the camera can drop it).
            var lastKick = 0L
            var lastKeepAlive = 0L
            while (isActive && live === receiver) {
                val now = SystemClock.uptimeMillis()
                val stale = now - receiver.lastFrameAt > 4_000
                if (stale && now - lastKick > 4_000) {
                    lastKick = now
                    Log.i("M1KeepAlive", "watchdog restart (no frames for 4 s)")
                    runCatching { c.http.startRemote() }.onFailure { Log.w(TAG, "RCStartRemoteCtl failed", it) }
                } else when (keepAliveMode) {
                    // Experiment: does talking to the camera keep the stream at full rate?
                    1 -> if (now - lastKeepAlive >= 1_000) {
                        lastKeepAlive = now
                        runCatching { c.http.status() }
                    }
                    2 -> if (now - lastKeepAlive >= 3_000) {
                        lastKeepAlive = now
                        lastKick = now
                        runCatching { c.http.startRemote() }
                    }
                }
                delay(if (keepAliveMode == 1) 250 else 1_000)
            }
        }
    }

    private fun stopLiveView() {
        _faceAf.value = false
        _smileShutter.value = false
        _motionShutter.value = false
        subjectTracker.stop()
        faceTracker.enabled = false
        liveJobs.forEach { it.cancel() }
        liveJobs.clear()
        _linkBusy.value = false
        live?.stop()
        live = null
    }

    fun shoot() {
        val c = connection ?: return
        if (_shooting.value || sequenceJob?.isActive == true) return
        val timer = prefs.selfTimer.value
        if (timer > 0) {
            sequenceJob = viewModelScope.launch {
                try {
                    for (left in timer downTo 1) {
                        _sequence.value = Sequence.Timer(left)
                        delay(1_000)
                    }
                    _sequence.value = null
                    shootOnce(c, click = true)
                } catch (e: Throwable) {
                    if (e !is CancellationException) _messages.tryEmit("Shutter: ${friendly(e)}")
                } finally {
                    _sequence.value = null
                }
            }
            return
        }
        viewModelScope.launch {
            runCatching { shootOnce(c, click = true) }.onFailure { if (it !is CancellationException) _messages.tryEmit("Shutter: ${friendly(it)}") }
        }
    }

    /** Volume keys act as a shutter release while the Remote screen is showing. */
    fun onShutterKey(): Boolean {
        if (connection == null || !remoteWanted) return false
        if (sequenceJob?.isActive != true) shoot()
        return true
    }

    private suspend fun shootOnce(c: CameraConnection, click: Boolean = false) {
        _shooting.value = true
        try {
            c.http.shoot()
            if (click && prefs.shutterSound.value) shutterClick.play(android.media.MediaActionSound.SHUTTER_CLICK)
        } finally {
            _shooting.value = false
        }
        viewModelScope.launch { pickUpNewShots(c) }
    }

    private var afWarnedOn: CameraHttp? = null


    fun set(setting: CameraSetting, value: String) {
        val c = connection ?: return
        if (setting == CameraSetting.FOCUS) warnAboutLensRing(c.http, _status.value["FocusMode"], value)
        _status.update { it + (setting.statusKey to value) } // optimistic; next frame confirms
        viewModelScope.launch {
            runCatching { c.http.set(setting, value) }
                .onFailure { _messages.tryEmit("${setting.label}: ${friendly(it)}") }
        }
    }

    /**
     * After an autofocus run the lens ring stops working in MF until the camera is restarted (found by testing;
     * the original app behaves the same, and no command we know of undoes it). Say so rather than leave it a mystery.
     */
    private fun warnAboutLensRing(http: CameraHttp, from: String?, to: String) {
        if (to == "MF" && http.focusRuns > 0) {
            _ringFixOffer.value = true
        } else if (from == "MF" && to != "MF" && afWarnedOn !== http) {
            afWarnedOn = http
            _messages.tryEmit("Heads up: once autofocus runs, the lens ring stays dead in MF until the camera restarts")
        }
    }

    // ---------------- Lens ring unlock ----------------

    private val _ringFixOffer = MutableStateFlow(false)

    /** True when MF was chosen after autofocus: the lens ring is probably locked, so offer [unlockLensRing]. */
    val ringFixOffer: StateFlow<Boolean> = _ringFixOffer.asStateFlow()

    fun dismissRingFix() { _ringFixOffer.value = false }

    /** The connection a lens-ring unlock is running on; live view stays off meanwhile. */
    @Volatile private var resettingOn: CameraConnection? = null

    /**
     * Frees the lens ring by making the camera restart. The firmware has no restart command, but with remote control
     * stopped, the unknown command RCGetCameraCfg makes it hang, drop its Wi-Fi and come back a few seconds later,
     * which clears the lock (worked on 2 of 3 tries on 3.2-int; once it answered 404 instead). The app then
     * reconnects by itself in under a minute. Nothing is written to the camera.
     */
    fun unlockLensRing() {
        val c = connection ?: return
        _ringFixOffer.value = false
        if (resettingOn === c) return
        resettingOn = c
        viewModelScope.launch {
            try {
                _messages.tryEmit("Restarting the camera to free the lens ring. Back in under a minute")
                stopLiveView()
                runCatching { c.http.stopRemote() }
                for (attempt in 1..2) {
                    delay(if (attempt == 1) 1_000 else 2_000)
                    val reply = runCatching { c.http.command("command" to "RCGetCameraCfg", timeoutMs = 12_000) }
                    Log.i(TAG, "lens unlock attempt $attempt -> $reply")
                    // A failure (timeout or the link dropping) is the camera going down, as hoped.
                    if (reply.isFailure) break
                }
                // When it works the camera leaves the Wi-Fi network and the connection is replaced.
                delay(10_000)
                if (connection === c) {
                    _messages.tryEmit("The camera didn't restart. Switch it off and on to free the lens ring")
                }
            } finally {
                if (resettingOn === c) resettingOn = null
                if (connection === c && remoteWanted) startRemote()
            }
        }
    }

    // ---------------- Lens ring experiments (debug builds) ----------------

    /** Things to try on a camera whose lens ring has died after autofocus. See docs/PROTOCOL.md. */
    enum class LensFix(val label: String, val hint: String) {
        CANCEL("Cancel shooting", "RCCancelShooting"),
        CANCEL1("Cancel shooting (variant)", "RCCancelShooting1"),
        CFG("Restart test: RCGetCameraCfg", "Unknown command; once made the camera restart. Send from this screen"),
        MF_PF("Focus mode MF+PF", "A fourth focus mode found in the firmware"),
        KA_OFF("Live view keepalive: off", "Default"),
        KA_STATUS("Live view keepalive: status every 1 s", "GetCameraStatus while live view runs"),
        KA_RESTART("Live view keepalive: restart every 3 s", "RCStartRemoteCtl while live view runs"),
        APERTURE("Change aperture and back", "Makes the camera talk to the lens again"),
        DIAL("Change exposure mode and back", "P, then your mode again"),
        REMOTE("Stop remote control, wait 4 s, start", "A slower restart than leaving the app"),
        ALL("All of the above, in order", "2 seconds apart"),
    }

    fun tryLensFix(fix: LensFix) {
        val c = connection ?: return
        viewModelScope.launch {
            suspend fun run(f: LensFix) {
                val http = c.http
                when (f) {
                    LensFix.CANCEL -> http.command("command" to "RCCancelShooting")
                    LensFix.CANCEL1 -> http.command("command" to "RCCancelShooting1")
                    LensFix.CFG -> {
                        // As on the one try that worked: remote control off (this screen stops it), then the command.
                        runCatching { http.stopRemote() }
                        delay(1_000)
                        val t0 = SystemClock.uptimeMillis()
                        val reply = runCatching { http.command("command" to "RCGetCameraCfg", timeoutMs = 12_000) }
                        Log.i("M1Exp", "RCGetCameraCfg after ${SystemClock.uptimeMillis() - t0} ms -> $reply")
                    }
                    LensFix.KA_OFF -> { keepAliveMode = 0; keepAliveTag = 0 }
                    LensFix.KA_STATUS -> { keepAliveMode = 1; keepAliveTag = 1 }
                    LensFix.KA_RESTART -> { keepAliveMode = 2; keepAliveTag = 2 }
                    LensFix.MF_PF -> {
                        // Control first: plain MF is known to work, so a failure here means the state is wrong, not the mode.
                        val control = runCatching { http.command("command" to "RCFocusModeSet", "FocusMode" to "MF") }
                        Log.i("M1Exp", "control RCFocusModeSet MF -> $control")
                        delay(1_000)
                        val reply = http.command("command" to "RCFocusModeSet", "FocusMode" to "MF+PF")
                        Log.i("M1Exp", "RCFocusModeSet MF+PF -> $reply")
                        delay(1_500)
                        Log.i("M1Exp", "status after: FocusMode=${_status.value["FocusMode"]} FocusSupport=${_status.value["FocusSupport"]}")
                    }
                    LensFix.APERTURE -> {
                        val now = _status.value["Fnumber"] ?: "1.7"
                        val other = if (now == "2.0") "2.2" else "2.0"
                        http.command("command" to "RCFNSet", "Fnumber" to other)
                        delay(1_000)
                        http.command("command" to "RCFNSet", "Fnumber" to now)
                    }
                    LensFix.DIAL -> {
                        val now = _status.value["ExposureMode"] ?: "A"
                        http.command("command" to "RCSwitchDialMode", "DialMode" to if (now == "P") "A" else "P")
                        delay(1_000)
                        http.command("command" to "RCSwitchDialMode", "DialMode" to now)
                    }
                    LensFix.REMOTE -> {
                        http.command("command" to "RCStopRemoteCtl")
                        delay(4_000)
                        http.command("command" to "RCStartRemoteCtl")
                    }
                    LensFix.ALL -> {
                        for (g in LensFix.entries) {
                            if (g == LensFix.ALL || g == LensFix.MF_PF || g == LensFix.CFG || g.name.startsWith("KA_")) continue
                            run(g)
                            delay(2_000)
                        }
                    }
                }
            }
            try {
                _messages.tryEmit("Sending: ${fix.label}…")
                run(fix)
                _messages.tryEmit("Done: ${fix.label}. Try the ring")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _messages.tryEmit("${fix.label}: ${friendly(e)}")
            }
        }
    }

    fun hasLocationPermission(): Boolean = geotagger.hasPermission()

    /** Applies a scene's settings one after another (mode first). */
    fun applyScene(scene: Scene) {
        val c = connection ?: return
        viewModelScope.launch {
            var failed = 0
            for ((setting, value) in Scenes.applyOrder(scene)) {
                if (setting != CameraSetting.MODE && value !in setting.optionsFor(_status.value)) continue
                _status.update { it + (setting.statusKey to value) }
                runCatching { c.http.set(setting, value) }.onFailure { failed++ }
                delay(120)
            }
            _messages.tryEmit(if (failed == 0) "Scene: ${scene.name}" else "Scene ${scene.name}: $failed setting(s) not applied")
        }
    }

    /** Saves the camera's current settings under [name] (replacing a scene with the same name). */
    fun saveScene(name: String) {
        val clean = name.trim().take(24)
        if (clean.isEmpty()) return
        val scene = Scenes.fromStatus(clean, _status.value)
        _scenes.update { list -> list.filterNot { it.name.equals(clean, ignoreCase = true) } + scene }
        prefs.scenes.value = Scenes.toJson(_scenes.value)
        _messages.tryEmit("Saved scene $clean")
    }

    fun deleteScene(scene: Scene) {
        _scenes.update { list -> list.filterNot { it.name == scene.name } }
        prefs.scenes.value = Scenes.toJson(_scenes.value)
    }

    fun autoFocus() {
        val c = connection ?: return
        if (_status.value["FocusMode"] == "MF") {
            _messages.tryEmit("Autofocus is off in manual focus. Turn the lens ring, or switch Focus to S-AF")
            return
        }
        viewModelScope.launch {
            runCatching { c.http.autoFocus() }.onFailure { _messages.tryEmit("Focus: ${friendly(it)}") }
        }
    }

    /** [nx]/[ny] are 0..1 across the live picture. */
    private var mfJob: Job? = null

    /** One slow step of manual focus, [far] toward the horizon or else toward the camera. */
    fun manualFocusStep(far: Boolean) {
        val c = connection ?: return
        viewModelScope.launch {
            runCatching { c.http.adjustManualFocus(if (far) "FarS" else "NearS") }
                .onFailure { _messages.tryEmit("Focus: ${friendly(it)}") }
        }
    }

    /** Keeps moving the focus in big steps until [stopManualFocusHold]. */
    fun startManualFocusHold(far: Boolean) {
        val c = connection ?: return
        mfJob?.cancel()
        mfJob = viewModelScope.launch {
            val op = if (far) "FarF" else "NearF"
            while (isActive) {
                runCatching { c.http.adjustManualFocus(op) }.onFailure { delay(300) }
            }
        }
    }

    fun stopManualFocusHold() {
        mfJob?.cancel()
        mfJob = null
    }

    fun focusAt(nx: Float, ny: Float) {
        val c = connection ?: return
        // In manual focus the picture is focused by hand; a tap must not start an autofocus run.
        // It moves the focus meter to the tapped spot instead.
        if (_status.value["FocusMode"] == "MF") {
            live?.let { it.meterX = nx; it.meterY = ny }
            return
        }
        val aspect = _status.value["ImageAspect"]
        val x = if (aspect == "4:3" || aspect == "1:1" || aspect == null) 40 + nx * 640 else nx * 720
        val y = ny * 480
        viewModelScope.launch {
            runCatching { c.http.focusAt(x.toInt().coerceIn(0, 720), y.toInt().coerceIn(0, 480)) }
                .onFailure { _messages.tryEmit("Focus: ${friendly(it)}") }
        }
    }

    // ---------------- Time-lapse & bracketing ----------------

    fun startTimeLapse() {
        val c = connection ?: return
        if (sequenceJob?.isActive == true) return
        val interval = prefs.intervalSeconds.value.coerceAtLeast(2)
        val total = prefs.intervalCount.value
        sequenceJob = viewModelScope.launch {
            var done = 0
            try {
                while (isActive && (total == 0 || done < total)) {
                    val started = SystemClock.uptimeMillis()
                    _sequence.value = Sequence.TimeLapse(done, total, 0)
                    runCatching { shootOnce(c) }.onFailure {
                        if (it is CancellationException) throw it
                        _messages.tryEmit("Time-lapse shot ${done + 1}: ${friendly(it)}")
                    }
                    done++
                    if (total != 0 && done >= total) break
                    val nextAt = started + interval * 1000L
                    while (isActive) {
                        val left = nextAt - SystemClock.uptimeMillis()
                        if (left <= 0) break
                        _sequence.value = Sequence.TimeLapse(done, total, ((left + 999) / 1000).toInt())
                        delay(minOf(left, 250))
                    }
                }
                _messages.tryEmit("Time-lapse finished: $done shots")
            } finally {
                _sequence.value = null
            }
        }
    }

    fun startBracket() {
        val c = connection ?: return
        if (sequenceJob?.isActive == true) return
        val mode = _status.value["ExposureMode"]
        if (!CameraSetting.EV.editableIn(mode)) {
            _messages.tryEmit("Bracketing works in P, A or S mode")
            return
        }
        val evs = CameraSetting.EV.options
        val original = _status.value["EV"] ?: "0.0"
        val center = evs.indexOfFirst { sameEv(it, original) }.takeIf { it >= 0 } ?: evs.indexOf("0.0")
        val shots = prefs.bracketShots.value
        val step = prefs.bracketStepThirds.value
        val targets = (-(shots / 2)..(shots / 2)).map { k -> evs[(center + k * step).coerceIn(0, evs.lastIndex)] }
        sequenceJob = viewModelScope.launch {
            try {
                targets.forEachIndexed { i, ev ->
                    _sequence.value = Sequence.Bracket(i, targets.size, ev)
                    c.http.set(CameraSetting.EV, ev)
                    awaitCameraEv(ev)
                    shootOnce(c)
                    delay(400)
                }
                _messages.tryEmit("Bracket done: ${targets.size} shots")
            } catch (e: Throwable) {
                if (e !is CancellationException) _messages.tryEmit("Bracket: ${friendly(e)}")
            } finally {
                _sequence.value = null
                runCatching { c.http.set(CameraSetting.EV, original) }
            }
        }
    }

    fun stopSequence() {
        sequenceJob?.cancel()
        sequenceJob = null
    }

    /** Waits until a live-view frame confirms the camera applied the EV (not our optimistic copy). */
    private suspend fun awaitCameraEv(ev: String) {
        val receiver = live
        if (receiver == null) {
            delay(1_000)
            return
        }
        withTimeoutOrNull(3_000) { receiver.status.first { sameEv(it["EV"], ev) } }
    }

    private fun sameEv(a: String?, b: String?): Boolean {
        val x = a?.toFloatOrNull() ?: return false
        val y = b?.toFloatOrNull() ?: return false
        return abs(x - y) < 0.05f
    }

    // ---------------- Card index & new shots ----------------

    /** Reads the whole card once per connection; also feeds the Photos tab. */
    private suspend fun indexCard(c: CameraConnection): List<CameraFile> = cardLock.withLock {
        val all = fileAccess(c) {
            val out = mutableListOf<CameraFile>()
            val page = 100
            var start = 1
            while (true) {
                val batch = c.http.listFiles(start, start + page - 1)
                out += batch
                if (batch.size < page || out.size > 20_000) break
                start += page
            }
            out
        }
        Log.i(TAG, "card: ${all.size} files, first=${all.firstOrNull()?.name} last=${all.lastOrNull()?.name}")
        knownPaths.clear()
        knownPaths += all.map { it.path }
        cardIndexed = true
        val files = all.distinctBy { it.path }.sortedByDescending { it.epochSeconds }
        val saved = withContext(Dispatchers.IO) { savedNames() }
        _gallery.update { it.copy(files = files, loaded = true, saved = saved) }
        files
    }

    /** After a shot: find the new file(s) cheaply, show a thumbnail and auto-save if enabled. */
    private suspend fun pickUpNewShots(c: CameraConnection) {
        if (!cardIndexed) {
            runCatching { indexCard(c) }
            return // the new shot is now part of the index; nothing to diff against
        }
        var fresh: List<CameraFile> = emptyList()
        for (attempt in 0 until 4) {
            delay(if (attempt == 0) 800 else 1_200) // the camera needs a moment to write the file
            fresh = runCatching {
                cardLock.withLock {
                    val count = knownPaths.size
                    // Check both ends of the list: on firmware 3.2 the newest files come first, but
                    // guessing the order from dates proved unreliable, and two small requests are cheap.
                    val candidates = fileAccess(c) { c.http.listFiles(1, 6) + c.http.listFiles(count + 1, count + 6) }
                    candidates.filter { it.path !in knownPaths }.distinctBy { it.path }.also { new ->
                        knownPaths += new.map { it.path }
                    }
                }
            }.getOrElse { emptyList() }
            if (fresh.isNotEmpty()) break
        }
        if (fresh.isEmpty()) return
        Log.i(TAG, "new shots: ${fresh.map { it.name }}")
        _gallery.update { g -> if (g.loaded) g.copy(files = (fresh + g.files).distinctBy { it.path }) else g }

        // Show the JPG of the newest shot (or the DNG if shooting RAW only).
        val newest = fresh.filterNot { it.isRaw }.maxByOrNull { it.epochSeconds } ?: fresh.maxBy { it.epochSeconds }
        _lastShot.value = newest to null
        _lastShot.value = newest to thumbnail(newest)

        if (prefs.autoSave.value) {
            val keep = fresh.filter { f -> !f.isRaw || fresh.none { it.rawSibling == f.path } }
            save(keep, includeRaw = false, quiet = true)
        }
    }

    /**
     * Some firmware may refuse file commands while remote control is active. If a file command
     * fails during live view, stop remote control, retry, and let the live-view watchdog restart it.
     */
    private suspend fun <T> fileAccess(c: CameraConnection, block: suspend () -> T): T =
        try {
            block()
        } catch (e: IOException) {
            if (live == null) throw e
            Log.i(TAG, "file command failed during remote control, retrying without it: $e")
            c.http.stopRemote()
            delay(300)
            block()
        }

    // ---------------- Photos ----------------

    fun loadFiles(force: Boolean = false) {
        val c = connection ?: return
        if (_gallery.value.loading) return
        if (!force && _gallery.value.loaded) return
        _gallery.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            try {
                indexCard(c)
                _gallery.update { it.copy(loading = false) }
            } catch (e: Throwable) {
                _gallery.update { it.copy(loading = false, error = friendly(e)) }
            }
        }
    }

    suspend fun thumbnail(file: CameraFile): Bitmap? {
        thumbs.get(file.path)?.let { return it }
        val c = connection ?: return null
        return thumbGate.withPermit {
            thumbs.get(file.path) ?: runCatching {
                val bytes = c.http.fileBytes(file, CameraHttp.Size.THUMB)
                withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }
            }.getOrNull()?.also { thumbs.put(file.path, it) }
        }
    }

    suspend fun preview(file: CameraFile): Bitmap? {
        val c = connection ?: return null
        return runCatching {
            val bytes = c.http.fileBytes(file, CameraHttp.Size.PREVIEW)
            withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }
        }.getOrNull() ?: thumbnail(file)
    }

    suspend fun info(file: CameraFile): Map<String, String> =
        connection?.http?.let { runCatching { it.fileInfo(file.path) }.getOrNull() } ?: emptyMap()

    fun save(files: List<CameraFile>, includeRaw: Boolean, quiet: Boolean = false) {
        val c = connection ?: return
        if (files.isEmpty()) return
        saveJob = viewModelScope.launch {
            saveLock.withLock {
                val jobs = files.flatMap { f ->
                    listOfNotNull(f.path to f, if (includeRaw) f.rawSibling?.let { it to f } else null)
                }.filter { (path, _) -> path.substringAfterLast('/') !in _gallery.value.saved }
                if (jobs.isEmpty()) {
                    if (!quiet) _messages.tryEmit("Already on your phone")
                    return@withLock
                }
                cancelSave = false
                var done = 0
                var failed = 0
                var bytesTotal = 0L
                val started = SystemClock.uptimeMillis()
                try {
                    for ((path, file) in jobs) {
                        val name = path.substringAfterLast('/')
                        val before = bytesTotal
                        val progress = { bytes: Long ->
                            val secs = (SystemClock.uptimeMillis() - started) / 1000f
                            val speed = if (secs > 0.5f) (before + bytes) / secs / 1_000_000f else 0f
                            _gallery.update { it.copy(saving = SaveProgress(done, jobs.size, name, speed)) }
                        }
                        progress(0)
                        try {
                            val size = withContext(Dispatchers.IO) { saveOne(c, file, path, name, progress) }.second
                            bytesTotal += size
                            _gallery.update { it.copy(saved = it.saved + name) }
                        } catch (e: java.util.concurrent.CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            Log.w(TAG, "save $path failed", e)
                            failed++
                        }
                        done++
                    }
                } catch (e: java.util.concurrent.CancellationException) {
                    _messages.tryEmit("Stopped. Saved $done of ${jobs.size}")
                    return@withLock
                } finally {
                    _gallery.update { it.copy(saving = null) }
                }
                when {
                    failed > 0 -> _messages.tryEmit("Saved ${done - failed} of $done (some files failed)")
                    quiet -> _messages.tryEmit("Saved ${jobs.joinToString { it.first.substringAfterLast('/') }} to phone")
                    else -> _messages.tryEmit("Saved ${jobs.size} to DCIM/M1 Revive")
                }
            }
        }
    }

    fun cancelSave() {
        cancelSave = true
    }

    /** Saves the file if needed and returns its MediaStore URI. */
    suspend fun savedUri(file: CameraFile): Uri? {
        withContext(Dispatchers.IO) { photos.find(file.name) }?.let { return it }
        val c = connection ?: return null
        return runCatching {
            saveLock.withLock { withContext(Dispatchers.IO) { saveOne(c, file, file.path, file.name) { } }.first }
                .also { _gallery.update { it.copy(saved = it.saved + file.name) } }
        }.onFailure { _messages.tryEmit("Couldn't fetch ${file.name}: ${friendly(it)}") }.getOrNull()
    }

    /** Streams one original from the camera into the album. Returns its URI and size in bytes. */
    private suspend fun saveOne(
        c: CameraConnection, file: CameraFile, path: String, name: String, onBytes: (Long) -> Unit,
    ): Pair<Uri, Long> {
        val isRaw = name.endsWith(".DNG", ignoreCase = true)
        var size = 0L
        val taken = file.epochSeconds.takeIf { it > 0 }?.let { PhotoStore.cameraToUtcMillis(it) }
        val uri = c.http.download(
            "command" to "GetFile", "path" to path, "date" to file.date,
            "resulotion" to CameraHttp.Size.ORIGINAL.wire,
        ) { input, _ ->
            photos.saveToAlbum(name, if (isRaw) "image/x-adobe-dng" else "image/jpeg", taken) { out ->
                PhotoStore.copy(input, out, onBytes = { size = it; onBytes(it) }, isCancelled = { cancelSave })
            }
        }
        if (!isRaw && prefs.geotag.value) {
            geotagger.fix()?.let { fix -> photos.openReadWrite(uri) { fd -> geotagger.writeTo(fd, fix) } }
        }
        return uri to size
    }

    private fun savedNames(): Set<String> = photos.savedNames()

    // ---------------- Creating: HDR, star trails, smooth, video ----------------

    /**
     * Makes something new out of the chosen photos (JPGs, in the order they were taken) and saves it to
     * the phone. Photos are fetched one at a time, so even a long run uses little memory.
     */
    fun create(files: List<CameraFile>, kind: CreateKind, fps: Int = 12) {
        val c = connection ?: return
        val sources = files.filter { !it.isRaw }.sortedWith(compareBy({ it.epochSeconds }, { it.name }))
        if (sources.size < kind.minPhotos) {
            _messages.tryEmit("${kind.title}: pick at least ${kind.minPhotos} JPG photos")
            return
        }
        if (sources.size > kind.maxPhotos) {
            _messages.tryEmit("${kind.title}: up to ${kind.maxPhotos} photos at a time")
            return
        }
        viewModelScope.launch {
            val tmp = java.io.File(getApplication<Application>().cacheDir, "create.mp4")
            try {
                val full = kind == CreateKind.HDR || (kind != CreateKind.VIDEO && sources.size <= 8)
                val size = if (full) CameraHttp.Size.ORIGINAL else CameraHttp.Size.PREVIEW
                val edge = when (kind) { CreateKind.VIDEO -> 1280; CreateKind.HDR -> 1600; else -> 2560 }
                val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date())

                suspend fun fetch(i: Int): Bitmap {
                    _busy.value = "Getting photo ${i + 1} of ${sources.size}…"
                    val bytes = c.http.fileBytes(sources[i], size)
                    return withContext(Dispatchers.Default) { PhotoStore.decodeScaled(bytes, edge) } ?: error("Can't read ${sources[i].name}")
                }

                val uri: Uri
                val mime: String
                when (kind) {
                    CreateKind.VIDEO -> {
                        var writer: Creator.VideoWriter? = null
                        try {
                            for (i in sources.indices) {
                                val bmp = fetch(i)
                                if (writer == null) {
                                    val scale = minOf(1f, 1280f / maxOf(bmp.width, bmp.height))
                                    writer = Creator.VideoWriter(tmp, (bmp.width * scale).toInt() / 2 * 2, (bmp.height * scale).toInt() / 2 * 2, fps)
                                }
                                _busy.value = "Adding frame ${i + 1} of ${sources.size}…"
                                withContext(Dispatchers.Default) { writer.add(bmp) }
                                bmp.recycle()
                            }
                        } finally {
                            _busy.value = "Finishing the video…"
                            withContext(Dispatchers.Default) { writer?.finish() }
                        }
                        uri = withContext(Dispatchers.IO) { photos.saveVideo("M1R_timelapse_$stamp.mp4", tmp) }
                        mime = "video/mp4"
                    }
                    CreateKind.HDR -> {
                        val frames = sources.indices.map { fetch(it) }
                        _busy.value = "Merging ${frames.size} exposures…"
                        val merged = withContext(Dispatchers.Default) { Creator.hdr(frames) { done, total -> _busy.value = "Merging exposure ${done + 1} of $total…" } }
                        uri = withContext(Dispatchers.IO) { saveCreated("M1R_HDR_$stamp.jpg", merged) }
                        mime = "image/jpeg"
                    }
                    else -> {
                        val stack = Creator.Stack(kind)
                        for (i in sources.indices) {
                            val bmp = fetch(i)
                            _busy.value = "Stacking photo ${i + 1} of ${sources.size}…"
                            withContext(Dispatchers.Default) { stack.add(bmp) }
                            bmp.recycle()
                        }
                        val merged = withContext(Dispatchers.Default) { stack.result() }
                        val tag = if (kind == CreateKind.TRAILS) "trails" else "smooth"
                        uri = withContext(Dispatchers.IO) { saveCreated("M1R_${tag}_$stamp.jpg", merged) }
                        mime = "image/jpeg"
                    }
                }
                _messages.tryEmit("Saved ${kind.title.lowercase()}")
                _intents.tryEmit(
                    android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(uri, mime)
                        .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.w(TAG, "create ${kind.name} failed", e)
                _messages.tryEmit("${kind.title}: ${friendly(e)}")
            } finally {
                tmp.delete()
                _busy.value = null
            }
        }
    }

    private fun saveCreated(name: String, bitmap: Bitmap): Uri =
        photos.saveToAlbum(name, "image/jpeg", System.currentTimeMillis(), PhotoStore.CREATED_ALBUM) { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 93, out)
        }

    // ---------------- Sharing & editing ----------------

    /**
     * Shares photos with any app. [quick] sends 2048 px copies (fast for Viber, Messenger, WhatsApp,
     * and without camera metadata); otherwise the originals are saved to the album and shared.
     */
    fun share(files: List<CameraFile>, quick: Boolean) {
        val c = connection ?: return
        val shareable = files // RAW-only files always go as originals; phones can't resize DNG
        if (shareable.isEmpty()) return
        viewModelScope.launch {
            _busy.value = "Preparing ${shareable.size} photo(s)…"
            try {
                val uris = mutableListOf<Uri>()
                withContext(Dispatchers.IO) { photos.clearShareCache() }
                shareable.forEachIndexed { i, f ->
                    _busy.value = "Preparing ${i + 1} of ${shareable.size}…"
                    val uri = if (quick && !f.isRaw) {
                        val bytes = downloadOriginal(c, f, "Photo ${i + 1} of ${shareable.size}:")
                        withContext(Dispatchers.Default) {
                            val bmp = PhotoStore.decodeScaled(bytes, QUICK_SHARE_EDGE) ?: error("Can't decode ${f.name}")
                            photos.shareFile(f.name.substringBeforeLast('.') + "_share.jpg") { out ->
                                bmp.compress(Bitmap.CompressFormat.JPEG, 88, out)
                            }.also { bmp.recycle() }
                        }
                    } else {
                        savedUri(f) ?: return@launch
                    }
                    uris += uri
                }
                val mime = if (shareable.all { it.isRaw }) "image/x-adobe-dng" else if (shareable.any { it.isRaw }) "image/*" else "image/jpeg"
                _intents.tryEmit(photos.shareIntent(uris, mime))
            } catch (e: Throwable) {
                if (e !is CancellationException) _messages.tryEmit("Share: ${friendly(e)}")
            } finally {
                _busy.value = null
            }
        }
    }

    /** Loads a photo for editing, sized for social media and messaging. */
    /** Downloads a full-size file into memory, showing percentage in [busy]. */
    private suspend fun downloadOriginal(c: CameraConnection, file: CameraFile, label: String): ByteArray {
        val started = SystemClock.uptimeMillis()
        val bytes = c.http.download(
            "command" to "GetFile", "path" to file.path, "date" to file.date,
            "resulotion" to CameraHttp.Size.ORIGINAL.wire,
        ) { input, length ->
            val out = java.io.ByteArrayOutputStream(if (length > 0) length.toInt() else 8 shl 20)
            var lastPct = -1
            PhotoStore.copy(input, out, onBytes = { n ->
                val pct = if (length > 0) (n * 100 / length).toInt() else -1
                if (pct != lastPct) {
                    lastPct = pct
                    _busy.value = if (pct >= 0) "$label $pct%" else "$label ${n / 1_000_000} MB"
                }
            }, isCancelled = { false })
            out.toByteArray()
        }
        val ms = SystemClock.uptimeMillis() - started
        Log.i(TAG, "original ${file.name}: ${bytes.size / 1024} KB in $ms ms (${bytes.size / 1000f / ms.coerceAtLeast(1)} MB/s)")
        return bytes
    }

    /**
     * Renders the edit from the full-size photo (fetched now, scaled to [EDIT_EDGE]) and saves or
     * shares it. The editor itself works on the quick preview, so it opens instantly.
     */
    fun exportEdit(file: CameraFile, edit: PhotoEdit, andShare: Boolean) {
        val c = connection ?: return
        viewModelScope.launch {
            _busy.value = "Downloading full photo…"
            try {
                val bytes = downloadOriginal(c, file, "Downloading full photo")
                _busy.value = if (andShare) "Preparing…" else "Saving…"
                val name = file.name.substringBeforeLast('.') + "_edit_" + (System.currentTimeMillis() / 1000 % 100000) + ".jpg"
                val out = withContext(Dispatchers.Default) {
                    val src = PhotoStore.decodeScaled(bytes, EDIT_EDGE) ?: error("Can't decode ${file.name}")
                    edit.render(src).also { if (it !== src) src.recycle() }
                }
                val uri = withContext(Dispatchers.IO) {
                    photos.saveToAlbum(name, "image/jpeg", System.currentTimeMillis(), PhotoStore.EDITED_ALBUM) {
                        out.compress(Bitmap.CompressFormat.JPEG, 92, it)
                    }
                }
                out.recycle()
                if (andShare) _intents.tryEmit(photos.shareIntent(listOf(uri), "image/jpeg"))
                else _messages.tryEmit("Saved to DCIM/M1 Revive/Edited")
            } catch (e: Throwable) {
                if (e !is CancellationException) _messages.tryEmit("Edit: ${friendly(e)}")
            } finally {
                _busy.value = null
            }
        }
    }

    fun delete(files: List<CameraFile>) {
        val c = connection ?: return
        viewModelScope.launch {
            val paths = files.flatMap { listOfNotNull(it.path, it.rawSibling) }
            runCatching { fileAccess(c) { c.http.delete(paths) } }
                .onSuccess {
                    files.forEach { thumbs.remove(it.path) }
                    cardLock.withLock { knownPaths -= paths.toSet() }
                    _gallery.update { g -> g.copy(files = g.files.filterNot { it in files }) }
                    _messages.tryEmit("Deleted ${files.size} from the camera")
                }
                .onFailure { _messages.tryEmit("Delete: ${friendly(it)}") }
        }
    }

    override fun onCleared() {
        faceTracker.close()
        teardown(ConnState.Idle)
    }

    companion object {
        /** Peaking colours, in the order the Assist sheet offers them. */
        val PEAK_COLORS = intArrayOf(0xFF39FF14.toInt(), 0xFFFF3B30.toInt(), 0xFFFFE000.toInt(), 0xFF00E5FF.toInt())
        const val QUICK_SHARE_EDGE = 2048
        const val EDIT_EDGE = 2560
    }
}
