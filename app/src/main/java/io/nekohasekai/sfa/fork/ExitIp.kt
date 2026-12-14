package io.nekohasekai.sfa.fork

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import io.nekohasekai.libbox.OutboundGroup
import io.nekohasekai.sfa.R
import io.nekohasekai.sfa.utils.CommandClient
import io.nekohasekai.sfa.utils.HTTPClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.EOFException
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.util.Locale
import javax.net.ssl.SSLException

/**
 * Finds the public address the service's traffic leaves from, with its country, by asking an
 * address lookup service. The app's own connections go through the service like any other app's,
 * so the answer is the exit of the node the rules pick for that service.
 *
 * The address is looked up again when the routing changes: a node is selected, the mode changes or
 * the service restarts.
 */
object ExitIp {
    data class Info(val ip: String, val countryCode: String?, val city: String?, val org: String?)

    enum class Problem { TIMEOUT, CUT_OFF, DNS, OTHER }

    data class State(
        val info: Info? = null,
        val checking: Boolean = false,
        /** Why the last lookup failed, or null. */
        val problem: Problem? = null,
        val error: String? = null,
    )

    private const val TIMEOUT_MS = 6_000

    /** No further lookup service is tried after this long, so a dead node does not keep the card busy. */
    private const val GIVE_UP_MS = 10_000L

    /** Waits for the routing to settle: a switch can change several groups one after another. */
    private const val SETTLE_MS = 1_000L

    /**
     * A service that has just started can still cut connections off while it finds the network,
     * so the first lookup waits until it has run this long.
     */
    private const val WARM_UP_MS = 3_000L

    /** A lookup that failed quickly is tried once more after this long, in case it was a hiccup. */
    private const val RETRY_DELAY_MS = 2_000L

    /** A result for the same routing is looked up again after this long. */
    private const val FRESH_MS = 10 * 60_000L

    /** A failure for the same routing is tried again after this long. */
    private const val RETRY_MS = 30_000L

    // Only the main thread touches the fields below.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    private var session: Long? = null
    private var groups = ""
    private var mode = ""
    private var checkedRouting: String? = null
    private var checkedAt = 0L
    private var job: Job? = null
    private var jobRouting: String? = null

    private val routing get() = "$session|$mode|$groups"

    /** The card is shown for the service that started at [startedAt]. */
    fun onShown(startedAt: Long?) {
        if (startedAt != session) {
            session = startedAt
            // another run of the service, perhaps with another profile
            job?.cancel()
            checkedRouting = null
            _state.value = State()
        }
        changed()
    }

    fun onGroups(newGroups: List<OutboundGroup>) {
        val signature = newGroups.joinToString(";") { "${it.tag}=${it.selected}" }
        scope.launch {
            if (signature == groups) return@launch
            groups = signature
            changed()
        }
    }

    fun onMode(newMode: String) {
        if (newMode == mode) return
        mode = newMode
        changed()
    }

    /** Looks the address up again now. */
    fun refresh() {
        start(settle = false)
    }

    private fun changed() {
        val routing = routing
        if (job?.isActive == true) {
            if (jobRouting == routing) return
        } else if (checkedRouting == routing) {
            val keep = if (_state.value.problem == null) FRESH_MS else RETRY_MS
            if (System.currentTimeMillis() - checkedAt < keep) return
        }
        start(settle = true)
    }

    private fun start(settle: Boolean) {
        job?.cancel()
        val routing = routing
        jobRouting = routing
        _state.value = _state.value.copy(checking = true)
        val warmUp = (session ?: 0) + WARM_UP_MS - System.currentTimeMillis()
        job = scope.launch {
            delay(maxOf(if (settle) SETTLE_MS else 0, warmUp))
            var result = withContext(Dispatchers.IO) { runCatching { lookup() } }
            val failure = result.exceptionOrNull()
            if (failure != null && problemOf(failure) != Problem.TIMEOUT) {
                delay(RETRY_DELAY_MS)
                result = withContext(Dispatchers.IO) { runCatching { lookup() } }
            }
            checkedRouting = routing
            checkedAt = System.currentTimeMillis()
            _state.value = result.fold(
                onSuccess = { State(info = it) },
                onFailure = { State(problem = problemOf(it), error = it.message ?: it.javaClass.simpleName) },
            )
        }
    }

    private fun problemOf(error: Throwable): Problem = when {
        error is SocketTimeoutException -> Problem.TIMEOUT
        error is UnknownHostException -> Problem.DNS
        // The service accepts the connection at once and cuts it off when the node fails.
        error is EOFException || error is SocketException || error is SSLException -> Problem.CUT_OFF
        error.message?.contains("end of stream") == true -> Problem.CUT_OFF
        else -> Problem.OTHER
    }

    private class Provider(val url: String, val parse: (JSONObject) -> Info?)

    private val providers = listOf(
        Provider("https://ipinfo.io/json") { json ->
            Info(
                ip = json.optString("ip"),
                countryCode = json.text("country"),
                city = json.text("city") ?: json.text("region"),
                org = json.text("org"),
            )
        },
        Provider("https://ipwho.is/") { json ->
            if (!json.optBoolean("success", true)) return@Provider null
            val connection = json.optJSONObject("connection")
            val asn = connection?.optLong("asn")?.takeIf { it > 0 }
            val org = connection?.text("org") ?: connection?.text("isp")
            Info(
                ip = json.optString("ip"),
                countryCode = json.text("country_code"),
                city = json.text("city") ?: json.text("region"),
                org = listOfNotNull(asn?.let { "AS$it" }, org).joinToString(" ").ifEmpty { null },
            )
        },
        Provider("https://api.ip.sb/geoip") { json ->
            val asn = json.optLong("asn").takeIf { it > 0 }
            val org = json.text("asn_organization") ?: json.text("isp")
            Info(
                ip = json.optString("ip"),
                countryCode = json.text("country_code"),
                city = json.text("city") ?: json.text("region"),
                org = listOfNotNull(asn?.let { "AS$it" }, org).joinToString(" ").ifEmpty { null },
            )
        },
    )

    private fun JSONObject.text(name: String): String? = optString(name).trim().takeIf { it.isNotEmpty() }

    /**
     * Asks the lookup services in turn: one that refuses or answers nonsense is skipped. A
     * connection that times out or is cut off means the node is the problem, so that ends it.
     */
    private fun lookup(): Info {
        val started = System.currentTimeMillis()
        var lastError: Exception? = null
        for (provider in providers) {
            if (lastError != null && System.currentTimeMillis() - started > GIVE_UP_MS) break
            try {
                val info = provider.parse(JSONObject(get(provider.url)))
                if (info != null && info.ip.isNotEmpty()) return info
                lastError = IOException("no address in the answer of ${URL(provider.url).host}")
            } catch (e: Exception) {
                if (problemOf(e) != Problem.OTHER) throw e
                lastError = e
            }
        }
        throw lastError ?: IOException("no lookup service")
    }

    private fun get(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.useCaches = false
            connection.setRequestProperty("User-Agent", HTTPClient.userAgent)
            connection.setRequestProperty("Accept", "application/json")
            // A pooled connection would still go through the node that was in use when it was opened.
            connection.setRequestProperty("Connection", "close")
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                throw IOException("HTTP $code from ${connection.url.host}")
            }
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    /** A two-letter country code in capitals, such as US, or null if [countryCode] is not one. */
    fun code(countryCode: String?): String? {
        val code = countryCode?.trim()?.uppercase(Locale.ROOT) ?: return null
        return code.takeIf { it.length == 2 && it.all { c -> c in 'A'..'Z' } }
    }

    /** The country's name in the user's language, such as 美国 for US. */
    fun countryName(countryCode: String?): String? {
        if (countryCode.isNullOrEmpty()) return null
        val name = runCatching { Locale.Builder().setRegion(countryCode).build().displayCountry }.getOrNull()
        return name?.takeIf { it.isNotEmpty() } ?: countryCode
    }
}

/**
 * Shows the address the service's traffic leaves from. [commandClient] reports the selected nodes,
 * [mode] is the core's routing mode and [startedAt] tells the runs of the service apart.
 */
@Composable
fun ExitIpCard(commandClient: CommandClient?, mode: String, startedAt: Long?, modifier: Modifier = Modifier) {
    val state by ExitIp.state.collectAsState()
    DisposableEffect(commandClient) {
        val handler = object : CommandClient.Handler {
            override fun updateGroups(newGroups: MutableList<OutboundGroup>) {
                ExitIp.onGroups(newGroups)
            }
        }
        commandClient?.addHandler(handler)
        onDispose { commandClient?.removeHandler(handler) }
    }
    LaunchedEffect(startedAt) { ExitIp.onShown(startedAt) }
    LaunchedEffect(mode) { ExitIp.onMode(mode) }

    ForkCard(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ForkCardTitle(
                    icon = Icons.Outlined.Public,
                    title = stringResource(R.string.fork_exit_ip),
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = ExitIp::refresh, enabled = !state.checking) {
                    if (state.checking) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = stringResource(R.string.fork_exit_ip_refresh),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(2.dp))
            Column(modifier = Modifier.padding(end = 8.dp)) {
                val info = state.info
                when {
                    info != null -> ExitIpInfo(info)

                    state.problem != null -> Text(
                        text = when (state.problem) {
                            ExitIp.Problem.TIMEOUT -> stringResource(R.string.fork_exit_ip_timeout)
                            ExitIp.Problem.CUT_OFF -> stringResource(R.string.fork_exit_ip_cut_off)
                            ExitIp.Problem.DNS -> stringResource(R.string.fork_exit_ip_dns)
                            else -> stringResource(R.string.fork_exit_ip_failed, state.error.orEmpty().take(160))
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )

                    else -> Text(
                        text = stringResource(R.string.fork_exit_ip_checking),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** The place in large type, with the country's code on a badge, and the address with its network below. */
@Composable
private fun ExitIpInfo(info: ExitIp.Info) {
    val code = ExitIp.code(info.countryCode)
    val place = listOfNotNull(ExitIp.countryName(code), info.city).joinToString(" · ")
    if (code != null || place.isNotEmpty()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (code != null) {
                Text(
                    text = code,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .background(ForkCardStyle.tint())
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
                Spacer(modifier = Modifier.width(10.dp))
            }
            Text(
                text = place,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
    }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    SelectionContainer {
        Text(
            text = buildAnnotatedString {
                append(info.ip)
                if (info.org != null) withStyle(SpanStyle(color = muted)) { append(" · ${info.org}") }
            },
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
