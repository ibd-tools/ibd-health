package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppLanguageTest {
    @Test fun choiceFromTags() {
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromTags(""))
        assertEquals(AppLanguage.GERMAN, AppLanguage.fromTags("de"))
        assertEquals(AppLanguage.GERMAN, AppLanguage.fromTags("de-AT,en-US"))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.fromTags("en-GB"))
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromTags("fr-FR"))
    }

    @Test fun effectiveLanguage() {
        assertEquals("de", AppLanguage.effective(AppLanguage.GERMAN, listOf("fr-FR")))
        assertEquals("en", AppLanguage.effective(AppLanguage.ENGLISH, listOf("de-DE")))
        assertEquals("de", AppLanguage.effective(AppLanguage.SYSTEM, listOf("de-CH")))
        assertEquals("en", AppLanguage.effective(AppLanguage.SYSTEM, listOf("fr-FR")))
        assertEquals("de", AppLanguage.effective(AppLanguage.SYSTEM, listOf("fr-FR", "de-DE")))
        assertEquals("en", AppLanguage.effective(AppLanguage.SYSTEM, emptyList()))
    }

    @Test fun unsupportedSystemLanguage() {
        assertEquals("fr-FR", AppLanguage.unsupportedSystemTag(AppLanguage.SYSTEM, listOf("fr-FR", "de-DE")))
        assertNull(AppLanguage.unsupportedSystemTag(AppLanguage.SYSTEM, listOf("en-US", "fr-FR")))
        assertNull(AppLanguage.unsupportedSystemTag(AppLanguage.SYSTEM, listOf("de-DE")))
        assertNull(AppLanguage.unsupportedSystemTag(AppLanguage.GERMAN, listOf("fr-FR")))
        assertNull(AppLanguage.unsupportedSystemTag(AppLanguage.SYSTEM, emptyList()))
    }

    @Test fun ownName() {
        assertEquals("Deutsch", AppLanguage.ownName("de"))
        assertEquals("English", AppLanguage.ownName("en"))
        assertEquals("Français", AppLanguage.ownName("fr-FR"))
    }
}
