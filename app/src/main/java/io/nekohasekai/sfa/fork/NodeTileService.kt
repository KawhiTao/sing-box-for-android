package io.nekohasekai.sfa.fork

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import io.nekohasekai.libbox.OutboundGroup
import io.nekohasekai.sfa.R
import io.nekohasekai.sfa.bg.ServiceConnection
import io.nekohasekai.sfa.constant.Status
import io.nekohasekai.sfa.utils.CommandClient
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * A quick settings tile that shows the node in use and opens [NodePickerActivity].
 * It follows the service only while the quick settings panel shows it.
 *
 * The node is the tile's label, not its subtitle: some vendor panels, such as vivo's
 * OriginOS, show only the label.
 */
@RequiresApi(24)
class NodeTileService :
    TileService(),
    ServiceConnection.Callback,
    CommandClient.Handler {
    private val scope = MainScope()
    private val connection = ServiceConnection(this, this)
    private val groupsClient = CommandClient(scope, CommandClient.ConnectionType.Groups, this, localOnly = true)

    // Touched only on the main thread. Start from the last known state, so the panel
    // does not show a stale label while the service reports back.
    private var listening = false
    private var status = lastStatus
    private var node: String? = lastNode
    private var groupsConnected = false

    override fun onStartListening() {
        super.onStartListening()
        listening = true
        connection.connect()
        render()
    }

    override fun onStopListening() {
        listening = false
        syncGroups()
        connection.disconnect()
        super.onStopListening()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onServiceStatusChanged(status: Status) {
        scope.launch {
            this@NodeTileService.status = status
            if (status != Status.Started) node = null
            remember()
            syncGroups()
            render()
        }
    }

    override fun updateGroups(newGroups: MutableList<OutboundGroup>) {
        val current = NotificationNode.currentNode(newGroups)
        scope.launch {
            node = current
            remember()
            render()
        }
    }

    override fun onConnectionError(message: String) {
        scope.launch {
            // try again when the panel opens next time, or the service restarts
            groupsConnected = false
        }
    }

    private fun syncGroups() {
        val wanted = listening && status == Status.Started
        if (wanted && !groupsConnected) {
            groupsConnected = true
            groupsClient.connect()
        } else if (!wanted && groupsConnected) {
            groupsConnected = false
            groupsClient.disconnect()
        }
    }

    private fun remember() {
        lastStatus = status
        lastNode = node
    }

    private fun render() {
        val tile = qsTile ?: return
        val started = status == Status.Started
        val node = node.takeIf { started }
        tile.state = if (started) Tile.STATE_ACTIVE else Tile.STATE_UNAVAILABLE
        tile.label = node ?: getString(R.string.fork_switch_node)
        if (Build.VERSION.SDK_INT >= 29) {
            tile.subtitle = when {
                !started -> getString(R.string.service_not_started)
                node != null -> getString(R.string.fork_switch_node)
                else -> null
            }
        }
        tile.updateTile()
    }

    override fun onClick() {
        if (status != Status.Started) return
        val keyguardManager = getSystemService(KEYGUARD_SERVICE) as KeyguardManager
        if (keyguardManager.isKeyguardLocked) {
            unlockAndRun { openPicker() }
        } else {
            openPicker()
        }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openPicker() {
        val intent = Intent(this, NodePickerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(
                PendingIntent.getActivity(
                    this,
                    3,
                    intent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private companion object {
        @Volatile
        var lastStatus = Status.Stopped

        @Volatile
        var lastNode: String? = null
    }
}
