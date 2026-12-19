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

    val grid = bool("grid", false)
    val histogram = bool("histogram", false)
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
