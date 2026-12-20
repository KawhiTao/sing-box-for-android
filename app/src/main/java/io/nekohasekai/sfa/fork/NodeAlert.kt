package io.nekohasekai.sfa.fork

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import io.nekohasekai.libbox.LogEntry
import io.nekohasekai.libbox.OutboundGroup
import io.nekohasekai.sfa.R
import io.nekohasekai.sfa.utils.CommandClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Posts a notification when a node picked by hand keeps failing: within a minute, the core failed
 * to open [THRESHOLD] connections through it, to at least [DESTINATIONS] different hosts (one dead
 * website is not the node's fault). Tapping it opens [NodePickerActivity] on the group that picked
 * the node. A node picked by a urltest group is left alone: the group moves on by itself.
 *
 * It reads the core's log while the service runs and the screen is on; the log's backlog covers
 * the time the screen was off. Turning the notification channel off stops the watch from the next
 * start of the service.
 */
object NodeAlert : CommandClient.Handler {
    const val THRESHOLD = 5
    private const val DESTINATIONS = 3
    private const val WINDOW_MS = 60_000L

    /** A node is announced again after this long at the earliest. */
    private const val QUIET_MS = 10 * 60_000L

    /** The log level of error lines: panic 0, fatal 1, error 2. */
    private const val ERROR_LEVEL = 2

    private const val CHANNEL_ID = "fork_node_alert"
    private const val NOTIFICATION_ID = 0x5FA2

    private class Failure(val time: Long, val host: String)

    private class Alert(val node: String, val groups: List<String>, val count: Int, val line: String?)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val logClient = CommandClient(
        scope,
        listOf(CommandClient.ConnectionType.Log),
        this,
        localOnly = true,
    )
    private val fullClient = CommandClient(
        scope,
        listOf(CommandClient.ConnectionType.Log, CommandClient.ConnectionType.Groups),
        this,
        localOnly = true,
    )

    // Everything below is guarded by lock.
    private val lock = Any()
    private var context: Context? = null
    private var shareGroups = false
    private var screenOn = false
    private var connecting: Job? = null
    private var clock = ForkLog.Clock(0)
    private val failures = HashMap<String, ArrayDeque<Failure>>()
    private val lastLines = HashMap<String, String>()
    private val announcedAt = HashMap<String, Long>()

    /** The nodes picked by hand, with the selector groups that picked them. */
    private var picks: Map<String, List<String>> = emptyMap()
    private var shown: String? = null

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_ON -> setScreen(true)
                Intent.ACTION_SCREEN_OFF -> setScreen(false)
            }
        }
    }

    private fun activeClient() = if (shareGroups) logClient else fullClient

    /** The service started. */
    fun start(context: Context, shareGroups: Boolean = false) {
        val appContext = context.applicationContext
        if (!channelOn(appContext)) return
        synchronized(lock) {
            if (this.context != null) return
            this.context = appContext
            this.shareGroups = shareGroups
        }
        ContextCompat.registerReceiver(
            appContext,
            screenReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as PowerManager
        setScreen(powerManager.isInteractive)
    }

    /** The service stopped. */
    fun stop() {
        val appContext = synchronized(lock) {
            val appContext = context ?: return
            context = null
            screenOn = false
            connecting?.cancel()
            connecting = null
            logClient.disconnect()
            fullClient.disconnect()
            shareGroups = false
            failures.clear()
            lastLines.clear()
            picks = emptyMap()
            shown = null
            appContext
        }
        runCatching { appContext.unregisterReceiver(screenReceiver) }
        NotificationManagerCompat.from(appContext).cancel(NOTIFICATION_ID)
    }

    private fun setScreen(on: Boolean) {
        synchronized(lock) {
            if (context == null || on == screenOn) return
            screenOn = on
            connecting?.cancel()
            connecting = null
            if (on) {
                connecting = scope.launch { connect() }
            } else {
                activeClient().disconnect()
            }
        }
    }

    private suspend fun connect() {
        // Without the start time, the lines of the backlog could not be told from new ones.
        var startedAt = 0L
        for (attempt in 1..3) {
            startedAt = withContext(Dispatchers.IO) {
                ForkLibbox.startedAt()
            }
            if (startedAt > 0) break
            delay(2_000)
        }
        if (startedAt <= 0) return
        synchronized(lock) {
            if (context == null || !screenOn) return
            clock = ForkLog.Clock(startedAt)
            // Each connection starts with the core's log backlog, so the counts are rebuilt from it.
            failures.clear()
            activeClient().connect()
        }
    }

    override fun updateGroups(newGroups: MutableList<OutboundGroup>) = onGroups(newGroups)

    fun onGroups(newGroups: List<OutboundGroup>) {
        val groupTags = newGroups.mapTo(HashSet()) { it.tag }
        val newPicks = newGroups
            .filter { it.selectable }
            .mapNotNull { group ->
                group.selected?.takeIf { it.isNotEmpty() && it !in groupTags }?.let { it to group.tag }
            }
            .groupBy({ it.first }, { it.second })
        val cancel = synchronized(lock) {
            val appContext = context ?: return
            val changed = (picks.keys - newPicks.keys) + (newPicks.keys - picks.keys)
            for (node in changed) {
                failures.remove(node)
                lastLines.remove(node)
            }
            picks = newPicks
            val node = shown
            if (node != null && node !in newPicks) {
                // switched away from the failing node
                shown = null
                appContext
            } else {
                null
            }
        }
        cancel?.let { NotificationManagerCompat.from(it).cancel(NOTIFICATION_ID) }
    }

    override fun appendLogs(message: List<LogEntry>) {
        val now = System.currentTimeMillis()
        val alert = synchronized(lock) {
            if (context == null) return
            clock.observe(message.map { it.message }, now)
            for (entry in message) {
                if (entry.level > ERROR_LEVEL) continue
                val plain = ForkLog.stripAnsi(entry.message)
                val failure = ForkLog.failure(plain) ?: continue
                if (isLocal(failure.cause)) continue
                val time = clock.timeOf(entry.message) ?: continue
                if (now - time > WINDOW_MS) continue
                failures.getOrPut(failure.outbound) { ArrayDeque() }
                    .addLast(Failure(time, failure.destination.substringBeforeLast(':')))
                lastLines[failure.outbound] = plain
            }
            due(now)
        }
        alert?.let(::announce)
    }

    /** The phone's own network trouble, or a connection given up on: no node's fault. */
    private fun isLocal(cause: String): Boolean {
        val text = cause.lowercase()
        return "missing default interface" in text ||
            "network is unreachable" in text ||
            "context canceled" in text ||
            "operation was canceled" in text
    }

    /** The first node picked by hand that keeps failing and was not announced lately. Holds lock. */
    private fun due(now: Long): Alert? {
        val cutoff = now - WINDOW_MS
        val iterator = failures.values.iterator()
        while (iterator.hasNext()) {
            val list = iterator.next()
            while (list.isNotEmpty() && list.first().time < cutoff) list.removeFirst()
            if (list.isEmpty()) iterator.remove()
        }
        for ((node, groups) in picks) {
            val list = failures[node] ?: continue
            if (list.size < THRESHOLD) continue
            if (list.mapTo(HashSet()) { it.host }.size < DESTINATIONS) continue
            if (now - (announcedAt[node] ?: 0) < QUIET_MS) continue
            announcedAt[node] = now
            shown = node
            return Alert(node, groups, list.size, lastLines[node])
        }
        return null
    }

    private fun announce(alert: Alert) {
        val context = synchronized(lock) { context } ?: return
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        val intent = Intent(context, NodePickerActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(NodePickerActivity.EXTRA_GROUP, alert.groups.first())
        val contentIntent = PendingIntent.getActivity(
            context,
            4,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val reason = alert.line?.let { LogExplainer.explain(it) }?.let { context.getString(it.title) }
        val text = if (reason != null) {
            context.getString(R.string.fork_node_alert_text, alert.count, reason)
        } else {
            context.getString(R.string.fork_node_alert_text_plain, alert.count)
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_fork_switch_node)
            .setContentTitle(context.getString(R.string.fork_node_alert_title, alert.node))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSubText(alert.groups.joinToString(", "))
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        try {
            manager.notify(NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            // The permission was revoked meanwhile.
        }
    }

    /** Creates the channel, and tells whether notifications on it can be shown. */
    private fun channelOn(context: Context): Boolean {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return false
        manager.createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_HIGH)
                .setName(context.getString(R.string.fork_node_alert_channel))
                .build(),
        )
        val channel = manager.getNotificationChannelCompat(CHANNEL_ID)
        return channel == null || channel.importance != NotificationManagerCompat.IMPORTANCE_NONE
    }
}
