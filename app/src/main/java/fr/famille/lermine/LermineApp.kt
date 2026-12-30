package fr.famille.lermine

import android.app.Application
import android.content.Context
import fr.famille.lermine.data.DownloadStatus
import fr.famille.lermine.data.FamilySync
import fr.famille.lermine.data.FirestoreFamilyDoc
import fr.famille.lermine.data.Library
import fr.famille.lermine.data.Listened
import fr.famille.lermine.data.Position
import fr.famille.lermine.data.PinStore
import fr.famille.lermine.data.PositionStore
import fr.famille.lermine.data.PrefsPositionStore
import fr.famille.lermine.download.WorkManagerScheduler
import fr.famille.lermine.playback.SleepTimer
import fr.famille.lermine.update.AppUpdater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class LermineApp : Application() {
    lateinit var library: Library
        private set
    lateinit var positions: PositionStore
        private set
    /** Changes whenever a listening position or "listened" mark changes. */
    lateinit var positionsRevision: kotlinx.coroutines.flow.StateFlow<Long>
        private set
    lateinit var pins: PinStore
        private set
    val sleepTimer = SleepTimer()
    lateinit var updater: AppUpdater
        private set
    lateinit var family: FamilySync
        private set
    lateinit var downloads: WorkManagerScheduler
        private set
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        // The library is created just below; positions follow its active child.
        val store = PrefsPositionStore(this) { library.active }
        positions = store
        positionsRevision = store.revision
        pins = PinStore(this)
        updater = AppUpdater(this)
        val scheduler = WorkManagerScheduler(this)
        downloads = scheduler
        library = Library(filesDir, scheduler, positions)
        val prefs = getSharedPreferences("family", Context.MODE_PRIVATE)
        family = FamilySync(library, store, FirestoreFamilyDoc(), object : FamilySync.CodeStore {
            override var code: String?
                get() = prefs.getString("code", null)
                set(value) { prefs.edit().putString("code", value).apply() }
        }, scope)
        library.onSyncChange = { family.requestSync() }
        store.onChange = { family.requestSync(delayMs = 30_000) }
        markAlmostFinished(store)
        scheduler.requeue(library.state.value.saved.filter { it.status == DownloadStatus.QUEUED }.map { it.id })
    }

    /** Once: stories left near their end before that counted as listened. */
    private fun markAlmostFinished(store: PrefsPositionStore) {
        val prefs = getSharedPreferences("settings", Context.MODE_PRIVATE)
        if (prefs.getBoolean("almostFinishedMarked", false)) return
        val state = library.state.value
        for (profile in state.profiles) {
            val known = store.all(profile.id)
            for (story in state.savedFor(profile.id)) {
                val p = known[story.id] ?: continue
                if (!p.done && Listened.nearEnd(p.ms, story.episode.durationSec * 1000)) {
                    store.put(profile.id, story.id, Position(0, p.at + 1, done = true))
                }
            }
        }
        prefs.edit().putBoolean("almostFinishedMarked", true).apply()
    }
}
