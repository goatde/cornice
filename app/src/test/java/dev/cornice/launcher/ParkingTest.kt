package dev.cornice.launcher

import dev.cornice.launcher.tiling.HomeView
import dev.cornice.launcher.tiling.Parking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ParkingTest {
    private val back = HomeView(front = true, screenReady = true, panelShown = false, homePanels = false)

    @Test fun `senza finestre tolte non si riapre niente`() = assertFalse(Parking().reopen(back))

    @Test fun `chiuse le impostazioni, le finestre tornano`() {
        val parked = Parking().forSettings()
        assertFalse(parked.reopen(back.copy(homePanels = true)))
        assertTrue(parked.reopen(back))
    }

    @Test fun `per il pannello la Home davanti non basta finché il pannello non si è visto`() {
        val parked = Parking().forPanel()
        assertFalse(parked.reopen(back))
        assertFalse(parked.panelSeen().reopen(back.copy(panelShown = true)))
        assertTrue(parked.panelSeen().reopen(back))
    }

    @Test fun `a schermo spento o da bloccato non si riapre`() {
        val parked = Parking().forSettings()
        assertFalse(parked.reopen(back.copy(screenReady = false)))
        assertFalse(parked.reopen(back.copy(front = false)))
    }

    @Test fun `il pannello aperto dalle impostazioni aspetta il suo giro`() {
        val parked = Parking().forSettings().forPanel()
        assertTrue(parked.waitingPanel)
        assertTrue(parked.panelSeen().reopen(back))
    }

    @Test fun `le impostazioni aperte dopo il pannello non perdono l'attesa`() =
        assertTrue(Parking().forPanel().forSettings().waitingPanel)

    @Test fun `dalle impostazioni al pannello si ricorda chi ha chiuso le finestre`() {
        assertTrue(Parking(parked = true, closed = true).forPanel().panelSeen().closed)
        assertFalse(Parking().forSettings().forPanel().closed)
    }
}
