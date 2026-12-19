package app.m1revive

import app.m1revive.camera.CameraSetting
import org.json.JSONArray
import org.json.JSONObject

/** A named bundle of camera settings that can be applied in one tap. Keys are [CameraSetting] names. */
data class Scene(val name: String, val settings: Map<CameraSetting, String>, val builtIn: Boolean = false) {
    /** Short summary for the list, e.g. "A · f/1.7 · ISO Auto". */
    fun summary(): String = listOfNotNull(
        settings[CameraSetting.MODE]?.let { CameraSetting.MODE.short(it) },
        settings[CameraSetting.SHUTTER]?.let { CameraSetting.SHUTTER.pretty(it) },
        settings[CameraSetting.APERTURE]?.let { CameraSetting.APERTURE.pretty(it) },
        settings[CameraSetting.ISO]?.let { "ISO $it" },
        settings[CameraSetting.COLOR]?.takeIf { it != "Standard" }?.let { CameraSetting.COLOR.pretty(it) },
    ).joinToString(" · ")
}

object Scenes {
    val builtIn: List<Scene> = listOf(
        scene("Auto", CameraSetting.MODE to "Auto"),
        scene(
            "Portrait", CameraSetting.MODE to "A", CameraSetting.APERTURE to "1.7", CameraSetting.ISO to "Auto",
            CameraSetting.COLOR to "Portrait", CameraSetting.FOCUS to "S-AF", CameraSetting.EV to "0.0",
        ),
        scene(
            "Landscape", CameraSetting.MODE to "A", CameraSetting.APERTURE to "8.0", CameraSetting.ISO to "100",
            CameraSetting.COLOR to "Vivid", CameraSetting.FOCUS to "S-AF", CameraSetting.EV to "0.0",
        ),
        scene(
            "Street", CameraSetting.MODE to "S", CameraSetting.SHUTTER to "1/500s", CameraSetting.ISO to "Auto",
            CameraSetting.FOCUS to "C-AF", CameraSetting.COLOR to "Standard",
        ),
        scene(
            "Low light", CameraSetting.MODE to "M", CameraSetting.SHUTTER to "1/30s", CameraSetting.APERTURE to "1.7",
            CameraSetting.ISO to "3200", CameraSetting.FOCUS to "S-AF",
        ),
        scene("Black & white", CameraSetting.COLOR to "NaturalBW"),
    )

    private fun scene(name: String, vararg s: Pair<CameraSetting, String>) = Scene(name, s.toMap(), builtIn = true)

    /** The settings a scene remembers when you save the camera's current state. */
    val saved = listOf(
        CameraSetting.MODE, CameraSetting.SHUTTER, CameraSetting.APERTURE, CameraSetting.ISO, CameraSetting.EV,
        CameraSetting.WB, CameraSetting.FOCUS, CameraSetting.METERING, CameraSetting.FORMAT, CameraSetting.SIZE,
        CameraSetting.ASPECT, CameraSetting.COLOR,
    )

    fun fromStatus(name: String, status: Map<String, String>): Scene {
        val mode = status[CameraSetting.MODE.statusKey]
        val values = saved.mapNotNull { s ->
            val v = status[s.statusKey]?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            // Leave out values the camera ignores in the current mode (e.g. shutter in A mode).
            if (s != CameraSetting.MODE && !s.editableIn(mode)) return@mapNotNull null
            s to v
        }.toMap()
        return Scene(name.trim(), values)
    }

    fun parse(json: String): List<Scene> = runCatching {
        val arr = JSONArray(json)
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.getJSONObject(i)
            val values = o.getJSONObject("s")
            val map = values.keys().asSequence().mapNotNull { k ->
                runCatching { CameraSetting.valueOf(k) }.getOrNull()?.let { it to values.getString(k) }
            }.toMap()
            if (map.isEmpty()) null else Scene(o.getString("n"), map)
        }
    }.getOrDefault(emptyList())

    fun toJson(scenes: List<Scene>): String = JSONArray().apply {
        scenes.forEach { sc ->
            put(JSONObject().put("n", sc.name).put("s", JSONObject().apply { sc.settings.forEach { (k, v) -> put(k.name, v) } }))
        }
    }.toString()

    /** Settings in the order they must be sent: the mode first, since it decides what else is allowed. */
    fun applyOrder(scene: Scene): List<Pair<CameraSetting, String>> {
        val mode = scene.settings[CameraSetting.MODE]
        return CameraSetting.entries.mapNotNull { s -> scene.settings[s]?.let { s to it } }
            .filter { (s, _) -> s == CameraSetting.MODE || mode == null || s.editableIn(mode) }
            .sortedBy { (s, _) -> if (s == CameraSetting.MODE) 0 else 1 }
    }
}
