package io.nekohasekai.sfa.fork

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.nekohasekai.sfa.R

/** Plain-language explanations for common errors in the core's log. */
object LogExplainer {
    class Explanation(@StringRes val title: Int, @StringRes val body: Int)

    /** The level, time and connection parts that start a line, such as `ERROR[1288] [3863917399 5.0s] `. */
    private val HEAD = Regex("^[A-Z]+\\[[^\\]]*] (?:\\[\\d+ [^\\]]*] )?")

    // The first rule that matches wins, so the more specific ones come first.
    private val rules: List<Pair<(String) -> Boolean, Explanation>> = listOf(
        { text: String -> "missing default interface" in text } to
            Explanation(R.string.fork_log_no_network_title, R.string.fork_log_no_network_body),
        { text: String -> text.startsWith("dns: ") || "lookup failed" in text || "exchange failed" in text } to
            Explanation(R.string.fork_log_dns_title, R.string.fork_log_dns_body),
        { text: String -> "x509" in text || "certificate" in text } to
            Explanation(R.string.fork_log_certificate_title, R.string.fork_log_certificate_body),
        { text: String -> "context deadline exceeded" in text } to
            Explanation(R.string.fork_log_deadline_title, R.string.fork_log_deadline_body),
        { text: String -> "i/o timeout" in text } to
            Explanation(R.string.fork_log_timeout_title, R.string.fork_log_timeout_body),
        { text: String -> "connection refused" in text } to
            Explanation(R.string.fork_log_refused_title, R.string.fork_log_refused_body),
        { text: String -> "connection reset" in text } to
            Explanation(R.string.fork_log_reset_title, R.string.fork_log_reset_body),
        { text: String -> "no route to host" in text || "network is unreachable" in text } to
            Explanation(R.string.fork_log_unreachable_title, R.string.fork_log_unreachable_body),
        { text: String -> text == "eof" || text.endsWith(": eof") || "unexpected eof" in text } to
            Explanation(R.string.fork_log_eof_title, R.string.fork_log_eof_body),
        { text: String -> "context canceled" in text } to
            Explanation(R.string.fork_log_canceled_title, R.string.fork_log_canceled_body),
    )

    /** The explanation for a log line without colors, or null when there is none. */
    fun explain(plain: String): Explanation? {
        // For a failed connection only the cause counts: the destination can contain any word.
        val text = (ForkLog.failure(plain)?.cause ?: plain.replaceFirst(HEAD, "")).lowercase()
        return rules.firstOrNull { (matches, _) -> matches(text) }?.second
    }
}

/** Explains the log line [message], with the destination, outbound and duration it names. */
@Composable
fun LogExplanationDialog(message: String, onDismiss: () -> Unit) {
    val plain = remember(message) { ForkLog.stripAnsi(message) }
    val explanation = remember(plain) { LogExplainer.explain(plain) } ?: return
    val failure = remember(plain) { ForkLog.failure(plain) }
    val duration = remember(plain) { ForkLog.duration(plain) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(explanation.title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (failure != null || duration != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (failure != null) {
                            LogDetail(stringResource(R.string.fork_log_destination), failure.destination)
                            LogDetail(stringResource(R.string.fork_log_outbound), failure.outbound)
                        }
                        if (duration != null) {
                            LogDetail(stringResource(R.string.fork_log_duration), duration)
                        }
                    }
                }
                Text(stringResource(explanation.body), style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
        },
    )
}

@Composable
private fun LogDetail(label: String, value: String) {
    Row {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(88.dp),
        )
        Text(text = value, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
    }
}
