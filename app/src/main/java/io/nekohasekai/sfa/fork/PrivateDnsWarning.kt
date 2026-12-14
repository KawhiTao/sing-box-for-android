package io.nekohasekai.sfa.fork

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkRequest
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.nekohasekai.sfa.R

/**
 * Detects the system Private DNS in strict mode. In that mode Android sends DNS queries
 * over DNS-over-TLS (port 853) to the configured server, so they bypass sing-box's DNS
 * rules, and a configuration that rejects port 853 leaves the device without DNS.
 */
object PrivateDns {
    private const val TAG = "PrivateDns"

    /** Host name of the strict-mode Private DNS server, or null when Private DNS is off or automatic. */
    fun strictServer(context: Context): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
        val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return null
        return try {
            @Suppress("DEPRECATION")
            connectivity.allNetworks.firstNotNullOfOrNull { network ->
                connectivity.getLinkProperties(network)?.privateDnsServerName?.takeIf { it.isNotEmpty() }
            }
        } catch (e: Exception) {
            Log.w(TAG, "read private DNS mode", e)
            null
        }
    }

    fun openSettings(context: Context) {
        for (action in listOf(Settings.ACTION_WIRELESS_SETTINGS, Settings.ACTION_SETTINGS)) {
            try {
                context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (_: ActivityNotFoundException) {
            }
        }
    }
}

/** The strict-mode Private DNS server, updated when the network configuration changes. */
@Composable
fun rememberStrictPrivateDnsServer(): String? {
    val context = LocalContext.current
    var server by remember { mutableStateOf(PrivateDns.strictServer(context)) }
    DisposableEffect(context) {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                server = PrivateDns.strictServer(context)
            }

            override fun onLost(network: Network) {
                server = PrivateDns.strictServer(context)
            }
        }
        val registered = try {
            connectivity?.registerNetworkCallback(NetworkRequest.Builder().build(), callback)
            connectivity != null
        } catch (e: Exception) {
            false
        }
        server = PrivateDns.strictServer(context)
        onDispose {
            if (registered) {
                runCatching { connectivity?.unregisterNetworkCallback(callback) }
            }
        }
    }
    return server
}

@Composable
fun PrivateDnsWarningCard(server: String) {
    val context = LocalContext.current
    val contentColor = MaterialTheme.colorScheme.onErrorContainer
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = ForkCardStyle.shape,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = contentColor,
        ),
    ) {
        Column(
            modifier = Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Outlined.Warning, contentDescription = null)
                Text(
                    text = stringResource(R.string.fork_private_dns_strict_title),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            Text(
                text = stringResource(R.string.fork_private_dns_strict_message, server),
                style = MaterialTheme.typography.bodyMedium,
            )
            TextButton(
                onClick = { PrivateDns.openSettings(context) },
                modifier = Modifier.align(Alignment.End),
            ) {
                Text(stringResource(R.string.fork_open_settings), color = contentColor)
            }
        }
    }
}
