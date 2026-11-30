package com.kei.pulse.ui.shots

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.kei.pulse.model.AppSettings
import com.kei.pulse.model.PulseThemeId
import com.kei.pulse.overlay.QuickAccessNavIntent
import com.kei.pulse.ui.shots.ShotSupport.shoot
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The 2.0 Quick Access bar (expanded, docked right) in every theme; one extra shot per tab for Signal. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1280dp-h720dp-land-mdpi")
class QuickAccessShotTest {
    @get:Rule val rule = createComposeRule()

    @Before fun gate() = ShotSupport.requireShots()

    private fun render(name: String, theme: PulseThemeId, intents: List<QuickAccessNavIntent> = emptyList()) {
        rule.mainClock.autoAdvance = false
        val nav = MutableSharedFlow<QuickAccessNavIntent>(extraBufferCapacity = 16)
        val settings = AppSettings(themeId = theme, autoTdpDefaultEnabled = true, quickAccessEnabled = true)
        rule.setContent { ShotScreens.QuickAccessBar(settings, 424.dp, nav) }
        rule.mainClock.advanceTimeBy(400)
        intents.forEach {
            nav.tryEmit(it)
            rule.mainClock.advanceTimeBy(200)
        }
        rule.mainClock.advanceTimeBy(400)
        rule.shoot(name)
    }

    @Test fun signal() = render("qa_signal", PulseThemeId.SIGNAL, listOf(QuickAccessNavIntent.DOWN))
    @Test fun crimson() = render("qa_crimson", PulseThemeId.CRIMSON, listOf(QuickAccessNavIntent.DOWN))
    @Test fun cyberpunk() = render("qa_cyberpunk", PulseThemeId.CYBERPUNK, listOf(QuickAccessNavIntent.DOWN))
    @Test fun ronin() = render("qa_ronin", PulseThemeId.RONIN, listOf(QuickAccessNavIntent.DOWN))
    @Test fun adastra() = render("qa_adastra", PulseThemeId.ADASTRA, listOf(QuickAccessNavIntent.DOWN))
    @Test fun signalFan() = render("qa_signal_fan", PulseThemeId.SIGNAL, listOf(QuickAccessNavIntent.TAB_NEXT))
    @Test fun signalSystem() = render("qa_signal_system", PulseThemeId.SIGNAL, List(4) { QuickAccessNavIntent.TAB_NEXT } + QuickAccessNavIntent.DOWN)
}
