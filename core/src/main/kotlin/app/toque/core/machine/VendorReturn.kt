package app.toque.core.machine

import app.toque.core.i18n.tr

/**
 * Retour définitif à l'appli d'origine (Réglages › Appli d'origine, ou mode sans échec après des
 * plantages à la suite) : **rien n'est dit fait sans avoir été constaté**.
 *
 * Dans l'ordre :
 * 1. l'appli d'origine de ce robot est installée ;
 * 2. son service moteur est réactivé, **et relu** ;
 * 3. si Bae est l'écran d'accueil, l'accueil est rendu à l'appli d'origine (`set-home.sh`, qui retire
 *    aussi le filet anti-enfermement), **et relu** ; si l'accueil est déjà relu comme celui d'origine,
 *    le filet est retiré : il n'a plus rien à protéger et rallumerait l'ADB par le Wi-Fi à chaque
 *    démarrage. Sur une lecture ratée ou le sélecteur, Bae peut encore être l'accueil : le filet reste.
 *
 * Au premier échec, on s'arrête et on remet ce qui a été changé : Bae garde la main, en Machine
 * réelle. L'appelant ne passe en mode Démo et ne libère le moteur qu'une fois [run] revenu à `null`.
 */
object VendorReturn {

    /** Ce que le retour demande au robot. Chaque réponse est un état **relu**, jamais un code de retour. */
    interface Robot {
        val stockPackage: String
        fun stockInstalled(): Boolean
        /** L'appli d'origine a un service moteur que Bae a coupé (absent : rien à réactiver). */
        fun hasMotorService(): Boolean
        /** Active ou coupe ce service ; vrai seulement si l'état relu auprès d'Android est celui demandé. */
        fun setStockMotor(enabled: Boolean): Boolean
        fun home(): HomeApp.Home
        /** Rend l'accueil à l'appli d'origine et le relit ; `null` si c'est fait, sinon ce qui a échoué. */
        fun giveHomeBack(): String?
        fun dropGuard()
    }

    /** `null` : moteur et accueil rendus, tous deux relus. Sinon le motif, et rien n'est resté changé. */
    fun run(r: Robot): String? {
        if (!r.stockInstalled())
            return tr("L'appli d'origine de ce robot (%s) n'est pas installée : rien n'a été changé.", r.stockPackage)
        val motor = r.hasMotorService()
        if (motor && !r.setStockMotor(true)) {
            r.setStockMotor(false)
            return tr("Le moteur n'a pas pu être rendu à l'appli d'origine (accès root refusé ?) : rien n'a été changé, Bae Cuisine garde la main.")
        }
        when (r.home()) {
            HomeApp.Home.BAE -> r.giveHomeBack()?.let { problem ->
                if (motor) r.setStockMotor(false)
                return tr("L'écran de démarrage n'a pas pu être rendu à l'appli d'origine : rien n'a été changé. %s", problem)
            }
            HomeApp.Home.STOCK -> r.dropGuard()
            HomeApp.Home.CHOOSER, HomeApp.Home.OTHER, HomeApp.Home.UNKNOWN -> {}
        }
        return null
    }
}
