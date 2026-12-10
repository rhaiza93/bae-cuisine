package app.toque.web

import app.toque.core.i18n.tr
import app.toque.core.machine.LinkState
import app.toque.core.machine.Snapshot

/** Ce que le serveur lit dans l'appli (Android) ; remplacé par un faux dans les tests JVM. */
interface WebBackend {
    fun info(): Map<String, Any?>
    /** Liste des résumés déjà sérialisée (et compressée) ; null tant que les recettes ne sont pas chargées. */
    fun recipeList(): CachedJson?
    fun recipeDetail(id: String): Map<String, Any?>?
    fun image(id: String, large: Boolean): Image?
    /** Fichier de assets/web/ (chemin déjà vérifié), null s'il n'existe pas. */
    fun asset(rel: String): ByteArray?
    fun state(): Map<String, Any?>
    val journal: Journal

    /** Commande d'un téléphone appairé (cuisson, manuel, balance, données partagées) ; null : route inconnue ici. */
    fun command(path: String, body: Map<String, Any?>): Outcome? = null
    /** Résumé lisible d'une commande, pour le journal. */
    fun describe(path: String, body: Map<String, Any?>): String = path
    fun settings(authed: Boolean): Map<String, Any?> = mapOf("settings" to ApiRouter.DEFAULT_SETTINGS, "rev" to 1)
    fun week(): Map<String, Any?> = mapOf("week" to null, "rev" to 1)
    fun notes(): Map<String, Any?> = mapOf("notes" to emptyMap<String, Any>())
    /** Historique des cuissons et rappels programmés (téléphone appairé). */
    fun history(): Map<String, Any?> = mapOf("history" to emptyList<Any>())
    fun reminders(): Map<String, Any?> = mapOf("reminders" to emptyList<Any>())

    /** Réponse d'une commande : statut HTTP + corps JSON ({ error } si refus). */
    class Outcome(val status: Int, val body: Map<String, Any?>) {
        val error: String? get() = body["error"] as? String
    }

    /** Seule la version compressée reste en mémoire (~6 fois plus petite) ; décompressée pour un client sans gzip. */
    class CachedJson(val gzip: ByteArray) {
        fun json(): ByteArray = java.util.zip.GZIPInputStream(gzip.inputStream()).use { it.readBytes() }
    }
    /** Photo locale ([bytes]) ou adresse publiée ([redirect]). */
    class Image(val bytes: ByteArray? = null, val type: String = "image/webp", val redirect: String? = null)
}

/** Journal du robot vu par l'API (branché sur Logbook). Niveaux : 'I', 'A', 'E'. */
interface Journal {
    class Line(val time: String, val level: Char, val tag: String, val msg: String)
    fun entries(min: Char, query: String, max: Int): List<Line>
    fun counts(): Map<Char, Int>
    fun sizeBytes(): Long
    var days: Int
    fun fullText(): String
    fun clear()
    fun add(level: Char, tag: String, msg: String)
}

/** État machine pour le téléphone : même forme que machineState() du simulateur. */
object StateJson {
    fun machine(s: Snapshot, cooking: Boolean = false): Map<String, Any?> {
        val bowl = !s.hasSample || s.bowlDetected
        val message = when {
            s.link != LinkState.READY -> when (s.link) {
                LinkState.OFFLINE -> tr("Base non connectée")
                LinkState.ARMING -> tr("Connexion…")
                else -> tr("Connexion perdue")
            }
            s.hasFault -> s.faultMessage.ifEmpty { tr("Défaut de la base") }
            !bowl -> tr("Bol absent")
            s.busy || cooking -> tr("Cuisson en cours")
            else -> ""
        }
        return linkedMapOf(
            "link" to if (s.link == LinkState.READY) "ok" else s.link.name.lowercase(),
            "ready" to (s.ready && !s.busy && !cooking && bowl),
            "lidOpen" to s.lidOpen, "bowl" to bowl, "weightG" to s.weightG, "tempC" to s.actualTempC,
            "speed" to s.speedLevel, "reverse" to (s.busy && s.jobReverse), "tareG" to 0, "message" to message,
        )
    }

    /** [run] : vue de la cuisson autonome (CookEngine.view()), null sans cuisson ; [rev] : révision des données partagées. */
    fun state(s: Snapshot, run: Map<String, Any?>? = null, rev: Long = 1): Map<String, Any?> =
        linkedMapOf("machine" to machine(s, run != null && run["phase"] != "done" && run["phase"] != "stopped"), "run" to run, "rev" to rev)
}
