package com.kei.pulse.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** C7: Quick Access "Stock" on a game that follows a global tier = stock clocks for that game. */
class StockBindingTest {

    @Test fun `a global capping tier makes Stock engage and apply stock clocks`() {
        listOf(PowerTier.BALANCED, PowerTier.POWER_SAVING, PowerTier.CUSTOM).forEach { tier ->
            val caps = StockBinding.ambientCaps(autoTdpDefault = false, activeTierLabel = tier.label)
            assertTrue(tier.name, caps)
            assertTrue(tier.name, StockBinding.engages(hasExtras = false, ambientCaps = caps))
            assertTrue(tier.name, StockBinding.appliesStockClocks(caps))
        }
    }

    @Test fun `under the global AutoTDP default Stock keeps its old meaning - just no AutoTDP`() {
        val caps = StockBinding.ambientCaps(autoTdpDefault = true, activeTierLabel = PowerTier.CUSTOM.label)
        assertFalse(caps)
        assertFalse(StockBinding.engages(hasExtras = false, ambientCaps = caps))
    }

    @Test fun `Max already runs the full ceiling - nothing to undo`() {
        assertFalse(StockBinding.ambientCaps(false, PowerTier.MAX.label))
    }

    @Test fun `an unknown or missing tier label is treated as not capping`() {
        assertFalse(StockBinding.ambientCaps(false, null))
        assertFalse(StockBinding.ambientCaps(false, "Some display profile"))
    }

    @Test fun `a Stock binding with a fan or refresh extra always engages, as before`() {
        assertTrue(StockBinding.engages(hasExtras = true, ambientCaps = false))
        assertFalse("extras alone never apply stock clocks", StockBinding.appliesStockClocks(false))
    }
}
