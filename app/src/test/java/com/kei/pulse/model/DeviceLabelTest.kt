package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeviceLabelTest {
    @Test fun `the Odin family gets a space before the number`() {
        assertEquals("Odin 3", DeviceLabel.modelName("Odin3"))
        assertEquals("Odin 3 Portal", DeviceLabel.modelName("Odin3 Portal"))
        assertEquals("AYN Thor", DeviceLabel.modelName("AYN Thor"))
        assertEquals("Retroid Pocket 6", DeviceLabel.modelName("Retroid Pocket 6"))
    }

    @Test fun `known SoCs get their marketing name, unknown ones pass through`() {
        assertEquals("Dragonwing Q8", DeviceLabel.socName("CQ8725S"))
        assertEquals("Snapdragon 8 Gen 2", DeviceLabel.socName("QCS8550"))
        assertEquals("XYZ123", DeviceLabel.socName("XYZ123"))
        assertNull(DeviceLabel.socName("unknown"))
        assertNull(DeviceLabel.socName(""))
    }

    @Test fun `the line joins what is known`() {
        assertEquals("Odin 3 · Dragonwing Q8", DeviceLabel.line("Odin3", "CQ8725S"))
        assertEquals("AYN Thor", DeviceLabel.line("AYN Thor", null))
        assertNull(DeviceLabel.line(null, null))
    }
}
