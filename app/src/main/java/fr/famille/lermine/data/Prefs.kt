package fr.famille.lermine.data

import android.content.Context
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Listening positions per child. [PositionStore] calls use the active child; values are stored
 * as "ms:savedAt" under "profileId<TAB>episodeId".
 */
class PrefsPositionStore(context: Context, private val activeProfile: () -> String) : PositionStore, ProfilePositions {
    private val prefs = context.getSharedPreferences("profile_positions", Context.MODE_PRIVATE)
    /** Positions saved before profiles existed; read as the active child's. */
    private val legacy = context.getSharedPreferences("positions", Context.MODE_PRIVATE)

    /** Called when the active child's position changes (for the family sync). */
    @Volatile var onChange: (() -> Unit)? = null

    private fun key(profileId: String, id: String) = profileId + "\t" + id

    private fun read(k: String): Position? {
        val v = prefs.getString(k, null) ?: return null
        val ms = v.substringBefore(':').toLongOrNull() ?: return null
        return Position(ms, v.substringAfter(':', "0").toLongOrNull() ?: 0)
    }

    override fun get(id: String): Long = read(key(activeProfile(), id))?.ms ?: legacy.getLong(id, 0L)

    override fun set(id: String, ms: Long) {
        prefs.edit().putString(key(activeProfile(), id), "$ms:${System.currentTimeMillis()}").apply()
        onChange?.invoke()
    }

    override fun clear(id: String) = clear(activeProfile(), id)

    override fun all(profileId: String): Map<String, Position> {
        val prefix = profileId + "\t"
        return prefs.all.keys.filter { it.startsWith(prefix) }
            .mapNotNull { k -> read(k)?.let { k.removePrefix(prefix) to it } }
            .toMap()
    }

    override fun put(profileId: String, id: String, position: Position) {
        val k = key(profileId, id)
        val current = read(k)
        if (current == null || position.at > current.at) prefs.edit().putString(k, "${position.ms}:${position.at}").apply()
    }

    override fun clear(profileId: String, id: String) {
        prefs.edit().remove(key(profileId, id)).apply()
        legacy.edit().remove(id).apply()
    }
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
