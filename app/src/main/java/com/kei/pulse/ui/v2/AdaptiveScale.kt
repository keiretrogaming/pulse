package com.kei.pulse.ui.v2

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.kei.pulse.model.UiScale

/**
 * Draws [content] at the window's automatic interface scale ([UiScale]): on a window smaller than the
 * 960 × 540 dp design size every dp and sp shrinks together, so the layout keeps its proportions instead of
 * collapsing. Dialogs and menus opened inside inherit it. The user's own Android font size still applies.
 *
 * For the main window only — the in-game overlay and the Quick Access bar size themselves.
 */
@Composable
fun AdaptiveUiScale(content: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val factor = UiScale.factor(maxWidth.value, maxHeight.value)
        if (factor >= 1f) {
            content()
        } else {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density * factor, base.fontScale)) { content() }
        }
    }
}
