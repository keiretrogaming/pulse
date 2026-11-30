package com.kei.pulse.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The joystick-LED hardware gate (GitHub #35 — the Retroid Pocket 5 has no colour key until one is set). */
class RgbAvailabilityTest {

    @Test fun `the colour key existing means LEDs - the Odin, Thor and RP6 case, unchanged`() {
        assertEquals(true, RgbController.availableFrom("#ff00ff00,#ff00ff00", null))
        assertEquals("the on/off key is not even consulted", true, RgbController.availableFrom("#ff000000,#ff000000", "null"))
    }

    @Test fun `GitHub 35 - no colour key yet but the on-off key exists means LEDs`() {
        assertEquals(true, RgbController.availableFrom("null", "1,1"))
        assertEquals(true, RgbController.availableFrom("null", "0,0"))
    }

    @Test fun `neither key means no LED hardware`() {
        assertEquals(false, RgbController.availableFrom("null", "null"))
    }

    /**
     * The root channel reports an ABSENT key as a successful reply with no text: it turns the "null" that
     * `settings get` prints into nothing. Read that way, a missing colour key looked like "no reply yet", so the
     * on/off key was never consulted and the lights never worked on the Retroid Pocket Nova (2026-11-26) — the
     * GitHub #35 fallback above could not fire on a device.
     */
    @Test fun `replies as the root channel gives them - an absent key is a success with nothing`() {
        val absent = Result.success<String?>(null)
        assertEquals(true, RgbController.availableFromReplies(absent, Result.success("0,0")))
        assertEquals(true, RgbController.availableFromReplies(Result.success("#ff00ff00,#ff00ff00"), null))
        assertEquals(false, RgbController.availableFromReplies(absent, absent))
        // A failed read (PServer not ready) is still unknown, never a latched no.
        assertNull(RgbController.availableFromReplies(Result.failure(IllegalStateException("not ready")), null))
        assertNull(RgbController.availableFromReplies(absent, Result.failure(IllegalStateException("not ready"))))
    }

    @Test fun `an unready root reply is unknown, never a latched no`() {
        assertNull(RgbController.availableFrom(null, null))
        assertNull(RgbController.availableFrom("", null))
        assertNull("colour absent but the second read failed", RgbController.availableFrom("null", null))
        assertNull(RgbController.availableFrom("null", ""))
    }
}
