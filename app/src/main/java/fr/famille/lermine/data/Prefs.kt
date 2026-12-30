package fr.famille.lermine.data

import android.content.Context
import java.security.MessageDigest
import java.security.SecureRandom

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

    /** Bumped on every change, so screens can refresh (positions also arrive from other phones). */
    val revision = kotlinx.coroutines.flow.MutableStateFlow(0L)

    private fun key(profileId: String, id: String) = profileId + "\t" + id

    private fun read(k: String): Position? {
        val v = prefs.getString(k, null) ?: return null
        val parts = v.split(':')
        val ms = parts[0].toLongOrNull() ?: return null
        return Position(ms, parts.getOrNull(1)?.toLongOrNull() ?: 0, parts.getOrNull(2) == "1")
    }

    private fun write(k: String, p: Position) {
        prefs.edit().putString(k, "${p.ms}:${p.at}:${if (p.done) 1 else 0}").apply()
        revision.value++
    }

    override fun get(id: String): Long = getFor(activeProfile(), id)

    override fun getFor(profileId: String, id: String): Long = read(key(profileId, id))?.ms ?: legacy.getLong(id, 0L)

    override fun set(id: String, ms: Long) = setFor(activeProfile(), id, ms)

    override fun setFor(profileId: String, id: String, ms: Long) {
        val k = key(profileId, id)
        write(k, Position(ms, System.currentTimeMillis(), read(k)?.done == true))
        onChange?.invoke()
    }

    override fun isDone(id: String): Boolean = isDoneFor(activeProfile(), id)

    override fun isDoneFor(profileId: String, id: String): Boolean = read(key(profileId, id))?.done == true

    override fun markDone(id: String) = markDoneFor(activeProfile(), id)

    override fun markDoneFor(profileId: String, id: String) {
        write(key(profileId, id), Position(0, System.currentTimeMillis(), done = true))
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
        if (current == null || position.at > current.at) {
            // "Listened" sticks: a newer position from a phone that didn't know it yet keeps it.
            write(k, position.copy(done = position.done || current?.done == true))
        } else if (position.done && !current.done) {
            write(k, current.copy(done = true))
        }
    }

    override fun clear(profileId: String, id: String) {
        prefs.edit().remove(key(profileId, id)).apply()
        legacy.edit().remove(id).apply()
        revision.value++
    }
}

object PinHasher {
    fun newSalt(): String = base64(ByteArray(16).also { SecureRandom().nextBytes(it) })

    fun hash(pin: String, salt: String): String {
        var bytes = (salt + pin).toByteArray()
        val digest = MessageDigest.getInstance("SHA-256")
        repeat(10_000) { bytes = digest.digest(bytes) }
        return base64(bytes)
    }

    /** Standard padded Base64, same output as java.util.Base64 (which needs Android 8). */
    fun base64(data: ByteArray): String {
        val abc = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        val out = StringBuilder((data.size + 2) / 3 * 4)
        var i = 0
        while (i < data.size) {
            val b0 = data[i].toInt() and 0xFF
            val b1 = if (i + 1 < data.size) data[i + 1].toInt() and 0xFF else 0
            val b2 = if (i + 2 < data.size) data[i + 2].toInt() and 0xFF else 0
            out.append(abc[b0 shr 2]).append(abc[((b0 and 3) shl 4) or (b1 shr 4)])
            out.append(if (i + 1 < data.size) abc[((b1 and 15) shl 2) or (b2 shr 6)] else '=')
            out.append(if (i + 2 < data.size) abc[b2 and 63] else '=')
            i += 3
        }
        return out.toString()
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
