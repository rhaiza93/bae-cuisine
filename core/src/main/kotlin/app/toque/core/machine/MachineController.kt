package app.toque.core.machine

import app.toque.core.i18n.tr
import app.toque.core.i18n.trKey
import app.toque.core.protocol.BoardCodec
import app.toque.core.protocol.ConnectCodec
import app.toque.core.protocol.Direction
import app.toque.core.protocol.MccProtocolException
import app.toque.core.protocol.Operation
import app.toque.core.protocol.Telemetry
import app.toque.core.protocol.hex

interface Clock {
    fun nowMs(): Long
}

object MonotonicClock : Clock {
    override fun nowMs(): Long = System.nanoTime() / 1_000_000L
}

enum class LinkState(private val fr: String) {
    OFFLINE(trKey("Base non connectée")),
    ARMING(trKey("Connexion…")),
    READY(trKey("Prête")),
    LOST(trKey("Connexion perdue"));

    val label: String get() = tr(fr)
}

enum class JobState { STARTING, RUNNING, STOPPING, PAUSED, FINISHED, ABORTED }

enum class PauseReason(private val fr: String) {
    USER(trKey("En pause")),
    LID(trKey("Couvercle ouvert")),
    SAFETY(trKey("Interrompu par sécurité"));

    val label: String get() = tr(fr)
}

/** [rank] : une alerte n'en remplace qu'une moins grave (sinon deux causes simultanées se relaieraient à chaque trame). */
enum class FaultCode(val rank: Int) {
    COMM_LOST(1), WRITE_FAILED(1), TRANSPORT_FAILED(1), UNKNOWN_BOARD(1),
    BOARD_ERROR(2), STOP_TIMEOUT(2), INTERNAL_ERROR(2),
    UNEXPECTED_MOTION(3), UNEXPECTED_HEAT(3), OVERHEAT(3), PROBE_MUTE(3),
}

data class Fault(val code: FaultCode, val message: String, val boardCode: Int = 0)

class Verdict private constructor(val ok: Boolean, val violations: List<Violation>) {
    val message: String get() = violations.joinToString("\n") { it.message }
    fun has(code: String): Boolean = violations.any { it.code == code }
    /** Motif du refus de code [code], ou null : c'est la sécurité qui sait si une mesure vaut d'être citée. */
    fun reason(code: String): String? = violations.firstOrNull { it.code == code }?.message

    companion object {
        val OK = Verdict(true, emptyList())
        fun refuse(v: List<Violation>) = if (v.isEmpty()) OK else Verdict(false, v)
        fun refuse(code: String, message: String) = Verdict(false, listOf(Violation(code, message)))
    }
}

enum class EventType {
    JOB_STARTED, JOB_PAUSED, JOB_RESUMED, PHASE_CHANGED, JOB_FINISHED, JOB_ABORTED,
    LID_OPENED, LID_CLOSED, FAULT, FAULT_CLEARED, LINK_CHANGED, TURBO_END,
}

/**
 * [byStop] : un [EventType.JOB_FINISHED] provoqué par un Stop pendant l'arrêt final (le temps était écoulé).
 * C'est une fin, mais un Stop : qui enchaîne l'étape suivante ne le fait pas sur celle-ci.
 */
data class MachineEvent(val type: EventType, val message: String, val byStop: Boolean = false)

class ControllerConfig(
    /** Âge maximal d'un échantillon pour autoriser un démarrage. */
    val freshMs: Long = 800,
    /** Au-delà, la liaison est considérée perdue et tout s'arrête. */
    val staleMs: Long = 1_500,
    /** Échantillons valides consécutifs exigés avant d'autoriser une commande. */
    val armingSamples: Int = 3,
    /** Délai maximal pour observer l'arrêt du moteur après un STOP. */
    val stopTimeoutMs: Long = 8_000,
    /** Après ce délai en STOP, un moteur ou une chauffe encore actifs déclenchent une alerte. */
    val unexpectedGraceMs: Long = 8_000,
    /** Une pause plus longue annule le programme. */
    val pauseMaxMs: Long = 10 * 60_000L,
    /** Un retard d'ordonnanceur ne fait jamais avancer le minuteur de plus que ceci. */
    val maxTickGapMs: Long = 500,
    /** Montée progressive de la vitesse : un niveau toutes les… (0 = vitesse demandée directement). */
    val rampStepMs: Long = 0,
    /** … et quand le contenu est chaud (≥ 60 °C), pour limiter les projections. */
    val hotRampStepMs: Long = 250,
    /** Montée progressive à chaud (désactivable dans les réglages). */
    val hotRamp: Boolean = true,
    /** Exiger le capteur du bol (bit NTC) avant tout démarrage. */
    val requireBowl: Boolean = false,
    /** Sonde du bol déjà vue en vie (mémorisé). */
    val probeSeen: Boolean = false,
    /**
     * Référence de bol vide d'une base qui pèse brut (`BoardCodec.scaleIsGross`), en grammes, ou
     * [NO_EMPTY_BOWL_REF] quand elle est inconnue. Relevée par [MachineController.calibrateEmptyBowl] et
     * conservée par l'application d'un démarrage à l'autre : une référence qui se perdrait au
     * redémarrage ramènerait le poids à « inconnu », donc toute chauffe à distance refusée.
     *
     * **Elle peut être négative**, la carte du Smart gardant son décalage de tare au travers d'une
     * extinction (cf. [NO_EMPTY_BOWL_REF], qui dit pourquoi le signe ne peut plus servir de sentinelle).
     */
    val emptyBowlG: Int = NO_EMPTY_BOWL_REF,
    /**
     * Seconde référence de la même base : le bol vide **avec son couvercle en place**, en grammes, ou
     * [NO_EMPTY_BOWL_REF] quand elle est inconnue. Relevée par [MachineController.calibrateEmptyBowlCovered] et
     * conservée comme la précédente.
     *
     * Deux références et non une, parce que la balance du Smart pèse aussi le couvercle (relevé le
     * 24/12 sur le robot du propriétaire : bol seul 1475 g, couvercle posé 2070 g, bouchon compris
     * ≈ 2105 g, verrouillé 15 g de plus) et que **la chauffe n'existe que couvercle posé**, l'appli
     * d'origine l'interdisant autrement. Une seule référence, relevée couvercle retiré, faisait donc
     * lire plusieurs centaines de grammes de « contenu » sur un bol vide couvert : la règle de chauffe
     * à vide était neutralisée dans la seule configuration où une chauffe existe. Aucun poids de
     * matériel n'est pour autant écrit ici : les deux références se mesurent, sur chaque machine.
     */
    val emptyBowlCoveredG: Int = NO_EMPTY_BOWL_REF,
    /**
     * Durée pendant laquelle l'état du couvercle doit être stable avant qu'une **ouverture** soit crue.
     * Ce que la base annonce pendant la transition n'est pas établi (contrainte globale n° 8) ; le doute
     * se tranche donc du côté qui ne libère rien, cf. [MachineController.referenceG].
     */
    val lidSettleMs: Long = 1_000,
    /** Remise à zéro de la balance : attente après la demande, durée de poids stable exigée, abandon. */
    val tareDelayMs: Long = 900,
    val tareSteadyMs: Long = 800,
    /**
     * Délai au-delà duquel une tare qui attend un poids établi est abandonnée, **sur une base qui pèse
     * net** : là, c'est la carte qui se remet à zéro, et l'attente est voulue — la main posée sur le robot
     * fait bouger la lecture, et la tare patiente plutôt que de partir sur un chiffre faux.
     */
    val tareGiveUpMs: Long = 10_000,
    /**
     * Le même délai **sur une base qui pèse brut**, où il est bien plus court. Dix secondes y étaient le
     * défaut : pendant dix secondes la tare pouvait aboutir à n'importe quel instant, donc sur un contenu
     * changé depuis l'appui. Relevé sur le robot — farine, « Zéro », un bocal de ~350 g posé, et le zéro
     * s'est pris sur « farine + bocal », l'écran retombant à −30 g.
     *
     * Deux secondes : de quoi laisser un bol finir de se stabiliser, pas de quoi poser autre chose dedans.
     * Court sans dommage, parce que le cas courant ne passe plus par cette attente — la lecture de
     * l'instant de l'appui sert d'ancre ([tareAskedSteady]) dès qu'elle était établie.
     *
     * **Pourquoi deux champs.** Le même raccourcissement vaudrait sans doute pour le Connect, dont la
     * carte se remet à zéro tout aussi tard ; mais aucun Connect n'est ici pour l'essayer, et un essai
     * existant y documente l'attente comme un choix (`tareIsAOneFramePulse`). On ne change que la base
     * qu'on peut vérifier.
     */
    val tareGiveUpGrossMs: Long = 2_000,
    /** Température mesurée au-delà de la table (130 °C max) tenue ce temps : tout est coupé. */
    val overheatC: Int = 145,
    val overheatMs: Long = 3_000,
    /** … et l'alerte ne s'acquitte que redescendue sous ceci (sinon elle revient aussitôt). */
    val overheatClearC: Int = 140,
    /**
     * De quoi armer la garde de sonde muette ([MachineController.updateProbeWatch]) sur une base dont la
     * température n'est pas exploitable. `null` **tant que la chauffe instrumentée n'a pas été faite** :
     * la garde est alors inerte, ce qui est le seul état honnête (contrainte globale n° 8). La mesure
     * faite, la valeur se renseigne ici, en défaut, et vaut pour toutes les machines de ce modèle.
     */
    val probeHeatModel: ProbeHeatModel? = null,
)

/** Écart toléré pour un poids « stable » (la balance compte de 5 en 5 g). */
private const val STEADY_G = 5

/** Écart en deçà duquel deux poids bruts sont « le même » (cf. `MachineController.observeTare`). */
private const val TARE_SAME_G = 15

/**
 * « Aucune référence de bol vide », pour les deux frontières où elle doit se dire en un seul entier :
 * `Snapshot` (passage entre processus) et les préférences de l'application.
 *
 * **Pourquoi pas le signe, qui servait de sentinelle jusqu'ici.** La carte du Smart garde son décalage de
 * tare au travers d'une extinction complète (mesuré le 24/12 sur le robot du propriétaire) : un bol vide
 * peut donc lire **négatif**, et cette lecture-là est une référence parfaitement utilisable — le net ne
 * suppose jamais un zéro d'usine, seulement un zéro stable. Encoder l'absence par le signe rendait une
 * référence négative indiscernable d'une absence, c'est-à-dire reperdue à chaque allumage.
 *
 * [Int.MIN_VALUE] est **hors du domaine des poids** : aucune balance ne rend ce nombre (la base pèse sur
 * 32 bits signés, mais 2 147 483 648 g de bol ne se mesurent pas), et aucune soustraction de deux lectures
 * réelles ne l'atteint. C'est la seule valeur dont on puisse dire qu'elle ne sera jamais une mesure.
 */
const val NO_EMPTY_BOWL_REF: Int = Int.MIN_VALUE

/**
 * Lit une référence de bol vide **conservée par l'application** : la valeur en grammes, ou `null` quand il
 * n'y en a pas. Un seul endroit, pour les deux configurations, afin que les deux ne divergent pas.
 *
 * Trois valeurs ne sont pas des références :
 *  - [NO_EMPTY_BOWL_REF], la sentinelle d'aujourd'hui ;
 *  - `-1`, celle des versions déjà installées — **le robot du propriétaire en vient**. Relu comme une
 *    référence de −1 g, il ferait du brut le net à un gramme près : un bol vide passerait pour 2 149 g de
 *    contenu *connu*, la chauffe à vide serait de nouveau autorisée et l'alerte de surcharge permanente.
 *    Le prix de ce choix est qu'une référence réellement mesurée à −1 g se reperd au redémarrage ; des
 *    deux lectures possibles, c'est la seule sûre, et elle coûte une pesée à refaire sur ce gramme-là ;
 *  - `0`, qu'une version antérieure de cette branche écrivait pour une référence **déduite** d'une tare
 *    honorée par la carte. Celle-là ne vaut que tant que la carte reste tarée (cf.
 *    [MachineController.observeTare]) : conservée, elle ferait du brut le net sur un bol dont personne ne
 *    sait rien. Ce filtre est la raison pour laquelle un 0 ne franchit pas un redémarrage, y compris un 0
 *    qui viendrait d'être mesuré sur une carte tarée pile sur son bol vide — une pesée à refaire, contre
 *    la chauffe à vide d'un bol plein.
 */
private fun storedReference(v: Int): Int? = when (v) {
    NO_EMPTY_BOWL_REF, -1, 0 -> null
    else -> v
}

/**
 * Cœur de pilotage. Un seul fil d'exécution doit l'appeler (voir [MachineLoop]).
 *
 * Corrige les défauts de l'appli d'origine relevés par l'analyse du SDK :
 *  - les préconditions (couvercle, erreurs, fraîcheur) sont vérifiées AVANT chaque démarrage ;
 *  - une liaison muette ou une écriture en échec arrêtent tout (l'original les ignorait) ;
 *  - un STOP est confirmé par un échantillon reçu APRÈS lui avant tout redémarrage ou
 *    changement de sens (l'original pouvait enchaîner STOP puis START sans trame d'arrêt) ;
 *  - les alertes sont verrouillées jusqu'à acquittement ; rien ne redémarre tout seul.
 */
class MachineController(
    private val clock: Clock,
    var config: ControllerConfig = ControllerConfig(),
    /** Protocole de la base pilotée. Le Connect reste le défaut. */
    private val codec: BoardCodec = ConnectCodec,
) {
    var listener: ((MachineEvent) -> Unit)? = null

    private val parser = codec.newRxParser()
    private val frameBuffer = ArrayList<ByteArray>(4)

    var latest: Telemetry? = null
        private set
    private var latestAtMs = Long.MIN_VALUE / 4
    /** Heure (horloge du contrôleur) du dernier échantillon reçu. */
    val lastSampleAtMs: Long get() = latestAtMs
    private var seq = 0L

    var link = LinkState.OFFLINE
        private set
    private var armingCount = 0
    var fault: Fault? = null
        private set
    var transportName = ""
    var transportUp = false
        private set

    private var job: ActiveJob? = null
    private var turboStartedAt: Long? = null
    /** La sonde du bol a déjà donné une température. */
    var probeSeen = config.probeSeen
        private set
    /**
     * Contenu potentiellement chaud, faute de mesure exploitable (cf. [BoardCodec.temperatureReliable]).
     * Toujours faux sur le Connect, dont la sonde répond. Cf. [updateHeatPresumption].
     *
     * **Armé d'emblée** sur une base dont la mesure ne dit rien : au démarrage de Bae, le bol a pu être
     * chauffé par l'appli d'origine, ou par Bae avant un plantage. Une température inconnue ne vaut jamais
     * « froid » (contrainte globale n° 2) : seule une déclaration de la personne la lève
     * ([declareContentsNotHot]).
     */
    var contentMayBeHot = !codec.temperatureReliable
        private set
    private var tarePending = false
    /**
     * Lecture brute au moment de l'appui sur « Zéro », quand elle y était déjà établie ; `null` sinon.
     *
     * C'est l'ancre du zéro sur une base qui pèse brut : le décalage s'en déduit tout de suite, sans
     * attendre. Attendre un poids établi *après* l'appui faisait prendre le zéro sur ce qui se trouvait
     * dans le bol au moment où la balance se taisait — c'est-à-dire, dans la cuisine réelle, sur le bocal
     * qu'on venait de poser (`theZeroIsTakenWhenTheButtonIsPressedNotLater`).
     */
    private var tareAskedSteady: Int? = null
    /**
     * Lecture brute au moment de l'appui, établie ou non : ce que le bol pesait quand l'utilisateur a
     * demandé le zéro.
     *
     * Sert de **témoin** sur le chemin d'attente : si, au moment où la balance se tait enfin, elle ne lit
     * plus la même chose qu'à l'appui, c'est que le contenu a changé entretemps — et le zéro demandé
     * n'existe plus. On abandonne alors plutôt que de le prendre sur autre chose. Un délai ne suffit pas
     * à l'empêcher : la tare aboutit dès que le poids tient 800 ms, ce qu'un bocal posé offre tout de
     * suite (`aTarePressedOnAMovingScaleGivesUpRatherThanLandingLater`).
     */
    private var tareAskedWeight: Int? = null
    private var tareAskedAt: Long? = null
    /**
     * Poids du bol vide sur une base qui pèse brut, en grammes ; `null` tant qu'il n'a pas été relevé.
     * Toujours 0 sur une base déjà tarée par sa carte (le Connect) : le net y est le brut.
     *
     * Rien ne l'invente : il vient de [calibrateEmptyBowl], l'utilisateur affirmant le bol vide, ou de la
     * valeur conservée par l'application. Tant qu'il vaut `null`, le poids net est annoncé **inconnu**
     * (cf. `Snapshot.weightKnown`) plutôt que supposé nul, ce qui ferait passer un bol plein pour vide.
     */
    var emptyBowlReferenceG: Int? =
        // Ce que l'application a conservé, sentinelles écartées (cf. [storedReference]) : le signe n'en
        // est plus une, une référence négative étant une référence comme une autre.
        if (!codec.scaleIsGross) 0 else storedReference(config.emptyBowlG)
        private set
    /**
     * La référence courante a-t-elle été **mesurée** (le bol lui-même pesé par [calibrateEmptyBowl],
     * ou une mesure rendue par l'application) ou seulement **déduite** de ce que la carte a fait d'une
     * tare ([observeTare]) ?
     *
     * La distinction commande la conservation entre deux allumages, et elle est une règle de sécurité,
     * pas une finesse : une référence déduite d'une tare vaut « la carte est *en ce moment* tarée, donc
     * son brut est le net » — une propriété de l'état **vivant** de la carte, pas du bol. Que la carte du
     * Smart garde son décalage de tare au travers d'une coupure est maintenant mesuré (le 24/12, sur le
     * robot du propriétaire), mais cela ne rend pas la déduction conservable pour autant : rien ne dit que
     * le décalage *de demain* est celui d'aujourd'hui, l'appli d'origine comme un appui sur « Zéro »
     * pouvant le déplacer entretemps. Conservé puis relu demain, un tel zéro ferait passer un bol vide
     * (brut ≈ 2150 g) pour 2150 g de contenu **connu**, la chauffe à vide serait de nouveau autorisée et
     * l'alerte de surcharge redeviendrait permanente. Seule une référence mesurée franchit donc un
     * redémarrage ; une tare honorée par la carte ne vaut que pour la session (cf. [snapshot], qui publie
     * [NO_EMPTY_BOWL_REF] quand elle n'est pas mesurée).
     *
     * **Ce drapeau ne se décide plus par le signe ni par aucune propriété de la valeur.** Il l'a fait, et
     * l'argument était qu'une référence mesurée valait au moins 1 g tandis qu'une référence déduite valait
     * 0 — argument tombé avec la mesure du 24/12 : un bol vide pesé sur une carte tarée bas rend un brut
     * négatif, qui est bel et bien une mesure. C'est donc **ce drapeau** qui porte la distinction, écrit
     * `true` par les deux pesées et `false` par [observeTare] ; le filtre de [storedReference], lui, ne
     * garde du passé que ce qu'une version antérieure a pu écrire comme sentinelle.
     */
    private var emptyBowlMeasured: Boolean = emptyBowlReferenceG != null
    /**
     * La même chose, **couvercle posé** : ce que pèse le bol vide dans la configuration où la chauffe
     * existe (cf. [ControllerConfig.emptyBowlCoveredG]).
     *
     * Elle se **mesure** elle aussi ([calibrateEmptyBowlCovered]) : on ne la déduit pas de l'autre en
     * retranchant un poids de couvercle inventé. Tant qu'elle vaut `null`, le poids net est annoncé
     * **inconnu** couvercle fermé, jamais faux : la règle de chauffe à vide se tait alors, comme devant
     * n'importe quel poids inconnu, au lieu de voir un bol plein là où il n'y a que du matériel.
     */
    var emptyBowlCoveredReferenceG: Int? =
        if (!codec.scaleIsGross) 0 else storedReference(config.emptyBowlCoveredG)
        private set
    /**
     * Même distinction que [emptyBowlMeasured], pour la référence couvercle posé, et **dérivée de la
     * référence elle-même** comme elle : la condition ne s'écrit qu'une fois par configuration, deux
     * copies étant une occasion de les voir diverger.
     *
     * Noter que cette valeur **initiale** n'est observable par aucun essai, et c'est voulu : [bothMeasured]
     * exige déjà les deux références non nulles, donc un `true` écrit ici ne changerait rien tant que la
     * référence reste `null` (c'est le filtre de [storedReference] ci-dessus qui porte le sens, et lui, un
     * essai le tue). Ce qui compte vraiment dans ce drapeau, c'est le `false` qu'[observeTare] y écrit.
     */
    private var emptyBowlCoveredMeasured: Boolean = emptyBowlCoveredReferenceG != null
    /** Instant du dernier changement d'état du couvercle ; `null` tant qu'on n'en a vu aucun. */
    private var lidChangedAtMs: Long? = null
    /**
     * Configuration du bol **établie** : couvercle retiré (`true`) ou posé (`false`), une fois le
     * changement tenu pendant [ControllerConfig.lidSettleMs]. `null` tant qu'aucune trame n'est arrivée.
     *
     * C'est elle, et non le bit brut du couvercle, qui choisit la référence de bol vide ([referenceG]).
     * **Les deux sens attendent la même seconde** : une ouverture l'attendait déjà, une fermeture était
     * crue tout de suite, si bien que reposer le couvercle faisait passer l'appli sur la référence
     * couverte pendant que la balance n'avait pas fini de se stabiliser — et le poids affiché sautait du
     * poids du couvercle. Attendre dans les deux sens rend le chiffre faux pendant la même seconde de
     * part et d'autre, au lieu de l'être d'un côté seulement.
     */
    private var settledLidOpen: Boolean? = null
    /**
     * Une tare envoyée à la base a-t-elle pu **effacer du contenu** de la lecture, sans qu'une mesure de
     * bol vide soit venue depuis rétablir la vérité ?
     *
     * Une tare déplace le zéro de la balance : le contenu présent à cet instant disparaît des lectures
     * suivantes. Sur le Connect, dont la carte pèse déjà net, c'est **la carte elle-même** qui garde ce
     * décalage, et le contrôleur n'a aucune référence à corriger : 800 g de soupe, un appui sur « Zéro »
     * pour peser un ajout, et le net retombe à 0 g sur un bol plein. Un tel zéro est **fabriqué**, pas
     * mesuré : il ne prouve rien, et la règle de chauffe à vide doit alors se taire comme devant
     * n'importe quel poids inconnu ([LoadState]) — jamais refuser sur une ignorance, et surtout pas sans
     * chemin de confirmation. C'est la même famille d'erreur qu'un `weightG` lu sans `weightKnown`.
     *
     * Armé seulement quand la tare a pu cacher quelque chose, c'est-à-dire quand le net d'avant n'était
     * **pas** établi comme sous le seuil : tarer un bol déjà vide n'efface rien, et la protection reste
     * entière pour la séquence qui compte (« Zéro » sur un bol vide, puis chauffe sans rien verser).
     * Désarmé par une mesure de bol vide ([calibrateEmptyBowl]) ou par le constat que la base a ignoré
     * la demande ([observeTare]).
     */
    private var tareMayHideContents = false
    /**
     * **Zéro logiciel**, en grammes, sur une base qui pèse brut : ce que « Zéro » retranche de l'affichage
     * pendant une recette, et rien d'autre.
     *
     * Sur une telle base, la tare n'est plus envoyée à la carte. Envoyée, elle déplaçait le zéro de la
     * carte, et le contrôleur devait réexprimer ses deux références de bol vide pour suivre — elles
     * devenaient *déduites* au lieu de *mesurées*, l'instantané les publiait « inconnues », et
     * l'application les effaçait du disque. **Un seul « Zéro » en recette effaçait donc les deux pesées
     * de l'entretien**, et le robot repartait le lendemain sur une balance à « — ».
     *
     * Un décalage logiciel ne touche à rien : les références restent mesurées, le net vrai reste connu du
     * contrôleur ([loadForDryHeat], donc `Snapshot.netLoadG`), et une tare ne peut plus rien cacher à la
     * règle de chauffe à vide. Il est **jeté en quittant le travail** ([clearFinished]) et au départ d'un
     * nouveau ([startJob]) : on retrouve alors la tare d'origine, celle de l'entretien.
     *
     * Toujours 0 sur une base qui pèse net : là, c'est la carte qui garde le décalage et personne ne peut
     * le lui reprendre (cf. [tareMayHideContents]).
     */
    private var tareOffsetG = 0
    /** Poids stable : les capteurs sont sous le robot, un doigt sur l'écran ou le couvercle qu'on ferme pèsent aussi. */
    private var steadyWeight = 0
    private var steadySince = 0L
    /**
     * Les trois dernières lectures brutes de la balance, la plus récente en dernier, et leur **médiane**
     * dans [filteredWeightG] : c'est elle, et jamais la dernière trame, que lit tout ce qui se sert du
     * poids — affichage, tare, pesées de l'entretien, règle de chauffe à vide.
     *
     * **Pourquoi.** La base du Smart intercale des trames dont le champ poids ne porte aucune mesure.
     * Relevé sur le robot du propriétaire le 27/12 : cinq millisecondes après `ARMING`, un champ à zéro,
     * pris pour un vrai zéro, affichait `0 − (−915) = 915 g` sur un bol vide ; bol posé et personne n'y
     * touchant, la base a répondu `45 → 0 → 80` puis `-315 → 0 → -45` ; sur 105 relevés de la journée le
     * zéro sort huit fois, **toujours isolé entre deux lectures justes**. Pendant une pesée elle a même
     * annoncé 4 955 g. Le commentaire de `SmartCodec` affirmait que « son poids est toujours
     * exploitable » : le journal dit le contraire.
     *
     * Une médiane sur trois écarte exactement cela — l'intruse isolée — et ne coûte que deux trames de
     * retard, soit environ 120 ms au rythme de la boucle : un ajout qu'on verse reste suivi gramme à
     * gramme, ce qu'un filtre exigeant une lecture *établie* aurait supprimé.
     *
     * Aucune valeur n'est traitée comme un code d'erreur, le zéro compris : rien ne prouve que la base en
     * fasse un, et l'isolement suffit à l'écarter. Tant que trois trames ne sont pas arrivées,
     * [weightSampled] est faux et le poids est **inconnu** plutôt que supposé.
     */
    private val weightRing = IntArray(3)
    private var weightRingCount = 0
    private var filteredWeightG = 0
    private var weightSampled = false

    private var lastWire: Setting = Setting.STOP
    private var stopSinceMs: Long? = null
    private var rampLevel = 0
    private var rampAtMs = 0L
    private var lastLidOpen = false
    private var overheatSince: Long? = null
    /**
     * Début de la chauffe **commandée** en cours, pour la garde de sonde muette ([updateProbeWatch]) ;
     * `null` dès qu'aucune chauffe n'est commandée ou que la sonde a répondu.
     */
    private var heatCommandedSince: Long? = null
    /**
     * Masse retenue pour borner cette chauffe-là : le **plus grand** poids net vu depuis son début.
     *
     * Le plus grand, et non le poids de l'instant : les jauges sont sous le robot et une lecture basse
     * passagère (un appui sur l'écran, un couvercle qu'on pousse) raccourcirait le budget, donc
     * avancerait le défaut. Un ajout en cours de chauffe l'allonge, ce qui est le bon sens d'erreur.
     */
    private var heatWatchMassG: Int? = null

    var txFrames = 0L
        private set
    var rxFrames = 0L
        private set
    var lastTxHex = ""
        private set

    private class Barrier(val afterSeq: Long, val sinceMs: Long)

    private inner class ActiveJob(var spec: JobSpec, now: Long) {
        var state = JobState.STARTING
        var phaseIndex = 0
        var phaseElapsed = 0L
        var totalElapsed = 0L
        var lastUpdate = now
        var barrier: Barrier? = Barrier(seq, now)
        var waitingStop: Barrier? = null
        var pauseReason: PauseReason? = null
        var pausedAt = 0L
        var endReason = ""
        /** Fin sur Stop pendant l'arrêt final (cf. [MachineEvent.byStop]). */
        var endedByStop = false
        var everStarted = false

        val phase: Phase get() = spec.phases[phaseIndex]
        val active: Boolean get() = state == JobState.STARTING || state == JobState.RUNNING || state == JobState.PAUSED
        val ended: Boolean get() = state == JobState.FINISHED || state == JobState.ABORTED
    }

    /**
     * Le port peut-il être cédé à l'appli d'origine (`MachineLoop.suspendPort`) ? Rien en cours, **et** la
     * lame arrêtée pour de bon (MAC-B7) : [busy] tombe dès `stop()`, alors que le moteur ralentit encore —
     * deux secondes sur le Smart, dont la base ne mesure aucun régime. Sans trame fraîche on ne sait rien du
     * moteur et rien ne le commande plus : la liaison perdue n'empêche pas de céder le port.
     */
    val readyForHandover: Boolean
        get() {
            if (busy) return false
            val now = clock.nowMs()
            return !fresh(now) || motorSettled(now)
        }

    /**
     * [readyForHandover] avec son motif : un programme en cours, ou la lame qui ralentit encore après un
     * arrêt (aucun programme ne tourne alors : « arrêtez d'abord le programme » serait faux).
     */
    fun handoverVerdict(): Verdict = when {
        busy -> Verdict.refuse("busy", tr("Arrêtez d'abord le programme en cours"))
        !readyForHandover -> Verdict.refuse("settling", tr("La lame ralentit encore : réessaie dans 2 secondes"))
        else -> Verdict.OK
    }

    /** Un programme ou un Turbo est en cours (y compris en pause ou en arrêt). */
    val busy: Boolean
        get() {
            val j = job
            return turboStartedAt != null || (j != null && !j.ended)
        }

    // ------------------------------------------------------------------ réception

    fun onBytes(data: ByteArray, length: Int = data.size) {
        frameBuffer.clear()
        parser.feed(data, length, frameBuffer)
        for (frame in frameBuffer) onFrame(frame)
    }

    val invalidFrames: Long get() = parser.invalidFrames
    val discardedBytes: Long get() = parser.discardedBytes

    private fun onFrame(raw: ByteArray) {
        val t = try {
            codec.decodeRx(raw)
        } catch (e: MccProtocolException) {
            return
        }
        val now = clock.nowMs()
        seq++
        rxFrames++
        latest = t
        latestAtMs = now
        if (t.bowlPresent && t.actualTemperature > 0) probeSeen = true
        pushWeight(t.weight)
        updateHeatPresumption(t, now)
        if (Math.abs(filteredWeightG - steadyWeight) > STEADY_G) {
            steadyWeight = filteredWeightG
            steadySince = now
        }

        when (link) {
            LinkState.OFFLINE, LinkState.LOST -> {
                // Les lectures d'avant la coupure ne font pas médiane avec celles d'après : la base peut
                // avoir été rallumée, et la première trame qui revient est justement celle qui ne porte
                // pas de mesure (cf. [weightRing]).
                weightRingCount = 0
                weightSampled = false
                // Une base muette au-delà de `staleMs` puis de retour (LOST), c'est une reprise de liaison
                // comme une autre, même si le transport n'est jamais tombé (MAC-N4) : la base a pu être
                // rallumée, on ne sait plus rien, la déclaration d'avant comprise. Même expression que dans
                // [onTransportUp], qui couvre déjà OFFLINE (transport tombé puis rouvert) ; la toute première
                // trame, elle, ne défait pas une déclaration faite avant elle.
                if (link == LinkState.LOST) contentMayBeHot = contentMayBeHot || !codec.temperatureReliable
                armingCount = 1
                setLink(LinkState.ARMING)
            }
            LinkState.ARMING -> {
                armingCount++
                if (armingCount >= config.armingSamples && t.motorStopped && !t.heaterOn) setLink(LinkState.READY)
            }
            LinkState.READY -> Unit
        }

        if (t.lidOpen != lastLidOpen) {
            lastLidOpen = t.lidOpen
            lidChangedAtMs = now
            if (t.lidOpen) {
                emit(EventType.LID_OPENED, tr("Couvercle ouvert"))
                onLidOpened(now)
            } else {
                emit(EventType.LID_CLOSED, tr("Couvercle fermé"))
            }
        }
        // Configuration établie, **après** la détection du changement : reprise une fois le nouvel état
        // tenu assez longtemps, et dans les deux sens. Placée avant, elle adoptait le nouvel état sur la
        // trame même du changement, `lidChangedAtMs` portant encore la date de la fois d'avant.
        val lidSettled = lidChangedAtMs
        if (settledLidOpen == null || lidSettled == null || now - lidSettled >= config.lidSettleMs) {
            settledLidOpen = t.lidOpen
        }

        if (t.errorDetected && fault?.code != FaultCode.BOARD_ERROR) {
            raiseFault(FaultCode.BOARD_ERROR, codec.errorMessage(t.errorCode), t.errorCode)
        }

        if (t.actualTemperature >= config.overheatC) {
            val hot = overheatSince ?: now.also { overheatSince = it }
            if (now - hot >= config.overheatMs && fault?.code != FaultCode.OVERHEAT)
                raiseFault(FaultCode.OVERHEAT, tr("Température mesurée %d °C : tout est coupé. Si elle ne baisse pas, coupez l'interrupteur principal.", t.actualTemperature))
        } else overheatSince = null

        val since = stopSinceMs
        if (since != null && now - since > config.unexpectedGraceMs) {
            // `actualSpeedLevel` et non `actualRpm` : une base sans mesure de régime (le Smart)
            // n'annonce que la vitesse, et `actualRpm` y vaut toujours 0 (garde vide).
            if (t.motorOn || t.actualSpeedLevel > 0) {
                if (fault?.code != FaultCode.UNEXPECTED_MOTION)
                    raiseFault(FaultCode.UNEXPECTED_MOTION, tr("Le moteur tourne alors qu'il devrait être arrêté. Coupez l'interrupteur principal."))
            } else if (t.heaterOn) {
                if (fault?.code != FaultCode.UNEXPECTED_HEAT)
                    raiseFault(FaultCode.UNEXPECTED_HEAT, tr("La chauffe reste active alors qu'elle devrait être coupée. Coupez l'interrupteur principal."))
            }
        }
    }

    /**
     * Présomption « contenu chaud » d'après un état reçu, sur une base dont la température n'est pas
     * exploitable (contrainte globale n° 2).
     *
     * **Armée** par toute trace de chauffe : résistance active, consigne de chauffe, ou température
     * mesurée déjà chaude (une mesure positive est vraie, c'est le zéro qui ne dit rien). Armée aussi
     * d'emblée, et à chaque reprise de liaison : on ne sait alors rien.
     *
     * **Levée par la seule déclaration de la personne** ([declareContentsNotHot]). Ni par le temps, ni par
     * le retrait du bol, ni par la balance.
     *
     * **Pourquoi plus par le retrait.** La règle d'avant concluait du retrait du bol qu'il avait emporté
     * son contenu, et se gardait du contournement en un geste — soulever le bol plein et le reposer — en
     * comparant le brut du retour à celui d'avant le retrait, à `TARE_SAME_G` (15 g) près. Mesuré sur le
     * robot du propriétaire le 28/12 : bol posé, couvercle fermé, moteur arrêté et personne n'y touchant,
     * le brut de cette base éparpille sur **345 g** d'une trame à l'autre (470 → 815 g), sort à 6 890 g et
     * à −2 170 g, et dérive de plusieurs centaines de grammes pendant qu'un bol chaud est hors du socle.
     * Le filtre médian n'y suffit pas : à la fenêtre de verdict mesurée, la médiane valait 1 060 g pour un
     * bol qui en pesait 600. Cette comparaison ne pouvait donc **jamais** réussir, et la présomption
     * tombait à tout retour de bol, vidé ou non — le contournement, grand ouvert, derrière un garde-fou
     * qui n'en était pas un. Élargir la tolérance ne sauve rien : il faudrait des centaines de grammes,
     * sans borne connue du bruit, et la même constante protège la tare d'un contenu caché.
     *
     * La conclusion est que **ni la sonde ni la balance ne savent** si le bol est chaud ou s'il a été vidé.
     * Le seul capteur qui le sache est la personne devant le robot : on le lui demande, une fois, et sa
     * réponse tient jusqu'à la chauffe suivante. Le prix est un appui ; le prix de l'inférence était une
     * conclusion fausse présentée comme une mesure.
     */
    private fun updateHeatPresumption(t: Telemetry, now: Long) {
        if (codec.temperatureReliable) return
        if (t.heaterOn || t.targetTemperatureLevel > 0 || t.actualTemperature >= Limits.HOT_C) contentMayBeHot = true
    }

    /** Même présomption, armée dès la commande : la chauffe est demandée avant d'être constatée. */
    private fun armHeatIfUnreliable(wire: Setting) {
        if (!codec.temperatureReliable && wire.temperatureLevel > 0) contentMayBeHot = true
    }

    /**
     * **Déclaration explicite : le bol ne contient rien de chaud.** Le seul geste qui lève la présomption
     * de contenu chaud (cf. [updateHeatPresumption]), parce qu'il est le seul qui s'appuie sur quelque
     * chose de vrai — quelqu'un a regardé dans le bol.
     *
     * Elle vaut pour l'état présent et pas pour l'avenir : la chauffe suivante réarme, et une reprise de
     * liaison aussi. Elle n'est pas une case à cocher qu'on oublie.
     *
     * **Refusée pendant une chauffe commandée** : se déclarer froid pendant qu'on chauffe n'énonce rien,
     * et la trame suivante réarmerait de toute façon. Mieux vaut un refus lisible qu'un geste sans effet.
     *
     * **Refusée sur une base dont la sonde répond** (le Connect) : là, la mesure dit le chaud *et* le
     * froid, la présomption n'existe pas, et rien ne doit pouvoir écarter un chiffre par un appui.
     */
    fun declareContentsNotHot(): Verdict {
        if (codec.temperatureReliable) return Verdict.refuse("declare_measured", tr(
            "Ce robot mesure la température du bol : il n'y a rien à déclarer."))
        val t = latest
        if (lastWire.temperatureLevel > 0 || t?.heaterOn == true || (t != null && t.targetTemperatureLevel > 0))
            return Verdict.refuse("declare_heating", tr("La chauffe est en cours : arrêtez-la d'abord."))
        // **Une mesure chaude ne se contredit pas par un appui** (MAC-N2). Mêmes conditions que
        // [updateHeatPresumption] : accepter ici, c'était répondre OK puis réarmer à la trame suivante — la
        // carte du Smart garde la valeur publiée après une cuisson, jusqu'au retrait du bol. Un geste qui
        // « marche » sans rien faire, sur une règle de sûreté. Le chiffre est un minorant sur cette base
        // (« au moins »), et c'est bien la règle qui refuse aussi le Turbo sec : les deux disent la même chose.
        if (t != null && t.actualTemperature >= Limits.HOT_C) return Verdict.refuse("declare_hot", tr(
            "Le robot mesure encore au moins %d °C : le contenu est chaud. Vide le bol, puis déclare-le de nouveau.",
            t.actualTemperature))
        contentMayBeHot = false
        return Verdict.OK
    }

    /**
     * **Garde de sonde muette.** Sur une base dont la température n'est pas exploitable, une chauffe
     * commandée depuis plus longtemps que [SafetyPolicy.muteProbeBudgetMs] ne permet pour cette masse,
     * sans que la sonde ait jamais annoncé autre chose que 0 °C, est traitée comme une sonde en panne :
     * tout est coupé.
     *
     * Elle **coupe** et n'avertit pas, parce qu'elle remplace un contrôle de sûreté et qu'une résistance
     * pilotée sans mesure de température n'a plus aucun garde-fou dans ce dépôt : [FaultCode.OVERHEAT] se
     * déclenche sur `actualTemperature`, c'est-à-dire sur la valeur même que l'on soupçonne en panne.
     * Qu'il existe ou non une protection thermique **matérielle** dans la carte ou la résistance
     * (thermofusible, klixon) n'est pas établi : rien dans ce dépôt ne l'atteste et aucune mesure ne l'a
     * cherchée. On ne s'appuie donc pas dessus.
     *
     * Inerte sur le Connect, dont la sonde répond et que [probeCheck] couvre déjà, et inerte tant que la
     * masse ou le modèle de chauffe manquent (cf. [SafetyPolicy.muteProbeBudgetMs]).
     *
     * Elle ne juge que les chauffes dont la **consigne** est franchement au-dessus du plancher de la
     * sonde (cf. [Limits.PROBE_MUTE_SETPOINT_FACTOR]) : sous une consigne basse, la carte module et la
     * puissance du modèle ne vaut plus. Le prix est écrit là-bas, et il est assumé.
     *
     * Rien ici ne se garde d'une seconde levée : l'alerte posée, `fault != null` fait rendre
     * [stopSetting] à [desiredSetting], la trame suivante ne porte plus de chauffe et la condition
     * ci-dessous referme la fenêtre. Un garde-fou de plus serait inatteignable.
     *
     * La fenêtre se rouvre à zéro dès que la chauffe commandée s'interrompt (fin de phase, pause,
     * couvercle ouvert, alerte) : le budget vaut pour une montée, pas pour une cuisson entière. Une
     * coupure de liaison n'a pas besoin d'une remise à zéro en propre, contrairement à [overheatSince] :
     * elle passe par [LinkState] et [desiredSetting] ne commande plus rien, donc la trame suivante ne
     * porte plus de chauffe et la condition ci-dessous referme la fenêtre d'elle-même.
     */
    private fun updateProbeWatch(now: Long) {
        val t = latest
        // Les quatre situations où il n'y a rien à surveiller, et la fenêtre se referme : base dont la
        // mesure est exploitable (le Connect), aucun état reçu, aucune chauffe commandée sur le fil, et
        // sonde qui a parlé — une valeur positive est vraie sur les deux bases, c'est le zéro qui ne dit
        // rien (cf. [HeatState]).
        if (codec.temperatureReliable || t == null || lastWire.temperatureLevel == 0 || t.actualTemperature > 0) {
            heatCommandedSince = null
            heatWatchMassG = null
            return
        }
        // Le poids de la règle de chauffe à vide, et non `load()` : une tare qui a pu effacer du contenu
        // rend le net trop petit, donc le budget trop court — le mauvais sens pour une garde qui coupe.
        val grams = loadForDryHeat().netWeightG
        if (grams != null) heatWatchMassG = maxOf(heatWatchMassG ?: grams, grams)
        val since = heatCommandedSince ?: now.also { heatCommandedSince = it }
        // La consigne commandée, en degrés de la table d'origine : c'est elle qui dit si la résistance
        // travaille à plein régime pendant toute la fenêtre (cf. [Limits.PROBE_MUTE_SETPOINT_FACTOR]).
        val budget = SafetyPolicy.muteProbeBudgetMs(
            LoadState(heatWatchMassG), config.probeHeatModel, lastWire.temperatureC,
        ) ?: return
        if (now - since < budget) return
        raiseFault(
            FaultCode.PROBE_MUTE,
            tr(
                "Toujours aucune température mesurée après %s de chauffe : la sonde ne répond pas, tout est coupé. Le contenu du bol peut être brûlant ; ne relancez pas de chauffe avant d'avoir fait vérifier le robot.",
                SafetyPolicy.formatDuration(budget),
            ),
        )
    }

    /** Ce que l'on sait de la chaleur du contenu, pour les règles de sécurité. */
    private fun heat(): HeatState = HeatState(latest?.actualTemperature, contentMayBeHot)

    /**
     * Ce que l'on sait de la charge du bol, pour la règle de chauffe à vide. Le poids net n'est annoncé
     * que lorsqu'une référence de bol vide existe : sans elle, [LoadState.UNKNOWN], et la règle se tait
     * plutôt que de refuser sur une ignorance (cf. [LoadState]).
     */
    private fun load(): LoadState {
        val t = latest ?: return LoadState.UNKNOWN
        // Balance que la base annonce **en défaut** (surcharge, mesure indisponible) : ce n'est pas un
        // poids. Le net qu'on en tirerait est une fiction, et le zéro qu'elle produit faisait conclure
        // « bol vide » — un robot dont la balance tombe en panne ne pouvait plus chauffer du tout
        // (`dryHeatIgnoresABrokenScale`). Seul `"normal"` compte comme une mesure.
        if (t.androidScaleState != "normal") return LoadState.UNKNOWN
        // Moins de trois trames : aucune médiane, donc aucune mesure à juger (cf. [weightRing]).
        if (!weightSampled) return LoadState.UNKNOWN
        if (referenceG() == null) return LoadState.UNKNOWN
        val net = LoadState.net(netWeight(t))
        // Net franchement négatif : la référence ne vaut plus, le chiffre n'est pas un poids (MAC-N1). Il
        // ne sert à aucune règle ; [scaleReferenceDoubtful] le dit à la personne.
        return if (net.referenceDoubtful) LoadState.UNKNOWN else net
    }

    /**
     * La référence de bol vide est-elle contredite par la lecture du moment ? Un net franchement négatif
     * (cf. [LoadState.referenceDoubtful]) : la carte a changé de zéro depuis la pesée, ou la balance
     * divague. De quoi proposer de repeser le bol vide ; aucune règle ne s'y appuie pour *autoriser*.
     */
    private fun scaleReferenceDoubtful(): Boolean {
        val t = latest ?: return false
        if (t.androidScaleState != "normal" || !weightSampled || referenceG() == null) return false
        return LoadState.net(netWeight(t)).referenceDoubtful
    }

    /**
     * Le même poids, pour la seule règle de chauffe à vide : une tare qui a pu effacer du contenu rend le
     * net inexploitable **pour elle**, et la règle se tait (cf. [tareMayHideContents]). Les autres lecteurs
     * du poids — affichage, suivi des ajouts, alerte de surcharge — ne sont pas concernés : ils ne
     * concluent pas « le bol est vide » d'un zéro.
     */
    private fun loadForDryHeat(): LoadState = if (tareMayHideContents) LoadState.UNKNOWN else load()

    /**
     * Les deux références sont-elles **mesurées** ? Seule la paire complète franchit un redémarrage
     * (cf. [emptyBowlMeasured] pour le « mesurée, pas déduite », et [referenceG] pour la paire).
     */
    private fun bothMeasured(): Boolean =
        emptyBowlMeasured && emptyBowlCoveredMeasured &&
            emptyBowlReferenceG != null && emptyBowlCoveredReferenceG != null

    /** Refus de démarrer une chauffe sur un bol mesuré vide. Vide quand rien n'est à reprocher. */
    private fun dryHeatCheck(): List<Violation> =
        SafetyPolicy.checkDryHeatStart(loadForDryHeat())?.let { listOf(it) } ?: emptyList()

    private fun onLidOpened(now: Long) {
        turboStartedAt = null
        val j = job ?: return
        if (j.state == JobState.RUNNING || j.state == JobState.STARTING) pauseJob(j, PauseReason.LID, now)
    }

    // ------------------------------------------------------------------ transport

    fun onTransportUp(name: String) {
        transportName = name
        transportUp = true
        parser.reset()
        overheatSince = null
        // Après une coupure de liaison on ne sait plus rien : même expression qu'à la construction de
        // [contentMayBeHot]. Une déclaration d'avant la coupure ne survit donc pas — la base a pu être
        // rallumée, et personne n'a regardé dans le bol depuis.
        contentMayBeHot = contentMayBeHot || !codec.temperatureReliable
    }

    fun onTransportDown(reason: String) {
        val wasUp = transportUp
        transportUp = false
        parser.reset()
        overheatSince = null
        if (link != LinkState.OFFLINE) setLink(LinkState.OFFLINE)
        if (wasUp && (job?.active == true || turboStartedAt != null))
            raiseFault(FaultCode.TRANSPORT_FAILED, tr("Liaison interrompue : %s", reason))
    }

    /**
     * Erreur imprévue dans la boucle de pilotage : l'état a pu rester à moitié modifié. On lève une
     * alerte (message fixe, sans paramètre) qui abandonne le programme : rien ne repart sans l'utilisateur.
     */
    fun failSafe(@Suppress("UNUSED_PARAMETER") cause: Throwable) {
        turboStartedAt = null
        raiseFault(FaultCode.INTERNAL_ERROR, tr("Erreur interne du pilotage : tout est arrêté."))
    }

    /** Robot non reconnu : alerte permanente, le port n'est jamais ouvert. */
    fun onUnsupportedBoard(message: String) {
        raiseFault(FaultCode.UNKNOWN_BOARD, message)
    }

    fun onWriteFailed(reason: String) {
        raiseFault(FaultCode.WRITE_FAILED, tr("Impossible d'envoyer les commandes : %s", reason))
    }

    // ------------------------------------------------------------------ émission

    /** À appeler toutes les ~100 ms : met à jour l'état et renvoie la trame à émettre. */
    fun tick(): ByteArray {
        val now = clock.nowMs()
        if ((link == LinkState.READY || link == LinkState.ARMING) && now - latestAtMs > config.staleMs) {
            setLink(LinkState.LOST)
            if (job?.active == true || turboStartedAt != null)
                raiseFault(FaultCode.COMM_LOST, tr("Plus de réponse de la base moteur : tout est arrêté"))
        }
        updateTurbo(now)
        updateJob(now)
        updateTare(now)
        // Avant [desiredSetting] : l'alerte levée ici doit couper **cette** trame, pas la suivante.
        // Elle juge la chauffe réellement partie sur le fil, donc [lastWire] et non la consigne du tick.
        updateProbeWatch(now)

        val wire = applyRamp(desiredSetting(), now)
        armHeatIfUnreliable(wire)
        // **Une chauffe efface l'accord « chaud » de la tâche** (COOK-N1, côté contrôleur). Donné avant elle,
        // il portait sur un autre contenu : un mixage ou un réglage qui la suit doit le redemander. Sans
        // effet sur la phase chauffée elle-même — une chauffe n'admet que la vitesse 3 au plus, sous le seuil
        // de l'accord. Sur le Connect comme sur le Smart : c'est le geste qui compte, pas la mesure.
        if (wire.temperatureLevel > 0) job?.let { if (it.spec.hotBlendConfirmed) it.spec = it.spec.copy(hotBlendConfirmed = false) }
        if (wire.isRest) {
            if (stopSinceMs == null) stopSinceMs = now
        } else {
            stopSinceMs = null
        }
        // Tare envoyée à la carte : **sur une base qui pèse net seulement**, `tarePending` n'étant plus armé
        // ailleurs (cf. [tareOffsetG]). Les deux termes qui suivent décrivent donc aujourd'hui des bases
        // auxquelles rien n'est envoyé ; ils restent parce qu'ils disent ce que vaut la carte, et qu'une
        // tare réarmée un jour sur une base brute ne doit pas partir en marche ni sans bol.
        val tare = tarePending &&
            (!codec.tareOnlyAtRest || stopSinceMs?.let { now - it >= codec.stopSettleMs } == true) &&
            // Base qui pèse brut : tarer sans bol ne veut rien dire, et le zéro qui en sortirait serait
            // pris pour « le bol est le zéro », donc pour un bol vide qu'on pourrait chauffer. On
            // n'envoie rien. Le Connect garde sa trame à l'octet près (contrainte globale n° 3) : une tare
            // sans bol n'y établit aucune référence, puisque sa carte pèse déjà net.
            (!codec.scaleIsGross || latest?.bowlPresent == true)
        val frame = codec.encodeTx(
            wire.operation, wire.speed, wire.temperatureLevel, wire.direction, tare, durationSecondsFor(wire),
            // Les deux voies posées par `BoardOffer.forBoard` / `BoardOffer.withTemperature` suivent
            // jusqu'au fil : sans elles la base refuserait une phase chauffée à l'arrêt, et les 40 °C
            // repartiraient à 37. Nulles sur le Connect, qui les refuse (cf. `ConnectCodec`).
            program = wire.program,
            smartTemperatureLevel = wire.smartTemperatureLevel,
        )
        // Tare réellement partie : à partir d'ici, un net nul peut n'être que le zéro qu'elle a déplacé.
        // Vrai sur les deux bases, la carte du Connect gardant son propre décalage (cf. [tareMayHideContents]).
        if (tare && !load().verifiedEmpty) tareMayHideContents = true
        tarePending = false
        lastWire = wire
        txFrames++
        lastTxHex = hex(frame)
        return frame
    }

    /**
     * Durée portée par la trame (octets 25-27 sur le Smart, ignorée par le Connect) : celle de la
     * phase en cours, et non le temps restant — la base veut la trame à l'identique tant que le
     * réglage ne change pas, or ces octets entrent dans la comparaison faite par `SmartCodec`.
     *
     * On envoie la durée réelle, parce que la seule trame mesurée sur le robot en porte une
     * (0 h 3 min 0 s, écrite par l'appli d'origine) et que ce que la base ferait d'une durée nulle
     * n'a jamais été observé. Le minuteur qui fait foi reste celui de l'application : la base peut
     * s'arrêter d'elle-même au bout de cette durée, jamais tourner plus longtemps à cause d'elle.
     * **À vérifier sur le robot.**
     */
    private fun durationSecondsFor(wire: Setting): Int {
        if (wire.isRest || wire.operation == Operation.TURBO) return 0
        val j = job ?: return 0
        return (j.phase.durationMs / 1000L).coerceIn(0, 359_999).toInt()
    }

    /** Trame d'arrêt immédiate (fermeture, plantage). */
    fun stopFrame(): ByteArray = codec.stopFrame(lastWire.direction)

    private fun stopSetting() = Setting(Operation.STOP, 0, 0, lastWire.direction)

    private fun desiredSetting(): Setting {
        if (fault != null || link != LinkState.READY) return stopSetting()
        // Couvercle ouvert : rien ne part, quel que soit l'état de la tâche (MAC-B1). Le front d'ouverture
        // met déjà en pause ([onLidOpened]) ; ceci lit l'état lui-même, pour qu'aucun chemin qui n'aurait
        // pas vu ce front ne fasse tourner la lame couvercle ouvert.
        if (latest?.lidOpen == true) return stopSetting()
        if (turboStartedAt != null) return Programs.turboSetting()
        val j = job ?: return stopSetting()
        if (j.state != JobState.RUNNING || j.waitingStop != null) return stopSetting()
        val s = j.phase.setting
        return if (s.isRest) Setting(Operation.STOP, 0, 0, s.direction) else s
    }

    private fun applyRamp(target: Setting, now: Long): Setting {
        if (target.isRest || target.operation == Operation.TURBO || target.speed == 0) {
            rampLevel = target.speed
            rampAtMs = now
            return target
        }
        val step = if (heat().hot) (if (config.hotRamp) config.hotRampStepMs else 0L) else config.rampStepMs
        if (step <= 0) {
            rampLevel = target.speed
            rampAtMs = now
            return target
        }
        val sameMotion = lastWire.operation == target.operation && lastWire.direction == target.direction && lastWire.speed > 0
        if (!sameMotion) rampLevel = 0
        if (target.speed <= rampLevel) {
            rampLevel = target.speed
            rampAtMs = now
            return target
        }
        if (rampLevel == 0 || now - rampAtMs >= step) {
            rampLevel++
            rampAtMs = now
        }
        val stepped = target.copy(speed = rampLevel)
        // Base qui n'admet qu'un réglage figé (Malaxer = vitesse 4 exactement sur le Smart) : les
        // paliers y seraient refusés. On passe alors directement à la consigne — déjà validée par
        // SafetyPolicy — plutôt que d'envoyer une trame que la base rejetterait.
        if (!codec.accepts(
                stepped.operation, stepped.speed, stepped.temperatureLevel, stepped.direction,
                stepped.program, stepped.smartTemperatureLevel,
            )
        ) {
            rampLevel = target.speed
            rampAtMs = now
            return target
        }
        return stepped
    }

    // ------------------------------------------------------------------ commandes

    private fun fresh(now: Long): Boolean = latest != null && now - latestAtMs <= config.freshMs

    private fun baseChecks(now: Long): List<Violation> {
        val v = ArrayList<Violation>(2)
        val t = latest
        when {
            link == LinkState.OFFLINE -> v += Violation("offline", tr("Base moteur non connectée"))
            link == LinkState.LOST -> v += Violation("lost", tr("Connexion à la base perdue"))
            link == LinkState.ARMING -> v += Violation("arming", tr("Connexion en cours, patientez"))
        }
        if (fault != null) v += Violation("fault", tr("Acquittez d'abord l'alerte : %s", fault!!.message))
        if (t == null || !fresh(now)) {
            if (v.isEmpty()) v += Violation("stale", tr("Pas de mesure récente de la base"))
            return v
        }
        if (t.lidOpen) v += Violation("lid", tr("Fermez et verrouillez le couvercle"))
        if (t.errorDetected) v += Violation("board_error", codec.errorMessage(t.errorCode))
        if (config.requireBowl && !t.bowlPresent) v += Violation("bowl", tr("Bol non détecté"))
        return v
    }

    /** Jamais de chauffe à l'aveugle : sans bol, ou avec une sonde dont on n'a encore jamais vu de mesure. */
    private fun probeCheck(): List<Violation> {
        val t = latest ?: return emptyList()
        if (!t.bowlPresent) return listOf(Violation("bowl", tr("Bol non détecté")))
        // Base dont la mesure n'est pas exploitable (Smart : 0 °C dès qu'elle ne chauffe pas) : un zéro
        // ne dit rien de la sonde, ni en bien ni en mal. La règle ci-dessous suppose l'inverse, elle ne
        // s'applique donc pas ; appliquée quand même, elle interdirait toute chauffe pour toujours,
        // puisque seule une chauffe peut faire répondre la sonde.
        //
        // Ce qui prend le relais, exactement : [updateProbeWatch], et **rien d'autre** — et elle-même
        // reste inerte tant que [ControllerConfig.probeHeatModel] n'est pas renseigné, c'est-à-dire tant
        // que la chauffe instrumentée n'a pas été faite sur un robot. La présomption
        // « contenu chaud » ([contentMayBeHot]) ne protège pas d'une sonde en panne : elle borne le
        // mixage et le Turbo, pas la chauffe. Et [FaultCode.OVERHEAT] est levée sur
        // `actualTemperature >= config.overheatC`, c'est-à-dire sur la valeur même que l'on soupçonne
        // en panne : une sonde bloquée à 0 ne franchit jamais ce seuil. Les versions antérieures de ce
        // commentaire annonçaient ces deux relais ; c'était faux, et écrit comme un fait.
        if (!codec.temperatureReliable) return emptyList()
        // Bol froid : la base envoie 0 °C. On n'autorise la chauffe qu'une fois la sonde vue en vie (bol tiède).
        if (t.actualTemperature <= 0 && !probeSeen)
            return listOf(Violation("probe", tr("Sonde de température jamais vérifiée : verse de l'eau chaude dans le bol, la température doit s'afficher.")))
        return emptyList()
    }

    fun startJob(rawSpec: JobSpec): Verdict {
        // Traduction vers ce que la base attend avant tout contrôle : c'est le réglage traduit qui est
        // jugé, et c'est lui qui part sur le fil. `BoardOffer.offers` fait la même traduction, si bien
        // qu'un programme affiché est un programme démarrable.
        val spec = BoardOffer.forBoard(rawSpec, codec)
        val now = clock.nowMs()
        val j = job
        if (j != null && !j.ended) return Verdict.refuse("busy", tr("Un programme est déjà en cours"))
        if (turboStartedAt != null) return Verdict.refuse("busy", tr("Turbo en cours"))
        val v = ArrayList(baseChecks(now))
        v += SafetyPolicy.checkJob(spec, heat(), codec)
        if (spec.phases.any { it.setting.heated }) { v += probeCheck(); v += dryHeatCheck() }
        if (v.isNotEmpty()) return Verdict.refuse(v)
        job = ActiveJob(spec, now)
        return Verdict.OK
    }

    fun pause(): Verdict {
        val j = job ?: return Verdict.refuse("idle", tr("Aucun programme"))
        if (j.state != JobState.RUNNING && j.state != JobState.STARTING) return Verdict.refuse("state", tr("Rien à mettre en pause"))
        pauseJob(j, PauseReason.USER, clock.nowMs())
        return Verdict.OK
    }

    fun resume(hotBlendConfirmed: Boolean = false): Verdict {
        val now = clock.nowMs()
        val j = job ?: return Verdict.refuse("idle", tr("Aucun programme"))
        if (j.state != JobState.PAUSED) return Verdict.refuse("state", tr("Le programme n'est pas en pause"))
        // L'accord ne s'écrit dans la tâche qu'**une fois la reprise acceptée** (MAC-N5, MAC-B3) : écrit avant,
        // un refus pour une autre raison (couvercle, liaison) le laissait acquis pour la reprise suivante.
        val confirmed = j.spec.hotBlendConfirmed || hotBlendConfirmed
        val v = ArrayList(baseChecks(now))
        if (!j.phase.setting.isRest)
            v += SafetyPolicy.checkSetting(j.phase.setting, j.spec.kind, j.spec.accessory, heat(), confirmed, codec)
        if (j.spec.phases.any { it.setting.heated }) v += probeCheck()
        // Pas de contrôle de chauffe à vide ici, délibérément : une reprise prolonge une chauffe déjà
        // jugée à son démarrage. La reprise la plus fréquente suit une ouverture de couvercle, et refuser
        // de repartir enfermerait précisément la sauce qui a réduit sous les 150 g — le cas que la règle
        // ne doit pas tuer (cf. SafetyPolicy.checkDryHeatStart).
        if (v.isNotEmpty()) return Verdict.refuse(v)
        if (confirmed != j.spec.hotBlendConfirmed) j.spec = j.spec.copy(hotBlendConfirmed = confirmed)
        j.state = JobState.STARTING
        j.barrier = Barrier(seq, now)
        j.waitingStop = null
        j.pauseReason = null
        j.lastUpdate = now
        return Verdict.OK
    }

    /** Arrêt demandé par l'utilisateur. Toujours accepté. */
    fun stop(): Verdict {
        turboStartedAt = null
        val j = job ?: return Verdict.OK
        if (!j.ended && j.state != JobState.STOPPING) {
            j.state = JobState.ABORTED
            j.endReason = tr("Arrêté")
            emit(EventType.JOB_ABORTED, tr("Arrêté"))
        } else if (j.state == JobState.STOPPING) {
            // Le temps était écoulé : c'est une fin, et elle se dit comme une fin (MAC-B2) — sans cet
            // évènement, un écran qui attend JOB_FINISHED pour passer à l'étape suivante restait bloqué.
            // Mais c'est aussi un Stop : l'évènement et l'état le disent, pour que rien n'enchaîne l'étape
            // suivante (relecture du 29/12) — un ordre d'arrêt ne doit jamais être suivi d'un démarrage.
            j.state = JobState.FINISHED
            j.endReason = tr("Arrêté")
            j.endedByStop = true
            emit(EventType.JOB_FINISHED, j.spec.label, byStop = true)
        }
        return Verdict.OK
    }

    /**
     * Efface un programme terminé de l'affichage.
     *
     * C'est le moment où l'on **quitte** la recette, donc celui où le zéro logiciel posé pendant
     * celle-ci est jeté : on retrouve la tare d'origine, les deux pesées de l'entretien
     * (cf. [tareOffsetG]).
     */
    fun clearFinished() {
        val j = job ?: return
        if (j.ended) {
            job = null
            tareOffsetG = 0
        }
    }

    /**
     * Modifie un travail manuel en cours (vitesse, température, sens, durée totale).
     * Un changement de sens passe par un arrêt confirmé.
     *
     * [smartTemperatureLevel] ne voyage qu'avec [temperatureLevel], les deux décrivant une même
     * consigne dans deux tables (cf. `Setting.smartTemperatureLevel`) : seul ce couple atteint les
     * 40 °C du Smart, et seul lui remplace un cran du fil déjà posé.
     */
    fun adjust(speed: Int? = null, temperatureLevel: Int? = null, direction: Direction? = null,
               totalMs: Long? = null, hotBlendConfirmed: Boolean = false,
               smartTemperatureLevel: Int? = null): Verdict {
        val now = clock.nowMs()
        val j = job ?: return Verdict.refuse("idle", tr("Aucun programme"))
        if (j.ended || j.state == JobState.STOPPING) return Verdict.refuse("state", tr("Programme terminé"))
        if (j.spec.kind != JobKind.MANUAL || j.spec.phases.size != 1) return Verdict.refuse("kind", tr("Réglage fixe pour ce programme"))
        val old = j.phase.setting
        val s = old.copy(
            speed = speed ?: old.speed,
            temperatureLevel = temperatureLevel ?: old.temperatureLevel,
            direction = direction ?: old.direction,
            // Un changement de température emporte le cran du fil : le garder ferait demander 40 °C
            // alors que l'utilisateur vient de choisir autre chose. La base refuserait le réglage
            // incohérent, mais c'est ici qu'il ne doit pas naître.
            smartTemperatureLevel = if (temperatureLevel != null) smartTemperatureLevel else old.smartTemperatureLevel,
        )
        val newTotal = totalMs ?: j.spec.totalMs
        val spec = j.spec.copy(
            phases = listOf(Phase(s, newTotal)),
            totalMs = newTotal,
            hotBlendConfirmed = j.spec.hotBlendConfirmed || hotBlendConfirmed,
        )
        val v = ArrayList(SafetyPolicy.checkJob(spec, heat(), codec))
        if (s.heated) v += probeCheck()
        // Chauffe à vide : seulement quand ce réglage **introduit** la chauffe. Un ajustement de vitesse
        // ou de durée sur une cuisson déjà chaude n'est pas un démarrage de chauffe, et le refuser
        // reviendrait à couper une réduction en cours (cf. SafetyPolicy.checkDryHeatStart).
        if (s.heated && !old.heated) v += dryHeatCheck()
        if (newTotal < j.totalElapsed + 1_000) v += Violation("past", tr("Durée déjà écoulée"))
        if (v.isNotEmpty()) return Verdict.refuse(v)
        j.spec = spec
        if (s.direction != old.direction && j.state == JobState.RUNNING) j.waitingStop = Barrier(seq, now)
        return Verdict.OK
    }

    /**
     * @param confirmedHot accord explicite de la personne pour agir sur un bol **présumé** chaud. Il
     *   n'ouvre rien quand la température est *mesurée* chaude : cf. la règle Turbo de [SafetyPolicy].
     */
    fun turboPress(accessory: Accessory = Accessory.BLADE, confirmedHot: Boolean = false): Verdict {
        val now = clock.nowMs()
        val j = job
        if (j != null && !j.ended) return Verdict.refuse("busy", tr("Arrêtez d'abord le programme en cours"))
        val v = ArrayList(baseChecks(now))
        val t = latest
        if (v.isEmpty() && t != null && !motorSettled(now)) v += Violation("moving", tr("Attendez l'arrêt complet du moteur"))
        v += SafetyPolicy.checkSetting(Programs.turboSetting(), JobKind.TURBO, accessory, heat(), confirmedHot, codec)
        if (v.isNotEmpty()) return Verdict.refuse(v)
        turboStartedAt = now
        return Verdict.OK
    }

    fun turboRelease() {
        turboStartedAt = null
    }

    /**
     * Remise à zéro. Prise **à l'instant de l'appui** quand la balance y était déjà établie ; sinon
     * attendue le temps qu'elle se taise, et abandonnée si elle ne se tait pas ([tareAskedSteady]).
     */
    fun tare() {
        val now = clock.nowMs()
        tareAskedAt = now
        // La lecture de l'appui sert d'ancre si elle était **déjà** établie : c'est celle-là que
        // l'utilisateur voyait et qu'il a voulu remettre à zéro. Sinon rien — on n'ancre pas sur un
        // chiffre qui bougeait, et surtout pas sur la pression du doigt qui vient d'appuyer.
        // La lecture **affichée** à l'appui, et non [steadyWeight] : celui-ci ne se met à jour que si la
        // lecture bouge de plus de `STEADY_G` (5 g), et un zéro pris sur lui laissait l'écart à l'écran.
        // Relevé sur le robot le 27/12 : « Zéro » laissait 5 g, et trois appuis de suite n'y pouvaient
        // rien — le même écart revenait. L'exigence de stabilité sert à savoir que la lecture ne bouge
        // pas ; le chiffre à annuler est celui qu'on voit (cf. `theZeroIsExactlyZeroEvenInsideTheSteadyBand`).
        tareAskedSteady = if (now - steadySince >= config.tareSteadyMs) filteredWeightG else null
        tareAskedWeight = if (weightSampled) filteredWeightG else null
    }

    private fun updateTare(now: Long) {
        val asked = tareAskedAt ?: return
        // sans bol, la carte prendrait son zéro à vide : le bol reposé compterait ensuite comme du contenu (audit de merme01).
        // Seulement si le capteur de bol est jugé fiable (Réglages › Sécurité › Exiger la détection du bol).
        if (config.requireBowl && latest?.bowlPresent == false) { tareAskedAt = null; tareAskedSteady = null; tareAskedWeight = null; return }
        // Base qui pèse brut : tarer sans bol ne veut rien dire — la balance lit ≈ 0, et le zéro qui en
        // sortirait ferait compter le bol reposé comme du contenu. Exigé quel que soit `requireBowl` :
        // ici ce n'est pas une question de confiance dans le capteur, c'est que le geste n'a pas de sens.
        if (codec.scaleIsGross && latest?.bowlPresent != true) { tareAskedAt = null; tareAskedSteady = null; tareAskedWeight = null; return }
        // **Configuration pas encore établie : on attend, on n'abandonne pas.** Une tare aboutit au bout de
        // `tareDelayMs` (900 ms), un changement de couvercle n'est cru qu'après `lidSettleMs` (1 s) : le
        // « Zéro » appuyé dans la foulée d'un couvercle retiré calculait son décalage contre l'ancienne
        // référence, et se trompait du poids du couvercle pour tout le reste de la recette. Le geste est
        // pourtant le plus naturel qui soit en cuisine (`aTareJustAfterTheLidMovedWaitsForTheConfiguration`).
        //
        // La condition compare l'état **cru** à l'état réel plutôt que de refaire le calcul de délai :
        // c'est exactement ce dont le décalage dépend, et cela ne dépend pas de l'ordre dans lequel les
        // deux mises à jour tombent dans une même trame — un délai recalculé ici laissait passer la tare
        // sur la trame même où la configuration basculait, donc encore contre l'ancienne référence.
        if (settledLidOpen != latest?.lidOpen) return
        // Ancre disponible : le zéro est déjà connu, inutile d'attendre quoi que ce soit. Base brute
        // seulement — sur une base qui pèse net, c'est la carte qui se remet à zéro, à l'instant où
        // l'impulsion part, et il n'y a pas de décalage logiciel à poser ici.
        val ancre = if (codec.scaleIsGross) tareAskedSteady else null
        if (ancre != null) {
            referenceG()?.let { tareOffsetG = ancre - it }
            tareAskedAt = null
            tareAskedSteady = null
            tareAskedWeight = null
            return
        }
        // Le contenu a changé depuis l'appui : le zéro demandé n'existe plus, on ne le prend pas ailleurs.
        val temoin = tareAskedWeight
        if (codec.scaleIsGross && temoin != null && latest != null &&
            Math.abs(filteredWeightG - temoin) > TARE_SAME_G
        ) {
            tareAskedAt = null
            tareAskedSteady = null
            tareAskedWeight = null
            return
        }
        if (now - asked >= config.tareDelayMs && now - steadySince >= config.tareSteadyMs) {
            if (codec.scaleIsGross) {
                // Zéro **logiciel** : l'affichage repart de 0, les deux références mesurées ne bougent pas
                // et le net vrai reste connu (cf. [tareOffsetG]). Rien n'est envoyé à la carte.
                // Sans référence il n'y a pas de net à remettre à zéro : le poids est déjà « — ».
                referenceG()?.let { tareOffsetG = filteredWeightG - it }
            } else {
                // Base qui pèse net : c'est la carte qui tient le décalage, et elle seule.
                tarePending = true
            }
            tareAskedAt = null
            tareAskedWeight = null
        } else if (now - asked > (if (codec.scaleIsGross) config.tareGiveUpGrossMs else config.tareGiveUpMs)) {
            // Abandon : mieux vaut un affichage qui dit encore la vérité, et un second appui, qu'un zéro
            // pris sur un contenu que l'utilisateur n'avait pas encore mis dans le bol.
            tareAskedAt = null
            tareAskedSteady = null
            tareAskedWeight = null
        }
    }


    /**
     * Relève le poids du bol vide comme référence, sur une base qui pèse brut : l'utilisateur affirme le
     * bol vide, le contrôleur vérifie tout ce qui est vérifiable. Rien ne permet de *mesurer* qu'un bol
     * est vide : on exige donc l'état où la lecture a un sens — bol détecté, couvercle retiré (verrouillé
     * il appuie sur le bol, jusqu'à 4,9 kg relevés), moteur arrêté et établi, aucun programme, poids
     * stable. **Rien n'est exigé du signe du brut** : voir le commentaire de la pesée elle-même.
     *
     * Le retrait puis la repose du bol ne l'invalident pas : c'est le bol lui-même qu'elle pèse.
     */
    fun calibrateEmptyBowl(): Verdict {
        val now = clock.nowMs()
        if (!codec.scaleIsGross)
            return Verdict.refuse("not_needed", tr("La base de ce robot règle déjà sa balance : rien à faire."))
        val t = latest
        // `link` n'est pas examiné : une liaison perdue ou en cours d'armement ne donne pas d'échantillon
        // frais, et le refus « stale » ci-dessous la couvre déjà.
        if (t == null || !fresh(now)) return Verdict.refuse("stale", tr("Pas de mesure récente de la base"))
        if (fault != null) return Verdict.refuse("fault", tr("Acquittez d'abord l'alerte : %s", fault!!.message))
        if (busy) return Verdict.refuse("busy", tr("Impossible pendant un programme"))
        if (!motorSettled(now)) return Verdict.refuse("moving", tr("Attendez l'arrêt complet du moteur"))
        if (!t.bowlPresent) return Verdict.refuse("bowl", tr("Bol non détecté"))
        if (!t.lidOpen) return Verdict.refuse("lid", tr("Retire le couvercle : verrouillé, il appuie sur le bol."))
        if (now - steadySince < config.tareSteadyMs)
            return Verdict.refuse("unsteady", tr("Poids instable : ne touche ni le bol ni l'écran."))
        // **Aucun refus sur le signe du brut.** Un brut nul ou négatif veut dire que la carte n'est plus à
        // son zéro d'origine, pas qu'il ne reste rien à peser : si le bol vide lit −505 g, la référence du
        // bol vide *est* −505 g, et 500 g d'eau la ramènent à −5 — la soustraction rend bien 500. Le net
        // n'a jamais supposé un zéro d'usine, seulement un zéro stable, et la stabilité du décalage au
        // travers d'une extinction est mesurée (le 24/12, sur le robot du propriétaire) ; c'est d'ailleurs
        // pourquoi il n'y a aucun redémarrage salvateur à conseiller. Le danger que ce refus avait l'air de
        // couvrir — tarer un bol plein puis le déclarer vide — est couvert par [tareMayHideContents], et
        // doit continuer de l'être par lui seul.
        emptyBowlReferenceG = filteredWeightG
        // Mesurée : c'est le bol qui vient d'être pesé. Seule celle-ci est conservée d'un allumage à
        // l'autre (cf. [emptyBowlMeasured]).
        emptyBowlMeasured = true
        // L'autre configuration redevient à mesurer : les deux références se comparent au même zéro de
        // carte, et celui-ci vient peut-être de changer (c'est bien pourquoi on repèse). La garder
        // reviendrait à mélanger deux zéros, donc à annoncer un net faux couvercle posé. L'entretien
        // enchaîne les deux pesées ; en attendant, le poids y est honnêtement inconnu.
        emptyBowlCoveredReferenceG = null
        emptyBowlCoveredMeasured = false
        // Le bol vide vient d'être pesé : le net redevient une mesure, quelle qu'ait été la tare d'avant,
        // et le zéro logiciel n'a plus de sens — c'est le bol vide, désormais, qui est le zéro.
        tareMayHideContents = false
        tareOffsetG = 0
        return Verdict.OK
    }

    /**
     * Relève le poids du bol vide **avec son couvercle**, seconde référence de la même base.
     *
     * Pourquoi une seconde pesée plutôt qu'une soustraction : la balance du Smart porte le bol, le
     * couvercle et le bouchon, et **la chauffe n'existe que couvercle posé** (l'appli d'origine l'interdit
     * autrement). Mesurée seulement couvercle retiré, la référence laissait lire plusieurs centaines de
     * grammes de « contenu » sur un bol vide couvert, et la règle de chauffe à vide était neutralisée dans
     * la seule configuration où une chauffe existe. Retrancher « le poids du couvercle » serait inventer
     * une constante matérielle ; on pèse, sur chaque machine.
     *
     * Mêmes exigences que [calibrateEmptyBowl], le couvercle en plus et non en moins : c'est **la base**
     * qui dit qu'il est en place (bit de l'octet 12), pas l'utilisateur, et c'est ce qui garantit qu'on ne
     * relève pas deux fois la même configuration. Le verrouillage, lui, n'est pas exigé : il ne change le
     * poids que de 15 g (relevé le 24/12), très au-dessous du seuil de la règle, et le bouchon 30 à 35 g —
     * ni l'un ni l'autre ne peut faire basculer un verdict pris à 150 g.
     *
     * Un brut inférieur à la référence couvercle retiré est refusé : le couvercle ne peut pas alléger le
     * bol. C'est une comparaison de deux mesures, toujours pas une constante.
     */
    fun calibrateEmptyBowlCovered(): Verdict {
        val now = clock.nowMs()
        if (!codec.scaleIsGross)
            return Verdict.refuse("not_needed", tr("La base de ce robot règle déjà sa balance : rien à faire."))
        val t = latest
        if (t == null || !fresh(now)) return Verdict.refuse("stale", tr("Pas de mesure récente de la base"))
        if (fault != null) return Verdict.refuse("fault", tr("Acquittez d'abord l'alerte : %s", fault!!.message))
        if (busy) return Verdict.refuse("busy", tr("Impossible pendant un programme"))
        if (!motorSettled(now)) return Verdict.refuse("moving", tr("Attendez l'arrêt complet du moteur"))
        if (!t.bowlPresent) return Verdict.refuse("bowl", tr("Bol non détecté"))
        if (t.lidOpen) return Verdict.refuse("lid", tr("Pose le couvercle et verrouille-le : c'est dans cette position que le robot chauffe."))
        val bare = emptyBowlReferenceG
            ?: return Verdict.refuse("order", tr("Pèse d'abord le bol vide sans son couvercle."))
        if (now - steadySince < config.tareSteadyMs)
            return Verdict.refuse("unsteady", tr("Poids instable : ne touche ni le bol ni l'écran."))
        if (filteredWeightG < bare) return Verdict.refuse("weight", tr(
            "Avec son couvercle, le bol ne peut pas peser moins (%d g contre %d g sans lui). Vérifie que le bol vide est bien en place et repèse-le.",
            filteredWeightG, bare,
        ))
        emptyBowlCoveredReferenceG = filteredWeightG
        emptyBowlCoveredMeasured = true
        tareMayHideContents = false
        tareOffsetG = 0
        return Verdict.OK
    }

    /**
     * La référence à retrancher **dans la configuration où le robot se trouve en ce moment** : bol seul
     * couvercle retiré, bol + couvercle sinon. `null` quand celle qu'il faudrait n'a pas été mesurée —
     * alors le poids est annoncé inconnu, jamais approché par l'autre.
     *
     * **Le doute penche du côté couvercle posé, et c'est le cœur de la règle.** Ce que la base annonce
     * pendant que le couvercle se soulève n'est pas établi (contrainte globale n° 8), et les deux erreurs
     * possibles ne coûtent pas la même chose : croire le couvercle retiré alors qu'il pèse encore ajoute
     * plusieurs centaines de grammes de matériel au net, donc fait passer un bol vide pour chargé et rend
     * la règle de chauffe à vide muette — exactement le défaut que cette tâche corrige. L'inverse ne fait
     * que sous-estimer le contenu, donc au pire refuser une chauffe de trop. Une **ouverture** n'est donc
     * crue qu'une fois tenue pendant [ControllerConfig.lidSettleMs] ; une fermeture vaut tout de suite.
     *
     * Le Connect n'est pas concerné : sa carte pèse déjà net, les deux références y valent 0 et cette
     * fonction rend toujours 0.
     *
     * **Les deux références vont ensemble, ou aucune ne sert.** Elles sont déjà oubliées ensemble
     * (une pesée invalide l'autre) ; elles sont donc aussi *tenues* ensemble. À moitié relevées, le poids
     * passerait de connu à inconnu **à chaque mouvement du couvercle**, et la série de poids cesserait
     * d'être à décalage constant — ce sur quoi reposent `Snapshot.trendWeightG` et, par lui, le suivi des
     * ajouts pesés : dans une étape « ajoute 200 g », chaque ouverture ferait reprendre l'ajout à zéro
     * (`CookEngine.weighed`) et l'étape ne pourrait **jamais** s'achever. Un état à moitié relevé est donc
     * franchement **inconnu** plutôt qu'oscillant, ce qui est le principe de toute cette branche. Ce que
     * cela coûte : couvercle retiré, le poids reste « — » tant que la seconde pesée n'est pas faite, là
     * où la première suffisait avant — l'entretien enchaîne les deux et l'écran Robot le dit.
     */
    private fun referenceG(): Int? {
        val bare = emptyBowlReferenceG ?: return null
        val covered = emptyBowlCoveredReferenceG ?: return null
        return if (settledLidOpen == true) bare else covered
    }

    /** Poids net du contenu, matériel déduit, ou 0 quand la référence est inconnue (cf. [referenceG]). */
    private fun netWeight(t: Telemetry?): Int {
        val ref = referenceG() ?: return 0
        if (t == null) return 0
        return filteredWeightG - ref
    }

    /**
     * Range une lecture brute et recalcule la médiane (cf. [weightRing]). Avant la troisième trame il n'y
     * a pas de médiane : la lecture passe telle quelle, mais [weightSampled] reste faux et personne ne la
     * croit.
     */
    private fun pushWeight(w: Int) {
        if (weightRingCount < weightRing.size) {
            weightRing[weightRingCount++] = w
        } else {
            weightRing[0] = weightRing[1]; weightRing[1] = weightRing[2]; weightRing[2] = w
        }
        if (weightRingCount < weightRing.size) {
            filteredWeightG = w
            return
        }
        val a = weightRing[0]; val b = weightRing[1]; val c = weightRing[2]
        filteredWeightG = Math.max(Math.min(a, b), Math.min(Math.max(a, b), c))
        weightSampled = true
    }

    fun acknowledgeFault(): Verdict {
        val f = fault ?: return Verdict.OK
        val now = clock.nowMs()
        val t = latest
        val ok = when (f.code) {
            FaultCode.UNKNOWN_BOARD -> false
            FaultCode.BOARD_ERROR -> t != null && fresh(now) && !t.errorDetected
            FaultCode.COMM_LOST, FaultCode.TRANSPORT_FAILED, FaultCode.WRITE_FAILED -> link == LinkState.READY && transportUp
            FaultCode.UNEXPECTED_MOTION, FaultCode.STOP_TIMEOUT -> t != null && fresh(now) && t.motorStopped
            FaultCode.UNEXPECTED_HEAT -> t != null && fresh(now) && !t.heaterOn
            FaultCode.INTERNAL_ERROR -> t != null && fresh(now) && t.motorStopped && !t.heaterOn
            FaultCode.OVERHEAT -> t != null && fresh(now) && t.actualTemperature < config.overheatClearC
            // La cause — une sonde qui ne répond pas — ne se constate pas levée : exiger une mesure ici
            // enfermerait l'utilisateur, puisque seule une chauffe peut faire parler la sonde. On exige
            // donc seulement que tout soit réellement arrêté. Rien n'est pour autant rendu : la garde se
            // réarme à la chauffe suivante et coupera de nouveau au bout du même budget.
            FaultCode.PROBE_MUTE -> t != null && fresh(now) && t.motorStopped && !t.heaterOn
        }
        if (!ok) return Verdict.refuse("fault_active", tr("La cause est toujours présente : %s", f.message))
        fault = null
        emit(EventType.FAULT_CLEARED, tr("Alerte acquittée"))
        return Verdict.OK
    }

    // ------------------------------------------------------------------ déroulement

    private fun updateTurbo(now: Long) {
        val since = turboStartedAt ?: return
        if (now - since >= Limits.MAX_MS_TURBO_PRESS) {
            turboStartedAt = null
            emit(EventType.TURBO_END, tr("Turbo limité à %d s par appui", Limits.MAX_MS_TURBO_PRESS / 1000))
        }
    }

    /**
     * Moteur arrêté **et** arrêt établi. Une base qui ne mesure aucun régime (le Smart) ne fait que
     * réémettre la vitesse commandée : son zéro arrive dès la trame d'arrêt, alors que la lame tourne
     * encore. [BoardCodec.stopSettleMs] (2 s sur le Smart, 0 sur le Connect, qui mesure un régime)
     * est le délai que la référence impose dans ce cas.
     */
    private fun motorSettled(now: Long): Boolean {
        val t = latest ?: return false
        if (!t.motorStopped) return false
        if (codec.stopSettleMs <= 0) return true
        val since = stopSinceMs ?: return false
        return now - since >= codec.stopSettleMs
    }

    /**
     * Arrêt constaté **par une trame reçue après l'envoi du STOP** (MAC-M2). La barrière naît dans
     * [updateJob], avant que [tick] n'écrive la trame d'arrêt : la première trame reçue ensuite peut être
     * partie de la base avant ce STOP, et lever la barrière sur un état d'avant l'ordre — un départ en sens
     * inverse à 100 ms d'un arrêt jamais confirmé. Deux trames après la barrière, il en est passé au moins
     * une qui répond à la trame d'arrêt.
     */
    private fun barrierMet(b: Barrier, now: Long): Boolean =
        seq > b.afterSeq + 1 && fresh(now) && motorSettled(now)

    private fun updateJob(now: Long) {
        val j = job ?: return
        val dt = (now - j.lastUpdate).coerceIn(0, config.maxTickGapMs)
        j.lastUpdate = now
        when (j.state) {
            JobState.STARTING -> {
                val b = j.barrier ?: Barrier(seq, now).also { j.barrier = it }
                if (barrierMet(b, now)) {
                    j.barrier = null
                    if (!enterPhase(j, now)) return
                    j.state = JobState.RUNNING
                    if (j.everStarted) emit(EventType.JOB_RESUMED, j.spec.label)
                    else emit(EventType.JOB_STARTED, j.spec.label)
                    j.everStarted = true
                } else if (now - b.sinceMs > config.stopTimeoutMs) {
                    raiseFault(FaultCode.STOP_TIMEOUT, tr("Le moteur ne s'arrête pas : démarrage annulé"))
                }
            }
            JobState.RUNNING -> {
                j.totalElapsed += dt
                val ws = j.waitingStop
                if (ws != null) {
                    if (barrierMet(ws, now)) {
                        j.waitingStop = null
                        if (!enterPhase(j, now)) return
                    } else if (now - ws.sinceMs > config.stopTimeoutMs) {
                        raiseFault(FaultCode.STOP_TIMEOUT, tr("Le moteur ne s'arrête pas entre deux phases"))
                        return
                    }
                } else {
                    j.phaseElapsed += dt
                }
                if (j.totalElapsed >= j.spec.totalMs) {
                    j.state = JobState.STOPPING
                    j.barrier = Barrier(seq, now)
                    return
                }
                if (ws == null && j.phaseElapsed >= j.phase.durationMs) advancePhase(j, now)
            }
            JobState.STOPPING -> {
                val b = j.barrier ?: Barrier(seq, now).also { j.barrier = it }
                if (barrierMet(b, now)) {
                    j.state = JobState.FINISHED
                    j.endReason = tr("Terminé")
                    emit(EventType.JOB_FINISHED, j.spec.label)
                } else if (now - b.sinceMs > config.stopTimeoutMs) {
                    j.state = JobState.FINISHED
                    j.endReason = tr("Terminé")
                    raiseFault(FaultCode.STOP_TIMEOUT, tr("Le moteur ne s'est pas arrêté à la fin du programme"))
                }
            }
            JobState.PAUSED -> {
                if (now - j.pausedAt > config.pauseMaxMs) {
                    j.state = JobState.ABORTED
                    j.endReason = tr("Pause trop longue : programme annulé")
                    emit(EventType.JOB_ABORTED, j.endReason)
                }
            }
            JobState.FINISHED, JobState.ABORTED -> Unit
        }
    }

    /** Vérifie qu'on peut (re)lancer la phase courante ; sinon met en pause. */
    private fun enterPhase(j: ActiveJob, now: Long): Boolean {
        val s = j.phase.setting
        if (s.isRest) return true
        val v = ArrayList(baseChecks(now))
        v += SafetyPolicy.checkSetting(s, j.spec.kind, j.spec.accessory, heat(), j.spec.hotBlendConfirmed, codec)
        if (v.isEmpty()) return true
        val reason = if (latest?.lidOpen == true) PauseReason.LID else PauseReason.SAFETY
        pauseJob(j, reason, now, v.first().message)
        return false
    }

    private fun advancePhase(j: ActiveJob, now: Long) {
        val phases = j.spec.phases
        var next = j.phaseIndex + 1
        if (next >= phases.size) {
            if (!j.spec.cyclic) {
                j.state = JobState.STOPPING
                j.barrier = Barrier(seq, now)
                return
            }
            next = 0
        }
        val cur = j.phase.setting
        val nxt = phases[next].setting
        j.phaseIndex = next
        j.phaseElapsed = 0
        val directionChange = !cur.isRest && !nxt.isRest && cur.direction != nxt.direction && nxt.speed > 0
        when {
            nxt.isRest && !cur.isRest -> j.waitingStop = Barrier(seq, now)
            directionChange -> j.waitingStop = Barrier(seq, now)
            // Même sens : on passe directement au réglage suivant, après l'avoir revérifié
            // (le contenu a pu chauffer pendant la phase précédente).
            !nxt.isRest -> if (!enterPhase(j, now)) return
        }
        emit(EventType.PHASE_CHANGED, j.spec.label)
    }

    private fun pauseJob(j: ActiveJob, reason: PauseReason, now: Long, detail: String? = null) {
        j.state = JobState.PAUSED
        j.pauseReason = reason
        j.pausedAt = now
        j.waitingStop = null
        j.barrier = null
        emit(EventType.JOB_PAUSED, detail ?: reason.label)
    }

    /** Arrête tout dans tous les cas ; l'alerte affichée ne change que pour une plus grave. */
    private fun raiseFault(code: FaultCode, message: String, boardCode: Int = 0) {
        turboStartedAt = null
        val j = job
        if (j != null && !j.ended) {
            j.state = JobState.ABORTED
            j.endReason = message
            emit(EventType.JOB_ABORTED, message)
        }
        val current = fault
        if (current != null && current.code.rank >= code.rank) return
        fault = Fault(code, message, boardCode)
        emit(EventType.FAULT, message)
    }

    private fun setLink(state: LinkState) {
        if (link == state) return
        link = state
        if (state != LinkState.ARMING) armingCount = 0
        emit(EventType.LINK_CHANGED, state.label)
    }

    private fun emit(type: EventType, message: String, byStop: Boolean = false) {
        val l = listener ?: return
        try {
            l(MachineEvent(type, message, byStop))
        } catch (_: Throwable) {
        }
    }

    // ------------------------------------------------------------------ état

    fun snapshot(): Snapshot {
        val now = clock.nowMs()
        val t = latest
        val j = job
        val remaining = if (j == null) 0L else (j.spec.totalMs - j.totalElapsed).coerceAtLeast(0)
        val s = j?.phase?.setting
        return Snapshot(
            link = link,
            transportName = transportName,
            transportUp = transportUp,
            faultCode = fault?.code?.name ?: "",
            faultMessage = fault?.message ?: "",
            hasSample = t != null,
            sampleAgeMs = if (t == null) -1 else now - latestAtMs,
            actualTempC = t?.actualTemperature ?: 0,
            tempReliable = codec.temperatureReliable,
            targetTempC = t?.targetTemperature ?: 0,
            rpm = t?.actualRpm ?: 0,
            speedLevel = t?.actualSpeedLevel ?: 0,
            // Ce que l'utilisateur voit : net vrai moins le zéro logiciel posé par « Zéro ».
            weightG = netWeight(t) - tareOffsetG,
            // La référence de la configuration courante, et non « une référence quelconque » : couvercle
            // posé sans l'avoir pesé ainsi, le poids est inconnu (cf. [referenceG]).
            weightKnown = referenceG() != null && weightSampled,
            // Le net **vrai** tel que la règle de chauffe à vide le juge, publié tel quel : la route
            // distante doit s'y ranger au lieu de refaire le calcul sur `weightG`, qui porte le zéro
            // logiciel et retombe à 0 sur un bol plein qu'on vient de remettre à zéro.
            netLoadG = loadForDryHeat().netWeightG,
            rawScaleG = t?.weight ?: 0,
            tareWaiting = tareAskedAt != null,
            // Publiée **pour être conservée** : seule une référence mesurée franchit un redémarrage.
            // Une référence déduite d'une tare de la carte se publie [NO_EMPTY_BOWL_REF], « inconnue » :
            // elle vaut pour la session en cours et ne doit pas renaître demain (cf. [emptyBowlMeasured]).
            // **Conservées ensemble, comme elles sont oubliées ensemble et comme elles servent ensemble**
            // (cf. [referenceG]) : une référence seule ne couvre aucune configuration, et la publier ferait
            // renaître demain un état à moitié relevé — celui qui bloque un ajout pesé. Ce que cela coûte :
            // qui éteint le robot entre les deux pesées les refait toutes les deux.
            emptyBowlG = if (bothMeasured()) emptyBowlReferenceG ?: NO_EMPTY_BOWL_REF else NO_EMPTY_BOWL_REF,
            emptyBowlCoveredG =
                if (bothMeasured()) emptyBowlCoveredReferenceG ?: NO_EMPTY_BOWL_REF else NO_EMPTY_BOWL_REF,
            // De quoi prévenir le propriétaire, et rien d'autre : ces deux champs ne sont conservés nulle
            // part et aucune règle ne s'y appuie. Tous deux faux sur une base qui pèse net, où il n'y a ni
            // pesée à faire ni référence à perdre — pour le premier c'est la condition écrite ici qui le
            // garantit (un essai la tue), pour le second c'est [bothMeasured], que rien ne peut y rendre
            // faux : les deux références y valent 0 d'emblée et [observeTare] s'y arrête aussitôt. La
            // condition y est donc redondante aujourd'hui, et conservée pour que les deux champs se lisent
            // ensemble et qu'une référence rendue nulle un jour sur une telle base n'allume pas un rappel.
            emptyBowlRefsMeasured = codec.scaleIsGross && bothMeasured(),
            emptyBowlRefsMissing = codec.scaleIsGross && !bothMeasured(),
            scaleReferenceDoubtful = scaleReferenceDoubtful(),
            scaleStable = t?.scaleStable ?: false,
            scaleState = t?.androidScaleState ?: "",
            lidOpen = t?.lidOpen ?: false,
            bowlDetected = t?.bowlPresent ?: false,
            motorOn = t?.motorOn ?: false,
            heaterOn = t?.heaterOn ?: false,
            boardErrorCode = if (t?.errorDetected == true) t.errorCode else 0,
            firmware = t?.firmwareVersion ?: 0,
            rxHex = t?.hex ?: "",
            jobActive = j != null,
            jobKind = j?.spec?.kind?.name ?: "",
            jobLabel = j?.spec?.label ?: "",
            jobState = j?.state?.name ?: "",
            pauseReason = j?.pauseReason?.name ?: "",
            endReason = j?.endReason ?: "",
            endedByStop = j?.endedByStop == true,
            phaseIndex = j?.phaseIndex ?: 0,
            phaseCount = j?.spec?.phases?.size ?: 0,
            elapsedMs = j?.totalElapsed ?: 0,
            totalMs = j?.spec?.totalMs ?: 0,
            remainingMs = remaining,
            waitingStop = j != null && (j.waitingStop != null || j.state == JobState.STARTING || j.state == JobState.STOPPING),
            jobSpeed = s?.speed ?: 0,
            jobTempLevel = s?.temperatureLevel ?: 0,
            jobReverse = s?.direction == Direction.COUNTER_CLOCKWISE,
            accessory = j?.spec?.accessory?.name ?: Accessory.BLADE.name,
            hotBlendConfirmed = j?.spec?.hotBlendConfirmed ?: false,
            contentMayBeHot = contentMayBeHot,
            turboActive = turboStartedAt != null,
            wireOperation = lastWire.operation.name,
            wireSpeed = lastWire.speed,
            wireTempLevel = lastWire.temperatureLevel,
            txHex = lastTxHex,
            txFrames = txFrames,
            rxFrames = rxFrames,
            invalidFrames = parser.invalidFrames,
        )
    }
}
