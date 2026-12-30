package app.toque

/**
 * Données mises de côté (fichier abîmé, recettes illisibles) : jusqu'ici seulement au journal. Ici, une
 * file de messages que l'écran du robot montre une fois, pour que le propriétaire sache qu'une copie
 * existe (`.bad-…`) au lieu de croire ses recettes perdues. Fil quelconque ; [onAlert] est appelé sur
 * le fil qui ajoute, l'interface se charge de repasser sur le sien.
 */
object DataAlerts {
    private val pending = ArrayList<String>()
    @Volatile var onAlert: Runnable? = null

    fun add(message: String) {
        synchronized(pending) { if (message !in pending) pending += message }
        try { onAlert?.run() } catch (_: Throwable) {}
    }

    /** Messages pas encore montrés ; la file est vidée. */
    fun drain(): List<String> = synchronized(pending) { pending.toList().also { pending.clear() } }
}
