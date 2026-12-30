package fr.famille.lermine

import fr.famille.lermine.data.DownloadScheduler
import fr.famille.lermine.data.Episode
import fr.famille.lermine.data.FamilyDoc
import fr.famille.lermine.data.FamilySync
import fr.famille.lermine.data.Library
import fr.famille.lermine.data.Position
import fr.famille.lermine.data.PositionStore
import fr.famille.lermine.data.ProfilePositions
import fr.famille.lermine.data.RssParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Two phones of the same family, sharing an in-memory family document. */
class FamilySyncTest {
    private val code = "ABCDEFGHJKMN"
    private val dirs = mutableListOf<File>()

    private class MemoryDoc : FamilyDoc {
        val fields = mutableMapOf<String, String>()
        var exists = false
        var writes = 0
        override fun read(code: String): Map<String, String>? = if (exists) fields.toMap() else null
        override fun write(code: String, set: Map<String, String>, delete: Set<String>) {
            if (set.isEmpty() && delete.isEmpty()) return
            writes++
            exists = true
            fields.putAll(set)
            delete.forEach { fields.remove(it) }
        }
        override fun familyExists(code: String) = code == "ABCDEFGHJKMN"
    }

    private class MemoryPositions(val active: () -> String) : PositionStore, ProfilePositions {
        val map = mutableMapOf<Pair<String, String>, Position>()
        var clock = 1_000L
        override fun get(id: String) = map[active() to id]?.ms ?: 0L
        override fun set(id: String, ms: Long) { map[active() to id] = Position(ms, ++clock) }
        override fun clear(id: String) { map.remove(active() to id) }
        override fun isDone(id: String) = map[active() to id]?.done == true
        override fun markDone(id: String) { map[active() to id] = Position(0, ++clock, done = true) }
        override fun all(profileId: String) = map.filterKeys { it.first == profileId }.mapKeys { it.key.second }
        override fun put(profileId: String, id: String, position: Position) {
            val current = map[profileId to id]
            if (current == null || position.at > current.at) map[profileId to id] = position.copy(done = position.done || current?.done == true)
            else if (position.done && !current.done) map[profileId to id] = current.copy(done = true)
        }
        override fun clear(profileId: String, id: String) { map.remove(profileId to id) }
    }

    private class Phone(dir: File, doc: FamilyDoc) {
        val scheduled = mutableListOf<String>()
        val scheduler = object : DownloadScheduler {
            override fun schedule(episodeId: String) { scheduled += episodeId }
            override fun cancel(episodeId: String) {}
        }
        lateinit var library: Library
        val positions = MemoryPositions { library.active }
        var savedCode: String? = null
        init {
            library = Library(dir, scheduler, positions, { RssParser.Result("Flux", emptyList()) })
        }
        val sync = FamilySync(library, positions, doc, object : FamilySync.CodeStore {
            override var code: String?
                get() = savedCode
                set(value) { savedCode = value }
        }, CoroutineScope(Dispatchers.Unconfined))
    }

    private fun phone(doc: FamilyDoc) = Phone(Files.createTempDirectory("lermine").toFile().also { dirs += it }, doc)

    private fun episode(id: String) = Episode(id = id, feedUrl = "https://exemple.fr/flux.xml", title = "Série : Histoire $id", audioUrl = "https://exemple.fr/$id.mp3")

    @After
    fun tearDown() = dirs.forEach { it.deleteRecursively() }

    @Test
    fun childrenStoriesAndPositionsFollowTheFamily() = runBlocking {
        val doc = MemoryDoc()
        val a = phone(doc)
        val leo = a.library.state.value.profiles.single()
        a.library.editProfile(leo.id, "Léo", "🦁")
        val emma = a.library.addProfile("Emma", "🐰")
        a.library.validate(episode("titanic"))
        a.positions.set("titanic", 60_000)

        // First phone: the family copy is created from it.
        assertTrue(a.sync.join(" abcd-efgh-jkmn ").isSuccess)
        assertTrue(doc.exists)

        // Second phone: its own default child and story are replaced by the family's.
        val b = phone(doc)
        b.library.validate(episode("local"))
        assertTrue(b.sync.join(code).isSuccess)
        val names = b.library.state.value.profiles.map { it.name }
        assertEquals(listOf("Léo", "Emma"), names)
        b.library.setActive(leo.id)
        assertEquals(listOf("titanic"), b.library.state.value.savedFor(leo.id).map { it.id })
        assertFalse("L'histoire locale est remplacée", b.library.state.value.saved.any { it.id == "local" })
        assertTrue("Téléchargée sur le 2e téléphone", "titanic" in b.scheduled)
        assertEquals(60_000L, b.positions.get("titanic"))
        assertEquals("Histoire titanic", b.library.find("titanic")!!.shortTitle)

        // Emma gets a story on phone B, Léo listens further on B.
        b.library.setActive(emma.id)
        b.library.validate(episode("pirates"))
        b.library.setActive(leo.id)
        b.positions.clock = 5_000
        b.positions.set("titanic", 120_000)
        b.sync.syncNow()

        a.sync.syncNow()
        assertEquals(listOf("pirates"), a.library.state.value.savedFor(emma.id).map { it.id })
        assertTrue("pirates" in a.scheduled)
        a.library.setActive(leo.id)
        assertEquals(120_000L, a.positions.get("titanic"))

        // Léo finishes the story on A: B shows it as listened, even after B saves a newer position.
        a.positions.clock = 9_000
        a.positions.markDone("titanic")
        b.positions.clock = 9_500
        b.positions.set("titanic", 3_000)
        a.sync.syncNow()
        b.sync.syncNow()
        a.sync.syncNow()
        assertTrue(b.positions.isDone("titanic"))
        assertTrue(a.positions.isDone("titanic"))
        assertEquals(3_000L, a.positions.get("titanic"))

        // Removing a child on A removes it and its stories on B.
        a.library.removeProfile(emma.id)
        a.sync.syncNow()
        b.sync.syncNow()
        assertEquals(listOf("Léo"), b.library.state.value.profiles.map { it.name })
        assertFalse(b.library.state.value.saved.any { it.id == "pirates" })
        assertFalse(doc.fields.containsKey(FamilySync.CHILD_PREFIX + emma.id))

        // Nothing changed: no write.
        val writes = doc.writes
        a.sync.syncNow()
        b.sync.syncNow()
        assertEquals(writes, doc.writes)
    }

    @Test
    fun unknownCodeIsRefused() = runBlocking {
        val doc = MemoryDoc()
        val a = phone(doc)
        assertTrue(a.sync.join("ZZZZZZZZZZZZ").isFailure)
        assertTrue(a.sync.join("ABC").isFailure)
        assertEquals(null, a.sync.code)
    }

    @Test
    fun storySharedByTwoChildrenStaysUntilBothRemoveIt() {
        val doc = MemoryDoc()
        val a = phone(doc)
        val first = a.library.state.value.profiles.single()
        val second = a.library.addProfile("Emma", "🐰")
        a.library.validate(episode("x"))
        a.library.setActive(second.id)
        a.library.validate(episode("x"))
        assertEquals(2, a.library.find("x")!!.owners.size)
        a.library.unvalidate("x")
        assertTrue(a.library.find("x") != null)
        a.library.setActive(first.id)
        a.library.unvalidate("x")
        assertEquals(null, a.library.find("x"))
    }

    /** A pause saved while a sync is running must get its own sync, not be dropped. */
    @Test
    fun positionSavedDuringASyncIsSentToo() = runBlocking {
        val reading = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val memory = MemoryDoc()
        val slow = object : FamilyDoc by memory {
            @Volatile var hold = false
            override fun write(code: String, set: Map<String, String>, delete: Set<String>) {
                if (hold) { hold = false; reading.countDown(); release.await() }
                memory.write(code, set, delete)
            }
        }
        val a = phone(slow)
        val child = a.library.active
        a.library.validate(episode("titanic"))
        assertTrue(a.sync.join(code).isSuccess)

        slow.hold = true
        a.sync.requestSync(delayMs = 0)
        assertTrue(reading.await(5, java.util.concurrent.TimeUnit.SECONDS))
        a.positions.set("titanic", 42_000)
        a.sync.requestSync(delayMs = 0)
        release.countDown()

        val end = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < end && "42000" !in memory.fields["child_$child"].orEmpty()) Thread.sleep(20)
        assertTrue("42000" in memory.fields["child_$child"].orEmpty())
    }

    @Test
    fun lastAddedStoryComesFirstOnEveryPhone() = runBlocking {
        val doc = MemoryDoc()
        val a = phone(doc)
        val child = a.library.active
        for (id in listOf("un", "deux", "trois")) { a.library.validate(episode(id)); Thread.sleep(3) }
        // Removed then added again: it is the newest.
        a.library.unvalidate("un")
        a.library.validate(episode("un"))
        assertTrue(a.sync.join(code).isSuccess)
        val b = phone(doc)
        assertTrue(b.sync.join(code).isSuccess)
        val expected = listOf("un", "trois", "deux")
        assertEquals(expected, a.library.state.value.newestFirst(child).map { it.id })
        assertEquals(expected, b.library.state.value.newestFirst(child).map { it.id })
    }

    @Test
    fun almostFinishedCountsAsListened() {
        val min = 60_000L
        fun near(position: Long, duration: Long) = fr.famille.lermine.data.Listened.nearEnd(position, duration)
        assertTrue(near(15 * min - 75_000, 15 * min))
        assertFalse(near(13 * min, 15 * min))
        assertTrue(near(5 * min - 20_000, 5 * min))
        assertFalse(near(4 * min, 5 * min))
        // One hour: 3 minutes at most, not 6.
        assertFalse(near(55 * min, 60 * min))
        assertTrue(near(58 * min, 60 * min))
        assertFalse("Durée inconnue", near(5 * min, -1L))
        assertFalse(near(0, 15 * min))
    }
}
