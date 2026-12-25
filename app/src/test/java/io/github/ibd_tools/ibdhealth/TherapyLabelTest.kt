package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class TherapyLabelTest {
    private fun label(name: String, dosage: String) = Therapy(name, LocalDate.of(2026, 1, 1), null, dosage).label

    @Test fun ownEntryShowsNameAndDosage() = assertEquals("Mesalazin 3 g", label("Mesalazin", "3 g"))
    @Test fun nameIsNotRepeated() {
        assertEquals("Mesalazin", label("Mesalazin", "Mesalazin"))
        assertEquals("mesalazin 3 g daily", label("Mesalazin", "mesalazin 3 g daily"))
    }
    @Test fun withoutDosageOnlyTheName() = assertEquals("Mesalazin", label("Mesalazin", " "))
}
