package io.nekohasekai.sfa.fork

import android.app.Activity
import android.content.Intent
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import io.nekohasekai.sfa.database.Settings
import io.nekohasekai.sfa.vendor.Vendor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Entry points the upstream activities call into this fork's code. */
object ForkHooks {
    private var autoUpdateScheduled = false

    fun <T> onMainActivityResume(activity: T) where T : Activity, T : LifecycleOwner {
        RecentTasks.sync(activity)
        // Auto update is on by default in this fork, but upstream schedules the background
        // check only when the switch is flipped, so schedule it here (once per process).
        if (!autoUpdateScheduled) {
            autoUpdateScheduled = true
            activity.lifecycleScope.launch(Dispatchers.IO) {
                Settings.dataStore.initialize()
                Vendor.scheduleAutoUpdate()
            }
        }
    }

    /** The screen to open for an intent from this fork's code, or null. */
    fun navigationRoute(intent: Intent): String? {
        if (intent.getBooleanExtra(UpdateNotification.EXTRA_OPEN_UPDATE, false)) return "settings/app"
        return null
    }
}
