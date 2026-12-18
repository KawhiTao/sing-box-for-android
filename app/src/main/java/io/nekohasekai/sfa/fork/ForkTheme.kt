package io.nekohasekai.sfa.fork

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidedValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import io.nekohasekai.sfa.database.Settings
import io.nekohasekai.sfa.ktx.string
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * The dark mode and theme color chosen in Settings → Appearance. The app's
 * [io.nekohasekai.sfa.compose.theme.Theme] takes both from here, so a choice shows at once.
 */
object ForkTheme {
    enum class DarkMode { SYSTEM, LIGHT, DARK }

    /** [WALLPAPER] is the colors Android makes from the wallpaper, as upstream uses them. */
    enum class Accent { WALLPAPER, PINK, BLUE, TEAL, VIOLET, ORANGE, MONO }

    data class Choice(val darkMode: DarkMode, val accent: Accent)

    /** The color of a user who has not chosen one. */
    val defaultAccent = Accent.BLUE

    private const val KEY_DARK_MODE = "fork_theme_dark_mode"
    private const val KEY_ACCENT = "fork_theme_accent"

    private var savedDarkMode by Settings.dataStore.string(KEY_DARK_MODE) { DarkMode.SYSTEM.name }
    private var savedAccent by Settings.dataStore.string(KEY_ACCENT) { defaultAccent.name }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val mutableChoice by lazy {
        MutableStateFlow(
            Choice(
                darkMode = DarkMode.entries.find { it.name == savedDarkMode } ?: DarkMode.SYSTEM,
                accent = Accent.entries.find { it.name == savedAccent } ?: defaultAccent,
            ),
        )
    }
    val choice: StateFlow<Choice> get() = mutableChoice

    /** Android makes colors from the wallpaper from Android 12 on. */
    val hasWallpaperColors get() = Build.VERSION.SDK_INT >= 31

    fun setDarkMode(context: Context, darkMode: DarkMode) {
        mutableChoice.value = mutableChoice.value.copy(darkMode = darkMode)
        scope.launch { savedDarkMode = darkMode.name }
        // The system draws the window that shows while the app starts, so it is told as well.
        if (Build.VERSION.SDK_INT >= 31) {
            context.getSystemService(UiModeManager::class.java)?.setApplicationNightMode(
                when (darkMode) {
                    DarkMode.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
                    DarkMode.LIGHT -> UiModeManager.MODE_NIGHT_NO
                    DarkMode.DARK -> UiModeManager.MODE_NIGHT_YES
                },
            )
        }
    }

    fun setAccent(accent: Accent) {
        mutableChoice.value = mutableChoice.value.copy(accent = accent)
        scope.launch { savedAccent = accent.name }
    }

    /** Whether the app is dark: [system] when the dark mode follows the system, else the chosen one. */
    @Composable
    fun isDark(system: Boolean): Boolean {
        val choice by choice.collectAsState()
        return when (choice.darkMode) {
            DarkMode.SYSTEM -> system
            DarkMode.LIGHT -> false
            DarkMode.DARK -> true
        }
    }

    /** The colors of the chosen theme color, or null for the wallpaper's, which upstream makes. */
    @Composable
    fun colorScheme(dark: Boolean): ColorScheme? {
        val choice by choice.collectAsState()
        val accent = choice.accent
        // No composable call may depend on the choice: a part that comes and goes here would
        // rebuild everything the theme wraps, and with it the navigation
        return remember(accent, dark) {
            if (accent == Accent.WALLPAPER && hasWallpaperColors) null else ThemeColors.scheme(accent, dark)
        }
    }

    /**
     * The configuration with [dark] as its night mode, so that isSystemInDarkTheme() agrees with the
     * theme: some screens pick their own colors with it.
     */
    @Composable
    fun configuration(dark: Boolean): ProvidedValue<Configuration> {
        val configuration = LocalConfiguration.current
        val night = if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        val adjusted = remember(configuration, night) {
            if (configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == night) {
                configuration
            } else {
                Configuration(configuration).apply {
                    uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
                }
            }
        }
        return LocalConfiguration provides adjusted
    }
}
