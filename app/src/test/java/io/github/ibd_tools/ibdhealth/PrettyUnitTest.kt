package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Test

class PrettyUnitTest {
    @Test fun readableUnits() {
        for ((raw, shown) in listOf("10*9/L" to "×10⁹/L", "10*12/L" to "×10¹²/L", "10*3/uL" to "×10³/µL", "ug/L" to "µg/L", "umol/L" to "µmol/L", "uU/mL" to "µU/mL", "ukat/L" to "µkat/L"))
            assertEquals(shown, prettyUnit(raw))
    }

    @Test fun othersStayUnchanged() {
        for (u in listOf("", "mg/dl", "µg/l", "U/L", "%", "g/dL", "mg/kg", "Punkte", "units")) assertEquals(u, prettyUnit(u))
    }
}
