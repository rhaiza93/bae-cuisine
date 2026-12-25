package app.toque.web

import app.toque.core.i18n.tr

/**
 * ⚠ DÉPART DEMANDÉ PAR UN TÉLÉPHONE — la veille n'éteint que l'écran : sans ce passage, le moteur partait sur un
 * robot d'apparence éteint, alors que quelqu'un pouvait avoir les mains dans le bol.
 *
 * Écran éteint : on l'allume, et la commande ATTEND que quelqu'un touche « Démarrer » sur le robot (une minute au plus).
 * Tant que personne n'a touché le robot depuis, rappuyer sur le téléphone ne fait que renouveler la demande.
 * Écran allumé par quelqu'un sur place : le téléphone commande comme avant. Pause, Attendre et Stop passent toujours.
 */
class PhoneStart(
    private val screen: Screen,
    private val now: () -> Long,
    /** Où en est la cuisson : une demande faite pour une autre étape n'est plus valable. */
    private val where: () -> String,
    private val run: (path: String, body: Map<String, Any?>) -> WebBackend.Outcome?,
) {
    interface Screen {
        /** L'écran est réellement allumé. */
        fun isOn(): Boolean
        /** Demande l'allumage (sans attendre). */
        fun wake()
        /** Met Bae au premier plan, là où sont le décompte et le bouton Stop. */
        fun show()
        /** Une demande attend : à montrer sur le robot. */
        fun ask()
        fun pause(ms: Long)
    }

    class Pending(val path: String, val body: Map<String, Any?>, val where: String, val until: Long)

    private val lock = Any()
    private var waiting: Pending? = null
    /** Écran allumé par un téléphone, et personne n'a encore touché le robot. */
    private var alone = false

    /** Refus à renvoyer au téléphone, ou null si la commande peut passer. */
    fun gate(path: String, body: Map<String, Any?>): WebBackend.Outcome? {
        if (path == "/api/sleep" || (path == "/api/control" && action(body) == "stop")) { cancel(); return null }
        if (!starts(path, body)) return null
        if (!screen.isOn()) {
            synchronized(lock) { alone = true }
            if (!light()) { cancel(); return refuse(tr("L'écran du robot ne s'allume pas : départ refusé par sécurité. Va voir le robot.")) }
        }
        val direct = synchronized(lock) {
            waiting = if (alone) Pending(path, body, where(), now() + VALID_MS) else null
            !alone
        }
        screen.show()
        if (direct) return null
        screen.ask()
        return refuse(tr("Le robot était en veille : touche « Démarrer » sur son écran pour confirmer."))
    }

    /** Demande à confirmer sur le robot, null s'il n'y en a pas ou plus. */
    fun pending(): Pending? = synchronized(lock) {
        if (waiting.let { it != null && now() >= it.until }) waiting = null
        waiting
    }

    /** « Démarrer » touché sur le robot ; message de refus, ou null si c'est parti. */
    fun accept(p: Pending): String? {
        val ok = synchronized(lock) {
            val good = pending() === p && p.where == where()
            if (waiting === p) waiting = null
            alone = false
            good
        }
        if (!ok) return tr("Cette demande n'est plus valable : relance depuis le téléphone.")
        val o = run(p.path, p.body) ?: return tr("Commande inconnue")
        return if (o.status == 200) null else (o.body as? Map<*, *>)?.get("error")?.toString() ?: tr("Refusé")
    }

    /** Demande abandonnée ([p] null : quelle qu'elle soit). */
    fun cancel(p: Pending? = null) = synchronized(lock) { if (p == null || waiting === p) waiting = null }

    /** Quelqu'un touche le robot (écran ou bouton) : il y a une personne devant. */
    fun touched() = synchronized(lock) { alone = false }

    private fun light(): Boolean {
        screen.wake()
        var waited = 0L
        while (!screen.isOn()) {
            if (waited >= WAIT_MS) return false
            screen.pause(STEP_MS)
            waited += STEP_MS
        }
        return true
    }

    private fun refuse(message: String) = WebBackend.Outcome(409, mapOf("error" to message))

    companion object {
        const val WAIT_MS = 3_000L
        const val STEP_MS = 100L
        const val VALID_MS = 60_000L
        private val STARTS = setOf("/api/cook", "/api/manual", "/api/warm")
        /** « added », « skip » et « timer » mènent à l'étape suivante, donc à un décompte puis au moteur. */
        private val ACTIONS = setOf("resume", "added", "skip", "timer")

        private fun action(body: Map<String, Any?>): String = body["action"]?.toString() ?: ""

        fun starts(path: String, body: Map<String, Any?>): Boolean =
            path in STARTS || (path == "/api/control" && action(body) in ACTIONS)
    }
}
