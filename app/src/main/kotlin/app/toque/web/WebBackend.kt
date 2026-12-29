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
    /** Nouveautés Lidl (lot R0) : { news: [{ id, seen }], days, max }, les plus récentes d'abord ; public, sans profil. */
    fun news(): Map<String, Any?> = mapOf("news" to emptyList<Any>(), "days" to 30, "max" to 12)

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
    /**
     * [boardTemps] : degrés que la base pilotée tient (`BoardCodec.boardTemperaturesC`), publiés pour que la
     * page propose les mêmes crans que l'écran Manuel du robot (les 40 °C du Smart) ; null : la page garde sa
     * table (celle du Connect).
     */
    fun machine(s: Snapshot, cooking: Boolean = false, boardTemps: List<Int>? = null): Map<String, Any?> {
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
        return linkedMapOf<String, Any?>(
            "link" to if (s.link == LinkState.READY) "ok" else s.link.name.lowercase(),
            "ready" to (s.ready && !s.busy && !cooking && bowl),
            "lidOpen" to s.lidOpen, "bowl" to bowl,
            // Rien de faux dans une jauge en direct : la page affiche « — » plutôt qu'un chiffre quand
            // la mesure n'en est pas une.
            // - weightKnown : faux quand la référence de bol vide manque (balance brute) ;
            // - tempKnown : faux quand la base ne mesure pas la température de façon exploitable et
            //   annonce 0 °C — le Smart le fait bol bouillant compris. Une lecture positive, elle,
            //   reste vraie (la base sous-estime, elle ne surestime pas) et continue d'être affichée ;
            // - contentMayBeHot : ce qu'on sait à la place d'une mesure, pour ne pas laisser un vide.
            "weightG" to s.weightG, "weightKnown" to s.weightKnown, "tempC" to s.actualTempC,
            "tempKnown" to s.tempReadable,
            "contentMayBeHot" to s.contentMayBeHot,
            // Le verdict « contenu à traiter comme chaud » du contrôleur, publié tel quel : la page le
            // **consulte** pour proposer la confirmation du mixage chaud et pour refuser le Turbo, au lieu
            // de le redériver d'un `tempC >= 60` qu'une base annonçant 0 °C hors chauffe rend toujours faux
            // — elle donnait alors un refus sans aucun moyen de confirmer. Ce champ et [contentMayBeHot]
            // disent deux choses différentes : celui-ci est la question de sûreté (mesuré chaud OU présumé),
            // l'autre dit seulement s'il n'y a pas de mesure derrière.
            "hot" to s.hot,
            // Les deux pesées existent-elles : la page s'en sert pour savoir si la balance a de quoi
            // annoncer un poids. Elle n'avertit plus que le « 0 » les détruirait — il ne les touche plus.
            "emptyBowlRefsMeasured" to s.emptyBowlRefsMeasured,
            // Et quand elles manquent, la page explique le « — » de la balance au lieu de le laisser
            // passer pour une panne — ce que le propriétaire a cru. L'écran du robot le dit déjà.
            "emptyBowlRefsMissing" to s.emptyBowlRefsMissing,
            // Référence de bol vide contredite par la lecture (net franchement négatif) : le poids est
            // inconnu, et la page propose de repeser le bol vide sur le robot.
            "scaleReferenceDoubtful" to s.scaleReferenceDoubtful,
            "speed" to s.speedLevel, "reverse" to (s.busy && s.jobReverse), "tareG" to 0, "message" to message,
        ).apply { if (boardTemps != null) put("temps", boardTemps) }
    }

    /**
     * [run] : vue de la cuisson autonome (CookEngine.view()), null sans cuisson ; [rev] : révision des données
     * partagées ; [boardTemps] : crans de température de la carte du robot ; [reviewImported] : ce robot demande la
     * vérification des réglages importés (sinon le téléphone n'en parle pas, parce que le robot ne la demandera pas
     * non plus).
     */
    fun state(s: Snapshot, run: Map<String, Any?>? = null, rev: Long = 1, boardTemps: List<Int>? = null,
              reviewImported: Boolean = false): Map<String, Any?> =
        linkedMapOf("machine" to machine(s, run != null && run["phase"] != "done" && run["phase"] != "stopped", boardTemps), "run" to run, "rev" to rev,
            "reviewImported" to reviewImported)
}
