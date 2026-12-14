package io.nekohasekai.sfa.fork

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * The fork's look for the dashboard cards: a light card with a thin border, and a title with its
 * icon on a tinted square. The upstream cards use it through [ForkCard] and [ForkCardTitle].
 */
object ForkCardStyle {
    val shape = RoundedCornerShape(20.dp)

    @Composable
    fun container(): Color = if (isSystemInDarkTheme()) {
        MaterialTheme.colorScheme.surfaceContainerLow
    } else {
        MaterialTheme.colorScheme.surfaceContainerLowest
    }

    @Composable
    fun border(): BorderStroke = BorderStroke(
        width = 1.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isSystemInDarkTheme()) 0.5f else 0.7f),
    )

    /** A faint fill for things inside a card, such as a selected tab or a bar's track. */
    @Composable
    fun tint(): Color = MaterialTheme.colorScheme.primary.copy(alpha = if (isSystemInDarkTheme()) 0.16f else 0.10f)
}

/**
 * Takes the place of [Card] in a dashboard card. Inside it, the upstream boxes that are filled with
 * [androidx.compose.material3.ColorScheme.surfaceDim] (light) or a mix of the container colors (dark)
 * become a faint fill on the light card, instead of the old gray.
 */
@Composable
fun ForkCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val container = ForkCardStyle.container()
    val border = ForkCardStyle.border()
    MaterialTheme(
        colorScheme = scheme.copy(
            surfaceContainerHighest = container,
            surfaceDim = scheme.surfaceContainerLow,
        ),
    ) {
        Card(
            modifier = modifier,
            shape = ForkCardStyle.shape,
            colors = CardDefaults.cardColors(containerColor = container),
            border = border,
            content = content,
        )
    }
}

/** A dashboard card's title, with its icon on a tinted square. */
@Composable
fun ForkCardTitle(icon: ImageVector, title: String, modifier: Modifier = Modifier) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(ForkCardStyle.tint()),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
