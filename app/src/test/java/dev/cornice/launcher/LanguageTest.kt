package dev.cornice.launcher

import dev.cornice.launcher.config.textLocale
import dev.cornice.launcher.panel.StopReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

class LanguageTest {

    @Test fun `le date seguono la lingua dei testi`() {
        assertEquals(Locale.ITALY, textLocale(Locale.ITALY, "it"))
        assertEquals(Locale.UK, textLocale(Locale.UK, "en"))
        assertEquals(Locale.ENGLISH, textLocale(Locale.FRANCE, "en"))
    }

    @Test fun `il motivo dello stop si rilegge anche se salvato come testo`() {
        assertEquals(StopReason.SCREEN_OFF, StopReason.of("screen_off"))
        assertEquals(StopReason.HIDDEN, StopReason.of("pannello non più in vista"))
        assertNull(StopReason.of("altro"))
        assertNull(StopReason.of(null))
    }
}
