package io.nekohasekai.sfa.fork

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import io.nekohasekai.libbox.OutboundGroup
import io.nekohasekai.sfa.Application
import io.nekohasekai.sfa.R
import io.nekohasekai.sfa.bg.ServiceNotification
import io.nekohasekai.sfa.utils.CommandClient

/**
 * Shows the node selected in the first selector group in the service notification,
 * and adds a button that opens [NodePickerActivity].
 */
object NotificationNode {
    /** What the notification's command client subscribes to: upstream's status, plus groups. */
    val connectionTypes = listOf(CommandClient.ConnectionType.Status, CommandClient.ConnectionType.Groups)

    @Volatile
    private var text: String? = null

    /** The content and node of the last status update posted, or null to post the next one. */
    @Volatile
    private var posted: String? = null

    /**
     * Whether a status update with [content] changes the notification. Upstream posts it every
     * second while the screen is on, also when nothing changed, and each post makes SystemUI and
     * every notification listener do work.
     */
    fun changed(content: String): Boolean {
        val key = "$content\n$text"
        if (key == posted) return false
        posted = key
        return true
    }

    /** The notification shows other text now, such as "Starting": post the next status update. */
    fun forgetPosted() {
        posted = null
    }

    fun updateGroups(groups: List<OutboundGroup>) {
        val main = groups.firstOrNull { it.selectable }
        text = main?.let {
            // When the selection is itself a group (such as a urltest group), show its pick too.
            val nested = groups.firstOrNull { group -> group.tag == it.selected }?.selected
            if (nested.isNullOrEmpty()) "${it.tag}: ${it.selected}" else "${it.tag}: ${it.selected} → $nested"
        }
        NodeAlert.onGroups(groups)
        ForkWidget.onNode(Application.application, currentNode(groups))
    }

    /** The node in use: the pick of the first selector group, or the pick of the group it picked. */
    fun currentNode(groups: List<OutboundGroup>): String? {
        val main = groups.firstOrNull { it.selectable } ?: return null
        val nested = groups.firstOrNull { it.tag == main.selected }?.selected
        return nested?.takeIf { it.isNotEmpty() } ?: main.selected?.takeIf { it.isNotEmpty() }
    }

    fun apply(builder: NotificationCompat.Builder): NotificationCompat.Builder = builder.setSubText(text)

    fun addSwitchAction(builder: NotificationCompat.Builder, context: Context) {
        val intent = Intent(context, NodePickerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        builder.addAction(
            NotificationCompat.Action.Builder(
                0,
                context.getString(R.string.fork_switch_node),
                PendingIntent.getActivity(
                    context,
                    1,
                    intent,
                    ServiceNotification.flags,
                ),
            ).build(),
        )
    }

    fun reset() {
        text = null
        posted = null
    }
}
