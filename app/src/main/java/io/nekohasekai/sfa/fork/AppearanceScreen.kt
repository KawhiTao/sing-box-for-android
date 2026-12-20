package io.nekohasekai.sfa.fork

import android.os.Build
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Wallpaper
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import io.nekohasekai.sfa.R
import io.nekohasekai.sfa.compose.topbar.LocalScaffoldPadding
import io.nekohasekai.sfa.compose.topbar.OverrideTopBar

private const val APPEARANCE_ROUTE = "settings/appearance"
private const val SWATCHES_PER_ROW = 4

/** Settings row that opens Appearance. Shown in the first group of Settings. */
@Composable
fun AppearanceItem(navController: NavController) {
    ListItem(
        headlineContent = {
            Text(
                stringResource(R.string.fork_appearance),
                style = MaterialTheme.typography.bodyLarge,
            )
        },
        leadingContent = {
            Icon(
                imageVector = Icons.Outlined.Palette,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
        },
        modifier = Modifier.clickable { navController.navigate(APPEARANCE_ROUTE) },
        colors = ListItemDefaults.colors(
            containerColor = Color.Transparent,
        ),
    )
}

/** Adds Appearance to the app's navigation, with the slides of the other settings screens. */
fun addAppearanceRoute(builder: NavGraphBuilder, navController: NavController) {
    builder.composable(
        route = APPEARANCE_ROUTE,
        enterTransition = {
            slideIntoContainer(AnimatedContentTransitionScope.SlideDirection.Left, animationSpec = tween(300))
        },
        exitTransition = {
            slideOutOfContainer(AnimatedContentTransitionScope.SlideDirection.Left, animationSpec = tween(300))
        },
        popEnterTransition = {
            slideIntoContainer(AnimatedContentTransitionScope.SlideDirection.Right, animationSpec = tween(300))
        },
        popExitTransition = {
            slideOutOfContainer(AnimatedContentTransitionScope.SlideDirection.Right, animationSpec = tween(300))
        },
    ) {
        AppearanceScreen(navController)
    }
}

/** Dark mode and theme color. Both show at once, the whole app follows them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppearanceScreen(navController: NavController) {
    OverrideTopBar {
        TopAppBar(
            title = { Text(stringResource(R.string.fork_appearance)) },
            navigationIcon = {
                IconButton(onClick = { navController.navigateUp() }) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.content_description_back),
                    )
                }
            },
        )
    }

    val context = LocalContext.current
    val choice by ForkTheme.choice.collectAsState()
    val scaffoldPadding = LocalScaffoldPadding.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .verticalScroll(rememberScrollState())
            .padding(
                top = scaffoldPadding.calculateTopPadding() + 8.dp,
                bottom = scaffoldPadding.calculateBottomPadding() + 8.dp,
            ),
    ) {
        AppearanceGroup(title = stringResource(R.string.fork_dark_mode)) {
            val modes = ForkTheme.DarkMode.entries
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                modes.forEachIndexed { index, mode ->
                    SegmentedButton(
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = modes.size),
                        onClick = { ForkTheme.setDarkMode(context, mode) },
                        selected = choice.darkMode == mode,
                    ) {
                        Text(darkModeName(mode), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            val pureBlackEnabled = choice.darkMode != ForkTheme.DarkMode.LIGHT
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(enabled = pureBlackEnabled) { ForkTheme.setPureBlack(!choice.pureBlack) }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = stringResource(R.string.fork_pure_black),
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (pureBlackEnabled) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                        },
                    )
                    Text(
                        text = stringResource(R.string.fork_pure_black_description),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (pureBlackEnabled) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
                        },
                    )
                }
                Switch(
                    checked = choice.pureBlack,
                    onCheckedChange = ForkTheme::setPureBlack,
                    enabled = pureBlackEnabled,
                )
            }
        }

        AppearanceGroup(title = stringResource(R.string.fork_theme_color)) {
            val accents = ForkTheme.Accent.entries.filter {
                it != ForkTheme.Accent.WALLPAPER || ForkTheme.hasWallpaperColors
            }
            accents.chunked(SWATCHES_PER_ROW).forEach { row ->
                Row(modifier = Modifier.fillMaxWidth()) {
                    row.forEach { accent ->
                        Swatch(
                            accent = accent,
                            selected = choice.accent == accent,
                            onClick = { ForkTheme.setAccent(accent) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    repeat(SWATCHES_PER_ROW - row.size) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
            if (ForkTheme.hasWallpaperColors) {
                Text(
                    text = stringResource(R.string.fork_theme_color_wallpaper_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
        }
    }
}

@Composable
private fun AppearanceGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(bottom = 12.dp),
            )
            content()
        }
    }
}

/** A theme color as a dot in its primary color, the wallpaper's as Android makes it. */
@Composable
private fun Swatch(accent: ForkTheme.Accent, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val dark = isSystemInDarkTheme()
    val scheme = remember(accent, dark) {
        if (accent == ForkTheme.Accent.WALLPAPER && Build.VERSION.SDK_INT >= 31) {
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        } else {
            ThemeColors.scheme(accent, dark)
        }
    }
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .then(
                    if (selected) {
                        Modifier.border(2.5.dp, MaterialTheme.colorScheme.primary, CircleShape)
                    } else {
                        Modifier
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(scheme.primary),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Icon(
                        imageVector = Icons.Filled.Check,
                        contentDescription = null,
                        tint = scheme.onPrimary,
                        modifier = Modifier.size(22.dp),
                    )
                } else if (accent == ForkTheme.Accent.WALLPAPER) {
                    Icon(
                        imageVector = Icons.Outlined.Wallpaper,
                        contentDescription = null,
                        tint = scheme.onPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = accentName(accent),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun darkModeName(mode: ForkTheme.DarkMode): String = stringResource(
    when (mode) {
        ForkTheme.DarkMode.SYSTEM -> R.string.fork_dark_mode_system
        ForkTheme.DarkMode.LIGHT -> R.string.fork_dark_mode_light
        ForkTheme.DarkMode.DARK -> R.string.fork_dark_mode_dark
    },
)

@Composable
private fun accentName(accent: ForkTheme.Accent): String = stringResource(
    when (accent) {
        ForkTheme.Accent.WALLPAPER -> R.string.fork_theme_color_wallpaper
        ForkTheme.Accent.PINK -> R.string.fork_theme_color_pink
        ForkTheme.Accent.BLUE -> R.string.fork_theme_color_blue
        ForkTheme.Accent.TEAL -> R.string.fork_theme_color_teal
        ForkTheme.Accent.VIOLET -> R.string.fork_theme_color_violet
        ForkTheme.Accent.ORANGE -> R.string.fork_theme_color_orange
        ForkTheme.Accent.MONO -> R.string.fork_theme_color_mono
    },
)
