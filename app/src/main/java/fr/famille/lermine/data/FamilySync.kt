package fr.famille.lermine.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** The family's shared document: field name -> text. Null when it doesn't exist yet. */
interface FamilyDoc {
    fun read(code: String): Map<String, String>?
    fun write(code: String, set: Map<String, String>, delete: Set<String>)
    /** True when [code] is a family code created in Points. */
    fun familyExists(code: String): Boolean
}

class FamilyRulesException : IOException(
    "Firebase refuse l'accès à Lermine : les règles de sécurité n'ont pas encore été mises à jour.",
)

/**
 * Firestore REST client for the Points Firebase project. No account: as in Points, the 12-character
 * family code is the secret that opens the family's documents (see firestore.rules in the guide).
 */
class FirestoreFamilyDoc(
    private val project: String = PROJECT,
    private val apiKey: String = API_KEY,
) : FamilyDoc {
    private val base = "https://firestore.googleapis.com/v1/projects/$project/databases/(default)/documents"

    private fun request(method: String, path: String, query: List<Pair<String, String>>, body: String? = null): Pair<Int, String> {
        val params = (query + ("key" to apiKey)).joinToString("&") { (k, v) -> k + "=" + URLEncoder.encode(v, "UTF-8") }
        val c = URL("$base/$path?$params").openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 20_000
            c.setRequestProperty("User-Agent", "Lermine/1.0 (Android; podcast familial)")
            if (body != null) {
                // HttpURLConnection has no PATCH; Google APIs accept this override.
                c.requestMethod = "POST"
                if (method != "POST") c.setRequestProperty("X-HTTP-Method-Override", method)
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                c.outputStream.use { it.write(body.toByteArray()) }
            } else {
                c.requestMethod = method
            }
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            if (code == 403) throw FamilyRulesException()
            return code to text
        } finally {
            c.disconnect()
        }
    }

    override fun read(code: String): Map<String, String>? {
        val (status, text) = request("GET", "lermine/$code", emptyList())
        if (status == 404) return null
        if (status !in 200..299) throw HttpStatusException(status)
        val fields = Json.parseToJsonElement(text).jsonObject["fields"]?.jsonObject ?: return emptyMap()
        return fields.mapNotNull { (k, v) ->
            (v as? JsonObject)?.get("stringValue")?.jsonPrimitive?.content?.let { k to it }
        }.toMap()
    }

    override fun write(code: String, set: Map<String, String>, delete: Set<String>) {
        if (set.isEmpty() && delete.isEmpty()) return
        val body = buildJsonObject {
            putJsonObject("fields") {
                for ((k, v) in set) putJsonObject(k) { put("stringValue", v) }
            }
        }.toString()
        val mask = (set.keys + delete).map { "updateMask.fieldPaths" to it }
        val (status, _) = request("PATCH", "lermine/$code", mask, body)
        if (status !in 200..299) throw HttpStatusException(status)
    }

    override fun familyExists(code: String): Boolean {
        // Points' rules allow reading a family by its code; the mask avoids downloading its data.
        val (status, _) = try {
            request("GET", "families/$code", listOf("mask.fieldPaths" to "lermineCheck"))
        } catch (e: FamilyRulesException) {
            return false
        }
        if (status == 404) return false
        if (status !in 200..299) throw HttpStatusException(status)
        return true
    }

    companion object {
        const val PROJECT = "family-points-d3b46"
        // Public web key of the Points app (it is in Points' own published page); access is
        // governed by the Firestore rules and the family code, not by this key.
        const val API_KEY = "AIzaSyA1lJlE_QHZ_uq5ACp0KE5ze4ck4Jagk8M"
    }
}

data class SyncStatus(val linked: Boolean, val running: Boolean = false, val lastOkAt: Long = 0, val error: String? = null)

/**
 * Keeps this phone and the family copy in step. Each part (podcasts, children, each child's
 * stories and positions) carries the time of its last change; the most recent side wins.
 * Audio files never leave the phone: a story added elsewhere is downloaded here on Wi-Fi.
 */
class FamilySync(
    private val library: Library,
    private val positions: ProfilePositions,
    private val doc: FamilyDoc,
    private val codeStore: CodeStore,
    private val scope: CoroutineScope,
) {
    interface CodeStore {
        var code: String?
    }

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val mutex = Mutex()
    private var pending: Job? = null
    private var pendingDue = 0L

    private val _status = MutableStateFlow(SyncStatus(linked = codeStore.code != null))
    val status: StateFlow<SyncStatus> = _status

    val code: String? get() = codeStore.code

    /** Links this phone to the family [rawCode] (the code shown in Points). */
    suspend fun join(rawCode: String): Result<Unit> = withContext(Dispatchers.IO) {
        val code = normalize(rawCode)
        if (code.length != 12) return@withContext Result.failure(IllegalArgumentException("Le code fait 12 caractères."))
        try {
            if (!doc.familyExists(code)) {
                return@withContext Result.failure(IllegalArgumentException("Code inconnu. Vérifie le code dans Points (Réglages)."))
            }
            val remote = doc.read(code)
            if (remote != null && remote.isNotEmpty()) library.forgetSyncTimes()
            codeStore.code = code
            _status.value = SyncStatus(linked = true)
            syncNow()
            val error = _status.value.error
            if (error != null) Result.failure(IOException(error)) else Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(IOException(message(e)))
        }
    }

    fun unlink() {
        pending?.cancel()
        codeStore.code = null
        _status.value = SyncStatus(linked = false)
    }

    /** Asks for a sync soon; several requests in a row make one sync. */
    @Synchronized
    fun requestSync(delayMs: Long = 2_000) {
        if (codeStore.code == null) return
        val due = System.currentTimeMillis() + delayMs
        if (pending?.isActive == true && pendingDue <= due) return
        pending?.cancel()
        pendingDue = due
        pending = scope.launch {
            delay(delayMs)
            // From here on a new request starts its own sync: this one may already have read the positions.
            synchronized(this@FamilySync) { pendingDue = Long.MAX_VALUE; pending = null }
            syncNow()
        }
    }

    /** Before a story starts: fetch the other phones' positions, without making the child wait long. */
    suspend fun freshen(maxAgeMs: Long = 10_000, waitMs: Long = 1_500) {
        if (codeStore.code == null) return
        if (System.currentTimeMillis() - _status.value.lastOkAt in 0..maxAgeMs) return
        val job = scope.launch { syncNow() }
        withTimeoutOrNull(waitMs) { job.join() }
    }

    suspend fun syncNow() = withContext(Dispatchers.IO) {
        val code = codeStore.code ?: return@withContext
        mutex.withLock {
            _status.value = _status.value.copy(running = true)
            _status.value = try {
                syncOnce(code)
                SyncStatus(linked = codeStore.code != null, lastOkAt = System.currentTimeMillis())
            } catch (e: kotlinx.coroutines.CancellationException) {
                _status.value = _status.value.copy(running = false)
                throw e
            } catch (e: Exception) {
                _status.value.copy(running = false, error = message(e))
            }
        }
    }

    private fun message(e: Exception): String = when (e) {
        is FamilyRulesException -> e.message!!
        is IllegalArgumentException -> e.message ?: "Code invalide"
        else -> "Synchronisation impossible (pas de connexion ?) · ${e.javaClass.simpleName}"
    }

    internal fun syncOnce(code: String) {
        val remote = doc.read(code) ?: emptyMap()
        val set = mutableMapOf<String, String>()
        val delete = mutableSetOf<String>()

        val remoteProfiles = remote[PROFILES]?.let { runCatching { json.decodeFromString(SyncedProfiles.serializer(), it) }.getOrNull() }
        var local = library.state.value
        if (remoteProfiles != null && remoteProfiles.at > local.profilesAt) {
            library.applyRemoteProfiles(remoteProfiles)
        } else if (remoteProfiles == null || local.profilesAt > remoteProfiles.at) {
            set[PROFILES] = json.encodeToString(SyncedProfiles.serializer(), SyncedProfiles(local.profiles, local.profilesAt.coerceAtLeast(0)))
        }

        val remoteFeeds = remote[FEEDS]?.let { runCatching { json.decodeFromString(SyncedFeeds.serializer(), it) }.getOrNull() }
        local = library.state.value
        if (remoteFeeds != null && remoteFeeds.at > local.feedsAt) {
            library.applyRemoteFeeds(remoteFeeds)
        } else if (remoteFeeds == null || local.feedsAt > remoteFeeds.at) {
            set[FEEDS] = json.encodeToString(SyncedFeeds.serializer(), SyncedFeeds(local.feeds, local.feedsAt.coerceAtLeast(0)))
        }

        local = library.state.value
        for (profile in local.profiles) {
            val field = CHILD_PREFIX + profile.id
            val child = remote[field]?.let { runCatching { json.decodeFromString(SyncedChild.serializer(), it) }.getOrNull() }
            val localAt = library.state.value.listsAt[profile.id] ?: 0L
            var push = false
            if (child != null && child.storiesAt > localAt) {
                library.applyRemoteStories(profile.id, child)
            } else if (child == null || localAt > child.storiesAt) {
                push = true
            }
            val remotePositions = child?.positions.orEmpty()
            for ((id, pos) in remotePositions) positions.put(profile.id, id, pos)
            val stories = library.syncedStories(profile.id)
            val ids = stories.map { it.episode.id }.toSet()
            // Only positions of the child's current stories travel.
            val newer = positions.all(profile.id).filter { (id, pos) ->
                val r = remotePositions[id]
                id in ids && (r == null || pos.at > r.at || (pos.done && !r.done))
            }
            if (newer.isNotEmpty()) push = true
            if (push) {
                val merged = (remotePositions + newer).filterKeys { it in ids }
                set[field] = json.encodeToString(
                    SyncedChild.serializer(),
                    SyncedChild(stories, (library.state.value.listsAt[profile.id] ?: 0L).coerceAtLeast(0), merged),
                )
            }
        }

        // A child removed on this phone (and pushed above) loses its field in the family copy.
        if (PROFILES in set) {
            val ids = library.state.value.profiles.map { CHILD_PREFIX + it.id }.toSet()
            delete += remote.keys.filter { it.startsWith(CHILD_PREFIX) && it !in ids }
        }
        doc.write(code, set, delete)
    }

    companion object {
        const val PROFILES = "profiles"
        const val FEEDS = "feeds"
        const val CHILD_PREFIX = "child_"

        fun normalize(code: String): String = code.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }
    }
}
