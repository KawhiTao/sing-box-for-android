package io.nekohasekai.sfa.fork

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.util.Log
import android.widget.RemoteViews
import io.nekohasekai.sfa.R
import io.nekohasekai.sfa.bg.BoxService
import io.nekohasekai.sfa.compose.MainActivity
import io.nekohasekai.sfa.constant.ServiceMode
import io.nekohasekai.sfa.database.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

/**
 * 2x1 home screen widget that shows the service status and active node, toggles the VPN,
 * and opens the node picker when running.
 */
class ForkWidgetProvider : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ForkWidget.ACTION_TOGGLE) {
            ForkWidget.toggle(context.applicationContext, goAsync())
            return
        }
        super.onReceive(context, intent)
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        ForkWidget.update(context, appWidgetManager, appWidgetIds, force = true)
    }

    override fun onEnabled(context: Context) {
        ForkWidget.refresh(context, force = true)
    }
}

object ForkWidget {
    const val ACTION_TOGGLE = "io.nekohasekai.sfa.fork.WIDGET_TOGGLE"
    private const val TAG = "ForkWidget"

    enum class State { STOPPED, STARTING, STARTED }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var state: State? = null

    @Volatile
    private var profileName: String? = null

    @Volatile
    private var nodeName: String? = null

    @Volatile
    private var lastRendered: Triple<State, String, String>? = null

    fun onNotificationShown(context: Context, profile: String, contentTextId: Int) {
        if (profile.isNotBlank()) profileName = profile
        val next = if (contentTextId == R.string.status_starting) State.STARTING else State.STARTED
        state = next
        if (next == State.STARTING) nodeName = null
        refresh(context, force = false)
    }

    fun onNode(context: Context, node: String?) {
        if (node == nodeName) return
        nodeName = node
        if (currentState(context) == State.STARTED) {
            refresh(context, force = false)
        }
    }

    fun onStopped(context: Context) {
        state = State.STOPPED
        nodeName = null
        refresh(context, force = false)
    }

    fun toggle(context: Context, pendingResult: BroadcastReceiver.PendingResult) {
        scope.launch {
            try {
                if (state == State.STARTING) return@launch
                val running = state == State.STARTED || File(context.filesDir, "command.sock").exists()
                if (running) {
                    BoxService.stop()
                } else {
                    Settings.dataStore.initialize()
                    Settings.rebuildServiceMode()
                    if (Settings.serviceMode == ServiceMode.VPN && VpnService.prepare(context) != null) {
                        val intent = Intent(context, MainActivity::class.java)
                            .setAction(Intent.ACTION_MAIN)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                        context.startActivity(intent)
                    } else {
                        BoxService.start().join()
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "toggle service from widget", e)
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun currentState(context: Context): State = state ?: if (File(context.filesDir, "command.sock").exists()) State.STARTED else State.STOPPED

    fun refresh(context: Context, force: Boolean = false) {
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(ComponentName(context, ForkWidgetProvider::class.java))
        if (ids.isEmpty()) return
        update(context, manager, ids, force)
    }

    internal fun update(context: Context, manager: AppWidgetManager, ids: IntArray, force: Boolean) {
        val s = currentState(context)
        val title = when (s) {
            State.STARTED -> {
                nodeName?.takeIf { it.isNotEmpty() }
                    ?: profileName?.takeIf { it.isNotBlank() }
                    ?: context.getString(R.string.status_started)
            }

            State.STARTING, State.STOPPED -> {
                profileName?.takeIf { it.isNotBlank() } ?: context.getString(R.string.app_name)
            }
        }
        val subtitle = when (s) {
            State.STARTED -> context.getString(R.string.fork_widget_tap_to_switch)
            State.STARTING -> context.getString(R.string.status_starting)
            State.STOPPED -> context.getString(R.string.fork_widget_stopped)
        }
        val snapshot = Triple(s, title, subtitle)
        if (!force && snapshot == lastRendered) return
        lastRendered = snapshot

        val on = s == State.STARTED
        val views = RemoteViews(context.packageName, R.layout.widget_fork)
        views.setTextViewText(R.id.widget_title, title)
        views.setTextViewText(R.id.widget_subtitle, subtitle)
        views.setImageViewResource(
            R.id.widget_dot,
            when (s) {
                State.STARTED -> R.drawable.bg_fork_widget_dot_on
                State.STARTING -> R.drawable.bg_fork_widget_dot_starting
                State.STOPPED -> R.drawable.bg_fork_widget_dot_off
            },
        )
        views.setInt(
            R.id.widget_toggle,
            "setBackgroundResource",
            if (on) R.drawable.bg_fork_widget_toggle_on else R.drawable.bg_fork_widget_toggle_off,
        )
        views.setImageViewResource(
            R.id.widget_toggle,
            if (on) R.drawable.ic_fork_widget_power_on else R.drawable.ic_fork_widget_power_off,
        )

        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val toggleIntent = Intent(context, ForkWidgetProvider::class.java).setAction(ACTION_TOGGLE)
        views.setOnClickPendingIntent(
            R.id.widget_toggle,
            PendingIntent.getBroadcast(context, 101, toggleIntent, flags),
        )

        val infoIntent = if (on) {
            PendingIntent.getActivity(
                context,
                102,
                Intent(context, NodePickerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                flags,
            )
        } else {
            PendingIntent.getActivity(
                context,
                103,
                Intent(context, MainActivity::class.java)
                    .setAction(Intent.ACTION_MAIN)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
                flags,
            )
        }
        views.setOnClickPendingIntent(R.id.widget_info, infoIntent)

        manager.updateAppWidget(ids, views)
    }
}
