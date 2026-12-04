package io.nekohasekai.sfa.fork

import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.nekohasekai.sfa.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Settings row: "Hide from recents" switch. Shown in App settings. */
@Composable
fun HideFromRecentsItem() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var hideFromRecents by remember { mutableStateOf(ForkSettings.hideFromRecents) }

    fun toggle() {
        val checked = !hideFromRecents
        hideFromRecents = checked
        RecentTasks.apply(context, checked)
        scope.launch(Dispatchers.IO) {
            ForkSettings.hideFromRecents = checked
        }
    }

    ListItem(
        headlineContent = {
            Text(
                stringResource(R.string.fork_hide_from_recents),
                style = MaterialTheme.typography.bodyLarge,
            )
        },
        supportingContent = {
            Text(
                stringResource(R.string.fork_hide_from_recents_description),
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        leadingContent = {
            Icon(
                imageVector = Icons.Outlined.VisibilityOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
        },
        trailingContent = {
            Switch(
                checked = hideFromRecents,
                onCheckedChange = { toggle() },
            )
        },
        modifier = Modifier.clickable { toggle() },
        colors = ListItemDefaults.colors(
            containerColor = Color.Transparent,
        ),
    )
}
