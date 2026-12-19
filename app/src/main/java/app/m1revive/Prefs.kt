package app.m1revive

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Small persisted user preferences, exposed as StateFlows for Compose. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("prefs", Context.MODE_PRIVATE)

    inner class Pref<T>(private val key: String, default: T, private val read: (String, T) -> T, private val write: (String, T) -> Unit) {
        private val state = MutableStateFlow(read(key, default))
        val flow: StateFlow<T> = state.asStateFlow()
        var value: T
            get() = state.value
            set(v) {
                state.value = v
                write(key, v)
            }
    }

    private fun bool(key: String, default: Boolean) =
        Pref(key, default, { k, d -> sp.getBoolean(k, d) }, { k, v -> sp.edit().putBoolean(k, v).apply() })

    private fun int(key: String, default: Int) =
        Pref(key, default, { k, d -> sp.getInt(k, d) }, { k, v -> sp.edit().putInt(k, v).apply() })

    private fun str(key: String, default: String) =
        Pref(key, default, { k, d -> sp.getString(k, d) ?: d }, { k, v -> sp.edit().putString(k, v).apply() })

    /** Index into [GridStyle]; the older on/off switch becomes "thirds". */
    val gridStyle = int("grid_style", if (sp.getBoolean("grid", false)) 1 else 0)
    /** 0 off, 1 histogram, 2 waveform. The older histogram switch becomes "histogram". */
    val scope = int("scope", if (sp.getBoolean("histogram", false)) 1 else 0)
    val falseColor = bool("false_color", false)
    val faces = bool("faces", false)

    /** How easily movement fires the motion shutter: 0 low, 1 medium, 2 high. */
    val motionLevel = int("motion_level", 1)

    /** Live-view assists. */
    val peaking = bool("peaking", false)
    val zebra = bool("zebra", false)
    val peakColor = int("peak_color", 0)

    /** The system shutter click when a remote shot is taken. */
    val shutterSound = bool("shutter_sound", true)

    /** Write the phone's location into photos saved to the phone (the camera has no GPS). */
    val geotag = bool("geotag", false)

    /** Keep the screen on while the Remote screen is open. */
    val keepAwake = bool("keep_awake", true)

    /** Set once the user has swiped an exposure tile, so the hint stops showing. */
    val swipeHintSeen = bool("swipe_hint_seen", false)

    /** The user's own scenes, as JSON (see [Scenes]). */
    val scenes = str("scenes", "[]")
    val autoSave = bool("auto_save", false)

    /** Connect on its own when the paired camera is switched on near the phone. */
    val autoConnect = bool("auto_connect", true)

    /** Seconds between time-lapse shots. */
    val intervalSeconds = int("interval_s", 5)

    /** Number of time-lapse shots; 0 means until stopped. */
    val intervalCount = int("interval_n", 30)

    val bracketShots = int("bracket_n", 3)

    /** Self-timer delay in seconds; 0 = off. */
    val selfTimer = int("self_timer", 0)

    /** Bracket step in thirds of a stop (1 = 0.3 EV, 3 = 1 EV). */
    val bracketStepThirds = int("bracket_step", 3)
}
