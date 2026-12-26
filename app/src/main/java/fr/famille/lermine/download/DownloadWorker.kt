package fr.famille.lermine.download

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import fr.famille.lermine.LermineApp
import fr.famille.lermine.data.AudioDownloader
import fr.famille.lermine.data.DownloadScheduler
import fr.famille.lermine.data.EpisodeDownload
import fr.famille.lermine.data.Http
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

class DownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val library = (applicationContext as LermineApp).library
        val id = inputData.getString(KEY_ID) ?: return@withContext Result.failure()
        try {
            EpisodeDownload.run(
                library = library,
                id = id,
                downloader = AudioDownloader(),
                saveImage = ::saveImage,
                checkCancelled = { if (isStopped) throw CancellationException("arrêté") },
            )
            Result.success()
        } catch (e: CancellationException) {
            library.markQueued(id)
            throw e
        } catch (e: Exception) {
            if (runAttemptCount < 4) {
                library.markQueued(id)
                Result.retry()
            } else {
                library.markFailed(id)
                Result.failure()
            }
        }
    }

    companion object {
        const val KEY_ID = "episodeId"

        /** Stores a small JPEG (about 480 px) so the grid stays smooth on old phones. */
        fun saveImage(url: String, target: File): Boolean {
            val bytes = Http.fetchBytes(url)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= 480 && bounds.outHeight / (sample * 2) >= 480) sample *= 2
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                ?: return false
            val side = 480
            val scaled = if (bitmap.width > side) {
                Bitmap.createScaledBitmap(bitmap, side, (bitmap.height * side.toFloat() / bitmap.width).toInt().coerceAtLeast(1), true)
            } else bitmap
            target.parentFile?.mkdirs()
            val tmp = File(target.path + ".tmp")
            FileOutputStream(tmp).use { scaled.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            return tmp.renameTo(target)
        }
    }
}

/** Whether downloads may use mobile data (parent setting, on by default). */
object DownloadNetwork {
    val allowMobile = kotlinx.coroutines.flow.MutableStateFlow(true)
}

class WorkManagerScheduler(private val context: Context) : DownloadScheduler {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    init {
        DownloadNetwork.allowMobile.value = prefs.getBoolean("mobileDownloads", true)
    }

    /** Changes the setting and re-queues waiting downloads with the new network rule. */
    fun setAllowMobile(allow: Boolean, waiting: List<String>) {
        prefs.edit().putBoolean("mobileDownloads", allow).apply()
        DownloadNetwork.allowMobile.value = allow
        waiting.forEach { enqueue(it, ExistingWorkPolicy.REPLACE) }
    }

    override fun schedule(episodeId: String) = enqueue(episodeId, ExistingWorkPolicy.KEEP)

    /** At start-up: waiting downloads get the current network rule (they may predate it). */
    fun requeue(ids: List<String>) = ids.forEach { enqueue(it, ExistingWorkPolicy.REPLACE) }

    private fun enqueue(episodeId: String, policy: ExistingWorkPolicy) {
        val network = if (DownloadNetwork.allowMobile.value) NetworkType.CONNECTED else NetworkType.UNMETERED
        val request = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(network)
                    .setRequiresStorageNotLow(true)
                    .build()
            )
            .setInputData(workDataOf(DownloadWorker.KEY_ID to episodeId))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .addTag("download")
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(name(episodeId), policy, request)
    }

    override fun cancel(episodeId: String) {
        WorkManager.getInstance(context).cancelUniqueWork(name(episodeId))
    }

    private fun name(id: String) = "dl-$id"
}
