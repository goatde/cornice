package dev.cornice.launcher

import dev.cornice.launcher.tiling.Consent
import dev.cornice.launcher.tiling.OwnPresses
import dev.cornice.launcher.tiling.consent
import dev.cornice.launcher.tiling.grantedIn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeKeyTest {
    @Test fun `senza pressioni di Cornice, Home e' dell'utente`() = assertFalse(OwnPresses().arrived(1_000))

    @Test fun `ogni pressione di Cornice vale per un solo avviso`() {
        val presses = OwnPresses().apply { pressed(1_000) }
        assertTrue(presses.arrived(1_100))
        assertEquals(0, presses.pending)
        assertFalse(presses.arrived(1_600))
    }

    @Test fun `due avvisi vicini sono la stessa pressione`() {
        val presses = OwnPresses().apply { pressed(1_000) }
        assertTrue(presses.arrived(1_100))
        assertTrue(presses.arrived(1_250))
        // L'eco non si allunga da sola.
        assertFalse(presses.arrived(1_450))
    }

    @Test fun `tocchi rapidi, ogni pressione aspetta il suo avviso`() {
        val presses = OwnPresses().apply { pressed(1_000); pressed(1_100) }
        assertTrue(presses.arrived(1_150))
        assertEquals(1, presses.pending)
        assertTrue(presses.arrived(1_900))
        assertFalse(presses.arrived(2_500))
    }

    @Test fun `un avviso mai arrivato non nasconde l'utente per sempre`() {
        val presses = OwnPresses().apply { pressed(1_000) }
        assertFalse(presses.arrived(4_500))
        assertEquals(0, presses.pending)
    }

    @Test fun `consenso non ancora dato, dato, tolto`() {
        assertEquals(Consent.Waiting, consent(wanted = true, granted = false, before = false))
        assertEquals(Consent.Granted, consent(wanted = true, granted = true, before = false))
        assertEquals(Consent.Revoked, consent(wanted = true, granted = false, before = true))
        assertEquals(Consent.Off, consent(wanted = false, granted = true, before = true))
    }

    @Test fun `l'elenco di Android, anche con la classe abbreviata`() {
        fun granted(list: String) = grantedIn(list, "a.b", "a.b.c.Key")
        assertTrue(granted("x.y/.Z:a.b/a.b.c.Key"))
        assertTrue(granted("a.b/.c.Key"))
        assertFalse(granted("a.b/a.b.c.KeyOther:a.b.debug/a.b.c.Key"))
        assertFalse(granted(""))
    }
}
