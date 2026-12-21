package dev.cornice.launcher.tiling

/**
 * Le finestre del workspace tolte di mezzo per un pannello di Cornice (pannello, impostazioni, sfondi): con
 * Shizuku si chiudono, con il servizio di accessibilità si riducono. Il workspace resta com'era, e le sue app
 * tornano nei loro riquadri quando l'utente è di nuovo nella Home.
 */
data class Parking(val parked: Boolean = false, val waitingPanel: Boolean = false) {
    /** Per il pannello: finché non si è aperto, la Home davanti non vuol dire che l'utente è tornato. */
    fun forPanel() = Parking(parked = true, waitingPanel = true)
    fun forSettings() = copy(parked = true)
    /** Il pannello si è visto: da qui basta tornare alla Home. */
    fun panelSeen() = copy(waitingPanel = false)

    /**
     * Se le finestre possono tornare. Il pannello si apre anche da solo (risveglio, sensore, carica), a schermo
     * spento o da bloccato: le app si riaprono solo con la Home davanti, sbloccata e senza pannelli aperti.
     */
    fun reopen(home: HomeView) = parked && !waitingPanel && home.front && home.screenReady && !home.panelShown && !home.homePanels
}

/** Quello che conta per riaprire le finestre. */
data class HomeView(
    /** La Home è in vista e ha il focus. */
    val front: Boolean,
    /** Schermo acceso e tablet sbloccato. */
    val screenReady: Boolean,
    /** Il pannello (PanelActivity) è in vista. */
    val panelShown: Boolean,
    /** Impostazioni o sfondi aperti nella Home. */
    val homePanels: Boolean,
)
