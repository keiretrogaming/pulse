package com.kei.pulse.ui.shots

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.kei.pulse.model.PerAppConfig
import com.kei.pulse.model.PulseThemeId
import com.kei.pulse.ui.InstalledGames
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** "N set up" counts the games in the list, not a profile kept for a game that was uninstalled (Portal, 2026-11-29). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = ShotScreens.DEVICE_QUALIFIERS)
class GamesCountTest {
    @get:Rule val rule = createComposeRule()

    private val gone = PerAppConfig(packageName = "com.was.uninstalled", profileBinding = PerAppConfig.AUTO_BINDING)
    private val here = PerAppConfig(packageName = "com.megabonk.game", profileBinding = PerAppConfig.AUTO_BINDING)

    @Test
    fun onlyInstalledGamesAreCounted() {
        ShotScreens.installFakeGames()
        val pm = ApplicationProvider.getApplicationContext<android.content.Context>().packageManager
        assertEquals(1, InstalledGames.count(listOf(gone, here), InstalledGames.listed(pm)::contains))
        assertEquals(0, InstalledGames.count(emptyList()) { true })
    }

    @Test
    fun theGamesPageSaysHowManyItLists() {
        ShotScreens.installFakeGames()
        rule.mainClock.autoAdvance = false
        rule.setContent { ShotScreens.Games(ShotScreens.settingsFor(PulseThemeId.SIGNAL), extraConfigs = listOf(gone)) }
        rule.waitUntil(10_000) {
            rule.mainClock.advanceTimeBy(100)
            rule.onAllNodes(hasText("3 set up", substring = true, ignoreCase = true)).fetchSemanticsNodes().isNotEmpty()
        }
    }
}
