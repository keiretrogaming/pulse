package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * "Stock" on a game means the game runs on the device's own settings, however it was picked: in Quick Access (`auto:off`) or
 * on the Games page (`virtual_stock`). The two used to differ, and each was wrong somewhere (2026-12-26): the Games page's
 * kept Power Saving's governor and with it the lowest clocks, and Quick Access's was shown as Custom and as AutoTDP.
 */
class StockBindingTest {

    private val both = listOf(PerAppConfig.AUTO_OFF_BINDING, ProfileStateResolver.STOCK_PROFILE_ID)
    private fun profile(binding: String?) = PerAppConfig(packageName = "game", appLabel = "Game", profileBinding = binding)

    @Test fun `both ways of picking Stock are Stock, and nothing else is`() {
        both.forEach { assertTrue(it, StockBinding.isStock(it)) }
        (PowerTier.entries.map { PerAppConfig.tierBinding(it) } + listOf(PerAppConfig.AUTO_BINDING, "my-setup", null))
            .forEach { assertFalse("$it", StockBinding.isStock(it)) }
    }

    @Test fun `a Stock game is freed from every limit PULSE holds`() {
        for (binding in both) {
            assertTrue(binding, StockBinding.appliesStockClocks(binding, ambientCaps = true, pulseLocksLimits = false))
            assertTrue("$binding on the Portal or Duo", StockBinding.appliesStockClocks(binding, ambientCaps = false, pulseLocksLimits = true))
        }
    }

    @Test fun `with nothing held, Quick Access's Stock leaves the maker's clocks alone`() {
        assertFalse(StockBinding.appliesStockClocks(PerAppConfig.AUTO_OFF_BINDING, ambientCaps = false, pulseLocksLimits = false))
        assertTrue(StockBinding.appliesStockClocks(ProfileStateResolver.STOCK_PROFILE_ID, ambientCaps = false, pulseLocksLimits = false))
    }

    // The Odin 3, 2026-12-26: under AutoTDP for every game the first Stock game ran on AYN's own limits, the second under the
    // lock PULSE had put on when the first one was left.
    @Test fun `a read-only limit file is PULSE's lock, a writable one is the maker's`() {
        val locked = "100444".toInt(8)
        val maker = listOf("100644", "100664", "100666").map { it.toInt(8) }
        assertTrue(StockBinding.lockedByPulse(maker + locked))
        assertFalse(StockBinding.lockedByPulse(maker))
        assertTrue("unreadable: open the clocks to be sure", StockBinding.lockedByPulse(listOf(maker[0], null)))
        assertFalse("no CPU clusters known", StockBinding.lockedByPulse(emptyList()))
    }

    @Test fun `only a mode that lowers the clocks counts as capping`() {
        listOf(PowerTier.BALANCED, PowerTier.POWER_SAVING, PowerTier.CUSTOM).forEach {
            assertTrue(it.name, StockBinding.ambientCaps(autoTdpDefault = false, activeTierLabel = it.label))
            assertFalse(it.name, StockBinding.ambientCaps(autoTdpDefault = true, activeTierLabel = it.label))
        }
        assertFalse(StockBinding.ambientCaps(false, PowerTier.MAX.label))
        assertFalse(StockBinding.ambientCaps(false, null))
        assertFalse(StockBinding.ambientCaps(false, "Some display profile"))
    }

    // AYANEO (2026-12-22): PULSE keeps WALT between games there, and a Stock game counted as "between games".
    @Test fun `a Stock game in front is seen, by either way of picking Stock`() {
        both.forEach { assertTrue(it, StockBinding.inFront("game", listOf(profile(it)))) }
        assertFalse(StockBinding.inFront("game", listOf(profile(PerAppConfig.AUTO_BINDING))))
        assertFalse(StockBinding.inFront("game", listOf(profile(null))))
        assertFalse("the launcher, with that game's profile saved", StockBinding.inFront("launcher", listOf(profile(both[0]))))
        assertFalse(StockBinding.inFront(null, listOf(profile(both[0]))))
        assertFalse(StockBinding.inFront("game", emptyList()))
    }

    @Test fun `the overlay and the Games page call both Stock`() = both.forEach {
        assertEquals("Stock", com.kei.pulse.overlay.ProfileLabel.resolve(false, it, PowerTier.CUSTOM.label) { null })
        assertEquals("Stock", com.kei.pulse.ui.bindingSummary(profile(it), profiles = emptyList()))
    }
}
