package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Test

class SysfsLightPlanTest {

    @Test
    fun `a snapshot restores every LED it recorded`() {
        val led = "/sys/class/leds/left:stick:0"
        assertEquals(
            listOf("echo '1 2 3' > $led/multi_intensity", "echo 40 > $led/brightness"),
            SysfsLightPlan.restoreStatements("$led|1 2 3|40;"),
        )
    }

    @Test
    fun `junk is never written back`() {
        for (bad in listOf("", "/etc/x|1 2 3|4;", "/sys/class/leds/left:stick:0|\$(reboot)|4;", "a|b;")) {
            assertEquals(bad, emptyList<String>(), SysfsLightPlan.restoreStatements(bad))
        }
    }
}
