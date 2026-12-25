package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EnergyCalibWeightTest {
    @Test fun parsesCommaAndDotDecimalOnlyWithinSupportedRange() {
        assertEquals(72.5f, EnergyCalibWeight.parse("72,5")!!)
        assertEquals(72.5f, EnergyCalibWeight.parse("72.5")!!)
        assertEquals(125.25f, EnergyCalibWeight.parse("125,25")!!)
        assertEquals(20f, EnergyCalibWeight.parse("20")!!)
        assertEquals(400f, EnergyCalibWeight.parse("400")!!)
        assertNull(EnergyCalibWeight.parse(""))
        assertNull(EnergyCalibWeight.parse("19.9"))
        assertNull(EnergyCalibWeight.parse("400.1"))
        assertNull(EnergyCalibWeight.parse("72,"))
    }
}
