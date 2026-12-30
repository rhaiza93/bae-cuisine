package app.toque.core.cook

import app.toque.core.Bench
import app.toque.core.SmartBench
import app.toque.core.machine.Accessory
import app.toque.core.machine.ControllerConfig
import app.toque.core.machine.JobSpec
import app.toque.core.machine.JobState
import app.toque.core.machine.LinkState
import app.toque.core.machine.Snapshot
import app.toque.core.machine.Verdict
import app.toque.core.recipes.Ingredient
import app.toque.core.recipes.IngredientGroup
import app.toque.core.recipes.Recipe
import app.toque.core.recipes.RecipeTranslator
import app.toque.core.recipes.ReviewBook
import app.toque.core.recipes.Step
import app.toque.core.recipes.StepMachine
import app.toque.core.recipes.StepProgram
import app.toque.core.recipes.Weigh
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Moteur de cuisson branché sur le VRAI MachineController (Safety.kt) et la base simulée, cadencés à 100 ms. */
class EngineBench(config: ControllerConfig = ControllerConfig()) {
    val b = Bench(config).ready()
    val log = ArrayList<String>()
    val specs = ArrayList<JobSpec>()
    val verdicts = ArrayList<Verdict>()
    var presses = 0
    /** L'accord « bol peut-être chaud » reçu à chaque coup de Turbo : il doit traverser tout le chemin. */
    val turboConsents = ArrayList<Boolean>()
    val driver = object : CookDriver {
        override fun start(spec: JobSpec, done: (Verdict) -> Unit) {
            specs += spec
            val v = b.c.startJob(spec)
            verdicts += v
            done(v)
        }
        override fun stop() { b.c.stop() }
        override fun turboDown(accessory: Accessory, confirmedHot: Boolean, done: (Verdict) -> Unit) {
            turboConsents += confirmedHot
            val v = b.c.turboPress(accessory, confirmedHot)
            if (v.ok) presses++
            verdicts += v
            done(v)
        }
        override fun turboUp() = b.c.turboRelease()
        override fun journal(level: Char, tag: String, msg: String) { log += "$level [$tag] $msg" }
    }
    val e = CookEngine(driver, wall = { 42L }, reviews = ReviewBook(null) { log += "I [vérification] $it" }, requireReview = true)
    val phases = ArrayList<String>()

    init { tick() }

    /**
     * Fait passer l'état pour celui d'une base qui pèse brut sans référence de bol vide (le Smart avant
     * calibration) : poids net figé à 0 et annoncé inconnu, lecture brute = bol + contenu.
     */
    var asUnreferencedSmart = false

    /** Balance qui pèse brut (bol 2150 g), avec une référence de bol vide que [referenceKnown] peut retirer. */
    var asGrossScale = false
    var referenceKnown = true

    fun tick() {
        val raw = b.snap
        val s = when {
            asUnreferencedSmart -> raw.copy(weightG = 0, weightKnown = false, rawScaleG = raw.weightG + 2_150)
            asGrossScale -> raw.copy(
                weightG = if (referenceKnown) raw.weightG else 0,
                weightKnown = referenceKnown,
                rawScaleG = raw.weightG + 2_150,
            )
            else -> raw
        }
        e.tick(b.clock.now, s)
        val p = e.phase
        // WebControl.phase() lit e.phase sans construire toute la vue (UI-M3) : les deux doivent concorder
        assertEquals(e.view()?.get("phase") ?: "", p)
        if (phases.lastOrNull() != p) phases += p
    }

    fun run(ms: Long) { repeat((ms / 100).toInt()) { b.step(100); tick() } }

    /** Avance jusqu'à [cond] (au plus [maxMs]) ; vrai si atteint. */
    fun until(maxMs: Long = 120_000, cond: () -> Boolean): Boolean {
        var t = 0L
        while (t < maxMs) { if (cond()) return true; b.step(100); tick(); t += 100 }
        return cond()
    }

    fun view() = e.view()!!
    fun lid(open: Boolean) { b.board.lidOpen = open; run(300) }
    fun pour(g: Int) { b.board.contentWeightG += g; run(2_000) }
}

/**
 * Le même moteur de cuisson branché sur le **contrôleur du Smart** (`SmartBench`) : la base ne mesure rien,
 * la présomption « contenu chaud » est armée d'emblée. C'est là que les accords se jouent.
 */
class SmartEngineBench {
    val b = SmartBench()
    val specs = ArrayList<JobSpec>()
    val turboConsents = ArrayList<Boolean>()
    var presses = 0
    val driver = object : CookDriver {
        override fun start(spec: JobSpec, done: (Verdict) -> Unit) { specs += spec; done(b.c.startJob(spec)) }
        override fun stop() { b.c.stop() }
        override fun turboDown(accessory: Accessory, confirmedHot: Boolean, done: (Verdict) -> Unit) {
            turboConsents += confirmedHot
            val v = b.c.turboPress(accessory, confirmedHot)
            if (v.ok) presses++
            done(v)
        }
        override fun turboUp() = b.c.turboRelease()
    }
    val e = CookEngine(driver, wall = { 42L }, codec = { app.toque.core.protocol.SmartCodec() })

    init { b.step(600); tick() }

    fun tick() = e.tick(b.clock.now, b.c.snapshot())
    fun run(ms: Long) { repeat((ms / 100).toInt()) { b.step(100); tick() } }
    fun until(maxMs: Long = 120_000, cond: () -> Boolean): Boolean {
        var t = 0L
        while (t < maxMs) { if (cond()) return true; b.step(100); tick(); t += 100 }
        return cond()
    }
    fun view() = e.view()!!
}

class CookEngineTest {
    private fun manual(sec: Int, speed: Int, tempC: Int = 0) = StepMachine(StepProgram.MANUAL, seconds = sec, speed = speed, tempC = tempC)

    private val pancake = Recipe(
        id = "pate", title = "Pâte à crêpes",
        ingredients = listOf(IngredientGroup("", listOf(Ingredient("200", "g", "farine"), Ingredient("100", "ml", "lait")))),
        steps = listOf(
            Step("Mettre 200 g de farine dans le bol.", weigh = Weigh("farine", 200)),
            Step("Mixer.", manual(10, 4)),
            Step("Ajouter 100 ml de lait.", manual(5, 2), Weigh("lait", 100)),
            Step("Mélanger.", manual(3, 3)),
            Step("Servir."),
        ),
    )

    @Test fun planMatchesTheSimulatorAnalysis() {
        val p = StepAnalysis.plan(pancake)
        assertEquals(listOf("add", "auto", "add", "auto", "end"), p.steps.map { it.stop })
        assertFalse(p.hotBlend)
        assertEquals(1, p.stops)
    }

    /** Réglage importé non vérifié (needsReview) : rien ne part sans accord explicite, même en reprise. */
    @Test fun unreviewedImportedSettingsNeedAnExplicitConfirmation() {
        val imported = pancake.copy(steps = pancake.steps.map { if (it.machine != null) it.copy(needsReview = true) else it })
        val plan = StepAnalysis.plan(imported)
        assertEquals(3, plan.toReview)
        assertEquals(listOf(false, true, true, true, false), plan.steps.map { it.needsReview })
        assertEquals(0, StepAnalysis.plan(pancake).toReview)
        val x = EngineBench()
        assertEquals(CookEngine.REVIEW_REFUSAL, x.e.start(plan, hotBlendOk = false, from = "téléphone"))
        assertEquals(CookEngine.REVIEW_REFUSAL, x.e.start(plan, hotBlendOk = false, at = 2, remainingMs = 2_000))
        assertNull(x.e.view())
        x.run(1_000)
        assertTrue(x.specs.isEmpty())
        assertNull(x.e.start(plan, hotBlendOk = false, from = "téléphone", reviewed = plan.toCheck(x.e.reviews.state).map { it.print }))
        assertEquals("add", x.e.phase)
        assertTrue(x.log.toString(), x.log.any { "réglages importés vérifiés" in it })
    }

    /**
     * Robot dont les réglages importés sont déjà les siens (Monsieur Cuisine Connect : les recettes Lidl sont
     * écrites pour lui) : la vérification n'est pas demandée, et rien n'est enregistré comme vérifié.
     */
    @Test fun importedSettingsAreNotCheckedWhenTheRobotDoesNotAskForThem() {
        val imported = pancake.copy(steps = pancake.steps.map { if (it.machine != null) it.copy(needsReview = true) else it })
        val plan = StepAnalysis.plan(imported)
        val x = EngineBench()
        // éteint par défaut : un robot qui ne configure rien ne demande rien
        assertFalse(CookEngine(x.driver).requireReview)
        x.e.requireReview = false
        assertNull(x.e.start(plan, hotBlendOk = false, from = "téléphone"))
        assertEquals("add", x.e.phase)
        assertTrue(x.e.reviews.state.byRecipe.isEmpty())
        assertTrue(x.log.toString(), x.log.none { "réglages importés vérifiés" in it })
    }

    private val lidlCrepes = pancake.copy(id = "mc-crepes", steps = pancake.steps.map { if (it.machine != null) it.copy(needsReview = true) else it })

    private fun EngineBench.stopAndClear() { assertNull(e.control("stop")); assertNull(e.control("clear")) }

    /** « Vérifié » est retenu par recette : une fois la liste confirmée, le lancement suivant part sans fenêtre. */
    @Test fun onceConfirmedTheRecipeStartsWithoutAskingAgain() {
        val x = EngineBench()
        val plan = StepAnalysis.plan(lidlCrepes)
        val shown = plan.toCheck(x.e.reviews.state)
        assertEquals(listOf(1, 2, 3), shown.map { it.index })
        assertNull(x.e.start(plan, hotBlendOk = false, from = "téléphone", reviewed = shown.map { it.print }))
        assertTrue(x.log.toString(), x.log.any { "réglages vérifiés" in it && "3 réglages" in it && "téléphone" in it })
        x.stopAndClear()
        assertTrue(plan.toCheck(x.e.reviews.state).isEmpty())
        assertNull(x.e.start(StepAnalysis.plan(lidlCrepes), hotBlendOk = false, from = "robot"))
        assertEquals("add", x.e.phase)
    }

    /** La synchro ou une modification change un réglage : lui seul redevient à vérifier. */
    @Test fun aChangedSettingIsAskedAgain() {
        val x = EngineBench()
        val plan = StepAnalysis.plan(lidlCrepes)
        assertNull(x.e.start(plan, hotBlendOk = false, reviewed = plan.toCheck(x.e.reviews.state).map { it.print }))
        x.stopAndClear()
        val synced = lidlCrepes.copy(steps = lidlCrepes.steps.mapIndexed { i, s -> if (i == 3) s.copy(machine = manual(6, 3)) else s })
        val p2 = StepAnalysis.plan(synced)
        assertEquals(CookEngine.REVIEW_REFUSAL, x.e.start(p2, hotBlendOk = false))
        assertEquals(listOf(3), p2.toCheck(x.e.reviews.state).map { it.index })
        assertNull(x.e.view())
    }

    /** Le serveur décide sur sa propre liste : un accord qui ne couvre pas tous les réglages à vérifier ne vaut rien. */
    @Test fun aPartialConfirmationIsRefusedAndRecordsNothing() {
        val x = EngineBench()
        val plan = StepAnalysis.plan(lidlCrepes)
        val shown = plan.toCheck(x.e.reviews.state).map { it.print }
        assertEquals(CookEngine.REVIEW_REFUSAL, x.e.start(plan, hotBlendOk = false, reviewed = shown.drop(1) + "manuel/1/1/0/0/blade/0"))
        assertEquals(CookEngine.REVIEW_REFUSAL, x.e.start(plan, hotBlendOk = false, reviewed = emptyList()))
        assertEquals(3, plan.toCheck(x.e.reviews.state).size)
        assertNull(x.e.view())
        // un réglage déjà vérifié n'a plus besoin d'être renvoyé ; une empreinte en trop n'est pas enregistrée
        x.e.reviews.record(plan.id, plan.title, shown.take(1), "robot")
        assertNull(x.e.start(plan, hotBlendOk = false, reviewed = shown.drop(1) + "manuel/1/1/0/0/blade/0"))
        assertEquals(setOf(*shown.toTypedArray()), x.e.reviews.state.byRecipe.getValue(plan.id))
    }

    /** Reprise d'une recette mise de côté : même règle (vérifiée : sans fenêtre ; sinon refusée). */
    @Test fun resumingFollowsTheSameRule() {
        val x = EngineBench()
        val plan = StepAnalysis.plan(lidlCrepes)
        assertEquals(CookEngine.REVIEW_REFUSAL, x.e.start(plan, hotBlendOk = false, at = 2, remainingMs = 2_000))
        assertNull(x.e.start(plan, hotBlendOk = false, at = 2, remainingMs = 2_000, reviewed = plan.toCheck(x.e.reviews.state).map { it.print }))
        assertEquals("paused", x.e.phase)
        x.stopAndClear()
        assertNull(x.e.start(plan, hotBlendOk = false, at = 2, remainingMs = 2_000))
        assertEquals("paused", x.e.phase)
    }

    /** Le mode manuel n'est jamais concerné (une étape sans marque). */
    @Test fun manualModeIsUntouched() {
        val x = EngineBench()
        val plan = CookPlan("manuel", "Mode manuel · réglage libre", listOf(CookStep("Réglage manuel", manual(5, 2), null, Stop.AUTO, false, 0)), false, 0)
        assertNull(x.e.start(plan, hotBlendOk = false, from = "téléphone"))
        assertTrue(x.e.reviews.state.byRecipe.isEmpty())
    }

    /** Relevé sur le robot : fermer le couvercle fait monter la balance à 4920 g pendant une seconde. */
    @Test fun pressingOnTheRobotIsNotAnIngredient() {
        val x = EngineBench()
        assertNull(x.e.start(StepAnalysis.plan(pancake), hotBlendOk = false, from = "téléphone"))
        x.run(2_000)
        x.lid(true)
        x.run(1_000)
        x.b.board.lidOpen = false
        for (w in listOf(845, 4070, 4920, 4920, 3150, 1990, 850, 525)) { x.b.board.contentWeightG = w; x.run(200) }
        x.b.board.contentWeightG = 0
        x.run(5_000)
        assertEquals("add", x.e.phase)
        x.lid(true); x.pour(200); x.lid(false)
        assertEquals("countdown", x.e.phase)
    }

    /**
     * Smart sans référence de bol vide : `Snapshot.weightG` vaut 0 et n'est pas annoncé, mais le suivi
     * des ajouts travaille sur des écarts (`Snapshot.trendWeightG`) et l'étape « 200 g de farine »
     * s'achève quand même. Un poids net figé à 0 tuerait ce suivi.
     */
    @Test fun aWeighedStepStillAdvancesOnAnUnreferencedGrossScale() {
        val x = EngineBench()
        x.asUnreferencedSmart = true
        assertNull(x.e.start(StepAnalysis.plan(pancake), hotBlendOk = false, from = "téléphone"))
        x.run(2_000)
        assertEquals("add", x.e.phase)
        x.lid(true); x.pour(200); x.lid(false)
        assertEquals("countdown", x.e.phase)
    }

    /**
     * **Ce que la barre de progression affiche**, sur le même Smart sans référence : la vue publie `got`,
     * la différence que le moteur a calculée dans l'échelle de ses propres repères. La page téléphone la
     * refaisait sur `weightG - startWeight` — `weightG` vaut 0 ici et `startWeight` est compté en brut,
     * donc la soustraction rendait toujours ≤ 0 et la barre restait clouée à « 0 / 200 g » pendant que
     * l'ingrédient se versait.
     */
    @Test fun theWeighedAdditionPublishesItsProgressOnAnUnreferencedGrossScale() {
        val x = EngineBench()
        x.asUnreferencedSmart = true
        assertNull(x.e.start(StepAnalysis.plan(pancake), hotBlendOk = false, from = "téléphone"))
        x.run(2_000)
        assertEquals("add", x.e.phase)
        fun add() = x.view()["add"] as Map<*, *>
        assertEquals(0, add()["got"])
        x.lid(true)
        x.run(3_000)                       // le repère « couvercle ouvert » se prend sur un poids établi
        x.b.board.contentWeightG = 120
        x.run(3_000)
        // à quelques grammes près : la base simulée bruite sa lecture comme la vraie
        assertTrue("la moitié versée se voit : " + add()["got"], (add()["got"] as Int) in 110..130)
        // et la soustraction que faisait la page ne voit toujours rien : c'est bien `got` qui porte le sens
        assertEquals(0, Math.max(0, x.b.snap.weightG - (add()["startWeight"] as Int)))
        // encore sous le seuil d'achèvement (0,95 × 200 g) : l'étape dure, et la progression suit
        x.b.board.contentWeightG = 170
        x.run(3_000)
        assertEquals("add", x.e.phase)
        assertTrue("presque versé : " + add()["got"], (add()["got"] as Int) in 160..180)
    }

    /**
     * La progression publiée repart de zéro **dans le tour même** où l'échelle des poids change.
     *
     * `weighed` y reprend ses repères et rend la main aussitôt, sans repasser par son calcul : sans
     * `a.got = 0` dans cette branche, la page afficherait, en face de « / 200 g », un écart calculé dans
     * l'autre échelle — un chiffre faux à côté d'un objectif, la classe de défaut même que cette tâche
     * corrige. Au tour suivant le calcul normal reprend et recouvre la valeur, d'où l'unique `tick()`.
     */
    @Test fun theProgressRestartsAtZeroTheVeryTickTheScaleChanges() {
        val x = EngineBench()
        x.asGrossScale = true
        assertNull(x.e.start(StepAnalysis.plan(pancake), hotBlendOk = false, from = "téléphone"))
        x.run(2_000)
        assertEquals("add", x.e.phase)
        fun got() = (x.view()["add"] as Map<*, *>)["got"] as Int
        x.lid(true)
        x.run(3_000)                       // le repère « couvercle ouvert » se prend sur un poids établi
        x.b.board.contentWeightG = 120
        x.run(3_000)
        assertTrue("l'ajout a bien progressé avant le changement d'échelle : " + got(), got() > 50)
        // « Zéro » ambigu : la référence tombe, la série passe du net au brut
        x.referenceKnown = false
        x.tick()
        assertEquals(0, got())
    }

    /**
     * Référence de bol vide **perdue en pleine étape d'ajout** (« Zéro » juste avant de verser, et la base
     * répond quelque chose d'ambigu) : la série passe du net au brut et saute du poids du bol. Les repères
     * de l'ajout sont repris, et l'étape ne s'achève **pas** toute seule : sans cela la recette passerait
     * l'ingrédient sans qu'il ait été versé, et rien ne le dirait.
     */
    @Test fun losingTheReferenceDuringAnAddDoesNotCompleteIt() {
        val x = EngineBench()
        assertNull(x.e.start(StepAnalysis.plan(pancake), hotBlendOk = false, from = "téléphone"))
        x.run(2_000)
        assertEquals("add", x.e.phase)
        // balance qui pèse brut (bol 2150 g), référence connue : les repères de l'ajout sont pris en net
        x.asGrossScale = true
        x.run(2_000)
        assertEquals("add", x.e.phase)
        x.lid(true)
        // « Zéro » juste avant de verser, et la base répond quelque chose d'ambigu : référence abandonnée.
        // La série passe du net au brut et bondit de 2150 g, bien au-delà des 200 g attendus.
        x.referenceKnown = false
        x.run(1_000)
        x.lid(false)
        x.run(5_000)
        assertEquals("l'étape attend toujours l'ingrédient", "add", x.e.phase)
        // et elle s'achève encore normalement quand on verse pour de bon
        x.lid(true); x.pour(200); x.lid(false)
        assertTrue("l'ingrédient versé fait bien avancer l'étape", x.until(6_000) { x.e.phase == "countdown" })
    }

    /** Relevé sur le robot : 0 g envoyés pendant le programme, puis tout le contenu d'un coup une fois arrêté. */
    @Test fun theBowlContentIsNotTheNewIngredient() {
        val x = EngineBench()
        assertNull(x.e.start(StepAnalysis.plan(pancake), hotBlendOk = false, from = "téléphone"))
        x.run(2_000); x.lid(true); x.pour(200); x.lid(false)
        assertTrue(x.until(6_000) { x.e.phase == "cooking" })
        x.b.board.contentWeightG = 0
        assertTrue(x.until(20_000) { x.e.phase == "add" })
        x.run(2_000)
        x.b.board.contentWeightG = 1_485
        x.run(3_000)
        x.lid(true); x.run(2_000); x.lid(false); x.run(3_000)
        assertEquals("add", x.e.phase)
        x.lid(true); x.run(2_000); x.pour(100); x.lid(false)
        assertEquals("countdown", x.e.phase)
    }

    /** Le couvercle posé à côté ne compte pas comme un ingrédient en moins. */
    @Test fun lidWeightDoesNotMatter() {
        val x = EngineBench()
        x.b.board.contentWeightG = 600
        x.run(3_000)
        assertNull(x.e.start(StepAnalysis.plan(pancake), hotBlendOk = false, from = "téléphone"))
        x.run(1_000)
        x.b.board.lidOpen = true; x.b.board.contentWeightG = 0; x.run(4_000)
        assertEquals("add", x.e.phase)
        assertEquals(0, (x.view()["add"] as Map<*, *>)["startWeight"])
        x.b.board.contentWeightG = 100; x.run(3_000)
        assertEquals(0, x.view()["step"])   // moitié seulement : on attend
        x.b.board.contentWeightG = 200; x.run(3_000)
        x.b.board.lidOpen = false; x.b.board.contentWeightG = 800; x.run(2_000)
        assertEquals(1, x.view()["step"])
        assertEquals("countdown", x.e.phase)
    }

    /** Mise de côté puis reprise : même étape, temps restant, et rien ne tourne sans « Reprendre ». */
    @Test fun parkAndResume() {
        val x = EngineBench()
        val plan = StepAnalysis.plan(pancake)
        assertNull(x.e.start(plan, hotBlendOk = false))
        x.run(2_000); x.lid(true); x.pour(200); x.lid(false)
        assertTrue(x.until(8_000) { x.e.phase == "cooking" })
        x.run(3_000)
        val p = x.e.park()!!
        assertEquals("", x.e.phase)
        assertTrue(x.until(8_000) { !x.b.snap.running })
        x.run(1_000)
        assertTrue(p.remainingMs in 1 until plan.steps[p.step].machine!!.seconds * 1000L)
        assertNull(x.e.start(plan, hotBlendOk = false, scale = p.scale, at = p.step, remainingMs = p.remainingMs))
        x.run(4_000)
        assertEquals("paused", x.e.phase)
        assertTrue(!x.b.snap.running)
        assertEquals(p.step, x.e.where()!!.step)
        assertNull(x.e.control("resume"))
        assertTrue(x.until(8_000) { x.e.phase == "cooking" && x.b.snap.running })
        assertTrue(x.e.where()!!.remainingMs <= p.remainingMs)
        // pendant un ajout : on retombe sur l'ajout
        assertTrue(x.until(60_000) { x.e.phase == "add" })
        val q = x.e.park()!!
        assertEquals(0L, q.remainingMs)
        assertNull(x.e.start(plan, hotBlendOk = false, at = q.step, remainingMs = 0))
        assertEquals("add", x.e.phase)
    }

    @Test fun runsAFullRecipeThroughTheController() {
        val x = EngineBench()
        assertNull(x.e.start(StepAnalysis.plan(pancake), hotBlendOk = false, from = "téléphone"))
        assertEquals("add", x.e.phase)
        assertEquals(200, (x.view()["add"] as Map<*, *>)["grams"])
        // farine : couvercle ouvert, 200 g, refermé → décompte, puis le robot mixe 10 s
        x.lid(true); x.pour(200); x.lid(false)
        assertEquals("countdown", x.e.phase)
        assertEquals(1, x.view()["step"])
        assertTrue(x.until(6_000) { x.e.phase == "cooking" })
        assertTrue(x.until(3_000) { x.b.snap.state == JobState.RUNNING })
        assertEquals(4, x.b.snap.jobSpeed)
        val stop = x.view()["nextStop"] as Map<*, *>
        assertEquals("Ajouter 100 ml de lait.", stop["text"])
        // fin du mixage : arrêt « ajout » (lait), moteur arrêté avant
        assertTrue(x.until(15_000) { x.e.phase == "add" })
        assertEquals(2, x.view()["step"])
        assertEquals(JobState.FINISHED, x.b.snap.state)
        assertFalse(x.b.snap.motorOn)
        // le lait sans cycle du couvercle ne suffit pas
        x.run(9_000)   // le poids de départ suit la balance juste après l'arrêt du moteur
        x.b.board.contentWeightG += 100; x.run(2_500)
        assertEquals("add", x.e.phase)
        x.lid(true); x.lid(false)
        assertEquals("countdown", x.e.phase)
        // 5 s + 5 s (vitesse 2) puis 3 s enchaînées (vitesse 3) sans arrêt, puis fin
        assertTrue(x.until(30_000) { x.e.phase == "done" })
        assertEquals(listOf("Servir."), x.view()["finish"])
        assertEquals(3, x.specs.size)
        assertEquals(listOf(10_000L, 5_000L, 3_000L), x.specs.map { it.totalMs })
        assertTrue(x.verdicts.all { it.ok })
        assertTrue(x.phases.containsAll(listOf("add", "countdown", "cooking", "done")))
        assertTrue(x.log.any { it.contains("démarré : « Pâte à crêpes »") })
        assertTrue(x.log.any { it.contains("terminé : « Pâte à crêpes »") })
        x.run(3_000)
        assertFalse(x.b.snap.motorOn)
        assertNull(x.e.control("clear"))
        assertNull(x.e.view())
    }

    private fun single(m: StepMachine, title: String = "Mode manuel · test", hot: Boolean = false) =
        CookPlan("manuel", title, listOf(CookStep("Réglage manuel", m, null, Stop.AUTO, hot, 0)), hot, 0)

    /**
     * L'accord du lancement ne vaut que pour les gestes nommés : un plan qui demande l'accord (`hotBlend`)
     * sans marquer l'étape de mixage ne la couvre plus (le repli d'avant la couvrait). Le réglage manuel du
     * téléphone marque désormais son étape, comme l'analyse.
     */
    @Test fun aLaunchConsentDoesNotCoverAnUnmarkedStep() {
        val x = EngineBench()
        heat(x)
        val p = CookPlan("manuel", "Mode manuel · test", listOf(CookStep("Réglage manuel", manual(5, 5), null, Stop.AUTO, false, 0)), true, 0)
        assertNull(x.e.start(p, true))
        assertTrue(x.until(6_000) { x.e.phase == "paused" })
        assertEquals(CookEngine.HOT_MESSAGE, x.view()["message"])
        assertTrue(x.specs.isEmpty())
    }

    /** Une seule règle « ce réglage chauffe » (core) : Vapeur et Rissoler chauffent même à `tempC = 0`. */
    @Test fun oneSharedHeatingRule() {
        assertTrue(StepMachine(StepProgram.STEAM, seconds = 60).heats)
        assertTrue(StepMachine(StepProgram.TOAST, seconds = 60).heats)
        assertTrue(manual(60, 1, 37).heats)
        assertFalse(manual(60, 5).heats)
        assertFalse(StepMachine(StepProgram.KNEAD, seconds = 60).heats)
        assertFalse(StepMachine(StepProgram.TURBO, seconds = 2, pulses = 2).heats)
        val toastAtZero = app.toque.core.machine.Setting(app.toque.core.protocol.Operation.TOAST, 0, 0, app.toque.core.protocol.Direction.COUNTER_CLOCKWISE)
        assertTrue(toastAtZero.heated)
    }

    @Test fun aMarkedManualStepIsCoveredByTheLaunchConsent() {
        val x = EngineBench()
        heat(x)
        assertNull(x.e.start(single(manual(5, 5), hot = true), true))
        assertTrue(x.until(6_000) { x.specs.isNotEmpty() })
        assertTrue(x.specs.last().hotBlendConfirmed)
    }

    @Test fun lidOpenedWhileCookingPausesThenResumesWithTheRemainingTime() {
        val x = EngineBench()
        assertNull(x.e.start(single(manual(20, 2)), false))
        assertEquals("countdown", x.e.phase)
        assertTrue(x.until(6_000) { x.e.phase == "cooking" })
        x.run(4_000)
        x.lid(true)
        assertEquals("paused", x.e.phase)
        assertTrue(x.view()["message"].toString().startsWith("Couvercle ouvert"))
        x.run(2_000)
        assertFalse("moteur coupé couvercle ouvert", x.b.snap.motorOn)
        assertEquals(JobState.ABORTED, x.b.snap.state)
        assertEquals("Ferme le couvercle pour reprendre.", x.e.control("resume"))
        x.lid(false)
        val left = x.view()["remainingMs"] as Long
        assertTrue("reste $left", left in 14_000..17_000)
        assertNull(x.e.control("resume"))
        assertTrue(x.until(3_000) { x.b.snap.state == JobState.RUNNING })
        assertEquals(left, x.specs.last().totalMs)
        assertTrue(x.until(20_000) { x.e.phase == "done" })
    }

    @Test fun pauseAndStopFromThePhone() {
        val x = EngineBench()
        x.e.start(single(manual(30, 3)), false)
        assertEquals("Rien à mettre en pause.", x.e.control("pause"))
        assertTrue(x.until(8_000) { x.b.snap.state == JobState.RUNNING })
        assertEquals("Arrête d'abord la cuisson.", x.e.control("clear"))
        assertNull(x.e.control("pause"))
        x.run(1_000)
        assertFalse(x.b.snap.busy)
        assertNull(x.e.control("resume"))
        assertTrue(x.until(3_000) { x.b.snap.state == JobState.RUNNING })
        assertNull(x.e.control("stop"))
        assertEquals("stopped", x.e.phase)
        x.run(1_000)
        assertEquals(JobState.ABORTED, x.b.snap.state)
        assertNull(x.e.control("clear"))
        assertEquals("Aucune cuisson en cours.", x.e.control("resume"))
    }

    @Test fun optionalStepCanBeSkippedAndTimerRuns() {
        val r = pancake.copy(steps = listOf(
            Step("Mettre 200 g de farine dans le bol.", weigh = Weigh("farine", 200)),
            Step("Mixer.", manual(5, 4)),
            Step("Si nécessaire, vérifier l'assaisonnement."),
            Step("Laisser reposer 2 min."),
            Step("Mélanger.", manual(3, 3)),
            Step("Servir."),
        ))
        val p = StepAnalysis.plan(r)
        assertEquals(listOf("add", "auto", "hand", "hand", "auto", "end"), p.steps.map { it.stop })
        assertEquals(2, p.steps[3].timerMinutes)
        val x = EngineBench()
        x.e.start(p, false)
        assertEquals("Pas de reprise en cours.", x.e.control("wait"))
        assertNull(x.e.control("added"))      // « j'ai ajouté » au lieu du couvercle
        assertTrue(x.until(15_000) { x.e.phase == "hand" })
        assertEquals(2, x.view()["step"])
        assertNull(x.e.control("skip"))
        assertEquals(3, x.view()["step"])
        assertEquals("hand", x.e.phase)
        assertNull(x.e.control("timer", 1.0))
        assertEquals("timer", x.e.phase)
        assertEquals(60_000L, x.view()["stepMs"])
        x.run(61_000)
        assertEquals("countdown", x.e.phase)  // fin du minuteur : « Mélanger » (enchaînée) après le décompte
        assertEquals(4, x.view()["step"])
        assertNull(x.e.control("wait"))
        // « Attendre » tient (COOK-M1) : rien ne repart tout seul, il faut un Reprendre explicite.
        val before = x.specs.size
        x.run(15_000)
        assertEquals(CookEngine.PAUSED, x.e.phase)
        assertEquals(before, x.specs.size)
        assertNull(x.e.control("resume"))
        assertTrue(x.until(20_000) { x.e.phase == "done" })
    }

    @Test fun safetyRefusalStopsTheStepCleanlyAndIsLogged() {
        // le contrôleur exige le bol ; le moteur de cuisson ne le vérifie pas : c'est Safety qui refuse
        val x = EngineBench(ControllerConfig(requireBowl = true))
        x.b.board.bowlPresent = false
        x.run(500)
        assertNull(x.e.start(single(manual(10, 2)), false))
        assertTrue(x.until(6_000) { x.e.phase == "paused" })
        assertTrue(x.view()["message"].toString(), x.view()["message"].toString().contains("Refusé par la sécurité du robot"))
        assertTrue(x.log.any { it.startsWith("A [sécurité]") && it.contains("bowl") })
        assertFalse(x.b.snap.busy)
        x.b.board.bowlPresent = true
        x.run(500)
        assertNull(x.e.control("resume"))
        assertTrue(x.until(2_000) { x.b.snap.state == JobState.RUNNING })
    }

    private fun heat(x: EngineBench) {
        // Il faut d'abord quelque chose à chauffer : la règle de chauffe à vide refuse de démarrer une
        // chauffe sur un bol mesuré vide (`SafetyPolicy.checkDryHeatStart`).
        x.b.board.contentWeightG = 600
        x.run(1_000)
        // contenu chauffé à 100 °C par le contrôleur lui-même (la base simulée monte de 0,8 °C/s)
        assertTrue(x.b.c.startJob(app.toque.core.machine.Programs.manual(1, 13, app.toque.core.protocol.Direction.CLOCKWISE, 90_000)).ok)
        assertTrue(x.until(95_000) { x.b.snap.state == JobState.FINISHED })
        assertTrue("${x.b.snap.actualTempC}", x.b.snap.actualTempC >= 60)
        x.b.c.clearFinished()
        x.run(200)
    }

    @Test fun hotTurboIsRefused() {
        val x = EngineBench()
        heat(x)
        val p = CookPlan("t", "Turbo", listOf(CookStep("Turbo 3 coups.", StepMachine(StepProgram.TURBO, seconds = 3, pulses = 3), null, Stop.HAND, false, 0)), false, 0)
        assertNull(x.e.start(p, false))
        assertEquals("hand", x.e.phase)
        assertNull(x.e.control("added"))
        assertTrue(x.until(6_000) { x.e.phase == "paused" })
        assertTrue(x.view()["message"].toString().startsWith("Turbo refusé"))
        assertEquals(0, x.presses)
        assertFalse(x.b.snap.turboActive)
    }

    @Test fun turboRaceRefusedBySafetyPausesTheRecipe() {
        // l'instantané dit « froid » mais le contrôleur mesure chaud : c'est son refus qui compte
        val ops = ArrayList<String>()
        val e = CookEngine(object : CookDriver {
            override fun start(spec: JobSpec, done: (Verdict) -> Unit) { ops += "start"; done(Verdict.OK) }
            override fun stop() { ops += "stop" }
            override fun turboDown(accessory: Accessory, confirmedHot: Boolean, done: (Verdict) -> Unit) { ops += "turbo"; done(Verdict.refuse("turbo_hot", "Turbo interdit : contenu à 80 °C (≥ 60 °C)")) }
            override fun turboUp() { ops += "up" }
        })
        val cold = Snapshot(link = LinkState.READY, hasSample = true, bowlDetected = true, actualTempC = 30)
        e.tick(1_000, cold)
        val p = CookPlan("t", "Turbo", listOf(CookStep("Turbo.", StepMachine(StepProgram.TURBO, seconds = 2, pulses = 2), null, Stop.AUTO, false, 0)), false, 0)
        assertNull(e.start(p, false))
        var t = 1_000L
        repeat(60) { t += 100; e.tick(t, cold) }
        assertEquals("paused", e.phase)
        assertTrue(e.view()!!["message"].toString().contains("Turbo interdit"))
        assertEquals(listOf("turbo"), ops)
    }

    @Test fun turboIsMadeOfOneSecondPresses() {
        val x = EngineBench()
        val p = CookPlan("t", "Turbo", listOf(CookStep("Turbo 3 coups.", StepMachine(StepProgram.TURBO, seconds = 3, pulses = 3), null, Stop.AUTO, false, 0)), false, 0)
        x.e.start(p, false)
        assertTrue(x.until(6_000) { x.e.phase == "cooking" })
        var maxOn = 0L; var on = 0L
        assertTrue(x.until(30_000) {
            if (x.b.snap.turboActive) { on += 100; maxOn = maxOf(maxOn, on) } else on = 0
            x.e.phase == "done"
        })
        assertEquals(3, x.presses)
        assertTrue("appui de $maxOn ms", maxOn <= 1_200)
        assertFalse(x.b.snap.turboActive)
    }

    @Test fun hotBlendMustBeConfirmed() {
        val soup = Recipe(id = "soupe", title = "Soupe",
            ingredients = listOf(IngredientGroup("", listOf(Ingredient("500", "g", "carottes")))),
            steps = listOf(
                Step("Mettre 500 g de carottes dans le bol.", weigh = Weigh("carottes", 500)),
                Step("Cuire.", manual(90, 1, 100)),
                Step("Mixer.", manual(5, 6)),
            ))
        val plan = StepAnalysis.plan(soup)
        assertTrue(plan.hotBlend)
        assertTrue(plan.steps[2].hot)
        val x = EngineBench()
        assertEquals("Autorise le mixage chaud pour lancer cette recette.", x.e.start(plan, false))
        assertNull(x.e.start(plan, true))
        x.lid(true); x.pour(500); x.lid(false)
        assertTrue(x.until(120_000) { x.specs.size == 2 })
        val mix = x.specs[1]
        assertTrue(mix.hotBlendConfirmed)
        assertTrue(x.verdicts.last().ok)
        assertTrue(x.until(10_000) { x.e.phase == "done" })
    }

    /**
     * COOK-H1 : minuteur arrêté avant la fin (« J'ai fini »), puis l'étape enchaînée est mise en pause
     * (contenu chaud) : à la reprise, elle doit durer SON temps, pas le reste du minuteur.
     */
    @Test fun resumeAfterAnEarlyTimerUsesTheStepOwnDuration() {
        val x = EngineBench()
        heat(x)
        val plan = CookPlan("refroidir", "Refroidir puis mixer", listOf(
            CookStep("Laisser refroidir 10 min.", null, null, Stop.HAND, false, 10),
            CookStep("Mixer 1 min vitesse 8.", manual(60, 8), null, Stop.AUTO, false, 0),
            CookStep("Servir.", null, null, Stop.END, false, 0),
        ), false, 1)
        assertNull(x.e.start(plan, false))
        assertEquals("hand", x.e.phase)
        assertNull(x.e.control("timer", 10.0))
        x.run(3_000)
        assertNull(x.e.control("added"))
        assertTrue(x.until(8_000) { x.e.phase == "paused" })
        assertEquals(CookEngine.HOT_MESSAGE, x.view()["message"])
        assertNull(x.e.control("resume"))
        assertEquals(60_000L, x.specs.last().totalMs)
    }

    /**
     * **Une étape Turbo demande l'accord du Turbo, pas celui du « mixage chaud ».** Le Turbo sur contenu
     * présumé chaud est devenu confirmable le 28/12 ; il passait alors par le message du mixage, qui
     * nommait une autre action que celle qu'on allait autoriser. Demander un accord en désignant le
     * mauvais geste, c'est demander un accord qui ne vaut rien.
     */
    @Test fun aTurboStepAsksForTheTurboConsentAndNotTheBlendOne() {
        val x = EngineBench()
        heat(x)
        val p = CookPlan("t", "Turbo", listOf(
            CookStep("Turbo 2 coups.", StepMachine(StepProgram.TURBO, seconds = 2, pulses = 2), null, Stop.AUTO, false, 0)), true, 0)
        assertEquals(CookEngine.turboConsentPrompt, x.e.start(p, false))
        assertNull("l'accord donné, la recette part", x.e.start(p, true))
    }

    /**
     * **L'accord traverse jusqu'au Turbo.** `CookDriver.turboDown` ne le portait pas : une étape Turbo
     * confirmée par Reprendre arrivait au contrôleur sans accord et s'y faisait refuser — l'impasse des
     * recettes à étape Turbo restait entière sur un Smart, le message en moins. Le chemin complet est
     * CookEngine → CookDriver → MachineClient → MachineService → `MachineController.turboPress`.
     */
    @Test fun theTurboConsentReachesTheController() {
        val x = EngineBench()
        val p = CookPlan("t", "Turbo", listOf(
            CookStep("Turbo 2 coups.", StepMachine(StepProgram.TURBO, seconds = 2, pulses = 2), null, Stop.AUTO, false, 0)), true, 0)
        assertNull(x.e.start(p, true))
        assertTrue(x.until(10_000) { x.turboConsents.isNotEmpty() })
        assertTrue("l'accord est arrivé jusqu'au contrôleur : ${x.turboConsents}", x.turboConsents.all { it })
    }

    /** Sans accord, le Turbo part sans accord : rien ne l'invente en chemin. */
    @Test fun aTurboWithoutConsentCarriesNone() {
        val x = EngineBench()
        val p = CookPlan("t", "Turbo", listOf(
            CookStep("Turbo 2 coups.", StepMachine(StepProgram.TURBO, seconds = 2, pulses = 2), null, Stop.AUTO, false, 0)), false, 0)
        assertNull(x.e.start(p, false))
        assertTrue(x.until(10_000) { x.turboConsents.isNotEmpty() })
        assertTrue("aucun accord inventé : ${x.turboConsents}", x.turboConsents.none { it })
    }

    /** Et une recette qui mélange les deux gestes les nomme tous les deux : on autorise ce qui va arriver. */
    @Test fun aPlanWithBothGesturesNamesBoth() {
        val x = EngineBench()
        val p = CookPlan("t", "Les deux", listOf(
            CookStep("Mixer.", manual(10, 6), null, Stop.AUTO, false, 0),
            CookStep("Turbo.", StepMachine(StepProgram.TURBO, seconds = 2, pulses = 2), null, Stop.AUTO, false, 0)), true, 0)
        assertEquals(CookEngine.bothConsentPrompt, x.e.start(p, false))
    }

    @Test fun contentAlreadyHotPausesUntilResumeConfirms() {
        val x = EngineBench()
        heat(x)
        assertNull(x.e.start(single(manual(5, 5)), false))
        assertTrue(x.until(6_000) { x.e.phase == "paused" })
        assertEquals(CookEngine.HOT_MESSAGE, x.view()["message"])
        assertTrue(x.specs.isEmpty())
        assertNull(x.e.control("resume"))   // Reprendre = accord explicite
        assertTrue(x.specs.last().hotBlendConfirmed)
        assertTrue(x.verdicts.last().ok)
        assertTrue(x.until(10_000) { x.e.phase == "done" })
    }

    @Test fun lateVerdictNeverLeavesTheMotorRunning() {
        val ops = ArrayList<String>()
        var pending: ((Verdict) -> Unit)? = null
        val e = CookEngine(object : CookDriver {
            override fun start(spec: JobSpec, done: (Verdict) -> Unit) { ops += "start"; pending = done }
            override fun stop() { ops += "stop" }
            override fun turboDown(accessory: Accessory, confirmedHot: Boolean, done: (Verdict) -> Unit) {}
            override fun turboUp() {}
        })
        val s = Snapshot(link = LinkState.READY, hasSample = true, bowlDetected = true)
        e.tick(1_000, s)
        e.start(single(manual(10, 2)), false)
        var t = 1_000L
        repeat(55) { t += 100; e.tick(t, s) }
        assertEquals("cooking", e.phase)
        assertNull(e.control("pause"))
        pending!!(Verdict.OK)   // réponse au démarrage arrivée après la pause
        assertEquals("paused", e.phase)
        // l'arrêt part APRÈS le démarrage : traité dans l'ordre, il coupe le programme
        assertEquals(listOf("start", "stop"), ops)
    }

    @Test fun refusesToStartWhenTheRobotIsNotReadyOrBusy() {
        val e = CookEngine(object : CookDriver {
            override fun start(spec: JobSpec, done: (Verdict) -> Unit) = done(Verdict.OK)
            override fun stop() {}
            override fun turboDown(accessory: Accessory, confirmedHot: Boolean, done: (Verdict) -> Unit) {}
            override fun turboUp() {}
        }, requireBowl = true)
        val plan = StepAnalysis.plan(pancake)
        e.tick(0, Snapshot())
        assertNotNull(e.start(plan, false))
        e.tick(100, Snapshot(link = LinkState.READY, hasSample = true, bowlDetected = false))
        assertEquals("Bol absent : mets le bol en place.", e.start(plan, false))
        e.tick(200, Snapshot(link = LinkState.READY, hasSample = true, bowlDetected = true, jobState = "RUNNING"))
        assertTrue(e.start(plan, false)!!.startsWith("Le robot est occupé"))
        e.tick(300, Snapshot(link = LinkState.READY, hasSample = true, bowlDetected = true, lidOpen = true))
        assertEquals("Ferme le couvercle du robot.", e.start(single(manual(5, 2)), false))
        assertNull(e.start(plan, false))
        assertEquals("Une cuisson est déjà en cours.", e.start(plan, false))
        assertEquals("Action inconnue.", e.control("danse"))
    }

    @Test fun translatedPlanExposesOriginalFieldsInEngineView() {
        val x = EngineBench()
        val canonPlan = StepAnalysis.plan(pancake)
        assertNull(x.e.start(canonPlan, hotBlendOk = false, from = "téléphone"))
        assertNull(x.view()["origTitle"])
        x.e.control("stop")
        x.e.control("clear")

        val enRecipe = RecipeTranslator.translate(pancake, "en")
        val dispPlan = RecipeTranslator.translatePlan(canonPlan, enRecipe)
        assertNull(x.e.start(dispPlan, hotBlendOk = false, from = "téléphone"))
        val addView = x.view()
        assertEquals("Pâte à crêpes", addView["origTitle"])
        assertEquals("Mettre 200 g de farine dans le bol.", addView["origText"])
        assertEquals("farine", addView["origAddLabel"])
        assertEquals("Mixer.", addView["origNext"])

        x.e.control("added")
        x.run(5_500)
        val cookView = x.view()
        assertEquals(CookEngine.COOKING, cookView["phase"])
        assertEquals("Mixer.", cookView["origText"])
        val nextStop = cookView["nextStop"] as Map<*, *>
        assertEquals("Ajouter 100 ml de lait.", nextStop["origText"])
    }

    // ------------------------------------------------ audit du 28/12 : accords par étape, retenue, délais

    /**
     * **COOK-N1 : un Reprendre donné pour un mixage n'autorise pas un Turbo plus loin.** L'accord est
     * porté par étape et par geste ; il partait jusqu'ici dans toutes les étapes suivantes, nouvelle chauffe
     * comprise.
     */
    @Test fun aResumeForABlendDoesNotConsentToALaterTurbo() {
        val x = SmartEngineBench()
        val p = CookPlan("n1", "Mixer, cuire, Turbo", listOf(
            CookStep("Mixer.", manual(5, 5), null, Stop.AUTO, false, 0),
            CookStep("Cuire.", manual(20, 1, 100), null, Stop.AUTO, false, 0),
            CookStep("Turbo.", StepMachine(StepProgram.TURBO, seconds = 2, pulses = 2), null, Stop.AUTO, false, 0),
            CookStep("Servir.", null, null, Stop.END, false, 0),
        ), false, 0)
        assertNull(x.e.start(p, false))
        assertTrue(x.until(15_000) { x.e.phase == CookEngine.PAUSED })
        assertEquals(CookEngine.HOT_MESSAGE, x.view()["message"])
        assertNull(x.e.control("resume"))               // accord pour le mixage de l'étape 1, et elle seule
        assertTrue(x.until(120_000) { x.turboConsents.isNotEmpty() })
        assertFalse("l'accord du mixage ne vaut pas pour le Turbo : ${x.turboConsents}", x.turboConsents.first())
        assertTrue(x.until(10_000) { x.e.phase == CookEngine.PAUSED })
        assertEquals(CookEngine.TURBO_HOT_MESSAGE, x.view()["message"])
        assertNull(x.e.control("resume"))               // accord pour le Turbo de l'étape 3
        assertTrue(x.until(30_000) { x.e.phase == CookEngine.DONE })
        assertTrue(x.turboConsents.last())
        assertEquals(2, x.presses)
    }

    /** Et un accord donné à une étape de mixage ne vaut pas pour le mixage suivant. */
    @Test fun aResumeConsentsToItsOwnStepOnly() {
        val x = SmartEngineBench()
        val p = CookPlan("n1b", "Deux mixages", listOf(
            CookStep("Mixer.", manual(3, 5), null, Stop.AUTO, false, 0),
            CookStep("Mixer encore.", manual(3, 6), null, Stop.AUTO, false, 0),
            CookStep("Servir.", null, null, Stop.END, false, 0),
        ), false, 0)
        assertNull(x.e.start(p, false))
        assertTrue(x.until(15_000) { x.e.phase == CookEngine.PAUSED })
        assertNull(x.e.control("resume"))
        assertTrue(x.until(30_000) { x.view()["step"] == 1 && x.e.phase == CookEngine.PAUSED })
        assertEquals(CookEngine.HOT_MESSAGE, x.view()["message"])
        assertFalse("la seconde étape part sans accord : ${x.specs.last()}", x.specs.last().hotBlendConfirmed)
    }

    /**
     * Les 40 °C du Smart : la consigne passe par `BoardOffer.withTemperature` (cran de l'application 37 °C +
     * cran du fil 40 °C), comme sur l'écran Manuel, au lieu de retomber à 37 °C.
     */
    @Test fun fortyDegreesReachTheSmartBoardAsFortyDegrees() {
        val x = SmartEngineBench()
        val p = CookPlan("manuel", "Mode manuel · 40", listOf(CookStep("Tiédir.", manual(30, 1, 40), null, Stop.AUTO, false, 0)), false, 0)
        assertNull(x.e.start(p, false))
        assertTrue(x.until(15_000) { x.specs.isNotEmpty() })
        val set = x.specs.first().phases.first().setting
        assertEquals(40, app.toque.core.protocol.Smart.TEMPERATURE_LEVELS[set.smartTemperatureLevel!!])
        assertEquals(app.toque.core.protocol.Mcc.levelForCelsius(37), set.temperatureLevel)
        // Le Connect, lui, n'a pas de cran 40 : la règle d'avant (cran du dessous) reste la sienne.
        assertNull(manual(30, 1, 40).toJob("t")!!.phases.first().setting.smartTemperatureLevel)
    }

    /** Relecture du 29/12 : une recette arrêtée restée à l'écran ne retient plus la synchro de nuit. */
    @Test fun aStoppedRecipeDoesNotHoldTheNightSync() {
        assertFalse(CookEngine.occupies(""))
        assertFalse(CookEngine.occupies(CookEngine.DONE))
        assertFalse(CookEngine.occupies(CookEngine.STOPPED))
        for (p in listOf(CookEngine.COOKING, CookEngine.ADD, CookEngine.HAND, CookEngine.COUNTDOWN, CookEngine.PAUSED, CookEngine.TIMER))
            assertTrue(p, CookEngine.occupies(p))
    }

    /** Relecture du 29/12 : le pas-à-pas de l'écran du robot affiche le degré que la base exécutera. */
    @Test fun theBoardCelsiusIsTheOneTheBoardWillRun() {
        val smart = app.toque.core.protocol.SmartCodec()
        assertEquals(40, manual(30, 1, 40).boardCelsius(smart))
        assertEquals(37, manual(30, 1, 40).boardCelsius(app.toque.core.protocol.ConnectCodec))
        assertEquals(100, manual(30, 1, 100).boardCelsius(smart))
        assertEquals(0, manual(30, 1, 0).boardCelsius(smart))
        // et le travail du pas-à-pas, construit avec la base, part bien à 40 °C
        val set = manual(30, 1, 40).toJob("t", codec = smart)!!.phases.first().setting
        assertEquals(40, app.toque.core.protocol.Smart.TEMPERATURE_LEVELS[set.smartTemperatureLevel!!])
    }

    /** L'accord du lancement ne vaut que pour les étapes que l'analyse a marquées chaudes. */
    @Test fun theLaunchConsentCoversOnlyTheStepsMarkedHot() {
        val x = SmartEngineBench()
        val p = CookPlan("n1c", "Mixer puis mixer chaud", listOf(
            CookStep("Mixer.", manual(3, 5), null, Stop.AUTO, false, 0),
            CookStep("Mixer chaud.", manual(3, 6), null, Stop.AUTO, true, 0),
            CookStep("Servir.", null, null, Stop.END, false, 0),
        ), true, 0)
        assertNull(x.e.start(p, true))
        assertTrue(x.until(15_000) { x.e.phase == CookEngine.PAUSED })
        assertEquals("étape non marquée : l'accord du lancement ne la couvre pas", 0, x.view()["step"])
        assertNull(x.e.control("resume"))
        assertTrue(x.until(30_000) { x.specs.lastOrNull()?.label?.endsWith("étape 2") == true && x.e.phase == CookEngine.COOKING })
        assertTrue("étape marquée : couverte par l'accord du lancement", x.specs.last().hotBlendConfirmed)
    }

    /**
     * **COOK-N2 : sur le Smart, le refus Turbo du moteur de recettes cite un minorant** et dit quoi faire :
     * la carte écrête sa publication à la consigne et garde la valeur jusqu'au retrait du bol.
     */
    @Test fun smartATurboRefusalQuotesALowerBoundAndSaysWhatToDo() {
        val x = SmartEngineBench()
        x.b.alter = { it[20] = 0; it[21] = 62 }
        x.run(1_000)
        val p = CookPlan("t", "Turbo", listOf(CookStep("Turbo.", StepMachine(StepProgram.TURBO, seconds = 2, pulses = 2), null, Stop.AUTO, false, 0)), false, 0)
        assertNull(x.e.start(p, false))
        assertTrue(x.until(10_000) { x.e.phase == CookEngine.PAUSED })
        val m = x.view()["message"].toString()
        assertTrue(m, m.startsWith("Turbo refusé"))
        assertTrue(m, m.contains("au moins 62"))
        assertTrue(m, m.contains("Vide le bol"))
        assertTrue(x.turboConsents.isEmpty())
    }

    /** Sur le Connect, la mesure se cite telle quelle. */
    @Test fun theConnectTurboRefusalQuotesTheMeasurementAsIs() {
        val x = EngineBench()
        heat(x)
        val p = CookPlan("t", "Turbo", listOf(CookStep("Turbo.", StepMachine(StepProgram.TURBO, seconds = 2, pulses = 2), null, Stop.AUTO, false, 0)), false, 0)
        assertNull(x.e.start(p, false))
        assertTrue(x.until(10_000) { x.e.phase == CookEngine.PAUSED })
        val m = x.view()["message"].toString()
        assertTrue(m, m.startsWith("Turbo refusé"))
        assertFalse(m, m.contains("au moins"))
    }

    /**
     * **COOK-M1 : couvercle ouvert pendant le décompte d'une étape enchaînée, la reprise est retenue** :
     * le moteur ne repart pas tout seul 5 s après la fermeture, il attend Reprendre.
     */
    @Test fun aLidOpenedDuringTheCountdownHoldsTheChainedStep() {
        val x = EngineBench()
        assertNull(x.e.start(StepAnalysis.plan(pancake), hotBlendOk = false))
        assertNull(x.e.control("added"))
        assertEquals(CookEngine.COUNTDOWN, x.e.phase)
        x.lid(true)
        assertEquals(CookEngine.PAUSED, x.e.phase)
        assertTrue(x.view()["message"].toString(), x.view()["message"].toString().contains("Reprendre"))
        x.lid(false)
        x.run(10_000)
        assertEquals("rien ne repart sans Reprendre", CookEngine.PAUSED, x.e.phase)
        assertTrue(x.specs.isEmpty())
        assertNull(x.e.control("resume"))
        assertTrue(x.until(3_000) { x.e.phase == CookEngine.COOKING })
    }

    /**
     * Relecture du 29/12 (MAC-B2) : un Stop sur le robot pendant « Arrêt du moteur… » termine l'étape, mais
     * n'enchaîne jamais la suivante — rien ne repart sans Reprendre.
     */
    @Test fun aStopDuringTheFinalStopNeverChainsTheNextStep() {
        val x = EngineBench()
        assertNull(x.e.start(StepAnalysis.plan(pancake), hotBlendOk = false))
        x.lid(true); x.pour(200); x.lid(false)
        assertTrue(x.until(30_000) { x.e.phase == "add" && x.view()["step"] == 2 })
        x.run(9_000)
        x.b.board.contentWeightG += 100; x.run(2_500)
        x.lid(true); x.lid(false)
        assertTrue(x.until(8_000) { x.b.snap.state == JobState.RUNNING })
        val launched = x.specs.size
        assertTrue(x.until(15_000) { x.b.snap.state == JobState.STOPPING })
        x.b.c.stop()
        x.run(5_000)
        assertEquals("aucune étape lancée après un Stop", launched, x.specs.size)
        assertEquals(CookEngine.PAUSED, x.e.phase)
        assertFalse(x.b.snap.motorOn)
        assertTrue(x.view()["message"].toString(), x.view()["message"].toString().contains("Reprendre"))
        // Reprendre lance l'étape suivante, depuis son début
        assertNull(x.e.control("resume"))
        assertTrue(x.until(3_000) { x.specs.size == launched + 1 })
    }

    /** COOK-B16 : une réponse au démarrage qui n'arrive jamais met l'étape en pause, et coupe ce qui a pu partir. */
    @Test fun aStartWithoutAnswerPausesTheStep() {
        val ops = ArrayList<String>()
        val e = CookEngine(object : CookDriver {
            override fun start(spec: JobSpec, done: (Verdict) -> Unit) { ops += "start" }
            override fun stop() { ops += "stop" }
            override fun turboDown(accessory: Accessory, confirmedHot: Boolean, done: (Verdict) -> Unit) {}
            override fun turboUp() {}
        })
        val s = Snapshot(link = LinkState.READY, hasSample = true, bowlDetected = true)
        e.tick(1_000, s)
        assertNull(e.start(single(manual(30, 2)), false))
        var t = 1_000L
        repeat(170) { t += 100; e.tick(t, s) }
        assertEquals(CookEngine.PAUSED, e.phase)
        assertTrue(e.view()!!["message"].toString(), e.view()!!["message"].toString().contains("répondu"))
        assertEquals(listOf("start", "stop"), ops)
    }

    /** COOK-B15 : une reprise à une étape qui n'existe plus est refusée, au lieu de repartir du début. */
    @Test fun aResumeAtAMissingStepIsRefused() {
        val x = EngineBench()
        val plan = StepAnalysis.plan(pancake)
        assertNotNull(x.e.start(plan, hotBlendOk = false, at = plan.steps.size, remainingMs = 0))
        assertFalse(x.e.active)
    }

    /** COOK-B13 : un Turbo repris après une mise de côté ne refait que les coups qui restaient. */
    @Test fun aParkedTurboResumesWithTheRemainingPresses() {
        val x = EngineBench()
        val plan = CookPlan("turbo3", "Turbo", listOf(
            CookStep("Turbo 3 coups.", StepMachine(StepProgram.TURBO, seconds = 3, pulses = 3), null, Stop.AUTO, false, 0),
            CookStep("Servir.", null, null, Stop.END, false, 0),
        ), false, 0)
        assertNull(x.e.start(plan, false))
        assertTrue(x.until(15_000) { x.presses == 1 && !x.b.snap.turboActive })
        val p = x.e.park()!!
        x.run(3_000)
        assertNull(x.e.start(plan, false, at = p.step, remainingMs = p.remainingMs))
        assertNull(x.e.control("resume"))
        assertTrue(x.until(20_000) { x.e.phase == CookEngine.DONE })
        assertEquals("3 coups en tout, pas 1 + 3", 3, x.presses)
    }

    /**
     * Pétrir dans une recette, sur un bol présumé chaud : Reprendre doit **porter** l'accord jusqu'au
     * contrôleur. `StepMachine.toJob` le laissait tomber pour Pétrir : la pause revenait à chaque Reprendre.
     */
    @Test fun smartAKneadStepCarriesItsConsent() {
        val x = SmartEngineBench()
        assertNull(x.e.start(single(StepMachine(StepProgram.KNEAD, seconds = 20)), false))
        assertTrue(x.until(15_000) { x.e.phase == CookEngine.PAUSED })
        assertEquals(CookEngine.HOT_MESSAGE, x.view()["message"])
        assertNull(x.e.control("resume"))
        assertTrue(x.specs.last().hotBlendConfirmed)
        assertTrue(x.until(5_000) { x.b.c.snapshot().jobState == "RUNNING" })
    }
}
