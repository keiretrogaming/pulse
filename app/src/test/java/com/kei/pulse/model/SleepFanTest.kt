package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SleepFanTest {
    @Test
    fun `screen off and fan powered - switch it off`() {
        assertEquals(SleepFan.Action.SWITCH_OFF, SleepFan.decide(screenOn = false, powerState = "1"))
        assertEquals(SleepFan.Action.SWITCH_OFF, SleepFan.decide(screenOn = false, powerState = " 1\n"))
    }

    @Test
    fun `screen off and the vendor already switched it off - leave it`() {
        assertEquals(SleepFan.Action.SKIP_ALREADY_OFF, SleepFan.decide(screenOn = false, powerState = "0"))
    }

    @Test
    fun `screen back on - never touch the fan`() {
        assertEquals(SleepFan.Action.SKIP_AWAKE, SleepFan.decide(screenOn = true, powerState = "1"))
        assertEquals(SleepFan.Action.SKIP_AWAKE, SleepFan.decide(screenOn = true, powerState = "0"))
        assertEquals(SleepFan.Action.SKIP_AWAKE, SleepFan.decide(screenOn = true, powerState = null))
    }

    @Test
    fun `unreadable power switch - change nothing`() {
        assertEquals(SleepFan.Action.SKIP_UNREADABLE, SleepFan.decide(screenOn = false, powerState = null))
        assertEquals(SleepFan.Action.SKIP_UNREADABLE, SleepFan.decide(screenOn = false, powerState = ""))
        assertEquals(SleepFan.Action.SKIP_UNREADABLE, SleepFan.decide(screenOn = false, powerState = "garbage"))
    }

    @Test
    fun `commands write the vendor's own values, duty first, and read the switch back`() {
        assertEquals(
            "echo 0 > /d; echo 0 > /s; cat /s",
            SleepFan.switchOffCommand("/d", "/s"),
        )
        assertEquals("echo 1 > /s", SleepFan.powerOnCommand("/s"))
    }

    @Test
    fun `the switch-off fits one inline root command and the settle outlasts the vendor's window`() {
        // PServer runs only ~the first 256 bytes of an inline command (CLAUDE.md, root-command cutoff).
        val cmd = SleepFan.switchOffCommand("/sys/class/gpio5_pwm2/duty", "/sys/class/gpio5_pwm2/state")
        assertTrue(cmd.length < 200)
        // The vendor switches the fan off <= ~0.7 s after the key; PULSE hands back >= ~0.2 s after it.
        assertTrue(SleepFan.SETTLE_MS >= 1_000L)
        assertTrue(SleepFan.WAKE_LOCK_MS > SleepFan.SETTLE_MS + 1_000L)
    }
}
