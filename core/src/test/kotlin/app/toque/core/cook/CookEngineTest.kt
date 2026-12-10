package app.toque.core.cook

import app.toque.core.Bench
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
    val driver = object : CookDriver {
        override fun start(spec: JobSpec, done: (Verdict) -> Unit) {
            specs += spec
            val v = b.c.startJob(spec)
            verdicts += v
            done(v)
        }
        override fun stop() { b.c.stop() }
        override fun turboDown(accessory: Accessory, done: (Verdict) -> Unit) {
            val v = b.c.turboPress(accessory)
            if (v.ok) presses++
            verdicts += v
            done(v)
        }
        override fun turboUp() = b.c.turboRelease()
        override fun journal(level: Char, tag: String, msg: String) { log += "$level [$tag] $msg" }
    }
    val e = CookEngine(driver, wall = { 42L })
    val phases = ArrayList<String>()

    init { tick() }

    fun tick() {
        e.tick(b.clock.now, b.snap)
        val p = e.phase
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
        CookPlan("manuel", title, listOf(CookStep("Réglage manuel", m, null, Stop.AUTO, false, 0)), hot, 0)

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
            override fun turboDown(accessory: Accessory, done: (Verdict) -> Unit) { ops += "turbo"; done(Verdict.refuse("turbo_hot", "Turbo interdit : contenu à 80 °C (≥ 60 °C)")) }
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
            override fun turboDown(accessory: Accessory, done: (Verdict) -> Unit) {}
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
            override fun turboDown(accessory: Accessory, done: (Verdict) -> Unit) {}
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
}
