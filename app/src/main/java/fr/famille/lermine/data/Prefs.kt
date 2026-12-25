package fr.famille.lermine.data

import android.content.Context
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

class PrefsPositionStore(context: Context) : PositionStore {
    private val prefs = context.getSharedPreferences("positions", Context.MODE_PRIVATE)
    override fun get(id: String): Long = prefs.getLong(id, 0L)
    override fun set(id: String, ms: Long) = prefs.edit().putLong(id, ms).apply()
    override fun clear(id: String) = prefs.edit().remove(id).apply()
}

object PinHasher {
    fun newSalt(): String = Base64.getEncoder().encodeToString(ByteArray(16).also { SecureRandom().nextBytes(it) })

    fun hash(pin: String, salt: String): String {
        var bytes = (salt + pin).toByteArray()
        val digest = MessageDigest.getInstance("SHA-256")
        repeat(10_000) { bytes = digest.digest(bytes) }
        return Base64.getEncoder().encodeToString(bytes)
    }
}

class PinStore(context: Context) {
    private val prefs = context.getSharedPreferences("parent", Context.MODE_PRIVATE)

    fun hasPin(): Boolean = prefs.contains("hash")

    fun setPin(pin: String) {
        val salt = PinHasher.newSalt()
        prefs.edit().putString("salt", salt).putString("hash", PinHasher.hash(pin, salt))
            .putInt("failures", 0).apply()
    }

    fun check(pin: String): Boolean {
        val salt = prefs.getString("salt", null) ?: return false
        val ok = PinHasher.hash(pin, salt) == prefs.getString("hash", null)
        if (ok) {
            prefs.edit().putInt("failures", 0).apply()
        } else {
            val failures = prefs.getInt("failures", 0) + 1
            val edit = prefs.edit().putInt("failures", failures)
            if (failures % 5 == 0) edit.putLong("lockedUntil", System.currentTimeMillis() + 30_000)
            edit.apply()
        }
        return ok
    }

    /** Milliseconds left before another attempt is allowed (after 5 wrong codes). */
    fun lockRemainingMs(): Long = (prefs.getLong("lockedUntil", 0) - System.currentTimeMillis()).coerceAtLeast(0)
}
