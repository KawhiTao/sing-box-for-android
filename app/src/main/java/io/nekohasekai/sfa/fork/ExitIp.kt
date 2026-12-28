package io.nekohasekai.sfa.fork

import android.content.Context
import android.graphics.Paint
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.nekohasekai.libbox.OutboundGroup
import io.nekohasekai.sfa.R
import io.nekohasekai.sfa.ktx.clipboardText
import io.nekohasekai.sfa.utils.CommandClient
import io.nekohasekai.sfa.utils.HTTPClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.EOFException
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference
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
        /** When [info] was looked up. */
        val updatedAt: Long = 0L,
        val checking: Boolean = false,
        /** Why the last lookup failed, or null. */
        val problem: Problem? = null,
        val error: String? = null,
    )

    private const val TIMEOUT_MS = 4_500

    /** All lookup services run together; stop waiting after this long so a dead node does not keep the card busy. */
    private const val GIVE_UP_MS = 6_500L

    /** Wait up to this long after the first answer arrives so other services can confirm consensus. */
    private const val CONSENSUS_WAIT_MS = 2_500L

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
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    private var session: Long? = null
    private var groups = ""
    private var mode = ""
    private var networkKey = ""
    private var checkedRouting: String? = null
    private var checkedAt = 0L
    private var job: Job? = null
    private var jobRouting: String? = null

    private val routing get() = "$session|$mode|$groups|$networkKey"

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

    fun onNetworkChanged(key: String) {
        scope.launch {
            if (key == networkKey) return@launch
            val hadNetwork = networkKey.isNotEmpty()
            networkKey = key
            if (hadNetwork && key.isNotEmpty()) {
                changed()
            }
        }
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
            var result = runLookup()
            val failure = result.exceptionOrNull()
            if (failure != null && problemOf(failure) != Problem.TIMEOUT) {
                delay(RETRY_DELAY_MS)
                result = runLookup()
            }
            checkedRouting = routing
            checkedAt = System.currentTimeMillis()
            _state.value = result.fold(
                onSuccess = { State(info = it, updatedAt = checkedAt) },
                onFailure = { State(problem = problemOf(it), error = it.message ?: it.javaClass.simpleName) },
            )
        }
    }

    private suspend fun runLookup(): Result<Info> = try {
        Result.success(withContext(Dispatchers.IO) { lookup() })
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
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
        Provider("https://api.ip.sb/geoip") { json ->
            val asn = json.optLong("asn").takeIf { it > 0 }
            val org = json.text("asn_organization") ?: json.text("organization") ?: json.text("isp")
            Info(
                ip = json.text("ip").orEmpty(),
                countryCode = json.text("country_code"),
                city = json.text("city") ?: json.text("region"),
                org = listOfNotNull(asn?.let { "AS$it" }, org).joinToString(" ").ifEmpty { null },
            )
        },
        Provider("https://ipwho.is/") { json ->
            if (!json.optBoolean("success", true)) return@Provider null
            val connection = json.optJSONObject("connection")
            val asn = connection?.optLong("asn")?.takeIf { it > 0 }
            val org = connection?.text("org") ?: connection?.text("isp")
            Info(
                ip = json.text("ip").orEmpty(),
                countryCode = json.text("country_code"),
                city = json.text("city") ?: json.text("region"),
                org = listOfNotNull(asn?.let { "AS$it" }, org).joinToString(" ").ifEmpty { null },
            )
        },
        Provider("https://ipinfo.io/json") { json ->
            Info(
                ip = json.text("ip").orEmpty(),
                countryCode = json.text("country"),
                city = json.text("city") ?: json.text("region"),
                org = json.text("org"),
            )
        },
    )

    internal data class ProviderAnswer(val priority: Int, val info: Info)

    private sealed interface ProviderOutcome {
        data class Success(val answer: ProviderAnswer) : ProviderOutcome
        data class Failure(val priority: Int, val error: Exception) : ProviderOutcome
    }

    internal fun hasEarlyConsensus(answers: List<ProviderAnswer>, totalProviders: Int): Boolean {
        val majority = totalProviders / 2 + 1
        return answers
            .mapNotNull { answer ->
                val cc = code(answer.info.countryCode) ?: return@mapNotNull null
                answer.info.ip to cc
            }
            .groupingBy { it }
            .eachCount()
            .values
            .any { it >= majority }
    }

    internal fun selectConsensus(answers: List<ProviderAnswer>): Info {
        require(answers.isNotEmpty())
        val ordered = answers.sortedBy { it.priority }

        // If at least two providers reported the same IP, discard minority IPs (e.g. split routing).
        val ipWinner = ordered
            .groupBy { it.info.ip }
            .values
            .filter { it.size >= 2 }
            .maxWithOrNull(
                compareBy<List<ProviderAnswer>> { it.size }
                    .thenBy { -it.first().priority },
            )
        val pool = ipWinner ?: ordered

        val withCountry = pool.mapNotNull { answer ->
            code(answer.info.countryCode)?.let { cc -> cc to answer }
        }
        if (withCountry.isEmpty()) {
            val primary = pool.first().info
            return primary.copy(
                city = primary.city ?: pool.firstNotNullOfOrNull { it.info.city },
                org = primary.org ?: pool.firstNotNullOfOrNull { it.info.org },
            )
        }

        val winningGroup = withCountry
            .groupBy({ it.first }, { it.second })
            .values
            .maxWith(
                compareBy<List<ProviderAnswer>> { it.size }
                    .thenBy { -it.first().priority },
            )

        val primary = winningGroup.first().info
        return primary.copy(
            countryCode = code(primary.countryCode),
            city = primary.city ?: winningGroup.firstNotNullOfOrNull { it.info.city },
            org = primary.org ?: winningGroup.firstNotNullOfOrNull { it.info.org },
        )
    }

    private fun JSONObject.text(name: String): String? = optString(name).trim().takeIf { it.isNotEmpty() }

    /**
     * Asks all lookup services at once and picks the majority country for the exit address, so a
     * single database mislabeling a broadcast IP does not override the others. Returns as soon as a
     * majority agrees or after [CONSENSUS_WAIT_MS] past the first answer.
     */
    private suspend fun lookup(): Info {
        val started = System.currentTimeMillis()
        val channel = Channel<ProviderOutcome>(providers.size)
        val connRefs = List(providers.size) { AtomicReference<HttpURLConnection?>(null) }
        val tasks = providers.mapIndexed { priority, provider ->
            val connRef = connRefs[priority]
            ioScope.launch {
                val outcome = try {
                    val body = get(provider.url, connRef) { isActive }
                    val info = provider.parse(JSONObject(body))
                    if (info != null && info.ip.isNotEmpty()) {
                        ProviderOutcome.Success(ProviderAnswer(priority, info))
                    } else {
                        ProviderOutcome.Failure(priority, IOException("no address in the answer of ${URL(provider.url).host}"))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    ProviderOutcome.Failure(priority, e)
                }
                channel.trySend(outcome)
            }
        }
        val answers = mutableListOf<ProviderAnswer>()
        val errors = mutableListOf<Pair<Int, Exception>>()
        var firstAnswerAt = 0L
        var completed = 0
        try {
            while (completed < providers.size) {
                val now = System.currentTimeMillis()
                val elapsed = now - started
                val remaining = if (answers.isEmpty()) {
                    GIVE_UP_MS - elapsed
                } else {
                    minOf(CONSENSUS_WAIT_MS - (now - firstAnswerAt), GIVE_UP_MS - elapsed)
                }
                if (remaining <= 0L) break
                val outcome = withTimeoutOrNull(remaining) { channel.receive() } ?: break
                completed++
                when (outcome) {
                    is ProviderOutcome.Success -> {
                        if (answers.isEmpty()) firstAnswerAt = System.currentTimeMillis()
                        answers += outcome.answer
                        if (hasEarlyConsensus(answers, providers.size)) break
                    }
                    is ProviderOutcome.Failure -> errors += outcome.priority to outcome.error
                }
            }
        } finally {
            channel.close()
            tasks.forEach { it.cancel() }
            connRefs.forEach { ref ->
                val conn = ref.getAndSet(null) ?: return@forEach
                ioScope.launch { runCatching { conn.disconnect() } }
            }
        }
        if (answers.isNotEmpty()) return selectConsensus(answers)
        throw errors.minByOrNull { it.first }?.second ?: SocketTimeoutException("lookup timed out")
    }

    private fun get(url: String, connRef: AtomicReference<HttpURLConnection?>, isStillActive: () -> Boolean): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        connRef.set(connection)
        if (!isStillActive()) {
            connRef.compareAndSet(connection, null)
            connection.disconnect()
            throw CancellationException()
        }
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
            connRef.compareAndSet(connection, null)
            connection.disconnect()
        }
    }

    /** A two-letter country code in capitals, such as US, or null if [countryCode] is not one. */
    fun code(countryCode: String?): String? {
        val code = countryCode?.trim()?.uppercase(Locale.ROOT) ?: return null
        return code.takeIf { it.length == 2 && it.all { c -> c in 'A'..'Z' } }
    }

    /** The country's flag as an emoji, such as 🇺🇸 for US, or null when the system font has none for it. */
    fun flag(code: String?): String? {
        if (code == null || Build.VERSION.SDK_INT < 23) return null
        val flag = code.map { String(Character.toChars(0x1F1E6 + (it - 'A'))) }.joinToString("")
        return flag.takeIf { Paint().hasGlyph(it) }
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
    val context = LocalContext.current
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
    DisposableEffect(context) {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                val transports = buildString {
                    if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) append('W')
                    if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) append('C')
                    if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) append('E')
                    if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH)) append('B')
                }
                if (transports.isNotEmpty()) {
                    ExitIp.onNetworkChanged("$network:$transports")
                }
            }
        }
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        val registered = connectivity != null && runCatching {
            connectivity.registerNetworkCallback(request, callback)
        }.isSuccess
        onDispose {
            if (registered) {
                runCatching { connectivity.unregisterNetworkCallback(callback) }
            }
        }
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
            Spacer(modifier = Modifier.height(6.dp))
            Column(modifier = Modifier.padding(end = 8.dp)) {
                val info = state.info
                val problem = state.problem
                when {
                    info != null -> ExitIpInfo(info, state.updatedAt)
                    problem != null -> ExitIpProblem(problem, state.error, retryEnabled = !state.checking)
                    else -> ExitIpChecking()
                }
            }
        }
    }
}

/**
 * The flag on a tile, the place, and the address, which a tap copies. The network and the time of the
 * lookup are on chips below.
 */
@Composable
private fun ExitIpInfo(info: ExitIp.Info, updatedAt: Long) {
    val context = LocalContext.current
    val code = ExitIp.code(info.countryCode)
    val place = listOfNotNull(ExitIp.countryName(code), info.city).joinToString(" · ")
    Row(verticalAlignment = Alignment.CenterVertically) {
        ExitIpTile(color = ForkCardStyle.tint()) {
            val flag = remember(code) { ExitIp.flag(code) }
            when {
                flag != null -> Text(text = flag, fontSize = 28.sp)

                code != null -> Text(
                    text = code,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )

                else -> Icon(
                    imageVector = Icons.Outlined.Public,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            if (place.isNotEmpty()) {
                Text(
                    text = place,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { copyAddress(context, info.ip) }
                    .padding(vertical = 2.dp),
            ) {
                Text(
                    text = info.ip,
                    style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum"),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Icon(
                    imageVector = Icons.Outlined.ContentCopy,
                    contentDescription = stringResource(R.string.fork_exit_ip_copy),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(15.dp),
                )
            }
        }
    }
    Spacer(modifier = Modifier.height(12.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val org = info.org
        if (org != null) ExitIpChip(text = org, modifier = Modifier.weight(1f, fill = false))
        ExitIpChip(text = updatedText(updatedAt))
    }
}

/** Gray bars where the place and the address will be. */
@Composable
private fun ExitIpChecking() {
    val bar = MaterialTheme.colorScheme.onSurface.copy(alpha = if (isSystemInDarkTheme()) 0.10f else 0.07f)
    Row(verticalAlignment = Alignment.CenterVertically) {
        ExitIpTile(color = bar) {}
        Spacer(modifier = Modifier.width(14.dp))
        Column {
            Box(modifier = Modifier.width(150.dp).height(14.dp).clip(RoundedCornerShape(7.dp)).background(bar))
            Spacer(modifier = Modifier.height(10.dp))
            Box(modifier = Modifier.width(110.dp).height(14.dp).clip(RoundedCornerShape(7.dp)).background(bar))
        }
    }
    Spacer(modifier = Modifier.height(12.dp))
    ExitIpChip(text = stringResource(R.string.fork_exit_ip_checking))
}

/** What went wrong and what to try, with a button that looks the address up again. */
@Composable
private fun ExitIpProblem(problem: ExitIp.Problem, error: String?, retryEnabled: Boolean) {
    val title = stringResource(
        when (problem) {
            ExitIp.Problem.TIMEOUT -> R.string.fork_exit_ip_timeout
            ExitIp.Problem.CUT_OFF -> R.string.fork_exit_ip_cut_off
            ExitIp.Problem.DNS -> R.string.fork_exit_ip_dns
            ExitIp.Problem.OTHER -> R.string.fork_exit_ip_failed
        },
    )
    val detail = when (problem) {
        ExitIp.Problem.TIMEOUT, ExitIp.Problem.CUT_OFF -> stringResource(R.string.fork_exit_ip_node_hint)
        ExitIp.Problem.DNS -> stringResource(R.string.fork_exit_ip_dns_hint)
        ExitIp.Problem.OTHER -> error.orEmpty().take(160)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        ExitIpTile(color = MaterialTheme.colorScheme.errorContainer) {
            Icon(
                imageVector = Icons.Outlined.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.size(26.dp),
            )
        }
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (detail.isNotEmpty()) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    Spacer(modifier = Modifier.height(12.dp))
    OutlinedButton(
        onClick = ExitIp::refresh,
        enabled = retryEnabled,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
        modifier = Modifier.height(34.dp),
    ) {
        Text(text = stringResource(R.string.fork_exit_ip_refresh), style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun ExitIpTile(color: Color, content: @Composable () -> Unit) {
    Box(
        modifier = Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(color),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
private fun ExitIpChip(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = 9.dp, vertical = 4.dp),
    )
}

/** How long ago [updatedAt] was, such as "3 min ago". It counts on only while the app is in view. */
@Composable
private fun updatedText(updatedAt: Long): String {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var inView by remember { mutableStateOf(true) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { owner, _ ->
            inView = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(updatedAt, inView) {
        while (inView) {
            now = System.currentTimeMillis()
            delay(30_000)
        }
    }
    val minutes = (now - updatedAt).coerceAtLeast(0) / 60_000
    return when {
        minutes < 1 -> stringResource(R.string.fork_exit_ip_updated_now)
        minutes < 60 -> stringResource(R.string.fork_exit_ip_updated_minutes, minutes)
        else -> stringResource(R.string.fork_exit_ip_updated_hours, minutes / 60)
    }
}

private fun copyAddress(context: Context, address: String) {
    clipboardText = address
    // Android 13 and later show that something was copied on their own.
    if (Build.VERSION.SDK_INT < 33) {
        Toast.makeText(context, R.string.fork_exit_ip_copied, Toast.LENGTH_SHORT).show()
    }
}
