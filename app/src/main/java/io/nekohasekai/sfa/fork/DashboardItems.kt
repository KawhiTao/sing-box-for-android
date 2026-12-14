package io.nekohasekai.sfa.fork

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DataUsage
import androidx.compose.material.icons.outlined.Public
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import io.nekohasekai.sfa.R
import io.nekohasekai.sfa.compose.screen.dashboard.CardGroup
import io.nekohasekai.sfa.compose.screen.dashboard.DashboardUiState
import io.nekohasekai.sfa.utils.CommandClient

/**
 * The fork's dashboard cards. They are listed in Dashboard Items like the upstream cards, so they
 * can be hidden and moved. By default the exit IP comes first and the node traffic last.
 */
object ForkDashboardItems {
    /** Cards of this device only: a remote dashboard does not show them. */
    val cards: Set<CardGroup> = setOf(CardGroup.ExitIp, CardGroup.NodeTraffic)

    fun defaultOrder(upstream: List<CardGroup>): List<CardGroup> = listOf(CardGroup.ExitIp) + upstream.filter { it !in cards } + CardGroup.NodeTraffic

    /** Puts the fork cards that a saved order does not have yet where they go by default. */
    fun addMissing(order: MutableList<CardGroup>) {
        if (CardGroup.ExitIp !in order) order.add(0, CardGroup.ExitIp)
        if (CardGroup.NodeTraffic !in order) order.add(CardGroup.NodeTraffic)
    }

    fun icon(card: CardGroup): ImageVector = when (card) {
        CardGroup.ExitIp -> Icons.Outlined.Public
        else -> Icons.Outlined.DataUsage
    }

    @Composable
    fun title(card: CardGroup): String = when (card) {
        CardGroup.ExitIp -> stringResource(R.string.fork_exit_ip)
        else -> stringResource(R.string.fork_node_traffic)
    }
}

@Composable
fun ForkDashboardCard(cardGroup: CardGroup, uiState: DashboardUiState, commandClient: CommandClient?, modifier: Modifier = Modifier) {
    when (cardGroup) {
        CardGroup.ExitIp -> ExitIpCard(
            commandClient = commandClient,
            mode = uiState.selectedClashMode,
            startedAt = uiState.serviceStartTime,
            modifier = modifier,
        )

        CardGroup.NodeTraffic -> NodeTrafficCard(modifier = modifier)

        else -> Unit
    }
}
