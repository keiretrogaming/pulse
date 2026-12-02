package com.kei.pulse.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.kei.pulse.model.AppColorSource
import com.kei.pulse.model.AppSettings
import com.kei.pulse.model.PowerTier
import com.kei.pulse.model.PulseThemeId

/** The active theme id, so theme-aware visuals (e.g. the Ad Astra background) can branch on it. */
val LocalPulseThemeId = staticCompositionLocalOf { PulseThemeId.SIGNAL }

/**
 * Thermal "ignition" level for the Ad Astra background, 0f (icy / idle) → 1f (max ignition).
 * Driven by the active power tier so the disk's colour temperature tracks the selected profile.
 */
val LocalThermalHeat = compositionLocalOf { 0f }

/** Maps the active power tier to the background ignition level used by Ad Astra. */
fun heatForTier(tier: PowerTier): Float = when (tier) {
    PowerTier.POWER_SAVING -> 0f
    PowerTier.BALANCED -> 0.5f
    PowerTier.MAX -> 1f
    PowerTier.CUSTOM -> 0.25f // manual: load is unknown, so lean cool
}

/**
 * PULSE is a fixed dark "heads-up display" experience, so the scheme is always the
 * deep-space telemetry palette regardless of system light/dark. If the user has chosen
 * a CUSTOM_ACCENT in Settings we honor it for the primary signal color; otherwise the
 * default signal cyan is used. Surfaces stay near-black either way to preserve the HUD.
 */
private class PulsePalette(
    val void: Color,
    val deep: Color,
    val surface: Color,
    val surfaceHi: Color,
    val surfaceHi2: Color,
    val line: Color,
    val primary: Color,
    val primaryDeep: Color,
    val secondary: Color,
    val tertiary: Color,
    val tertiaryDeep: Color,
    val ink: Color,
    val inkDim: Color,
    val inkFaint: Color,
    val onAccent: Color,
)

private fun paletteFor(themeId: PulseThemeId): PulsePalette = when (themeId) {
    // Signal — cool cyan family. Secondary/tertiary are harmonised cyans (mint + sky)
    // instead of the old green/amber clash, so the whole app reads as one signal.
    PulseThemeId.SIGNAL -> PulsePalette(
        void = PulseVoid, deep = PulseDeep, surface = PulseSurface, surfaceHi = PulseSurfaceHi,
        surfaceHi2 = PulseSurfaceHi2, line = PulseLine,
        primary = Color(0xFF3DF0E0), primaryDeep = Color(0xFF08312F),
        secondary = Color(0xFF5BF0C8), tertiary = Color(0xFF57B6FF), tertiaryDeep = Color(0xFF0A2738),
        ink = Color(0xFFE6F6F4), inkDim = Color(0xFF9DB3B9), inkFaint = Color(0xFF6F858C), onAccent = PulseOnSignal,
    )
    // Crimson 2.0 — Project Ronin's reds (#FF2E3A family) on warm blood-black, amber warnings.
    PulseThemeId.CRIMSON -> PulsePalette(
        void = Color(0xFF040101), deep = Color(0xFF080202), surface = Color(0xFF0E0404),
        surfaceHi = Color(0xFF180807), surfaceHi2 = Color(0xFF220C0A), line = Color(0xFF33150F),
        primary = Color(0xFFF2452A), primaryDeep = Color(0xFF4A0F0A),
        secondary = Color(0xFFFFA75E), tertiary = Color(0xFFF2A93B), tertiaryDeep = Color(0xFF3A2507),
        ink = Color(0xFFF5E7E8), inkDim = Color(0xFFB89EA0), inkFaint = Color(0xFF8C7174), onAccent = Color(0xFF1A0507),
    )
    // Cyberpunk 2.0 — magenta-led neon with a cyan second hue on violet-black.
    PulseThemeId.CYBERPUNK -> PulsePalette(
        void = Color(0xFF050307), deep = Color(0xFF0B070E), surface = Color(0xFF100B14),
        surfaceHi = Color(0xFF19111F), surfaceHi2 = Color(0xFF221828), line = Color(0xFF3A1460),
        primary = Color(0xFFFF2BD6), primaryDeep = Color(0xFF3F0B3B),
        secondary = Color(0xFF25E6FF), tertiary = Color(0xFFFFE600), tertiaryDeep = Color(0xFF332E00),
        ink = Color(0xFFEEE7F5), inkDim = Color(0xFFA993C3), inkFaint = Color(0xFF7A6196), onAccent = Color(0xFF14020F),
    )
    // Ronin 2.0 — sumi black, one crimson accent over cold katana steel.
    PulseThemeId.RONIN -> PulsePalette(
        void = Color(0xFF08080A), deep = Color(0xFF0F0F11), surface = Color(0xFF141416),
        surfaceHi = Color(0xFF1C1C20), surfaceHi2 = Color(0xFF26262B), line = Color(0xFF2F3036),
        primary = Color(0xFFE11D36), primaryDeep = Color(0xFF3A0810),
        secondary = Color(0xFFC9D0D7), tertiary = Color(0xFFF2A93B), tertiaryDeep = Color(0xFF3A2507),
        ink = Color(0xFFECEEF0), inkDim = Color(0xFF9FA9B7), inkFaint = Color(0xFF6E7887),
        onAccent = Color(0xFFFAFAF5),
    )
    // Ad Astra — indigo-violet "deep void" (not dead OLED black), icy starlight primary, a
    // periwinkle-nebula secondary, and solar-flare amber for GPU/thermal "ignition" under load.
    PulseThemeId.ADASTRA -> PulsePalette(
        void = Color(0xFF05050A), deep = Color(0xFF08060F), surface = Color(0xFF0C0A16),
        surfaceHi = Color(0xFF12101F), surfaceHi2 = Color(0xFF1A1628), line = Color(0xFF272036),
        primary = Color(0xFF84FFFF), primaryDeep = Color(0xFF07343A),
        secondary = Color(0xFF8C9EFF), tertiary = Color(0xFFFF8F00), tertiaryDeep = Color(0xFF2E1500),
        ink = Color(0xFFE6F6FF), inkDim = Color(0xFF8B93B8), inkFaint = Color(0xFF4D5273),
        onAccent = Color(0xFF04060A),
    )
    PulseThemeId.ECLIPSE -> PulsePalette(
        void = Color.Black, deep = Color.Black, surface = Color.Black,
        surfaceHi = Color(0xFF0B0B0C), surfaceHi2 = Color(0xFF131315), line = Color(0xFF2A2A2D),
        primary = Color(0xFFF6F1E8), primaryDeep = Color(0xFF1B1A18),
        secondary = Color(0xFF9CC8FF), tertiary = Color(0xFFFFC267), tertiaryDeep = Color(0xFF3A2507),
        ink = Color(0xFFF5F5F4), inkDim = Color(0xFFA3A5AA), inkFaint = Color(0xFF777A80), onAccent = Color.Black,
    )
}

private fun pulseColorScheme(settings: AppSettings): androidx.compose.material3.ColorScheme {
    val p = paletteFor(settings.themeId)
    return darkColorScheme(
        primary = if (settings.colorSource == AppColorSource.CUSTOM_ACCENT) {
            Color(settings.accentColor)
        } else {
            p.primary
        },
        onPrimary = p.onAccent,
        primaryContainer = p.primaryDeep,
        onPrimaryContainer = p.primary,
        secondary = p.secondary,
        onSecondary = p.onAccent,
        secondaryContainer = p.surfaceHi2,
        onSecondaryContainer = p.ink,
        tertiary = p.tertiary,
        onTertiary = p.onAccent,
        tertiaryContainer = p.tertiaryDeep,
        onTertiaryContainer = p.tertiary,
        background = p.void,
        onBackground = p.ink,
        surface = p.surface,
        onSurface = p.ink,
        surfaceVariant = p.surfaceHi,
        onSurfaceVariant = p.inkDim,
        surfaceContainerLowest = p.void,
        surfaceContainerLow = p.deep,
        surfaceContainer = p.surface,
        surfaceContainerHigh = p.surfaceHi,
        surfaceContainerHighest = p.surfaceHi2,
        surfaceBright = p.surfaceHi2,
        surfaceDim = p.deep,
        surfaceTint = p.primary,
        inverseSurface = p.ink,
        inverseOnSurface = p.void,
        outline = p.line,
        outlineVariant = p.inkFaint,
        error = PulseRed,
        onError = PulseOnSignal,
        errorContainer = PulseRedDeep,
        onErrorContainer = PulseRed,
        scrim = Color(0xCC000000),
    )
}

@Composable
fun PulseTheme(
    settings: AppSettings = AppSettings(),
    @Suppress("UNUSED_PARAMETER") darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = pulseColorScheme(settings)
    val view = LocalView.current

    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            window.statusBarColor = Color.Transparent.toArgb()
            window.navigationBarColor = Color.Transparent.toArgb()
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = false
            controller.isAppearanceLightNavigationBars = false
        }
    }

    val style = remember(settings.themeId, settings.colorSource, settings.accentColor) {
        pulseStyleFor(
            settings.themeId,
            customAccent = if (settings.colorSource == AppColorSource.CUSTOM_ACCENT) Color(settings.accentColor) else null,
        )
    }
    MaterialTheme(
        colorScheme = colorScheme,
        typography = remember(style) { pulseTypography(style) },
        shapes = remember(style) { pulseShapes(style) },
    ) {
        CompositionLocalProvider(
            LocalPulseThemeId provides settings.themeId,
            LocalPulseStyle provides style,
        ) {
            content()
        }
    }
}
