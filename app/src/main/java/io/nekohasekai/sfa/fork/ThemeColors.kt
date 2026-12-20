package io.nekohasekai.sfa.fork

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/**
 * The color schemes of the theme colors in Settings → Appearance. Each one puts the accent colors of a
 * Material 3 scheme made from the color's seed on the gray surfaces of the monochrome scheme, so only
 * the accent differs between them. The accents come from the vibrant variant, except teal, whose
 * vibrant containers glare (#00FEE5) and which takes the tonal spot one with the same primary.
 *
 * Generated with the Material color utilities at standard contrast from the seeds
 * pink #D81B60, blue #1A73E8, teal #00897B, violet #6750A4, orange #F57C00.
 */
internal object ThemeColors {
    /** Primary, secondary and tertiary roles, in the order of the constructor. */
    private class Accent(
        val primary: Long,
        val onPrimary: Long,
        val primaryContainer: Long,
        val onPrimaryContainer: Long,
        val inversePrimary: Long,
        val secondary: Long,
        val onSecondary: Long,
        val secondaryContainer: Long,
        val onSecondaryContainer: Long,
        val tertiary: Long,
        val onTertiary: Long,
        val tertiaryContainer: Long,
        val onTertiaryContainer: Long,
    )

    fun scheme(accent: ForkTheme.Accent, dark: Boolean): ColorScheme {
        val colors = when (accent) {
            ForkTheme.Accent.PINK -> if (dark) pinkDark else pinkLight
            ForkTheme.Accent.BLUE -> if (dark) blueDark else blueLight
            ForkTheme.Accent.TEAL -> if (dark) tealDark else tealLight
            ForkTheme.Accent.VIOLET -> if (dark) violetDark else violetLight
            ForkTheme.Accent.ORANGE -> if (dark) orangeDark else orangeLight
            ForkTheme.Accent.MONO -> if (dark) monoDark else monoLight
            // The wallpaper's colors are dynamic; without them the default color is used.
            ForkTheme.Accent.WALLPAPER -> if (dark) blueDark else blueLight
        }
        return if (dark) dark(colors) else light(colors)
    }

    fun pureBlack(scheme: ColorScheme): ColorScheme = scheme.copy(
        background = Color.Black,
        surface = Color.Black,
        surfaceDim = Color.Black,
        surfaceContainerLowest = Color.Black,
        surfaceContainerLow = Color(0xFF0A0A0A),
        surfaceContainer = Color(0xFF101010),
        surfaceContainerHigh = Color(0xFF181818),
        surfaceContainerHighest = Color(0xFF202020),
    )

    private val pinkLight =
        Accent(
            0xFFBC004F, 0xFFFFFFFF, 0xFFFFD9DE, 0xFF90003B, 0xFFFFB2BF,
            0xFF82524C, 0xFFFFFFFF, 0xFFFFDAD6, 0xFF673B36, 0xFF8A4F35,
            0xFFFFFFFF, 0xFFFFDBCD, 0xFF6D3820,
        )

    private val pinkDark =
        Accent(
            0xFFFFB2BF, 0xFF660028, 0xFF90003B, 0xFFFFD9DE, 0xFFBC004F,
            0xFFF5B7B0, 0xFF4C2521, 0xFF673B36, 0xFFFFDAD6, 0xFFFFB596,
            0xFF52230C, 0xFF6D3820, 0xFFFFDBCD,
        )

    private val blueLight =
        Accent(
            0xFF005BC0, 0xFFFFFFFF, 0xFFD8E2FF, 0xFF004493, 0xFFADC7FF,
            0xFF585C7E, 0xFFFFFFFF, 0xFFDFE0FF, 0xFF414465, 0xFF615789,
            0xFFFFFFFF, 0xFFE7DEFF, 0xFF494070,
        )

    private val blueDark =
        Accent(
            0xFFADC7FF, 0xFF002E68, 0xFF004493, 0xFFD8E2FF, 0xFF005BC0,
            0xFFC1C4EB, 0xFF2A2E4D, 0xFF414465, 0xFFDFE0FF, 0xFFCBBFF8,
            0xFF332958, 0xFF494070, 0xFFE7DEFF,
        )

    private val tealLight =
        Accent(
            0xFF006B5F, 0xFFFFFFFF, 0xFF9EF2E3, 0xFF005048, 0xFF82D5C7,
            0xFF4A635E, 0xFFFFFFFF, 0xFFCCE8E2, 0xFF334B47, 0xFF456179,
            0xFFFFFFFF, 0xFFCBE6FF, 0xFF2D4A60,
        )

    private val tealDark =
        Accent(
            0xFF82D5C7, 0xFF003731, 0xFF005048, 0xFF9EF2E3, 0xFF006B5F,
            0xFFB1CCC6, 0xFF1C3531, 0xFF334B47, 0xFFCCE8E2, 0xFFADCAE5,
            0xFF143349, 0xFF2D4A60, 0xFFCBE6FF,
        )

    private val violetLight =
        Accent(
            0xFF6F19FF, 0xFFFFFFFF, 0xFFE9DDFF, 0xFF5400CC, 0xFFCFBCFF,
            0xFF6B5778, 0xFFFFFFFF, 0xFFF3DAFF, 0xFF523F5F, 0xFF79507A,
            0xFFFFFFFF, 0xFFFFD6FC, 0xFF5F3961,
        )

    private val violetDark =
        Accent(
            0xFFCFBCFF, 0xFF3A0092, 0xFF5400CC, 0xFFE9DDFF, 0xFF6F19FF,
            0xFFD7BEE4, 0xFF3B2948, 0xFF523F5F, 0xFFF3DAFF, 0xFFE8B7E7,
            0xFF462349, 0xFF5F3961, 0xFFFFD6FC,
        )

    private val orangeLight =
        Accent(
            0xFF964900, 0xFFFFFFFF, 0xFFFFDCC6, 0xFF723600, 0xFFFFB786,
            0xFF795831, 0xFFFFFFFF, 0xFFFFDDBA, 0xFF5F411C, 0xFF775A1A,
            0xFFFFFFFF, 0xFFFFDEA5, 0xFF5D4202,
        )

    private val orangeDark =
        Accent(
            0xFFFFB786, 0xFF502400, 0xFF723600, 0xFFFFDCC6, 0xFF964900,
            0xFFEBBF90, 0xFF452B08, 0xFF5F411C, 0xFFFFDDBA, 0xFFE8C177,
            0xFF412D00, 0xFF5D4202, 0xFFFFDEA5,
        )

    private val monoLight =
        Accent(
            0xFF000000, 0xFFE2E2E2, 0xFF3B3B3B, 0xFFFFFFFF, 0xFFC6C6C6,
            0xFF5E5E5E, 0xFFFFFFFF, 0xFFD4D4D4, 0xFF1B1B1B, 0xFF3B3B3B,
            0xFFE2E2E2, 0xFF747474, 0xFFFFFFFF,
        )

    private val monoDark =
        Accent(
            0xFFFFFFFF, 0xFF1B1B1B, 0xFFD4D4D4, 0xFF000000, 0xFF5E5E5E,
            0xFFC6C6C6, 0xFF1B1B1B, 0xFF474747, 0xFFE2E2E2, 0xFFE2E2E2,
            0xFF1B1B1B, 0xFF919191, 0xFF000000,
        )

    private fun light(a: Accent) = lightColorScheme(
        primary = Color(a.primary),
        onPrimary = Color(a.onPrimary),
        primaryContainer = Color(a.primaryContainer),
        onPrimaryContainer = Color(a.onPrimaryContainer),
        inversePrimary = Color(a.inversePrimary),
        secondary = Color(a.secondary),
        onSecondary = Color(a.onSecondary),
        secondaryContainer = Color(a.secondaryContainer),
        onSecondaryContainer = Color(a.onSecondaryContainer),
        tertiary = Color(a.tertiary),
        onTertiary = Color(a.onTertiary),
        tertiaryContainer = Color(a.tertiaryContainer),
        onTertiaryContainer = Color(a.onTertiaryContainer),
        surfaceTint = Color(a.primary),
        background = Color(0xFFF9F9F9),
        onBackground = Color(0xFF1B1B1B),
        surface = Color(0xFFF9F9F9),
        onSurface = Color(0xFF1B1B1B),
        surfaceVariant = Color(0xFFE2E2E2),
        onSurfaceVariant = Color(0xFF474747),
        inverseSurface = Color(0xFF303030),
        inverseOnSurface = Color(0xFFF1F1F1),
        error = Color(0xFFBA1A1A),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFFDAD6),
        onErrorContainer = Color(0xFF410002),
        outline = Color(0xFF777777),
        outlineVariant = Color(0xFFC6C6C6),
        scrim = Color(0xFF000000),
        surfaceBright = Color(0xFFF9F9F9),
        surfaceContainer = Color(0xFFEEEEEE),
        surfaceContainerHigh = Color(0xFFE8E8E8),
        surfaceContainerHighest = Color(0xFFE2E2E2),
        surfaceContainerLow = Color(0xFFF3F3F3),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceDim = Color(0xFFDADADA),
    )

    private fun dark(a: Accent) = darkColorScheme(
        primary = Color(a.primary),
        onPrimary = Color(a.onPrimary),
        primaryContainer = Color(a.primaryContainer),
        onPrimaryContainer = Color(a.onPrimaryContainer),
        inversePrimary = Color(a.inversePrimary),
        secondary = Color(a.secondary),
        onSecondary = Color(a.onSecondary),
        secondaryContainer = Color(a.secondaryContainer),
        onSecondaryContainer = Color(a.onSecondaryContainer),
        tertiary = Color(a.tertiary),
        onTertiary = Color(a.onTertiary),
        tertiaryContainer = Color(a.tertiaryContainer),
        onTertiaryContainer = Color(a.onTertiaryContainer),
        surfaceTint = Color(a.primary),
        background = Color(0xFF131313),
        onBackground = Color(0xFFE2E2E2),
        surface = Color(0xFF131313),
        onSurface = Color(0xFFE2E2E2),
        surfaceVariant = Color(0xFF474747),
        onSurfaceVariant = Color(0xFFC6C6C6),
        inverseSurface = Color(0xFFE2E2E2),
        inverseOnSurface = Color(0xFF303030),
        error = Color(0xFFFFB4AB),
        onError = Color(0xFF690005),
        errorContainer = Color(0xFF93000A),
        onErrorContainer = Color(0xFFFFDAD6),
        outline = Color(0xFF919191),
        outlineVariant = Color(0xFF474747),
        scrim = Color(0xFF000000),
        surfaceBright = Color(0xFF393939),
        surfaceContainer = Color(0xFF1F1F1F),
        surfaceContainerHigh = Color(0xFF2A2A2A),
        surfaceContainerHighest = Color(0xFF353535),
        surfaceContainerLow = Color(0xFF1B1B1B),
        surfaceContainerLowest = Color(0xFF0E0E0E),
        surfaceDim = Color(0xFF131313),
    )
}
