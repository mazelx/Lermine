package fr.famille.lermine.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.IntentCompat
import fr.famille.lermine.LermineApp
import fr.famille.lermine.data.AudioDownloader
import fr.famille.lermine.data.AvailableUpdate
import fr.famille.lermine.data.Http
import fr.famille.lermine.data.UpdateCheck
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val update: AvailableUpdate) : UpdateState
    data class Downloading(val update: AvailableUpdate, val progress: Float) : UpdateState
    data class Installing(val update: AvailableUpdate) : UpdateState
    data class NeedsPermission(val update: AvailableUpdate) : UpdateState
    data class Failed(val message: String, val update: AvailableUpdate?) : UpdateState
}

/** Checks GitHub's latest release, downloads the APK (Wi-Fi or mobile data) and hands it to the system installer. */
class AppUpdater(private val context: Context) {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state
    private var lastCheck = 0L

    val currentVersion: String =
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "0"

    suspend fun checkIfStale() {
        if (System.currentTimeMillis() - lastCheck > 60 * 60_000L || _state.value is UpdateState.Failed) check()
    }

    suspend fun check() {
        val s = _state.value
        if (s is UpdateState.Checking || s is UpdateState.Downloading || s is UpdateState.Installing) return
        _state.value = UpdateState.Checking
        _state.value = try {
            val update = withContext(Dispatchers.IO) { UpdateCheck.fetchLatest(currentVersion) }
            lastCheck = System.currentTimeMillis()
            update?.let { UpdateState.Available(it) } ?: UpdateState.UpToDate
        } catch (e: Exception) {
            UpdateState.Failed("Vérification impossible (pas de connexion ?)", null)
        }
    }

    suspend fun downloadAndInstall(update: AvailableUpdate) {
        if (!canInstall()) {
            _state.value = UpdateState.NeedsPermission(update)
            return
        }
        _state.value = UpdateState.Downloading(update, 0f)
        try {
            val apk = withContext(Dispatchers.IO) { download(update) }
            _state.value = UpdateState.Installing(update)
            withContext(Dispatchers.IO) { install(apk) }
        } catch (e: Exception) {
            _state.value = UpdateState.Failed("Échec de la mise à jour : ${e.message ?: "erreur inconnue"}", update)
        }
    }

    private fun download(update: AvailableUpdate): File {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val target = File(dir, "Lermine-${update.version}.apk")
        dir.listFiles()?.filter { !it.name.startsWith(target.name) }?.forEach { it.delete() }
        if (!target.exists()) {
            AudioDownloader().download(update.apkUrl, target) { _state.value = UpdateState.Downloading(update, it) }
        }
        val info = context.packageManager.getPackageArchiveInfo(target.path, 0)
        if (info?.packageName != context.packageName) {
            target.delete()
            throw IllegalStateException("le fichier téléchargé n'est pas Lermine")
        }
        return target
    }

    private fun install(apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val sessionId = installer.createSession(params)
        installer.openSession(sessionId).use { session ->
            session.openWrite("lermine.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val callback = PendingIntent.getBroadcast(
                context, sessionId, Intent(context, UpdateReceiver::class.java), flags,
            )
            session.commit(callback.intentSender)
        }
    }

    /** Android 8+: per-app permission. Android 7: the global "Unknown sources" switch. */
    @Suppress("DEPRECATION")
    fun canInstall(): Boolean =
        if (Build.VERSION.SDK_INT >= 26) context.packageManager.canRequestPackageInstalls()
        else Settings.Secure.getInt(context.contentResolver, Settings.Secure.INSTALL_NON_MARKET_APPS, 0) == 1

    fun permissionSettingsIntent(): Intent =
        (if (Build.VERSION.SDK_INT >= 26) {
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
        } else {
            Intent(Settings.ACTION_SECURITY_SETTINGS)
        }).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun onInstallFinished(success: Boolean, message: String?) {
        val update = when (val s = _state.value) {
            is UpdateState.Installing -> s.update
            is UpdateState.Available -> s.update
            else -> null
        }
        _state.value = if (success) UpdateState.UpToDate
        else UpdateState.Failed("Installation annulée ou refusée${message?.let { " ($it)" } ?: ""}.", update)
    }
}

/** Receives the system installer's status; asks the parent to confirm when Android requires it. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val updater = (context.applicationContext as LermineApp).updater
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(confirm)
                } else {
                    updater.onInstallFinished(false, null)
                }
            }
            PackageInstaller.STATUS_SUCCESS -> updater.onInstallFinished(true, null)
            else -> updater.onInstallFinished(false, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
        }
    }
}
