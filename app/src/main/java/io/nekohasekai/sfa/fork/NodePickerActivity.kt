package io.nekohasekai.sfa.fork

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.lifecycleScope
import io.nekohasekai.libbox.OutboundGroup
import io.nekohasekai.sfa.R
import io.nekohasekai.sfa.compose.model.Group
import io.nekohasekai.sfa.compose.model.GroupItem
import io.nekohasekai.sfa.compose.screen.tools.outboundDelayColor
import io.nekohasekai.sfa.compose.theme.Theme
import io.nekohasekai.sfa.utils.CommandClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A small dialog, opened from the service notification, to switch the node of a selector
 * group without opening the app.
 */
class NodePickerActivity :
    ComponentActivity(),
    CommandClient.Handler {
    private var groups by mutableStateOf<List<Group>?>(null)
    private var error by mutableStateOf<String?>(null)
    private var testing by mutableStateOf(false)

    /** The node being switched to, shown as selected until the core confirms it. */
    private var switching by mutableStateOf<Pair<String, String>?>(null)
    private lateinit var commandClient: CommandClient

    /** The group to show, from the intent that opened the picker. */
    private var requestedGroup by mutableStateOf<String?>(null)

    companion object {
        /** Intent extra: the tag of the group to show first. */
        const val EXTRA_GROUP = "io.nekohasekai.sfa.fork.GROUP"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // draw the dim behind the status bar too
        enableEdgeToEdge()
        commandClient = CommandClient(lifecycleScope, CommandClient.ConnectionType.Groups, this, localOnly = true)
        commandClient.connect()
        requestedGroup = intent.getStringExtra(EXTRA_GROUP)
        setContent {
            Theme {
                Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.32f)))
                NodePickerDialog(
                    requestedGroup = requestedGroup,
                    groups = groups,
                    error = error,
                    testing = testing,
                    switching = switching,
                    onSelect = ::select,
                    onUrlTest = ::urlTest,
                    onDismiss = ::finish,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // The picker is single-task: an alert about another group reaches the open one.
        setIntent(intent)
        intent.getStringExtra(EXTRA_GROUP)?.let { requestedGroup = it }
    }

    override fun onDestroy() {
        commandClient.disconnect()
        super.onDestroy()
    }

    override fun updateGroups(newGroups: MutableList<OutboundGroup>) {
        runOnUiThread {
            groups = ForkLibbox.mergeGroups(newGroups, groups.orEmpty())
            error = null
        }
    }

    override fun onConnectionError(message: String) {
        runOnUiThread { error = message }
    }

    private fun select(groupTag: String, itemTag: String) {
        if (switching != null) return
        switching = groupTag to itemTag
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                ForkLibbox.selectOutbound(groupTag, itemTag)
                withContext(Dispatchers.Main) {
                    Toast.makeText(
                        this@NodePickerActivity,
                        getString(R.string.fork_switched_to, itemTag),
                        Toast.LENGTH_SHORT,
                    ).show()
                    finish()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    switching = null
                    error = e.message ?: e.toString()
                }
            }
        }
    }

    private fun urlTest(groupTag: String) {
        if (testing) return
        testing = true
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                ForkLibbox.urlTest(groupTag)
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { error = e.message ?: e.toString() }
            } finally {
                withContext(Dispatchers.Main) { testing = false }
            }
        }
    }
}

@Composable
private fun NodePickerDialog(
    requestedGroup: String?,
    groups: List<Group>?,
    error: String?,
    testing: Boolean,
    switching: Pair<String, String>?,
    onSelect: (groupTag: String, itemTag: String) -> Unit,
    onUrlTest: (groupTag: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val selectable = groups.orEmpty().filter { it.selectable }
    var currentTag by rememberSaveable { mutableStateOf(requestedGroup) }
    LaunchedEffect(requestedGroup) {
        if (requestedGroup != null) currentTag = requestedGroup
    }
    val current = selectable.firstOrNull { it.tag == currentTag } ?: selectable.firstOrNull()
    var sortByDelay by rememberSaveable { mutableStateOf(ForkSettings.pickerSortByDelay) }
    var query by rememberSaveable(current?.tag) { mutableStateOf("") }
    DisposableEffect(Unit) {
        NodeFailures.acquire()
        onDispose { NodeFailures.release() }
    }
    val failures by NodeFailures.counts.collectAsState()
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Column(modifier = Modifier.padding(top = 24.dp, bottom = 8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.fork_switch_node),
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.weight(1f),
                    )
                    if (current != null) {
                        IconButton(
                            onClick = {
                                val next = !sortByDelay
                                sortByDelay = next
                                ForkSettings.pickerSortByDelay = next
                            },
                            colors = if (sortByDelay) {
                                IconButtonDefaults.iconButtonColors(
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                            } else {
                                IconButtonDefaults.iconButtonColors()
                            },
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Sort,
                                contentDescription = stringResource(R.string.fork_sort_by_delay),
                            )
                        }
                    }
                }
                when {
                    groups == null && error == null -> Box(
                        modifier = Modifier.fillMaxWidth().padding(32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }

                    current == null -> Text(
                        text = if (groups == null) stringResource(R.string.service_not_started) else error.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
                    )

                    else -> {
                        if (selectable.size > 1) {
                            Row(
                                modifier = Modifier
                                    .horizontalScroll(rememberScrollState())
                                    .padding(horizontal = 24.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                selectable.forEach { group ->
                                    FilterChip(
                                        selected = group.tag == current.tag,
                                        onClick = { currentTag = group.tag },
                                        label = { Text(group.tag) },
                                    )
                                }
                            }
                        } else {
                            Text(
                                text = current.tag,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                            )
                        }
                        if (current.items.size > 15 || query.isNotEmpty()) {
                            OutlinedTextField(
                                value = query,
                                onValueChange = { query = it },
                                singleLine = true,
                                placeholder = { Text(stringResource(R.string.fork_search_nodes)) },
                                leadingIcon = {
                                    Icon(imageVector = Icons.Filled.Search, contentDescription = null)
                                },
                                trailingIcon = {
                                    if (query.isNotEmpty()) {
                                        IconButton(onClick = { query = "" }) {
                                            Icon(
                                                imageVector = Icons.Filled.Close,
                                                contentDescription = stringResource(R.string.close),
                                            )
                                        }
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 24.dp, vertical = 4.dp),
                            )
                        }
                        if (error != null) {
                            Text(
                                text = error,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(horizontal = 24.dp),
                            )
                        }
                        val displayItems = remember(current.items, query, sortByDelay) {
                            val trimmed = query.trim()
                            val filtered = if (trimmed.isEmpty()) {
                                current.items
                            } else {
                                current.items.filter {
                                    it.tag.contains(trimmed, ignoreCase = true) ||
                                        it.displayType.contains(trimmed, ignoreCase = true)
                                }
                            }
                            if (sortByDelay) {
                                filtered.sortedWith(
                                    compareBy<GroupItem> { it.urlTestDelay <= 0 }
                                        .thenBy { if (it.urlTestDelay > 0) it.urlTestDelay else Int.MAX_VALUE },
                                )
                            } else {
                                filtered
                            }
                        }
                        val listState = rememberLazyListState()
                        var scrolledGroup by remember { mutableStateOf<String?>(null) }
                        LaunchedEffect(current.tag, displayItems.isNotEmpty()) {
                            if (scrolledGroup != current.tag && displayItems.isNotEmpty()) {
                                val index = displayItems.indexOfFirst { it.tag == current.selected }
                                if (index >= 0) {
                                    listState.scrollToItem((index - 1).coerceAtLeast(0))
                                }
                                scrolledGroup = current.tag
                            }
                        }
                        if (displayItems.isEmpty() && query.isNotBlank()) {
                            Text(
                                text = stringResource(R.string.fork_no_matching_nodes),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
                            )
                        } else {
                            LazyColumn(state = listState, modifier = Modifier.heightIn(max = 420.dp)) {
                                items(displayItems, key = { it.tag }) { item ->
                                    NodeRow(
                                        item = item,
                                        selected = if (switching != null && switching.first == current.tag) {
                                            item.tag == switching.second
                                        } else {
                                            item.tag == current.selected
                                        },
                                        nested = groups.orEmpty().firstOrNull { it.tag == item.tag }?.selected,
                                        failures = failures[item.tag] ?: 0,
                                        onClick = { onSelect(current.tag, item.tag) },
                                    )
                                }
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (current != null) {
                        TextButton(onClick = { onUrlTest(current.tag) }, enabled = !testing) {
                            if (testing) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            } else {
                                Text(stringResource(R.string.url_test))
                            }
                        }
                    }
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.close))
                    }
                }
            }
        }
    }
}

@Composable
private fun NodeRow(item: GroupItem, selected: Boolean, nested: String?, failures: Int, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 12.dp, end = 24.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Column(modifier = Modifier.weight(1f).padding(start = 4.dp)) {
            Text(
                text = item.tag,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (nested.isNullOrEmpty()) item.displayType else "${item.displayType} → $nested",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (failures > 0) {
                Text(
                    text = stringResource(R.string.fork_node_failures, failures, NodeFailures.WINDOW_MINUTES),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 1,
                )
            }
        }
        if (item.urlTestDelay > 0) {
            Text(
                text = "${item.urlTestDelay} ms",
                style = MaterialTheme.typography.labelMedium,
                color = outboundDelayColor(item.urlTestDelay),
            )
        }
    }
}
