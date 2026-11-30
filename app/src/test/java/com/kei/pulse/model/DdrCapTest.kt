package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DdrCapTest {
    // the Odin 3's bus_dcvs/DDR/available_frequencies (2026-11-23)
    private val odin = listOf(547000, 1353000, 1555000, 1708000, 2092000, 2736000, 3187000, 3686000, 4224000, 4761000)
    private val max = 4761000

    @Test fun `a percent picks the highest real memory clock at or under it`() {
        assertEquals(4761000, DdrCap.targetKhz(odin, max, 100))
        assertEquals(4224000, DdrCap.targetKhz(odin, max, 89))
        assertEquals(3686000, DdrCap.targetKhz(odin, max, 78))
        assertEquals(3187000, DdrCap.targetKhz(odin, max, 67))
        assertEquals(2736000, DdrCap.targetKhz(odin, max, 58))
        assertEquals(2092000, DdrCap.targetKhz(odin, max, 44))
    }

    @Test fun `below the lowest clock it takes the lowest, and no table means no cap`() {
        assertEquals(547000, DdrCap.targetKhz(odin, max, 1))
        assertNull(DdrCap.targetKhz(emptyList(), max, 50))
        assertNull(DdrCap.targetKhz(odin, 0, 50))
    }

    private val gold = DdrCap.Voter("/sys/devices/system/cpu/bus_dcvs/DDR/soc:qcom,memlat:ddr:gold", minKhz = 2092000, maxKhz = 4761000)
    private val prime = DdrCap.Voter("/sys/devices/system/cpu/bus_dcvs/DDR/soc:qcom,memlat:ddr:prime", minKhz = 547000, maxKhz = 4761000)

    @Test fun `capping lowers a voter's min first only when it sits above the cap`() {
        assertEquals(
            listOf(
                "echo 1708000 > ${gold.dir}/min_freq", "echo 1708000 > ${gold.dir}/max_freq",
                "echo 1708000 > ${prime.dir}/max_freq",
            ),
            DdrCap.capStatements(listOf(gold, prime), 1708000),
        )
        assertEquals(
            listOf("echo 3187000 > ${gold.dir}/max_freq", "echo 3187000 > ${prime.dir}/max_freq"),
            DdrCap.capStatements(listOf(gold, prime), 3187000),
        )
    }

    @Test fun `restoring raises the max first, then puts the min back`() {
        assertEquals(
            listOf(
                "echo 4761000 > ${gold.dir}/max_freq", "echo 2092000 > ${gold.dir}/min_freq",
                "echo 4761000 > ${prime.dir}/max_freq", "echo 547000 > ${prime.dir}/min_freq",
            ),
            DdrCap.restoreStatements(listOf(gold, prime)),
        )
    }

    @Test fun `only plain sysfs voter names are written to in a root shell`() {
        assertTrue(DdrCap.isSafeName("soc:qcom,memlat:ddr:gold-compute"))
        assertTrue(DdrCap.isSafeName("memlat"))
        assertFalse(DdrCap.isSafeName("x;reboot"))
        assertFalse(DdrCap.isSafeName("a b"))
        assertFalse(DdrCap.isSafeName("\$(id)"))
        assertFalse(DdrCap.isSafeName(".."))
    }
}
