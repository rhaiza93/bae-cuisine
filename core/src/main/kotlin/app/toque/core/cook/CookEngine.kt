package app.toque.core.cook

import app.toque.core.i18n.tr
import app.toque.core.machine.Accessory
import app.toque.core.machine.JobSpec
import app.toque.core.machine.JobState
import app.toque.core.machine.Limits
import app.toque.core.machine.SafetyPolicy
import app.toque.core.machine.Snapshot
import app.toque.core.machine.Verdict
import app.toque.core.recipes.ReviewBook
import app.toque.core.recipes.StepMachine
import app.toque.core.recipes.StepProgram
import kotlin.math.ceil
import kotlin.math.roundToLong

/**
 * Ce que le moteur de cuisson demande à la machine. Il ne pilote JAMAIS le matériel lui-même :
 * chaque réglage part en [JobSpec] vers MachineController, qui applique Safety.kt et peut refuser.
 * Les réponses ([Verdict]) peuvent arriver plus tard, sur un autre fil.
 */
interface CookDriver {
    fun start(spec: JobSpec, done: (Verdict) -> Unit)
    /** Arrête le programme en cours (toujours accepté par le contrôleur). */
    fun stop()
    /**
     * @param confirmedHot accord explicite pour un coup de Turbo sur un bol **présumé** chaud. Sans lui,
     *   une étape Turbo d'une recette ne peut pas franchir la règle de sûreté sur une base dont la
     *   température n'est pas exploitable, quand bien même la personne aurait appuyé sur Reprendre.
     */
    fun turboDown(accessory: Accessory, confirmedHot: Boolean, done: (Verdict) -> Unit)
    fun turboUp()
    fun beep(kind: String) {}
    /** Journal : niveau 'I' (info), 'A' (attention), 'E' (erreur). */
    fun journal(level: Char, tag: String, msg: String) {}
}

/**
 * Cuisson autonome : portage de createEngine() de tools/web-dev/autonomie.js.
 *
 * Le robot enchaîne seul les réglages ; il s'arrête pour un « ajout » (pesée + cycle du couvercle) ou un geste
 * « à toi », et repart après un décompte de 5 s. Différence avec le simulateur : le temps d'une étape est celui
 * que mesure MachineController (instantanés), pas une horloge locale ; une étape ne s'enchaîne qu'une fois le
 * programme précédent terminé (moteur arrêté). Tout refus de Safety met la cuisson en pause avec son message.
 *
 * Fil d'exécution : toutes les méthodes publiques sont synchronisées.
 */
class CookEngine(
    private val driver: CookDriver,
    private val wall: () -> Long = System::currentTimeMillis,
    /** Exiger le capteur du bol (réglage « bol obligatoire »), comme MachineController. */
    @Volatile var requireBowl: Boolean = false,
    /**
     * Base réellement pilotée, lue à chaque étape : c'est elle qui dit comment une consigne en degrés
     * devient un réglage machine (`StepMachine.toJob`, `BoardOffer.withTemperature`) — sans elle les
     * 40 °C du Smart retombaient à 37 °C.
     */
    private val codec: () -> app.toque.core.protocol.BoardCodec = { app.toque.core.protocol.ConnectCodec },
    /** Réglages importés déjà vérifiés, par recette (partagé avec le pas à pas du robot). */
    val reviews: ReviewBook = ReviewBook(null),
    /**
     * Demander la vérification des réglages importés (réglage « Vérifier les réglages importés »).
     *
     * Éteint par défaut : sur un Monsieur Cuisine Connect, les réglages des recettes Lidl sont écrits pour lui, il
     * n'y a rien à comparer et rien n'est demandé. Un robot dont les réglages importés visent une autre machine
     * l'allume. Ce n'est pas le filet de sécurité du moteur : les limites de [app.toque.core.machine.SafetyPolicy]
     * s'appliquent de toute façon, allumé ou éteint.
     */
    @Volatile var requireReview: Boolean = false,
) {
    class Add(val label: String, val grams: Int, var startWeight: Int) {
        /**
         * Ce qui a été versé jusqu'ici, en grammes : la **différence** que [weighed] vient de calculer,
         * publiée telle quelle dans la vue de la cuisson.
         *
         * Les surfaces la **lisent** au lieu de la refaire. La page téléphone la refaisait sur
         * `Snapshot.weightG`, qui vaut 0 tant qu'aucune référence de bol vide n'est connue, tandis que
         * [startWeight] est compté dans l'échelle de `Snapshot.trendWeightG` : la barre de progression
         * restait alors clouée à « 0 / 200 g » pendant que l'ingrédient se versait, et un zéro affiché à
         * côté d'un objectif se lit comme une mesure. Les deux échelles ne se mélangent qu'ici.
         */
        var got = 0

        /** Poids de départ couvercle fermé, puis couvercle ouvert (le couvercle pèse aussi) ; null tant qu'il n'est pas stable. */
        var closed: Int? = null
        var open: Int? = null
        /** Dernier ajout mesuré, stable, couvercle ouvert. */
        var gotOpen = 0
        var enteredAt = 0L
        var openedAt = 0L
        /**
         * Échelle de la série de poids au moment où ces repères ont été pris (`Snapshot.weightKnown`) :
         * net quand elle est vraie, brute sinon. Qu'elle change en cours d'ajout décale tout d'un poids
         * de bol, et les repères ne veulent plus rien dire.
         */
        var weightKnown: Boolean? = null
        /**
         * Repères à reprendre : ils ont été pris sur une autre échelle. Le repère couvercle fermé n'est
         * normalement plus retouché une fois le couvercle ouvert — il le faut ici, sans quoi l'ajout
         * resterait sans base de comparaison et ne s'achèverait jamais.
         */
        var rebase = false
    }

    // Poids stable : le doigt sur l'écran ou le couvercle qu'on ferme font monter la balance de plusieurs kilos.
    private var steadyWeight = 0
    private var steadySince = 0L
    private var lastCookAt = Long.MIN_VALUE / 4
    /** Couvercle posé sans être verrouillé : son poids ne compte pas comme un ingrédient. */
    val lid = app.toque.core.machine.LidTracker()

    /**
     * @param launchConsent accord « contenu chaud » donné **au lancement**, sur la demande de [consentPrompt].
     *   Il ne vaut que pour les gestes que cette demande a nommés : les étapes que l'analyse a marquées
     *   chaudes ([CookStep.hot]) et les étapes Turbo (cf. [consentFor]).
     */
    private class Run(val r: CookPlan, val launchConsent: Boolean, val from: String, val startedAt: Long, val scale: Double = 1.0) {
        /**
         * Étapes dont la personne a autorisé le geste par Reprendre, **une par une** (COOK-N1). Un drapeau
         * unique valait pour toute la recette et pour les deux gestes : un Reprendre donné pour un mixage
         * à l'étape 3 couvrait un Turbo à l'étape 9, après une nouvelle chauffe de 20 minutes.
         */
        val consented = HashSet<Int>()
        var step = 0
        var phase = ""
        var remaining = 0L
        var stepMs = 0L
        var add: Add? = null
        var sawOpen = false
        var lidCycled = false
        var held = false
        var countdownMs = 0L
        /**
         * Le décompte en cours a vu le couvercle fermé. Une ouverture *pendant* un décompte retient l'étape
         * (COOK-M1) ; un décompte armé couvercle ouvert — on vient de verser — attend simplement la fermeture.
         */
        var countdownSawClosed = false
        var pending = 0
        var finish: List<String> = emptyList()
        var message = ""
        var hotPause = false
        // programme soumis à MachineController pour l'étape en cours
        var jobLabel: String? = null
        var jobAccepted = false
        var jobSawActive = false
        var jobMs = 0L
        var jobAcceptedAt = 0L
        /** Envoi du démarrage : sans réponse au bout de [START_TIMEOUT_MS], l'étape s'interrompt (COOK-B16). */
        var jobSubmittedAt = 0L
        // Turbo : coups de 1 s
        var turboOn = false
        var turboPending = false
        var turboRetryAt = 0L
        var pulsesLeft = 0
        var turboOnAt = 0L
        var turboOffAt = NEVER
    }

    private val lock = Any()
    private var run: Run? = null
    private var snap = Snapshot()
    private var now = 0L
    private var lastTick = Long.MIN_VALUE
    /** Change à chaque arrêt : une réponse arrivée après coup est ignorée. */
    private var gen = 0

    val active: Boolean get() = synchronized(lock) { run.let { it != null && it.phase != DONE && it.phase != STOPPED } }
    val phase: String get() = synchronized(lock) { run?.phase ?: "" }

    // ------------------------------------------------------------------ état machine
    private val lidOpen get() = snap.lidOpen
    private val bowl get() = !requireBowl || !snap.hasSample || snap.bowlDetected
    private val tempC get() = snap.actualTempC
    private val steps get() = run!!.r.steps

    /**
     * L'accord « contenu chaud » qui vaut pour l'étape [i], et pour elle seule (COOK-N1) : un Reprendre
     * donné à **cette** étape, ou l'accord du lancement si cette étape est de celles qu'il a nommées — une
     * étape que l'analyse a marquée chaude, ou une étape Turbo (la demande du lancement nomme le Turbo dès
     * que la recette en contient un, cf. [consentPrompt]). Une autre étape, même de mixage, même juste après,
     * redemande : c'est le seul moyen pour qu'un accord désigne le geste qui va se produire.
     */
    private fun consentFor(r: Run, i: Int): Boolean {
        if (i in r.consented) return true
        if (!r.launchConsent) return false
        val s = r.r.steps.getOrNull(i) ?: return false
        // Plus de repli pour un plan qui demanderait l'accord sans marquer d'étape : tous les plans (analyse
        // des recettes, réglage manuel du téléphone) marquent l'étape chaude, et un accord qui ne nomme aucun
        // geste n'en couvre aucun.
        return s.hot || s.machine?.program == StepProgram.TURBO
    }

    /** Dernier instantané reçu (sans faire avancer le temps). */
    fun observe(s: Snapshot) = synchronized(lock) { snap = s }

    // ------------------------------------------------------------------ commandes

    /** Cuisson mise de côté : de quoi reprendre exactement où on était. [remainingMs] 0 : l'étape se refait depuis son début. */
    class Parked(val id: String, val title: String, val step: Int, val steps: Int, val remainingMs: Long, val scale: Double)

    /** Où en est la cuisson, null si rien à garder (aucune, finie, ou réglage manuel). */
    fun where(): Parked? = synchronized(lock) {
        val r = run ?: return null
        if (r.phase == DONE || r.phase == STOPPED || r.r.id == "manuel") return null
        val i = if (r.phase == COUNTDOWN) r.pending else r.step
        val m = r.r.steps.getOrNull(i)?.machine
        val left = when (r.phase) {
            COOKING, PAUSED -> r.remaining.coerceAtLeast(0)
            COUNTDOWN -> (m?.seconds ?: 0) * 1000L
            else -> 0L
        }
        Parked(r.r.id, r.r.title, i, r.r.steps.size, if (m == null) 0 else left, r.scale)
    }

    /** Met la cuisson de côté : tout s'arrête et le robot redevient libre. */
    fun park(): Parked? = synchronized(lock) {
        val p = where() ?: return null
        motorOff()
        driver.journal('I', "programme", "mis de côté : « ${p.title} » (étape ${p.step + 1})")
        run = null
        p
    }

    /**
     * Lance une recette (ou la reprend à l'étape [at]) ; renvoie le message de refus, ou null. Une reprise attend toujours « Reprendre ».
     * [reviewed] : empreintes des réglages à vérifier que l'utilisateur a vus et confirmés (null : aucun accord). Le moteur
     * décide sur SA liste ([CookPlan.toCheck]) : chacun de ses réglages doit y être, et seuls eux sont enregistrés.
     */
    fun start(plan: CookPlan, hotBlendOk: Boolean, from: String = "robot", scale: Double = 1.0, at: Int = 0, remainingMs: Long = 0, reviewed: Collection<String>? = null): String? = synchronized(lock) {
        val cur = run
        if (cur != null && cur.phase != DONE && cur.phase != STOPPED) return tr("Une cuisson est déjà en cours.")
        if (plan.steps.none { it.machine != null }) return tr("Aucun réglage du robot dans cette recette.")
        if (!snap.ready) return tr("Robot pas prêt : %s.", snap.faultMessage.ifEmpty { snap.link.label })
        if (snap.busy) return tr("Le robot est occupé : arrête d'abord le programme lancé sur son écran.")
        // Étape de reprise hors de la recette (recette modifiée depuis la mise de côté) : on le dit, au lieu
        // de repartir du début sans rien dire (COOK-B15).
        if (at !in plan.steps.indices) return tr("Cette recette a changé depuis la mise de côté : relance-la depuis le début.")
        if (!bowl) return tr("Bol absent : mets le bol en place.")
        // réglages importés pas encore vérifiés pour cette recette : accord explicite exigé, aussi pour une reprise
        // (CookScreen les bloque un par un) ; demandé avant le mixage chaud, que l'écran du robot confirme ensuite.
        // Une fois confirmés, ils sont retenus (ReviewBook) : le lancement suivant ne redemande rien.
        val toCheck = if (requireReview) plan.toCheck(reviews.state) else emptyList()
        if (toCheck.isNotEmpty()) {
            val shown = reviewed ?: return REVIEW_REFUSAL
            if (toCheck.any { it.print !in shown }) return REVIEW_REFUSAL
            reviews.record(plan.id, plan.title, toCheck.map { it.print }, from)
        }
        if (plan.hotBlend && !hotBlendOk) return consentPrompt(plan)
        val back = at in 1 until plan.steps.size || (at == 0 && remainingMs > 0)
        if (!back && lidOpen && plan.steps.firstOrNull()?.stop == Stop.AUTO) return tr("Ferme le couvercle du robot.")
        val r = Run(plan, hotBlendOk, from, wall(), scale)
        run = r
        driver.journal('I', "programme", "démarré : « ${plan.title} » (${plan.steps.size} étape${if (plan.steps.size > 1) "s" else ""}, depuis le $from)" +
            (if (toCheck.isNotEmpty()) toCheck.size.let { n -> val x = if (n > 1) "s" else ""; ", $n réglage$x importé$x vérifié$x par l'utilisateur" } else "") + if (back) ", reprise à l'étape ${at + 1}" else "")
        if (!back) { enter(0); return null }
        val m = plan.steps[at].machine
        if (m != null && (remainingMs > 0 || plan.steps[at].stop == Stop.AUTO)) {
            // ingrédients déjà versés : on repart en pause, avec le temps qui restait
            r.step = at
            r.stepMs = if (m.program == StepProgram.TURBO) pulses(m) * 2000L - 1000 else m.seconds * 1000L
            r.remaining = if (remainingMs in 1..r.stepMs) remainingMs else r.stepMs
            // Turbo : seulement les coups qui restaient (COOK-B13). Le reste publié vaut
            // `coups × 2 s − 1 s` (cf. [turboTick]) ; un coup entamé compte pour un coup à refaire.
            r.pulsesLeft = if (m.program == StepProgram.TURBO)
                ((r.remaining + 1_000 + 1_999) / 2_000).toInt().coerceIn(1, pulses(m))
            else pulses(m)
            r.turboOffAt = NEVER
            r.phase = PAUSED
            r.message = tr("Reprise : vérifie le bol, puis touche Reprendre.")
        } else enter(at)
        return null
    }

    /** Commande de l'appli (pause, resume, stop, added, wait, timer, skip, clear) ; message de refus ou null. */
    fun control(action: String, minutes: Double? = null): String? = synchronized(lock) {
        val r = run ?: return tr("Aucune cuisson en cours.")
        when (action) {
            "pause" -> {
                if (r.phase != COOKING) return tr("Rien à mettre en pause.")
                motorOff(); r.phase = PAUSED; r.message = tr("En pause"); null
            }
            "resume" -> {
                if (r.phase != PAUSED) return tr("La cuisson n'est pas en pause.")
                if (lidOpen) return tr("Ferme le couvercle pour reprendre.")
                if (r.hotPause) {
                    // Reprendre = accord explicite, pour le geste de **cette** étape et pour elle seule (COOK-N1).
                    r.consented += r.step
                    r.hotPause = false
                    val geste = if (steps[r.step].machine?.program == StepProgram.TURBO) "Turbo" else "mixage"
                    driver.journal('A', "sécurité", "cuisson « ${r.r.title} » : accord « contenu chaud » donné pour le $geste de l'étape ${r.step + 1}")
                }
                cook(r.step, r.remaining > 0); null
            }
            "stop" -> {
                // « Stop » du téléphone = tout s'arrête, y compris un programme lancé sur l'écran du robot
                motorOff(); driver.stop(); driver.turboUp(); r.phase = STOPPED; r.message = tr("Cuisson arrêtée"); null
            }
            "added" -> {
                if (r.phase == TIMER) { enter(r.step + 1); return null }
                if (r.phase != ADD && r.phase != HAND) return tr("Le robot n'attend rien pour l'instant.")
                if (steps[r.step].machine != null && lidOpen) return tr("Ferme le couvercle, le robot repart ensuite.")
                resolve(); null
            }
            "wait" -> {
                if (r.phase != COUNTDOWN) return tr("Pas de reprise en cours.")
                // Étape enchaînée : une vraie retenue, levée par Reprendre et par rien d'autre (COOK-M1).
                // `enter()` y relançait le décompte, et le moteur repartait 5 s plus tard.
                if (steps[r.pending].stop == Stop.AUTO) { hold(r, r.pending, tr("En attente : touche Reprendre pour lancer l'étape.")); return null }
                r.step = r.pending; enter(r.pending); r.held = true; null
            }
            "timer" -> {
                if (r.phase != HAND) return tr("Pas de minuteur pour cette étape.")
                val m = minutes?.takeIf { !it.isNaN() && it != 0.0 } ?: 1.0
                r.phase = TIMER; r.stepMs = (maxOf(1.0, m).coerceAtMost(24 * 60.0) * 60_000).roundToLong(); r.remaining = r.stepMs; null
            }
            "skip" -> {
                // étape facultative (« si nécessaire… », « sinon passer ») : on ne la fait pas, on passe à la suivante
                if (r.phase != ADD && r.phase != HAND) return tr("Rien à passer pour l'instant.")
                r.add = null; enter(r.step + 1); null
            }
            "clear" -> {
                if (r.phase != DONE && r.phase != STOPPED) return tr("Arrête d'abord la cuisson.")
                run = null; null
            }
            else -> tr("Action inconnue.")
        }
    }

    /** Arrêt sans condition (serveur coupé, appli fermée). */
    fun abort() = synchronized(lock) {
        val r = run ?: return
        if (r.phase != DONE && r.phase != STOPPED) { motorOff(); r.phase = STOPPED; r.message = tr("Cuisson arrêtée") }
    }

    // ------------------------------------------------------------------ déroulement

    /** À appeler régulièrement (~5 fois par seconde) avec l'horloge monotone et le dernier instantané. */
    fun tick(nowMs: Long, s: Snapshot) = synchronized(lock) {
        snap = s
        val dt = if (lastTick == Long.MIN_VALUE) 0L else (nowMs - lastTick).coerceIn(0, 1_000)
        lastTick = nowMs
        now = nowMs
        // Tout le suivi des ajouts travaille sur des écarts : il prend donc la lecture faite pour cela
        // (Snapshot.trendWeightG), qui vaut encore quelque chose avant qu'un bol vide ait été pesé.
        if (Math.abs(s.trendWeightG - steadyWeight) > STEADY_G) { steadyWeight = s.trendWeightG; steadySince = nowMs }
        lid.feed(nowMs, s)
        val r = run ?: return watch(null)
        // suivi du couvercle : ouvert puis refermé = « j'ai ajouté »
        if (s.lidOpen) r.sawOpen = true
        if (!s.lidOpen && r.sawOpen) r.lidCycled = true
        when (r.phase) {
            COOKING -> { lastCookAt = now; cookingTick(r, dt) }
            TIMER -> {
                r.remaining -= dt
                if (r.remaining <= 0) { driver.beep("alert"); enter(r.step + 1) }
            }
            ADD -> {
                if (r.held) return
                val a = r.add
                val steady = now - steadySince >= STEADY_MS
                val weightOk = a == null || weighed(a, s, steady, r.sawOpen)
                val machineStep = steps[r.step].machine != null
                if (machineStep && weightOk && !s.lidOpen && (r.lidCycled || (a != null && r.sawOpen))) resolve()
                else if (!machineStep && a != null && weightOk && r.sawOpen) resolve()
            }
            COUNTDOWN -> {
                if (s.lidOpen) {
                    // Couvercle ouvert **pendant** le décompte d'une étape enchaînée : la reprise est retenue
                    // jusqu'à Reprendre (COOK-M1) ; le décompte se réarmait, et le moteur repartait 5 s après
                    // la fermeture. Un décompte armé couvercle ouvert (on vient de verser) attend la fermeture.
                    if (r.countdownSawClosed && steps[r.pending].stop == Stop.AUTO)
                        hold(r, r.pending, tr("Couvercle ouvert : reprise retenue. Ferme-le, puis touche Reprendre."))
                    else { enter(r.pending); r.message = tr("Couvercle ouvert : reprise annulée.") }
                    return
                }
                r.countdownSawClosed = true
                r.countdownMs -= dt
                if (r.countdownMs <= 0) cook(r.pending)
            }
        }
        watch(run)
    }

    // journal du déroulement (watch() du simulateur)
    private var wKey: Run? = null
    private var wStep = -1
    private var wPhase = ""

    private fun watch(r: Run?) {
        if (r !== wKey) {
            val old = wKey
            if (old != null && wPhase != DONE && wPhase != STOPPED) driver.journal('I', "programme", "arrêté avant la fin : « ${old.r.title} » (étape ${wStep + 1})")
            wKey = r; wStep = -1; wPhase = ""
        }
        if (r == null) return
        if (r.step != wStep && r.phase != DONE) steps.getOrNull(r.step)?.let { driver.journal('I', "programme", "étape ${r.step + 1}/${steps.size} : " + it.text.take(140)) }
        if (r.phase != wPhase) {
            val what = when (r.phase) {
                ADD -> "arrêt : ajout d'ingrédients"; HAND -> "arrêt : geste à faire"; DONE -> "terminé : « ${r.r.title} »"
                PAUSED -> "en pause" + if (r.message.isNotEmpty()) " (${r.message})" else ""
                COUNTDOWN -> "reprise dans quelques secondes"; COOKING -> "le robot travaille"; STOPPED -> "arrêté : « ${r.r.title} »"
                else -> "phase « ${r.phase} »"
            }
            driver.journal(if (r.phase == PAUSED) 'A' else 'I', "programme", what)
        }
        wStep = r.step; wPhase = r.phase
    }

    private fun cookingTick(r: Run, dt: Long) {
        val m = steps[r.step].machine ?: return enter(r.step + 1, true)
        if (lidOpen) { motorOff(); r.phase = PAUSED; r.message = tr("Couvercle ouvert : pause."); return }
        if (m.program == StepProgram.TURBO) return turboTick(r, m)
        // Démarrage envoyé, aucune réponse (COOK-B16) : on n'attend pas pour toujours. L'arrêt part d'abord
        // (`motorOff`, programme encore à notre nom), pour qu'un démarrage accepté en retard soit coupé.
        if (r.jobLabel != null && !r.jobAccepted && now - r.jobSubmittedAt > START_TIMEOUT_MS) {
            motorOff()
            return interrupted(r, tr("le robot n'a pas répondu"))
        }
        if (r.jobLabel == null || !r.jobAccepted) return
        val s = snap
        val mine = s.jobLabel == r.jobLabel
        if (!mine) {
            // programme effacé ou remplacé depuis l'écran du robot
            if (r.jobSawActive) interrupted(r, tr("programme arrêté sur le robot"))
            else if (now - r.jobAcceptedAt > START_TIMEOUT_MS) interrupted(r, tr("le robot n'a pas démarré l'étape"))
            return
        }
        when (s.state) {
            JobState.STARTING, JobState.RUNNING, JobState.STOPPING -> {
                r.jobSawActive = true
                r.remaining = (r.jobMs - s.elapsedMs).coerceAtLeast(0)
            }
            JobState.PAUSED -> {
                // le contrôleur a suspendu l'étape (couvercle, sécurité) : on l'arrête et on attend « Reprendre »
                r.jobSawActive = true
                r.remaining = (r.jobMs - s.elapsedMs).coerceAtLeast(0)
                motorOff()
                r.phase = PAUSED
                r.message = if (s.lidOpen || s.pauseReason == "LID") tr("Couvercle ouvert : pause.") else tr("Interrompu par la sécurité du robot.")
                driver.journal('A', "sécurité", "cuisson : étape ${r.step + 1} suspendue par le contrôleur (${s.pauseReason.ifEmpty { "?" }})")
            }
            JobState.FINISHED -> if (r.jobSawActive || now - r.jobAcceptedAt > START_TIMEOUT_MS) {
                r.jobLabel = null
                r.remaining = 0
                if (s.endedByStop) stoppedAtTheEnd(r) else next(r)
            }
            JobState.ABORTED -> if (r.jobSawActive || now - r.jobAcceptedAt > START_TIMEOUT_MS) {
                interrupted(r, s.faultMessage.ifEmpty { s.endReason.ifEmpty { tr("arrêté") } })
            }
            null -> Unit
        }
    }

    /** Étape machine finie : la suivante si elle s'enchaîne, sinon l'arrêt suivant. */
    private fun next(r: Run) {
        val n = steps.getOrNull(r.step + 1)
        if (n != null && n.stop == Stop.AUTO) cook(r.step + 1) else enter(r.step + 1, true)
    }

    /**
     * Étape finie, mais par un Stop pendant l'arrêt final (relecture du 29/12) : elle compte comme faite,
     * et la suivante, si elle fait tourner le moteur, attend Reprendre — un Stop n'est jamais suivi d'un
     * démarrage automatique, ni enchaîné ni après un décompte.
     */
    private fun stoppedAtTheEnd(r: Run) {
        val n = steps.getOrNull(r.step + 1)
        driver.journal('I', "cuisson", "cuisson « ${r.r.title} » : étape ${r.step + 1} arrêtée à sa fin, rien n'enchaîne")
        if (n?.machine != null && n.stop != Stop.END && n.stop != Stop.ADD && n.stop != Stop.HAND)
            hold(r, r.step + 1, tr("Arrêté : touche Reprendre pour lancer l'étape suivante."))
        else enter(r.step + 1)
    }

    private fun interrupted(r: Run, why: String) {
        r.jobLabel = null
        motorOff()
        r.phase = PAUSED
        r.message = tr("Étape interrompue : %s.", why)
        driver.journal('A', "sécurité", "cuisson « ${r.r.title} » : étape ${r.step + 1} interrompue : $why")
    }

    private fun done(i: Int) {
        val r = run!!
        motorOff()
        r.phase = DONE
        r.finish = steps.drop(i).filter { it.stop == Stop.END }.map { it.text }
        driver.beep("alert")
    }

    /**
     * Ingrédient versé ? La base envoie 0 g tant que le programme tourne, puis le vrai poids une fois arrêtée (relevé le
     * 24/11) : le poids de départ suit donc la balance quelques secondes, sinon tout le bol passerait pour l'ingrédient.
     * On compare toujours couvercle fermé à couvercle fermé, ouvert à ouvert.
     */
    private fun weighed(a: Add, s: Snapshot, steady: Boolean, sawOpen: Boolean): Boolean {
        // La série de poids vient de changer d'échelle : une référence de bol vide a été relevée, ou
        // perdue par doute (cf. MachineController.observeTare). Tous les repères de cet ajout datent de
        // l'autre échelle. On les reprend depuis la lecture du moment plutôt que de laisser le poids du
        // bol passer pour l'ingrédient versé — l'étape s'achèverait sans que rien ait été ajouté — ou,
        // dans l'autre sens, bloquer l'étape pour toujours.
        if (a.weightKnown != s.weightKnown) {
            a.weightKnown = s.weightKnown
            a.closed = null
            a.open = null
            a.gotOpen = 0
            a.openedAt = 0L
            a.rebase = true
            a.enteredAt = now
            a.startWeight = s.trendWeightG
            // Les repères repartent de zéro : la progression publiée aussi, sinon elle garderait la valeur
            // calculée dans l'autre échelle.
            a.got = 0
            return false
        }
        val w = if (s.lidOpen && lid.lidOn) s.trendWeightG - (lid.lidWeight ?: 0) else s.trendWeightG
        if (!s.lidOpen) {
            a.openedAt = 0L
            if ((!sawOpen || a.rebase) && steady && (a.closed == null || now - a.enteredAt < SETTLE_MS)) {
                a.closed = s.trendWeightG
                a.rebase = false
            }
        } else {
            if (a.openedAt == 0L) a.openedAt = now
            if (steady && a.open == null && now - a.openedAt >= STEADY_MS && bowlHere(s)) {
                a.open = w
                a.rebase = false
            }
            val o = a.open
            if (o != null && steady) a.gotOpen = w - o
        }
        val c = a.closed
        // ce qui est versé, sans le poids du couvercle : ouvert on compare à ouvert, fermé à fermé ; si on ne l'a jamais vu fermé, on garde la mesure ouverte
        val got = if (s.lidOpen) a.open?.let { w - it } ?: 0 else if (c != null && steady) maxOf(a.gotOpen, s.trendWeightG - c) else a.gotOpen
        a.startWeight = s.trendWeightG - got
        a.got = maxOf(0, got)
        val need = a.grams * 0.95
        if (!steady) return false
        // fermé, et déjà pesé fermé avant : c'est la mesure sûre ; la mesure ouverte ne suffit plus (couvercle posé trop tôt)
        if (!s.lidOpen && c != null) return s.trendWeightG - c >= need || (a.gotOpen >= need && s.trendWeightG - c >= a.grams * 0.5 - 25)
        return a.gotOpen >= need
    }

    private fun bowlHere(s: Snapshot) = !s.hasSample || s.bowlDetected

    private fun enter(i: Int, chainedFromCook: Boolean = false) {
        val r = run!!
        r.step = i
        r.message = ""
        r.remaining = 0
        val s = steps.getOrNull(i)
        if (s == null || s.stop == Stop.END) return done(i)
        if (s.stop == Stop.ADD || s.stop == Stop.HAND) {
            motorOff()
            r.phase = s.stop
            r.add = s.weigh?.let {
                Add(it.label, it.grams, snap.trendWeightG).apply {
                    enteredAt = now
                    weightKnown = snap.weightKnown
                    // rien n'a tourné récemment : le poids affiché est déjà le bon
                    if (!lidOpen && now - steadySince >= STEADY_MS && now - lastCookAt > SETTLE_MS) closed = snap.trendWeightG
                }
            }
            r.sawOpen = lidOpen; r.lidCycled = false; r.held = false
            driver.beep("alert")
            return
        }
        // étape enchaînée
        if (chainedFromCook) return cook(i)
        countdown(i)
    }

    /** Étape [i] retenue : rien ne part avant Reprendre, qui la lance depuis son début (COOK-M1). */
    private fun hold(r: Run, i: Int, why: String) {
        motorOff()
        r.step = i
        r.remaining = 0
        r.hotPause = false
        r.phase = PAUSED
        r.message = why
    }

    private fun countdown(i: Int) {
        val r = run!!
        motorOff()
        r.phase = COUNTDOWN; r.pending = i; r.countdownMs = COUNTDOWN_MS; r.countdownSawClosed = !lidOpen
        driver.beep("short")
    }

    private fun cook(i: Int, keepRemaining: Boolean = false) {
        val r = run!!
        val s = steps[i]
        r.step = i
        val m = s.machine ?: return enter(i + 1, true)
        // Durée de CETTE étape, fixée avant les contrôles qui peuvent mettre en pause : « Reprendre »
        // garde ce reste ; un reste hérité d'une autre étape (minuteur arrêté tôt…) n'est jamais repris.
        // Turbo : N coups de 1 s séparés de 1 s (Safety.kt : 3 s max par appui), jamais N secondes d'affilée
        val full = if (m.program == StepProgram.TURBO) pulses(m) * 2000L - 1000 else m.seconds * 1000L
        if (!keepRemaining || r.stepMs != full || r.remaining !in 1..full) {
            r.stepMs = full
            r.remaining = full
            r.pulsesLeft = pulses(m)
            r.turboOffAt = NEVER
        }
        if (lidOpen) { r.phase = PAUSED; r.message = tr("Couvercle ouvert : ferme-le pour continuer."); motorOff(); return }
        if (!bowl) { r.phase = PAUSED; r.message = tr("Bol absent."); motorOff(); return }
        // Safety.kt juge sur la température RÉELLE du contenu (bol déjà chaud avant la recette, par ex.)
        val hotNow = tempC >= Limits.HOT_C
        if (m.program == StepProgram.TURBO && hotNow) {
            r.phase = PAUSED; motorOff()
            // Même règle que SafetyPolicy (COOK-N2) : sur une base qui écrête sa publication à la consigne,
            // le chiffre est un minorant, et la carte le garde jusqu'au retrait du bol — attendre n'y fait
            // rien. Le message dit quoi faire, sans quoi Reprendre rejouait le même refus en boucle.
            r.message = if (snap.tempReliable)
                tr("Turbo refusé : contenu à %d °C (60 °C maximum). Attends qu'il refroidisse, puis touche Reprendre.", tempC)
            else tr("Turbo refusé : contenu à au moins %d °C (60 °C maximum). Vide le bol ou attends qu'il refroidisse, puis touche Reprendre.", tempC)
            return
        }
        if ((s.hot || (hotNow && m.program != StepProgram.TURBO && m.tempC == 0 && (m.program == StepProgram.KNEAD || m.speed >= 4))) && !consentFor(r, i)) {
            r.phase = PAUSED; r.hotPause = true; motorOff()
            r.message = if (m.program == StepProgram.TURBO) TURBO_HOT_MESSAGE else HOT_MESSAGE
            return
        }
        r.phase = COOKING; r.message = ""
        if (m.program == StepProgram.TURBO) return turboTick(r, m)
        if (r.remaining < Limits.MIN_MS) { r.remaining = 0; return next(r) }   // reste < 1 s : étape finie
        val label = tr("%s · étape %d", r.r.title.take(60), i + 1)
        val base = m.toJob(label, consentFor(r, i), codec()) ?: return
        // reprise : seulement le temps restant
        val spec = if (r.remaining == base.totalMs) base
        else base.copy(totalMs = r.remaining, phases = if (base.cyclic) base.phases else base.phases.map { it.copy(durationMs = r.remaining) })
        submit(r, spec)
    }

    private fun pulses(m: StepMachine) = (if (m.seconds > 0) m.seconds else m.pulses).coerceIn(1, 10)

    private fun submit(r: Run, spec: JobSpec) {
        val g = ++gen
        r.jobLabel = spec.label; r.jobAccepted = false; r.jobSawActive = false; r.jobMs = spec.totalMs; r.jobSubmittedAt = now
        driver.start(spec) { v -> onStart(g, v) }
    }

    private fun onStart(g: Int, v: Verdict) = synchronized(lock) {
        val r = run
        // réponse périmée : l'arrêt envoyé entre-temps passe après ce démarrage (messages traités dans l'ordre)
        if (r == null || g != gen || r.phase != COOKING) return
        if (v.ok) { r.jobAccepted = true; r.jobAcceptedAt = now; return }
        r.jobLabel = null
        refused(r, v)
    }

    /**
     * Turbo : [Run.pulsesLeft] coups de 1 s, au moins 1 s entre deux. Chaque coup est un appui soumis au contrôleur
     * (Turbo à froid seulement, moteur arrêté, 3 s max) : s'il refuse parce que le moteur ralentit encore, on attend.
     */
    private fun turboTick(r: Run, m: StepMachine) {
        if (r.turboOn && now - r.turboOnAt >= TURBO_PULSE_MS) {
            driver.turboUp()
            r.turboOn = false
            r.pulsesLeft--
            r.turboOffAt = now
        }
        r.remaining = maxOf(0L, r.pulsesLeft * 2000L - 1000 - (if (r.turboOn) now - r.turboOnAt else 0L))
        if (r.pulsesLeft <= 0 && !r.turboOn && !r.turboPending) { motorOff(); r.remaining = 0; return next(r) }
        if (!r.turboOn && !r.turboPending && now - r.turboOffAt >= TURBO_PULSE_MS && now >= r.turboRetryAt) {
            if (r.turboOffAt != NEVER && now - r.turboOffAt > START_TIMEOUT_MS) return interrupted(r, tr("le moteur ne s'arrête pas entre deux coups de Turbo"))
            if (snap.motorOn || snap.rpm > 0) return   // le contrôleur refuserait (« moving ») : on attend l'arrêt
            r.turboPending = true
            val g = gen
            driver.turboDown(m.accessory, consentFor(r, r.step)) { v -> onTurbo(g, v) }
        }
    }

    private fun onTurbo(g: Int, v: Verdict) = synchronized(lock) {
        val r = run
        if (r == null || g != gen || r.phase != COOKING) return
        r.turboPending = false
        when {
            v.ok -> { r.turboOn = true; r.turboOnAt = now }
            // moteur pas encore arrêté depuis le coup précédent : on réessaie un peu plus tard
            v.violations.all { it.code == "moving" } -> r.turboRetryAt = now + 200
            else -> refused(r, v)
        }
    }

    private fun refused(r: Run, v: Verdict) {
        motorOff()
        r.phase = PAUSED
        if (v.has(SafetyPolicy.HOT_BLEND)) {
            r.hotPause = true
            // Le geste de **cette** étape-ci : c'est lui que la reprise va autoriser.
            r.message = if (r.r.steps.getOrNull(r.step)?.machine?.program == StepProgram.TURBO) TURBO_HOT_MESSAGE else HOT_MESSAGE
        }
        else r.message = tr("Refusé par la sécurité du robot : %s.", v.violations.joinToString(" ; ") { it.message })
        driver.journal('A', "sécurité", "cuisson « ${r.r.title} » : étape ${r.step + 1} refusée : " +
            v.violations.joinToString(" ; ") { it.code + " — " + it.message })
    }

    /** Coupe ce que le moteur de cuisson a lancé (et seulement ça : un programme de l'écran du robot n'est pas touché). */
    private fun motorOff() {
        val r = run ?: return
        gen++
        if (r.jobLabel != null) { driver.stop(); r.jobLabel = null }
        r.jobAccepted = false
        if (r.turboOn || r.turboPending) { driver.turboUp(); r.turboOn = false; r.turboPending = false }
    }

    private fun resolve() {
        val r = run!!
        val i = r.step
        val s = steps[i]
        r.add = null
        if (s.machine != null) countdown(i)
        else {
            val n = steps.getOrNull(i + 1)
            if (n?.machine != null && n.stop == Stop.AUTO) countdown(i + 1) else enter(i + 1)
        }
    }

    // ------------------------------------------------------------------ vue (même forme que view() du simulateur)

    fun view(): Map<String, Any?>? = synchronized(lock) {
        val r = run ?: return null
        val all = r.r.steps
        val i = if (r.phase == COUNTDOWN) r.pending else r.step
        val s = all.getOrNull(i)
        val hasOrig = r.r.origTitle.isNotBlank() || all.any { it.origText.isNotBlank() }
        var nextStop: Map<String, Any?>? = null
        if (r.phase == COOKING) {
            var inMs = maxOf(0L, r.remaining)
            for (k in r.step + 1 until all.size) {
                val x = all[k]
                if (x.stop == Stop.AUTO) { inMs += (x.machine?.seconds ?: 0) * 1000L; continue }
                val ns = linkedMapOf<String, Any?>("text" to if (x.stop == Stop.END) tr("Fin de la recette") else x.text, "inMs" to inMs)
                if (hasOrig) ns["origText"] = if (x.stop == Stop.END) tr("Fin de la recette") else x.origText.ifBlank { x.text }
                nextStop = ns
                break
            }
        }
        var chained = 1
        while (all.getOrNull(r.step + chained)?.stop == Stop.AUTO) chained++
        val a = r.add
        val out = linkedMapOf<String, Any?>(
            "recipeId" to r.r.id, "startedAt" to r.startedAt, "title" to r.r.title, "step" to i, "steps" to all.size, "phase" to r.phase,
            "text" to (s?.text ?: ""), "setting" to s?.machine?.let { settingMap(it) },
            "remainingMs" to maxOf(0L, r.remaining), "stepMs" to r.stepMs,
            "countdown" to ceil(r.countdownMs / 1000.0).toLong().coerceAtLeast(0),
            // `got` est la seule progression publiée : `startWeight` reste là pour les clients déjà
            // installés, mais il est compté dans l'échelle de `Snapshot.trendWeightG` et ne se soustrait
            // donc pas d'un `weightG` (cf. [Add.got]).
            "add" to a?.let { linkedMapOf("label" to it.label, "grams" to it.grams, "startWeight" to it.startWeight, "got" to it.got) },
            "lidCycled" to r.lidCycled, "next" to (all.getOrNull(i + 1)?.text ?: ""), "nextStop" to nextStop, "chained" to chained,
            "finish" to r.finish, "timerMinutes" to (s?.timerMinutes ?: 0), "message" to r.message, "from" to r.from, "scale" to r.scale,
        )
        if (hasOrig) {
            out["origTitle"] = r.r.origTitle.ifBlank { r.r.title }
            out["origText"] = s?.origText?.ifBlank { s.text } ?: ""
            if (a != null) out["origAddLabel"] = s?.origWeighLabel?.ifBlank { a.label } ?: a.label
            out["origNext"] = all.getOrNull(i + 1)?.let { it.origText.ifBlank { it.text } } ?: ""
            out["origFinish"] = if (r.phase == DONE) all.drop(i).filter { it.stop == Stop.END }.map { it.origText.ifBlank { it.text } } else emptyList<String>()
        }
        out
    }

    companion object {
        /** Refus d'une recette dont des réglages importés (Step.needsReview) ne sont pas encore vérifiés (ReviewBook). */
        const val REVIEW_REFUSAL = "Vérifie les réglages importés de cette recette avant de la lancer."
        const val COOKING = "cooking"
        const val ADD = "add"
        const val HAND = "hand"
        const val COUNTDOWN = "countdown"
        /** Poids stable : écart toléré et durée. */
        const val STEADY_G = 5
        const val STEADY_MS = 1_200L
        const val SETTLE_MS = 8_000L
        const val PAUSED = "paused"
        const val DONE = "done"
        const val STOPPED = "stopped"
        const val TIMER = "timer"

        /**
         * Une recette dans cette phase occupe-t-elle encore le robot (synchro de nuit reportée) ? Terminée
         * ou **arrêtée** et restée à l'écran jusqu'à « Terminer » : non (relecture du 29/12) — sinon une
         * recette arrêtée et laissée ouverte reportait la synchro de 30 min en 30 min, chaque nuit.
         */
        fun occupies(phase: String): Boolean = phase.isNotEmpty() && phase != DONE && phase != STOPPED
        const val COUNTDOWN_MS = 5_000L
        const val TURBO_PULSE_MS = 1_000L
        private const val NEVER = Long.MIN_VALUE / 4
        /** Sans signe du programme accepté au bout de ce délai : l'étape est considérée interrompue. */
        const val START_TIMEOUT_MS = 10_000L
        /**
         * Les deux messages de pause, et les trois demandes d'accord au lancement, **nomment le geste qu'on
         * va autoriser**. Depuis que le Turbo sur contenu présumé chaud est confirmable (28/12), un accord
         * demandé au nom du « mixage chaud » aurait porté sur autre chose que ce qui allait se produire :
         * un accord qui désigne le mauvais geste ne vaut rien.
         */
        val HOT_MESSAGE: String get() = tr("Contenu chaud : appuie sur Reprendre pour autoriser le mixage (bouchon en place).")
        val TURBO_HOT_MESSAGE: String get() = tr("Contenu peut-être chaud : appuie sur Reprendre pour autoriser le Turbo (bouchon en place).")
        val blendConsentPrompt: String get() = tr("Autorise le mixage chaud pour lancer cette recette.")
        val turboConsentPrompt: String get() = tr("Autorise le Turbo sur un bol peut-être chaud pour lancer cette recette.")
        val bothConsentPrompt: String get() = tr("Autorise le mixage chaud et le Turbo sur un bol peut-être chaud pour lancer cette recette.")

        /** La demande d'accord qui correspond aux gestes que cette recette contient réellement. */
        fun consentPrompt(plan: CookPlan): String {
            val turbo = plan.steps.any { it.machine?.program == StepProgram.TURBO }
            val other = plan.steps.any { it.machine != null && it.machine.program != StepProgram.TURBO }
            return if (turbo && other) bothConsentPrompt else if (turbo) turboConsentPrompt else blendConsentPrompt
        }

        fun settingMap(m: StepMachine): Map<String, Any?> = linkedMapOf(
            "program" to m.program.key, "seconds" to m.seconds, "speed" to m.speed, "tempC" to m.tempC,
            "reverse" to m.reverse, "accessory" to m.accessory.name.lowercase(), "pulses" to m.pulses,
        )
    }
}
