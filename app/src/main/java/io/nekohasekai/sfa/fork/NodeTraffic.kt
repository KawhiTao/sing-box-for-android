package io.nekohasekai.sfa.fork

import android.content.Context
import android.util.AtomicFile
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DataUsage
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.nekohasekai.libbox.Connection
import io.nekohasekai.libbox.ConnectionEvent
import io.nekohasekai.libbox.ConnectionEvents
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.sfa.R
import io.nekohasekai.sfa.utils.CommandClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.time.LocalDate
import java.util.TreeMap

/**
 * Counts how much traffic each node carried, per day, from the core's connection events while
 * the service runs, and keeps the last [KEEP_DAYS] days in a file. The node of a connection is
 * the outbound at the end of its group chain, such as la-reality behind PROXY and AUTO-BEST.
 * Direct, blocked and DNS connections are not counted.
 *
 * The bytes are those the apps sent and received: a node also carries its protocol's own bytes,
 * so a VPS panel shows a little more.
 */
object NodeTraffic : CommandClient.Handler {
    enum class Period(val label: Int) {
        TODAY(R.string.fork_node_traffic_today),
        MONTH(R.string.fork_node_traffic_month),
    }

    class Row(val node: String, val uplink: Long, val downlink: Long) {
        val total get() = uplink + downlink
    }

    private const val FILE_NAME = "fork_node_traffic.json"
    private const val KEEP_DAYS = 62L
    private const val SAVE_MS = 60_000L
    private const val RETRY_MS = 3_000L
    private const val RETRY_MAX_MS = 5 * 60_000L

    /** More than the 1000 closed connections the core keeps, and lists again on a reconnect. */
    private const val CLOSED_KEPT = 1500

    /** Outbound types that are no node. */
    private val SKIPPED = setOf("direct", "block", "dns")

    /** A connection, and how much of it was counted. */
    private class Entry(val node: String) {
        var uplink = 0L
        var downlink = 0L
        var closed = false
        var listed = true
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val client = CommandClient(scope, CommandClient.ConnectionType.Connections, this, localOnly = true)

    /** One task at a time reads or writes the file. */
    private val fileLock = Mutex()

    // Everything below is guarded by lock.
    private val lock = Any()
    private var context: Context? = null
    private var loaded = false
    private var dirty = false
    private var worker: Job? = null
    private var retry: Job? = null
    private var failures = 0

    /** Day (ISO date) → node → [uplink, downlink]. */
    private val days = TreeMap<String, HashMap<String, LongArray>>()
    private val entries = HashMap<String, Entry>()
    private val closedIds = ArrayDeque<String>()

    /** The service started. */
    fun start(context: Context) {
        val appContext = context.applicationContext
        synchronized(lock) {
            if (this.context != null) return
            this.context = appContext
            failures = 0
            worker = scope.launch {
                fileLock.withLock { withContext(Dispatchers.IO) { load(appContext) } }
                connect()
                while (true) {
                    delay(SAVE_MS)
                    fileLock.withLock { withContext(Dispatchers.IO) { save(appContext) } }
                }
            }
        }
    }

    /** The service stopped. */
    fun stop() {
        val appContext = synchronized(lock) {
            val appContext = context ?: return
            context = null
            worker?.cancel()
            worker = null
            retry?.cancel()
            retry = null
            client.disconnect()
            entries.clear()
            closedIds.clear()
            appContext
        }
        scope.launch { fileLock.withLock { withContext(Dispatchers.IO) { save(appContext) } } }
    }

    /** The nodes by traffic, most first. */
    fun rows(period: Period): List<Row> {
        val today = LocalDate.now()
        val from = when (period) {
            Period.TODAY -> today
            Period.MONTH -> today.withDayOfMonth(1)
        }
        val totals = HashMap<String, LongArray>()
        synchronized(lock) {
            for (nodes in days.subMap(from.toString(), true, today.toString(), true).values) {
                for ((node, bytes) in nodes) {
                    val sum = totals.getOrPut(node) { LongArray(2) }
                    sum[0] += bytes[0]
                    sum[1] += bytes[1]
                }
            }
        }
        return totals.map { (node, bytes) -> Row(node, bytes[0], bytes[1]) }.sortedByDescending { it.total }
    }

    private fun connect() {
        synchronized(lock) {
            if (context == null) return
            client.connect()
        }
    }

    override fun onConnectionError(message: String) {
        // The stream also ends when the core reloads its profile: follow the new one.
        synchronized(lock) {
            if (context == null || retry?.isActive == true) return
            val wait = (RETRY_MS shl failures.coerceAtMost(7)).coerceAtMost(RETRY_MAX_MS)
            failures++
            retry = scope.launch {
                delay(wait)
                connect()
            }
        }
    }

    override fun writeConnectionEvents(events: ConnectionEvents) {
        val today = LocalDate.now().toString()
        synchronized(lock) {
            if (context == null || !loaded) return
            failures = 0
            val reset = events.reset
            if (reset) entries.values.forEach { it.listed = false }
            val iterator = events.iterator()
            while (iterator.hasNext()) {
                val event = iterator.next()
                when (event.type.toLong()) {
                    Libbox.ConnectionEventNew -> event.connection?.let { opened(event.id, it, today) }
                    Libbox.ConnectionEventUpdate -> entries[event.id]?.let {
                        count(it, today, it.uplink + event.uplinkDelta, it.downlink + event.downlinkDelta)
                    }
                    Libbox.ConnectionEventClosed -> closed(event, today)
                }
            }
            if (reset) {
                // A (re)connect lists every connection the core still knows: the others are gone.
                entries.values.removeAll { !it.listed }
                closedIds.removeAll { it !in entries }
            }
        }
    }

    /** Holds lock. */
    private fun opened(id: String, connection: Connection, today: String) {
        if (connection.outboundType in SKIPPED || connection.outbound.isEmpty()) return
        val entry = entries.getOrPut(id) { Entry(connection.outbound) }
        entry.listed = true
        count(entry, today, connection.uplinkTotal, connection.downlinkTotal)
        if (connection.closedAt > 0) markClosed(id, entry)
    }

    /** Holds lock. */
    private fun closed(event: ConnectionEvent, today: String) {
        val connection = event.connection
        val entry = entries[event.id]
            ?: connection
                ?.takeIf { it.outboundType !in SKIPPED && it.outbound.isNotEmpty() }
                ?.let { Entry(it.outbound).also { entry -> entries[event.id] = entry } }
            ?: return
        if (connection != null) count(entry, today, connection.uplinkTotal, connection.downlinkTotal)
        markClosed(event.id, entry)
    }

    /** Adds what the connection moved since it was last counted, given its totals. Holds lock. */
    private fun count(entry: Entry, day: String, uplink: Long, downlink: Long) {
        val up = (uplink - entry.uplink).coerceAtLeast(0)
        val down = (downlink - entry.downlink).coerceAtLeast(0)
        if (up == 0L && down == 0L) return
        entry.uplink += up
        entry.downlink += down
        val bytes = days.getOrPut(day) { HashMap() }.getOrPut(entry.node) { LongArray(2) }
        bytes[0] += up
        bytes[1] += down
        dirty = true
    }

    /** Holds lock. */
    private fun markClosed(id: String, entry: Entry) {
        if (entry.closed) return
        entry.closed = true
        closedIds.addLast(id)
        while (closedIds.size > CLOSED_KEPT) entries.remove(closedIds.removeFirst())
    }

    private fun file(context: Context) = AtomicFile(File(context.filesDir, FILE_NAME))

    private fun load(context: Context) {
        if (synchronized(lock) { loaded }) return
        val loadedDays = TreeMap<String, HashMap<String, LongArray>>()
        try {
            val json = JSONObject(file(context).readFully().decodeToString()).getJSONObject("days")
            for (day in json.keys()) {
                val nodes = json.getJSONObject(day)
                val map = HashMap<String, LongArray>()
                for (node in nodes.keys()) {
                    val bytes = nodes.getJSONArray(node)
                    map[node] = longArrayOf(bytes.getLong(0), bytes.getLong(1))
                }
                loadedDays[day] = map
            }
        } catch (_: Exception) {
            // no file yet, or one that cannot be read: start over
            loadedDays.clear()
        }
        synchronized(lock) {
            if (loaded) return
            days.putAll(loadedDays)
            loaded = true
        }
    }

    private fun save(context: Context) {
        val text = synchronized(lock) {
            if (!dirty) return
            dirty = false
            days.headMap(LocalDate.now().minusDays(KEEP_DAYS - 1).toString()).clear()
            val json = JSONObject()
            for ((day, nodes) in days) {
                val nodesJson = JSONObject()
                for ((node, bytes) in nodes) nodesJson.put(node, JSONArray().put(bytes[0]).put(bytes[1]))
                json.put(day, nodesJson)
            }
            JSONObject().put("days", json).toString()
        }
        val file = file(context)
        var stream: FileOutputStream? = null
        try {
            stream = file.startWrite()
            stream.write(text.encodeToByteArray())
            file.finishWrite(stream)
        } catch (_: IOException) {
            stream?.let(file::failWrite)
            synchronized(lock) { dirty = true }
        }
    }
}

private const val SHOWN_ROWS = 5

/** How much traffic each node carried today or this month. */
@Composable
fun NodeTrafficCard(modifier: Modifier = Modifier) {
    var period by rememberSaveable { mutableStateOf(NodeTraffic.Period.TODAY) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    // starts with the current rows, so the card does not flash "no traffic" first
    val rows by produceState(initialValue = remember { NodeTraffic.rows(period) }, period) {
        while (true) {
            value = withContext(Dispatchers.Default) { NodeTraffic.rows(period) }
            delay(2_000)
        }
    }

    ForkCard(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ForkCardTitle(
                    icon = Icons.Outlined.DataUsage,
                    title = stringResource(R.string.fork_node_traffic),
                    modifier = Modifier.weight(1f),
                )
                Spacer(modifier = Modifier.width(8.dp))
                PeriodTabs(period = period, onSelect = { period = it })
            }
            Spacer(modifier = Modifier.height(4.dp))
            if (rows.isEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.fork_node_traffic_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                val most = rows.first().total.coerceAtLeast(1)
                for (row in if (expanded) rows else rows.take(SHOWN_ROWS)) {
                    Spacer(modifier = Modifier.height(12.dp))
                    NodeTrafficRow(row, share = row.total.toFloat() / most)
                }
                if (rows.size > SHOWN_ROWS) {
                    Spacer(modifier = Modifier.height(4.dp))
                    TextButton(
                        onClick = { expanded = !expanded },
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                    ) {
                        Text(
                            if (expanded) {
                                stringResource(R.string.fork_node_traffic_less)
                            } else {
                                stringResource(R.string.fork_node_traffic_all, rows.size)
                            },
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = stringResource(R.string.fork_node_traffic_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Today or this month, as two small tabs on a track. */
@Composable
private fun PeriodTabs(period: NodeTraffic.Period, onSelect: (NodeTraffic.Period) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val dark = isSystemInDarkTheme()
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (dark) scheme.surfaceContainerHigh else scheme.surfaceContainer)
            .padding(3.dp)
            .selectableGroup(),
    ) {
        for (item in NodeTraffic.Period.entries) {
            val selected = item == period
            Text(
                text = stringResource(item.label),
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) scheme.primary else scheme.onSurfaceVariant,
                maxLines = 1,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(
                        when {
                            !selected -> Color.Transparent
                            dark -> scheme.surfaceBright
                            else -> scheme.surfaceContainerLowest
                        },
                    )
                    .selectable(selected = selected, role = Role.Tab, onClick = { onSelect(item) })
                    .padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun NodeTrafficRow(row: NodeTraffic.Row, share: Float) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = row.node,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = Libbox.formatBytes(row.total),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(ForkCardStyle.tint()),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(share.coerceIn(0f, 1f))
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(3.dp))
                    .background(MaterialTheme.colorScheme.primary),
            )
        }
    }
}
