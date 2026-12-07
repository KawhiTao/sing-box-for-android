package io.nekohasekai.sfa.fork

import android.app.PendingIntent
import android.content.Context
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.nekohasekai.sfa.R
import io.nekohasekai.sfa.database.Settings
import io.nekohasekai.sfa.update.UpdateInfo
import java.io.File

/**
 * Announces a downloaded update. Tapping it opens the app settings screen with its Update
 * button, so the install starts while the user is there to answer any prompt it brings up.
 */
object UpdateNotification {
    /** Intent extra: open the app settings screen, where the update is installed. */
    const val EXTRA_OPEN_UPDATE = "io.nekohasekai.sfa.fork.OPEN_UPDATE"
    private const val CHANNEL_ID = "fork_update"
    private const val NOTIFICATION_ID = 0x5FA1

    /** Whether this update was announced and its download is still there. */
    fun isAnnounced(info: UpdateInfo): Boolean {
        if (ForkSettings.notifiedUpdateVersion != info.versionCode) return false
        val apkPath = Settings.cachedApkPath
        return apkPath.isNotBlank() && File(apkPath).length() > 0
    }

    fun show(context: Context, info: UpdateInfo) {
        // Announce each update once, even with notifications off, so it is not downloaded again.
        ForkSettings.notifiedUpdateVersion = info.versionCode
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        manager.createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_DEFAULT)
                .setName(context.getString(R.string.fork_update_channel))
                .build(),
        )
        val launchIntent = (context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return)
            .putExtra(EXTRA_OPEN_UPDATE, true)
        val contentIntent = PendingIntent.getActivity(
            context,
            2,
            launchIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_menu)
            .setContentTitle(context.getString(R.string.fork_update_ready, info.versionName))
            .setContentText(context.getString(R.string.fork_update_tap_to_install))
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .build()
        try {
            manager.notify(NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            // The permission was revoked meanwhile. The update stays available in the app.
        }
    }

    fun cancel(context: Context) {
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
    }
}
