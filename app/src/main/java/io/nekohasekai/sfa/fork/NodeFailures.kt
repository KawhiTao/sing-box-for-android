package io.nekohasekai.sfa.fork

import io.nekohasekai.libbox.LogEntry
import io.nekohasekai.sfa.utils.CommandClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Counts, per outbound, the connections the core failed to open in the last 10 minutes, from
 * the error lines in its log ("open connection to … using outbound/type[tag]: …"). It listens
 * only while a screen that shows the counts is open; the core's log backlog covers the time
 * before that. A restart of the service starts the counts over.
 */
object NodeFailures : CommandClient.Handler {
    const val WINDOW_MINUTES = 10
    private const val WINDOW_MS = WINDOW_MINUTES * 60 * 1000L

    /** The log level of error lines: panic 0, fatal 1, error 2. */
    private const val ERROR_LEVEL = 2

    /** How often old failures age out of the counts, and a lost connection is retried. */
    private const val TICK_MS = 5_000L

    /** A connection attempt that has not reported back by then is retried. */
    private const val CONNECT_TIMEOUT_MS = 30_000L

    /** Keeps a node that fails nonstop from filling the memory. */
    private const val MAX_FAILURES = 20_000

    private enum class Link { IDLE, CONNECTING, CONNECTED }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val client = CommandClient(scope, CommandClient.ConnectionType.Log, this)
    private val lock = Any()
    private val failures = ArrayDeque<Pair<Long, String>>()
    private var clock = ForkLog.Clock(0)
    private var users = 0
    private var session: Job? = null

    @Volatile
    private var link = Link.IDLE
    private var connectingSince = 0L

    private val _counts = MutableStateFlow<Map<String, Int>>(emptyMap())

    /** Recent failures by outbound tag. */
    val counts: StateFlow<Map<String, Int>> = _counts

    fun acquire() {
        synchronized(lock) {
            users++
            if (users > 1) return
            session = scope.launch {
                while (isActive) {
                    val stuck = link == Link.CONNECTING &&
                        System.currentTimeMillis() - connectingSince > CONNECT_TIMEOUT_MS
                    // Also reconnects after the service restarts.
                    if (link == Link.IDLE || stuck) connect()
                    publish()
                    delay(TICK_MS)
                }
            }
        }
    }

    private suspend fun connect() {
        val startedAt = ForkLog.loadStartedAt()
        synchronized(lock) {
            // release() may have run meanwhile
            if (users == 0) return
            clock = ForkLog.Clock(startedAt)
            // Each connection starts with the core's log backlog, so the counts are rebuilt from it.
            failures.clear()
            connectingSince = System.currentTimeMillis()
            link = Link.CONNECTING
            client.connect()
        }
    }

    override fun onConnected() {
        link = Link.CONNECTED
    }

    override fun onDisconnected() {
        // connect() reports the connection it replaces as disconnected, while the new one is on its way.
        if (link == Link.CONNECTED) link = Link.IDLE
    }

    override fun onConnectionError(message: String) {
        link = Link.IDLE
    }

    fun release() {
        synchronized(lock) {
            users--
            if (users > 0) return
            users = 0
            session?.cancel()
            session = null
            client.disconnect()
            link = Link.IDLE
            failures.clear()
        }
        _counts.value = emptyMap()
    }

    override fun appendLogs(message: List<LogEntry>) {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            clock.observe(message.map { it.message }, now)
            for (entry in message) {
                if (entry.level > ERROR_LEVEL) continue
                val failure = ForkLog.failure(ForkLog.stripAnsi(entry.message)) ?: continue
                failures.addLast((clock.timeOf(entry.message) ?: now) to failure.outbound)
            }
            while (failures.size > MAX_FAILURES) failures.removeFirst()
        }
        publish()
    }

    override fun clearLogs() {
        synchronized(lock) { failures.clear() }
        publish()
    }

    private fun publish() {
        val cutoff = System.currentTimeMillis() - WINDOW_MS
        val counts = synchronized(lock) {
            while (failures.isNotEmpty() && failures.first().first < cutoff) {
                failures.removeFirst()
            }
            failures.groupingBy { it.second }.eachCount()
        }
        _counts.value = counts
    }
}
