package app.toque.ui

/**
 * Marge basse du voile des fenêtres (UI-H1) : Pause et Stop doivent rester touchables quand une fenêtre
 * s'ouvre, y compris une fenêtre qui surgit d'elle-même (rappel, fin de minuteur, départ demandé par un
 * téléphone). Sans marge, le voile couvrait la barre machine, et un appui sur Stop fermait la fenêtre au
 * lieu d'arrêter la lame.
 *
 * Pur calcul, en pixels, sans Android : testé par `OverlayInsetTest`.
 */
object OverlayInset {
    /**
     * [barVisible], [barHeight] : la barre machine (Pause, Stop) en bas de l'écran. Masquée (cuisson
     * guidée), c'est la rangée d'arrêt de l'écran qui compte : [stopZoneTop], son haut dans la fenêtre, ou
     * `null` s'il n'y en a pas. [rootTop], [rootHeight] : la racine de l'activité dans la fenêtre.
     * La marge ne dépasse jamais un tiers de l'écran : la fenêtre doit rester lisible.
     */
    fun bottom(barVisible: Boolean, barHeight: Int, stopZoneTop: Int?, rootTop: Int, rootHeight: Int): Int {
        if (barVisible) return barHeight
        val top = stopZoneTop ?: return 0
        return (rootTop + rootHeight - top).coerceIn(0, rootHeight / 3)
    }
}
