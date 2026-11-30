package com.kei.pulse.model

import com.kei.pulse.model.DeviceBatch.Entry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceBatchTest {
    private val entries = listOf(
        Entry.File("/sys/devices/platform/soc/*.ufshc/health_descriptor/life_time_estimation_a"),
        Entry.Prop("ro.vendor.qti.soc_name"),
    )

    @Test fun script_readsOnlyWithBuiltinsAndGetprop() {
        val s = DeviceBatch.script(entries)!!
        assertTrue(s.contains("for f in /sys/devices/platform/soc/*.ufshc/health_descriptor/life_time_estimation_a; do read -r v < \"\$f\"; break; done 2>/dev/null"))
        assertTrue(s.contains("v=\$(getprop ro.vendor.qti.soc_name 2>/dev/null)"))
        assertFalse(s.contains("\r"))
        assertTrue(s.lines().first().startsWith("print -nr -- 'DB'"))
        assertTrue(s.trimEnd().endsWith("echo '|#|END'"))
    }

    @Test fun script_refusesAnythingThatCouldBeACommand() {
        for (bad in listOf("/sys/a; rm -rf /", "/sys/\$(id)", "/sys/a`id`", "/sys/a b", "relative/path", "/sys/../data", "/sys/a|cat", "/sys/a>b")) {
            assertNull(bad, DeviceBatch.script(listOf(Entry.File(bad))))
        }
        for (bad in listOf("a;b", "a b", "\$(id)", "")) {
            assertNull(bad, DeviceBatch.script(listOf(Entry.Prop(bad))))
        }
        assertNull(DeviceBatch.script(emptyList()))
    }

    @Test fun script_readsAnEdidAsHexAndMatchesOneName() {
        val s = DeviceBatch.script(listOf(Entry.Hex("/sys/class/drm/card*-DSI-1/edid"), Entry.Match("/proc/device-tree/soc/*/name", "icna3520 amol")))!!
        assertTrue(s.contains("v=; for f in /sys/class/drm/card*-DSI-1/edid; do v=\$(od -An -v -tx1 -N128 \"\$f\" | tr -d ' \\n'); break; done 2>/dev/null"))
        assertTrue(s.contains("case \"\$n\" in 'icna3520 amol'*) v=\"\$v\$n=\$(od -An -v -tx1 -N4 \"\${f%/*}/phandle\" | tr -d ' \\n');\";; esac"))
        for (bad in listOf("a'b", "a;b", "a*", "\$(id)", "a\nb", "")) {
            assertNull(bad, DeviceBatch.script(listOf(Entry.Match("/proc/a", bad))))
        }
        assertNull(DeviceBatch.script(listOf(Entry.Hex("/sys/a; id"))))
        assertNull(DeviceBatch.script(listOf(Entry.Match("/sys/a|id", "ok"))))
    }

    @Test fun parse_acceptsOnlyAFramedReplyWithOneValuePerEntry() {
        assertEquals(listOf("0x01", "sun"), DeviceBatch.parse("DB|#|0x01|#|sun|#|END", 2))
        assertEquals(listOf(null, "sun"), DeviceBatch.parse("DB|#||#|sun|#|END\nnoise", 2))
        assertNull(DeviceBatch.parse("DB|#|0x01|#|END", 2))
        assertNull(DeviceBatch.parse("XX|#|0x01|#|sun|#|END", 2))
        assertNull(DeviceBatch.parse(null, 2))
        assertNull(DeviceBatch.parse("DB|#|0x01|#|sun", 2))
    }
}
