package app.m1revive.camera

import android.content.Context

/** The camera remembers exactly one phone; this is our half of that pairing. */
data class Pairing(val address: String, val name: String?, val key: String, val token: String)

class PairingStore(context: Context) {
    private val prefs = context.getSharedPreferences("pairing", Context.MODE_PRIVATE)

    fun load(): Pairing? {
        val address = prefs.getString("address", null) ?: return null
        val key = prefs.getString("key", null) ?: return null
        val token = prefs.getString("token", null) ?: return null
        return Pairing(address, prefs.getString("name", null), key, token)
    }

    fun save(p: Pairing) {
        prefs.edit()
            .putString("address", p.address)
            .putString("name", p.name)
            .putString("key", p.key)
            .putString("token", p.token)
            .apply()
    }

    fun clear() = prefs.edit().clear().apply()
}
