package io.nekohasekai.sfa.fork

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.util.Log
import io.nekohasekai.sfa.Application
import io.nekohasekai.sfa.bg.BoxService
import io.nekohasekai.sfa.database.Settings
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Keeps the VPN running across in-app updates.
 *
 * Upstream stops the service before it installs an update, and stopping clears
 * [Settings.startedByUser], so the service stayed off after the update, and also after
 * a cancelled or failed install. This remembers that the service was running and
 * brings it back in each of those cases.
 */
object UpdateRestart {
    private const val TAG = "UpdateRestart"

    /** A dropped install session reports twice (pending, then aborted): restart only once. */
    private val restartLock = Mutex()

    private fun serviceRunning() = File(Application.application.filesDir, "command.sock").exists()

    /** Called by the installer right before it stops the service for an update. */
    suspend fun beforeInstall() {
        if (!serviceRunning()) return
        Settings.dataStore.initialize()
        ForkSettings.restartAfterUpdate = true
        Settings.dataStore.flush()
    }

    /**
     * Called by the boot receiver after the update was installed (or the device rebooted
     * during one). The receiver then starts the service as it does after a reboot.
     */
    fun onBootOrPackageReplaced() {
        UpdateNotification.cancel(Application.application)
        if (!ForkSettings.restartAfterUpdate) return
        ForkSettings.restartAfterUpdate = false
        Settings.startedByUser = true
    }

    /**
     * The update was not installed: start the service again if the update stopped it. Not
     * cancellable: an install cancelled with its caller (a closed screen, a stopped job) may
     * already have stopped the service.
     */
    suspend fun onInstallFailed(): Unit = withContext(NonCancellable) {
        val restart = restartLock.withLock {
            Settings.dataStore.initialize()
            if (!ForkSettings.restartAfterUpdate) return@withLock false
            ForkSettings.restartAfterUpdate = false
            Settings.dataStore.flush()
            true
        }
        if (!restart) return@withContext
        try {
            withContext(Dispatchers.Main) { BoxService.start().join() }
        } catch (e: Exception) {
            Log.w(TAG, "start service after a failed update", e)
        }
    }

    /** [onInstallFailed] for a broadcast receiver. */
    @OptIn(DelicateCoroutinesApi::class)
    fun onInstallFailed(pendingResult: BroadcastReceiver.PendingResult, abandonSession: (() -> Unit)? = null) {
        GlobalScope.launch(Dispatchers.IO) {
            try {
                abandonSession?.invoke()
                onInstallFailed()
            } catch (e: Exception) {
                Log.w(TAG, "handle failed update", e)
            } finally {
                pendingResult.finish()
            }
        }
    }

    /** Whether an activity of this app is in the foreground, so it can show the system install prompt. */
    fun isAppInForeground(): Boolean {
        val info = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(info)
        return info.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

}
