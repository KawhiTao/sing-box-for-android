package io.nekohasekai.sfa.fork

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.util.Log
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import io.nekohasekai.sfa.database.Settings
import kotlinx.coroutines.launch

/**
 * Hides the app's task from the recent tasks (overview) screen when
 * [ForkSettings.hideFromRecents] is on.
 */
object RecentTasks {
    private const val TAG = "RecentTasks"

    /** Applies [hide] to every task of this app. */
    fun apply(context: Context, hide: Boolean) {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return
        try {
            activityManager.appTasks.forEach { it.setExcludeFromRecents(hide) }
        } catch (e: Exception) {
            Log.w(TAG, "set exclude from recents", e)
        }
    }

    /**
     * Reads the setting and applies it. Called from the main activity's onResume, because
     * a new task (launcher, notification, quick settings tile) starts with the manifest default.
     */
    fun <T> sync(activity: T) where T : Activity, T : LifecycleOwner {
        activity.lifecycleScope.launch {
            // Settings are read from an in-memory cache that is loaded off the main thread.
            Settings.dataStore.initialize()
            apply(activity, ForkSettings.hideFromRecents)
        }
    }
}
