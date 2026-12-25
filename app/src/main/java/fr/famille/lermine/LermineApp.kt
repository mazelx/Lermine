package fr.famille.lermine

import android.app.Application
import fr.famille.lermine.data.DownloadStatus
import fr.famille.lermine.data.Library
import fr.famille.lermine.data.PinStore
import fr.famille.lermine.data.PositionStore
import fr.famille.lermine.data.PrefsPositionStore
import fr.famille.lermine.download.WorkManagerScheduler
import fr.famille.lermine.playback.SleepTimer
import fr.famille.lermine.update.AppUpdater

class LermineApp : Application() {
    lateinit var library: Library
        private set
    lateinit var positions: PositionStore
        private set
    lateinit var pins: PinStore
        private set
    val sleepTimer = SleepTimer()
    lateinit var updater: AppUpdater
        private set

    override fun onCreate() {
        super.onCreate()
        positions = PrefsPositionStore(this)
        pins = PinStore(this)
        updater = AppUpdater(this)
        val scheduler = WorkManagerScheduler(this)
        library = Library(filesDir, scheduler, positions)
        library.state.value.saved
            .filter { it.status == DownloadStatus.QUEUED }
            .forEach { scheduler.schedule(it.id) }
    }
}
