package io.nekohasekai.sfa.fork

import io.nekohasekai.libbox.newStandaloneCommandClient
import io.nekohasekai.sfa.utils.RemoteControlManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Helpers for the core's log lines. Each line starts with its level and the seconds since the
 * service started, such as `ERROR[1288] `.
 */
object ForkLog {
    private val ANSI = Regex("\u001B\\[[0-9;]*m")
    private val PREFIX = Regex("^((?:\u001B\\[[0-9;]*m)?[A-Z]+(?:\u001B\\[0m)?)\\[(\\d+)]")
    private val FAILURE = Regex("open (?:packet )?connection to (\\S+) using outbound/[\\w-]+\\[(.+?)]: (.+)$")
    private val DURATION = Regex("^[A-Z]+\\[[^\\]]*] \\[\\d+ ([^\\]\\s]+)]")

    fun stripAnsi(message: String): String = ANSI.replace(message, "")

    /** The seconds since the service started, from the line's prefix. */
    fun seconds(message: String): Long? = PREFIX.find(message)?.groupValues?.get(2)?.toLongOrNull()

    /** How long the connection of the line had been open, such as `5.0s`. Takes a line without colors. */
    fun duration(plain: String): String? = DURATION.find(plain)?.groupValues?.get(1)

    /** A connection the core failed to open. */
    class Failure(val destination: String, val outbound: String, val cause: String)

    /** The failed connection in the line, such as `open connection to x:443 using outbound/vless[pp]: …`. Takes a line without colors. */
    fun failure(plain: String): Failure? = FAILURE.find(plain)?.let {
        Failure(destination = it.groupValues[1], outbound = it.groupValues[2], cause = it.groupValues[3])
    }

    /** When the service the logs come from started, in epoch milliseconds, or 0 when unknown. */
    suspend fun loadStartedAt(): Long {
        if (RemoteControlManager.remoteServer.value != null) {
            return RemoteControlManager.startedAt.value ?: 0
        }
        return withContext(Dispatchers.IO) {
            runCatching { checkNotNull(newStandaloneCommandClient()).use { it.getStartedAt() } }.getOrDefault(0L)
        }
    }

    /**
     * Turns the seconds in log lines into clock times. The core counts them from a moment just
     * before the service reports itself started, so lines that arrive as they are written
     * narrow the estimate down.
     */
    class Clock(startedAt: Long) {
        private var base = startedAt
        private val format = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

        val known get() = base > 0

        /** Learns from a batch of lines received at [receivedAt]. */
        fun observe(messages: List<String>, receivedAt: Long = System.currentTimeMillis()) {
            if (!known) return
            for (message in messages) {
                val seconds = seconds(message) ?: continue
                val latest = receivedAt - seconds * 1000
                if (latest < base) base = latest
            }
        }

        /** The time the line was written, in epoch milliseconds. */
        fun timeOf(message: String): Long? {
            if (!known) return null
            return seconds(message)?.let { base + it * 1000 }
        }

        /** The line with its `[1288]` replaced by the clock time, such as `[21:04:12]`. */
        fun withClockTime(message: String): String {
            if (!known) return message
            val match = PREFIX.find(message) ?: return message
            val seconds = match.groupValues[2].toLongOrNull() ?: return message
            val time = format.format(Date(base + seconds * 1000))
            return message.replaceRange(match.range, "${match.groupValues[1]}[$time]")
        }
    }
}
