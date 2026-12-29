package app.toque.web

import app.toque.core.cook.CookDriver
import app.toque.core.cook.CookEngine
import app.toque.core.json.Json
import app.toque.core.json.obj
import app.toque.core.machine.Accessory
import app.toque.core.machine.JobSpec
import app.toque.core.machine.LinkState
import app.toque.core.machine.LoadState
import app.toque.core.machine.SafetyPolicy
import app.toque.core.machine.Snapshot
import app.toque.core.machine.Verdict
import app.toque.core.recipes.Ingredient
import app.toque.core.recipes.IngredientGroup
import app.toque.core.recipes.Recipe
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
import java.io.File
import java.nio.file.Files

/** Routes de commande branchées sur le vrai WebService + CookEngine (machine remplacée par un faux pilote). */
class CookRoutesTest {
    // `netLoadG = 0` : bol **mesuré** vide, l'état de départ de ces essais. Sans lui le net serait inconnu
    // et la règle de chauffe à vide se tairait, ce qui n'est pas ce que ces essais décrivent.
    private var snap = Snapshot(
        link = LinkState.READY, hasSample = true, bowlDetected = true,
        weightG = 0, netLoadG = 0, actualTempC = 23,
    )
    private val ops = ArrayList<String>()
    private var verdict: Verdict = Verdict.OK
    private val driver = object : CookDriver {
        override fun start(spec: JobSpec, done: (Verdict) -> Unit) { ops += "start ${spec.kind} ${spec.totalMs}"; done(verdict) }
        override fun stop() { ops += "stop" }
        override fun turboDown(accessory: Accessory, confirmedHot: Boolean, done: (Verdict) -> Unit) { ops += if (confirmedHot) "turbo+accord" else "turbo"; done(verdict) }
        override fun turboUp() { ops += "up" }
    }
    /** Journal des vérifications enregistrées (ReviewBook). */
    private val reviewLog = ArrayList<String>()
    private val engine = CookEngine(driver, reviews = app.toque.core.recipes.ReviewBook(null) { reviewLog += it }, requireReview = true)
    private val recipes = HashMap<String, Recipe>()
    private val favs = HashSet<String>()
    private var tares = 0
    private val dir: File = Files.createTempDirectory("toque-web").toFile()
    private val store = RecipeStoreFake()

    inner class RecipeStoreFake : RecipeStore {
        override fun get(id: String) = recipes[id]
        override fun setFavorite(id: String, on: Boolean) { if (on) favs += id else favs -= id }
        override fun saveUser(r: Recipe) { recipes[r.id] = r }
        override fun deleteUser(id: String) { recipes -= id }
    }

    private val service = WebService(engine, store, UserStore(File(dir, "web.json")), { snap }, { tares++ })
    private val backend = object : WebBackend {
        override val journal = FakeJournal()
        override fun info() = mapOf("name" to "Toque")
        override fun recipeList(): WebBackend.CachedJson? = null
        override fun recipeDetail(id: String): Map<String, Any?>? = null
        override fun image(id: String, large: Boolean): WebBackend.Image? = null
        override fun asset(rel: String): ByteArray? = null
        override fun state() = StateJson.state(snap, engine.view(), service.store.rev)
        override fun command(path: String, body: Map<String, Any?>) = service.command(path, body)
        override fun describe(path: String, body: Map<String, Any?>) = service.describe(path, body)
        override fun settings(authed: Boolean) = service.store.settingsJson(authed)
        override fun week() = service.store.weekJson()
        override fun notes() = service.store.notesJson()
        override fun history() = service.store.historyJson()
        override fun reminders() = service.store.remindersJson()
    }
    private val limiter = RateLimiter()
    private val pairing = Pairing(limiter)
    private val router = ApiRouter(backend, pairing, limiter, EventHub())

    init {
        engine.tick(0, snap)
        recipes["soupe"] = Recipe(id = "soupe", title = "Soupe",
            ingredients = listOf(IngredientGroup("", listOf(Ingredient("800", "g", "carottes"), Ingredient("0,5", "l", "eau")))),
            steps = listOf(Step("Mettre 800 g de carottes.", weigh = Weigh("carottes", 800)), Step("Cuire.", StepMachine(StepProgram.MANUAL, 600, 1, 100)), Step("Servir.")))
    }

    private fun post(path: String, body: String, token: String? = null): Response {
        val h = hashMapOf("host" to "192.168.1.20:8080", "content-type" to "application/json")
        if (token != null) h["authorization"] = "Bearer $token"
        return router.handle(Request("POST", path, emptyMap(), h, body.toByteArray(), "10.0.0.7"))
    }
    private fun get(path: String, token: String? = null): Response {
        val h = hashMapOf("host" to "192.168.1.20:8080")
        if (token != null) h["authorization"] = "Bearer $token"
        return router.handle(Request("GET", path, emptyMap(), h, ByteArray(0), "10.0.0.7"))
    }
    private fun json(r: Response) = Json.parse(String(r.body, Charsets.UTF_8)).obj()
    private fun token() = json(post("/api/pair", "{\"code\":\"${pairing.open()}\",\"device\":\"test\"}"))["token"] as String

    /**
     * Le trou que la première version de cette règle laissait ouvert : `/api/warm` était gardée, mais
     * `/api/manual` montait à 130 °C pendant 99 minutes **sans aucune garde de poids**, et
     * `/api/cook` lançait une recette chauffante de la même façon. La justification écrite pour
     * `warm` — d'ici personne ne voit le bol — vaut mot pour mot pour elles, et en pire.
     */
    @Test fun everyRemoteHeatNeedsAWatchedBowl() {
        val t = token()
        // mode manuel chauffant, bol léger : refusé de loin
        snap = snap.copy(weightG = 80, netLoadG = 80); engine.tick(0, snap)
        val maigre = post("/api/manual", "{\"program\":\"manuel\",\"seconds\":600,\"speed\":1,\"tempC\":100}", t)
        assertEquals(409, maigre.status)
        // le même réglage, bol chargé : accepté
        snap = snap.copy(weightG = 600, netLoadG = 600); engine.tick(100, snap)
        assertEquals(200, post("/api/manual", "{\"program\":\"manuel\",\"seconds\":600,\"speed\":1,\"tempC\":100}", t).status)
    }

    @Test fun warmIsFixedAndGuarded() {
        val t = token()
        assertEquals(401, post("/api/warm", "{\"minutes\":20}").status)
        assertEquals(400, post("/api/warm", "{\"minutes\":90}", t).status)          // 60 min au plus
        assertEquals(400, post("/api/warm", "{\"minutes\":2}", t).status)
        assertEquals(409, post("/api/warm", "{\"minutes\":20}", t).status)         // bol vide : pas de chauffe à vide
        snap = snap.copy(weightG = 600, netLoadG = 600, lidOpen = true); engine.tick(0, snap)
        assertEquals(409, post("/api/warm", "{\"minutes\":20}", t).status)         // couvercle ouvert
        snap = snap.copy(lidOpen = false, bowlDetected = false); engine.tick(0, snap)
        assertEquals(409, post("/api/warm", "{\"minutes\":20,\"tempC\":130,\"speed\":10}", t).status)   // pas de bol
        snap = snap.copy(bowlDetected = true); engine.tick(0, snap)
        // le téléphone ne choisit ni la température ni la vitesse : 60 °C, vitesse 1, sens inverse
        assertEquals(200, post("/api/warm", "{\"minutes\":20,\"tempC\":130,\"speed\":10}", t).status)
        val run = json(get("/api/state"))["run"].obj()
        assertEquals("Maintien au chaud · 60 °C", run["title"])
    }

    /**
     * Chauffe à vide, route téléphone : la règle est désormais celle de `Safety.kt`, commune à toutes les
     * origines (tâche 14). Elle ne refuse que sur un poids net **connu** et sous le seuil. Un poids
     * inconnu — balance brute du Smart, bol vide jamais pesé — ne prouve pas que le bol est vide : il ne
     * refuse plus, sans quoi un Smart non calibré ne chaufferait jamais. Le bol **mesuré** vide, lui,
     * reste refusé en 409 (cf. `warmIsFixedAndGuarded`), ici comme depuis l'écran du robot.
     */
    @Test fun warmFollowsTheCommonDryHeatRule() {
        val t = token()
        snap = snap.copy(weightG = 0, weightKnown = true, netLoadG = 0); engine.tick(0, snap)
        val vide = post("/api/warm", "{\"minutes\":20}", t)
        assertEquals(409, vide.status)                                         // bol mesuré vide
        assertEquals(SafetyPolicy.DRY_HEAT, json(vide)["code"])
        snap = snap.copy(weightG = 600, weightKnown = true, netLoadG = 600); engine.tick(0, snap)
        assertEquals(200, post("/api/warm", "{\"minutes\":20}", t).status)
    }

    /**
     * **Le téléphone se range au verdict du contrôleur, il ne le refait pas.** Bol plein qu'on vient de
     * tarer pour peser un ajout : le net retombe sous le seuil, mais il ne prouve plus rien
     * (`Snapshot.netLoadG` nul, cf. `MachineController.loadForDryHeat`). Refuser ici « le bol
     * semble vide » sur un bol plein, pendant que l'écran du robot accepte, était le défaut corrigé
     * localement et resté vivant sur cette route.
     */
    @Test fun warmTrustsTheControllerVerdictRatherThanRecomputingIt() {
        val t = token()
        snap = snap.copy(weightG = 0, weightKnown = true, netLoadG = null); engine.tick(0, snap)
        assertEquals(200, post("/api/warm", "{\"minutes\":20}", t).status)
    }

    /**
     * Poids inconnu : la règle commune se tait (un poids inconnu ne prouve pas le bol vide), mais la
     * route **distante** refuse quand même, pour une autre raison et sous un autre code — d'ici personne
     * ne voit le bol, et « maintien au chaud 60 min » chaufferait un bol vide une heure. Devant le robot,
     * la même demande passe : c'est pourquoi ce refus n'est pas dans `Safety.kt`.
     */
    @Test fun warmRefusesAnUnknownWeightForWantOfEyesOnTheBowl() {
        val t = token()
        // Comme le contrôleur le publierait : un poids inconnu ne prouve rien non plus.
        snap = snap.copy(weightG = 600, weightKnown = false, netLoadG = null); engine.tick(0, snap)
        val r = post("/api/warm", "{\"minutes\":20}", t)
        assertEquals(409, r.status)
        assertEquals(WebService.WEIGHT_UNSUPERVISED, json(r)["code"])
        // et ce n'est pas la règle de chauffe à vide : elle, sur ce poids-là, n'a rien à dire
        assertNull(SafetyPolicy.checkDryHeatStart(LoadState.UNKNOWN))
        snap = snap.copy(weightKnown = true, netLoadG = 600); engine.tick(0, snap)
        assertEquals(200, post("/api/warm", "{\"minutes\":20}", t).status)
    }

    @Test fun remindersAndHistory() {
        val t = token()
        val now = System.currentTimeMillis()
        assertEquals(400, post("/api/reminders", "{\"at\":${now + 2 * 86_400_000L},\"title\":\"trop loin\"}", t).status)
        assertEquals(400, post("/api/reminders", "{\"at\":${now - 1000},\"title\":\"passé\"}", t).status)          // flot de notifications : pas de rappel dans le passé
        assertEquals(400, post("/api/reminders", "{\"reminders\":[1,2]}", t).status)
        assertEquals(200, post("/api/reminders", "{\"reminders\":[{\"at\":${now + 40_000},\"title\":\"Commence\",\"group\":\"g1\",\"recipeId\":\"soupe\"},{\"at\":${now + 3_600_000},\"title\":\"Plus tard\",\"group\":\"g1\"}]}", t).status)
        assertEquals(401, get("/api/reminders").status)
        assertEquals(2, (json(get("/api/reminders", t))["reminders"] as List<*>).size)
        assertEquals("soupe", service.store.nextReminder(now)?.third)
        assertEquals(listOf("Commence"), service.store.dueReminders(now + 60_000).map { it.first })
        assertTrue(service.store.dueReminders(now + 61_000).isEmpty())              // une seule fois
        assertEquals(200, post("/api/reminders/delete", "{\"group\":\"g1\"}", t).status)
        // le rappel déjà envoyé reste compté (6 h) : supprimer puis recréer ne permet pas d'inonder le téléphone
        assertEquals(1, (json(get("/api/reminders", t))["reminders"] as List<*>).size)
        // historique : une ligne par cuisson, avec la température maximale et l'issue
        service.store.trackHistory(mapOf("recipeId" to "soupe", "title" to "Soupe", "startedAt" to 1L, "steps" to 3, "phase" to "cooking"), 40)
        service.store.trackHistory(mapOf("recipeId" to "soupe", "title" to "Soupe", "startedAt" to 1L, "steps" to 3, "phase" to "cooking"), 98)
        service.store.trackHistory(mapOf("recipeId" to "soupe", "title" to "Soupe", "startedAt" to 1L, "steps" to 3, "phase" to "done"), 90)
        service.store.trackHistory(null, 30)
        val h = (json(get("/api/history", t))["history"] as List<*>).map { it.obj() }
        assertEquals(1, h.size)
        assertEquals(98L, h[0]["maxC"]); assertEquals("terminée", h[0]["outcome"])
        assertEquals(1, (UserStore(File(dir, "web.json")).historyJson()["history"] as List<*>).size)   // gardé sur le disque
    }

    @Test fun commandsNeedPairing() {
        for (p in listOf("/api/cook", "/api/control", "/api/manual", "/api/tare", "/api/favorite", "/api/week", "/api/notes", "/api/settings", "/api/recipes")) {
            assertEquals(p, 401, post(p, "{\"id\":\"soupe\",\"action\":\"stop\",\"program\":\"manuel\",\"seconds\":5,\"speed\":2}").status)
        }
        assertTrue(ops.isEmpty())
        assertNull(engine.view())
        assertEquals(0, tares)
    }

    @Test fun cookStartsTheEngineAndStateCarriesTheRun() {
        val t = token()
        assertEquals(404, post("/api/cook", "{\"id\":\"rien\"}", t).status)
        assertEquals(200, post("/api/cook", "{\"id\":\"soupe\"}", t).status)
        val run = json(get("/api/state"))["run"].obj()
        assertEquals("soupe", run["recipeId"]); assertEquals("add", run["phase"]); assertEquals("téléphone", run["from"])
        assertEquals(false, json(get("/api/state"))["machine"].obj()["ready"])
        val again = post("/api/cook", "{\"id\":\"soupe\"}", t)
        assertEquals(409, again.status)
        assertEquals("Une cuisson est déjà en cours.", json(again)["error"])
        assertEquals(409, post("/api/control", "{\"action\":\"danse\"}", t).status)
        assertEquals(200, post("/api/control", "{\"action\":\"stop\"}", t).status)
        assertEquals("stopped", json(get("/api/state"))["run"].obj()["phase"])
        assertEquals(200, post("/api/control", "{\"action\":\"clear\"}", t).status)
        assertNull(json(get("/api/state"))["run"])
        val lines = backend.journal.lines.map { "${it.level} ${it.tag} ${it.msg}" }
        assertTrue(lines.toString(), lines.any { it == "I commande lancer « Soupe »" })
        assertTrue(lines.toString(), lines.any { it.startsWith("A refus lancer « Soupe » → Une cuisson est déjà en cours.") })
        assertTrue(lines.toString(), lines.any { it.startsWith("A refus commande « danse » → Action inconnue.") })
    }

    @Test fun bowlLimitWithScaleIs409() {
        val t = token()
        val r = post("/api/cook", "{\"id\":\"soupe\",\"scale\":2}", t)
        assertEquals(409, r.status)
        assertTrue(json(r)["error"].toString().startsWith("Trop pour le bol : environ 2,6 kg"))
        assertNull(engine.view())
        assertEquals(200, post("/api/cook", "{\"id\":\"soupe\",\"scale\":1.5}", t).status)
        val run = json(get("/api/state"))["run"].obj()
        assertEquals("Soupe (×1,5)", run["title"])
        assertEquals(1200L, run["add"].obj()["grams"])
    }

    /**
     * **Une chauffe commandée du téléphone exige les mêmes yeux que « maintien au chaud ».** Le refus de
     * supervision et le minimum de 150 g n'existaient que sur `/api/warm`, alors que `/api/manual` atteint
     * 130 °C pendant 99 minutes et que `/api/cook` démarre une recette entière. Bol vide, bol inconnu,
     * ou charge trop faible pour absorber une heure de chauffe sans personne devant : refusé ici, accepté
     * comme avant depuis l'écran du robot, où l'utilisateur voit le bol.
     *
     * N'est jugé que ce qui **chauffe** : un mixage à froid n'a rien à prouver (cf. les 200 de
     * `manualIsValidatedThenRunsThroughTheEngine`, tous sans température).
     */
    @Test fun remoteHeatNeedsEyesAndRealContents() {
        val t = token()
        val chauffe = "{\"program\":\"manuel\",\"seconds\":600,\"speed\":2,\"tempC\":100}"
        // bol mesuré vide : la règle commune de chauffe à vide
        snap = snap.copy(weightG = 0, weightKnown = true, netLoadG = 0); engine.tick(0, snap)
        val vide = post("/api/manual", chauffe, t)
        assertEquals(409, vide.status)
        assertEquals(SafetyPolicy.DRY_HEAT, json(vide)["code"])
        // poids inconnu : d'ici personne ne voit le bol
        snap = snap.copy(weightG = 600, weightKnown = false, netLoadG = null); engine.tick(100, snap)
        val inconnu = post("/api/manual", chauffe, t)
        assertEquals(409, inconnu.status)
        assertEquals(WebService.WEIGHT_UNSUPERVISED, json(inconnu)["code"])
        // 80 g : l'écran du robot l'accepte (dryHeatAllowsASmallButRealLoad), le téléphone non
        snap = snap.copy(weightG = 80, weightKnown = true, netLoadG = 80); engine.tick(200, snap)
        assertEquals(409, post("/api/manual", chauffe, t).status)
        // un mixage à froid, lui, n'a rien à prouver sur ce bol-là
        assertEquals(200, post("/api/manual", "{\"program\":\"manuel\",\"seconds\":10,\"speed\":2}", t).status)
        engine.abort(); repeat(60) { engine.tick(300 + it * 100L, snap) }
        // bol réellement chargé : la chauffe part
        snap = snap.copy(weightG = 600, netLoadG = 600); engine.tick(10_000, snap)
        assertEquals(200, post("/api/manual", chauffe, t).status)
    }

    /**
     * Les 40 °C du Smart depuis le téléphone : admis **seulement** quand la base pilotée les tient (sa table
     * du fil, la même source que l'écran Manuel du robot), et publiés dans l'état pour que la page les offre.
     */
    @Test fun fortyDegreesOnlyWhereTheBoardHasThem() {
        val t = token()
        val tiedir = "{\"program\":\"manuel\",\"seconds\":60,\"speed\":1,\"tempC\":40}"
        snap = snap.copy(weightG = 600, netLoadG = 600); engine.tick(0, snap)
        // Connect (table par défaut) : pas de cran 40, refusé comme 42.
        assertEquals("Température non proposée par le robot.", json(post("/api/manual", tiedir, t))["error"])
        assertNull(StateJson.machine(snap)["temps"])
        // Smart : sa table a 40 °C, la route l'admet et la cuisson part avec ce réglage.
        val smartTemps = app.toque.core.protocol.SmartCodec().boardTemperaturesC
        val smart = WebService(engine, store, UserStore(File(dir, "web-smart.json")), { snap }, { tares++ }, boardTemperatures = { smartTemps })
        assertEquals(null, smart.command("/api/manual", Json.parse(tiedir).obj())!!.error)
        assertEquals(40L, (engine.view()!!["setting"].obj()["tempC"] as Number).toLong())
        assertEquals(smartTemps, StateJson.machine(snap, boardTemps = smartTemps)["temps"])
        // Rien d'inventé : un degré qu'aucune table ne contient reste refusé, même sur le Smart.
        engine.control("stop", null)
        assertEquals("Température non proposée par le robot.", smart.command("/api/manual", Json.parse(tiedir.replace("40", "42")).obj())!!.error)
    }

    /** Tarer sans bol ne veut rien dire, et le téléphone ne voit pas le robot : la route refuse, avec un code. */
    @Test fun tareRefusedWithoutTheBowl() {
        val t = token()
        snap = snap.copy(bowlDetected = false); engine.tick(0, snap)
        val r = post("/api/tare", "{}", t)
        assertEquals(409, r.status)
        assertEquals("la page peut le dire dans sa langue", WebService.NO_BOWL, json(r)["code"])
        assertEquals(0, tares)
        // le maintien au chaud aussi donne le code
        assertEquals(WebService.NO_BOWL, json(post("/api/warm", "{\"minutes\":10}", t))["code"])
    }

    @Test fun manualIsValidatedThenRunsThroughTheEngine() {
        val t = token()
        assertEquals("Vitesse de 1 à 10.", json(post("/api/manual", "{\"program\":\"manuel\",\"seconds\":10,\"speed\":11}", t))["error"])
        assertEquals("Durée manquante.", json(post("/api/manual", "{\"program\":\"manuel\",\"speed\":2}", t))["error"])
        assertEquals("Température non proposée par le robot.", json(post("/api/manual", "{\"program\":\"manuel\",\"seconds\":10,\"speed\":2,\"tempC\":42}", t))["error"])
        assertEquals("Turbo : de 1 à 10 impulsions.", json(post("/api/manual", "{\"program\":\"turbo\",\"pulses\":12}", t))["error"])
        assertEquals("Pas de Turbo avec le fouet.", json(post("/api/manual", "{\"program\":\"turbo\",\"pulses\":2,\"accessory\":\"whisk\"}", t))["error"])
        assertEquals("Vitesse de 1 à 10.", json(post("/api/manual", "{\"program\":\"manuel\",\"seconds\":10,\"speed\":[5]}", t))["error"])
        // limites croisées (Safety) : vitesse 3 maximum en chauffe
        val hot = post("/api/manual", "{\"program\":\"manuel\",\"seconds\":10,\"speed\":5,\"tempC\":100}", t)
        assertEquals(400, hot.status)
        snap = snap.copy(lidOpen = true); engine.tick(100, snap)
        assertEquals(409, post("/api/manual", "{\"program\":\"manuel\",\"seconds\":10,\"speed\":2}", t).status)
        snap = snap.copy(lidOpen = false, actualTempC = 75); engine.tick(200, snap)
        assertTrue(json(post("/api/manual", "{\"program\":\"turbo\",\"pulses\":2}", t))["error"].toString().startsWith("Turbo refusé"))
        // chaud + vitesse 5 sans accord : refus du moteur de cuisson ; avec accord : lancé
        assertEquals("Autorise le mixage chaud pour lancer cette recette.", json(post("/api/manual", "{\"program\":\"manuel\",\"seconds\":10,\"speed\":5}", t))["error"])
        assertEquals(200, post("/api/manual", "{\"program\":\"manuel\",\"seconds\":10,\"speed\":5,\"hotBlendOk\":true,\"label\":\"Mixer\"}", t).status)
        var now = 200L
        repeat(60) { now += 100; engine.tick(now, snap) }
        assertEquals("cooking", engine.phase)
        assertEquals(listOf("start MANUAL 10000"), ops)
        assertTrue(backend.journal.lines.any { it.msg.startsWith("mode manuel « Mixer » : manuel, 10 s, vitesse 5") })
    }

    /**
     * **Le cul-de-sac du consentement, sur une base qui annonce 0 °C hors chauffe.** La route jugeait le
     * mixage chaud sur `actualTempC >= 60`, toujours faux ici : le plan n'était pas marqué « mixage
     * chaud », le téléphone ne proposait donc aucune case à cocher, et c'est le contrôleur qui refusait —
     * un refus sans aucun moyen de confirmer à distance. Elle part maintenant de `Snapshot.hot`, le
     * verdict du contrôleur, et le même « j'autorise » qu'ailleurs débloque la commande.
     */
    @Test fun aPresumedHotBowlCanStillBeConfirmedFromThePhone() {
        val t = token()
        // Smart au repos : 0 °C annoncé, mesure inexploitable, contenu présumé chaud
        snap = snap.copy(actualTempC = 0, tempReliable = false, contentMayBeHot = true)
        engine.tick(100, snap)
        assertEquals("Autorise le mixage chaud pour lancer cette recette.",
            json(post("/api/manual", "{\"program\":\"manuel\",\"seconds\":10,\"speed\":5}", t))["error"])
        assertEquals(200, post("/api/manual", "{\"program\":\"manuel\",\"seconds\":10,\"speed\":5,\"hotBlendOk\":true}", t).status)
        var now = 100L
        repeat(60) { now += 100; engine.tick(now, snap) }
        assertEquals("cooking", engine.phase)
        assertEquals(listOf("start MANUAL 10000"), ops)
    }

    /**
     * **Le Turbo sur chaud présumé se confirme, et le refus ne cite jamais un zéro comme une température.**
     * « Le contenu est encore à 0 °C » affirmait le froid dans la phrase même qui refusait pour cause de
     * chaleur. Et le refus *sec* a disparu avec la règle du 28/12 : sur une base qui ne mesure rien, il
     * rendait impossible toute recette contenant une étape Turbo. Mesuré chaud, en revanche, il tient.
     */
    @Test fun turboOnPresumedHeatAsksForConsentAndNeverQuotesAnUnmeasuredZero() {
        val t = token()
        snap = snap.copy(actualTempC = 0, tempReliable = false, contentMayBeHot = true)
        engine.tick(100, snap)
        val msg = json(post("/api/manual", "{\"program\":\"turbo\",\"pulses\":2}", t))["error"].toString()
        assertFalse(msg, msg.contains("0 °C"))
        assertTrue("rien n'est parti sans accord : $ops", ops.isEmpty())
        // Avec l'accord explicite, le Turbo part.
        assertEquals(200, post("/api/manual", "{\"program\":\"turbo\",\"pulses\":2,\"hotBlendOk\":true}", t).status)
        var now = 100L
        repeat(200) { now += 100; engine.tick(now, snap) }
        assertTrue("le Turbo confirmé part sur le fil, accord compris : phase=${engine.phase} ops=$ops", ops.contains("turbo+accord"))
        // Sur une base qui mesure, le degré revient dans le message et aucun accord n'ouvre quoi que ce soit.
        ops.clear()
        snap = snap.copy(actualTempC = 75, tempReliable = true, contentMayBeHot = false)
        engine.tick(now + 100, snap)
        val hard = json(post("/api/manual", "{\"program\":\"turbo\",\"pulses\":2,\"hotBlendOk\":true}", t))["error"].toString()
        assertTrue(hard, hard.startsWith("Turbo refusé"))
        assertTrue(hard, hard.contains("75 °C"))
        assertTrue("une mesure ne se confirme pas : $ops", ops.isEmpty())
    }

    /**
     * Ce que la page a sur quoi brancher : le verdict du contrôleur (`hot`), le fait que le degré ne soit
     * pas une mesure (`tempKnown`), et l'explication du « — » de la balance (`emptyBowlRefsMissing`).
     * Sans ces champs la page ne pouvait que republier `tempC` — d'où « Bol 0° » sur un bol bouillant.
     */
    @Test fun theStateCarriesTheVerdictsThePhoneMustConsult() {
        val cold = json(get("/api/state"))["machine"].obj()
        assertEquals(false, cold["hot"])
        assertEquals(true, cold["tempKnown"])
        assertEquals(false, cold["emptyBowlRefsMissing"])
        snap = snap.copy(actualTempC = 0, tempReliable = false, contentMayBeHot = true,
            weightKnown = false, emptyBowlRefsMissing = true)
        engine.tick(100, snap)
        val m = json(get("/api/state"))["machine"].obj()
        assertEquals(true, m["hot"])
        assertEquals(false, m["tempKnown"])
        assertEquals(false, m["weightKnown"])
        assertEquals(true, m["emptyBowlRefsMissing"])
    }

    @Test fun safetyRefusalIsReportedInTheRun() {
        val t = token()
        verdict = Verdict.refuse("lid", "Fermez et verrouillez le couvercle")
        assertEquals(200, post("/api/manual", "{\"program\":\"manuel\",\"seconds\":10,\"speed\":2}", t).status)
        var now = 0L
        repeat(60) { now += 100; engine.tick(now, snap) }
        val run = json(get("/api/state"))["run"].obj()
        assertEquals("paused", run["phase"])
        assertEquals("Refusé par la sécurité du robot : Fermez et verrouillez le couvercle.", run["message"])
    }

    @Test fun tareAndSharedData() {
        val t = token()
        assertEquals(200, post("/api/tare", "{}", t).status)
        assertEquals(1, tares)
        assertEquals(404, post("/api/favorite", "{\"id\":\"rien\",\"on\":true}", t).status)
        assertEquals(200, post("/api/favorite", "{\"id\":\"soupe\",\"on\":true}", t).status)
        assertTrue("soupe" in favs)
        assertEquals(200, post("/api/notes", "{\"id\":\"soupe\",\"rating\":9,\"note\":\"Bon\"}", t).status)
        assertEquals(401, get("/api/notes").status)                                 // notes personnelles : jeton exigé
        assertEquals(5L, json(get("/api/notes", t))["notes"].obj()["soupe"].obj()["rating"])
        val s = json(post("/api/settings", "{\"settings\":{\"nutrition\":{\"kcal\":99999},\"kid\":true}}", t))["settings"].obj()
        assertEquals(5000L, s["nutrition"].obj()["kcal"]); assertEquals(true, s["kid"])
        assertEquals("", json(get("/api/settings"))["settings"].obj()["ntfy"].obj()["topic"])
        assertTrue((json(get("/api/settings", t))["settings"].obj()["ntfy"].obj()["topic"] as String).startsWith("bae-"))
        assertEquals(409, post("/api/ntfy-test", "{}", t).status)
        assertEquals(200, post("/api/week", "{\"week\":{\"n\":9,\"ids\":[\"soupe\",\"rien\"],\"extra\":\"pas un tableau\"}}", t).status)
        val w = json(get("/api/week"))["week"].obj()
        assertEquals(7L, w["n"]); assertEquals(listOf("soupe"), w["ids"]); assertEquals(emptyList<Any>(), w["extra"])
        // recette créée : mêmes limites que les autres
        val bad = post("/api/recipes", "{\"recipe\":{\"title\":\"Trop vite\",\"steps\":[{\"text\":\"Cuire\",\"machine\":{\"program\":\"manuel\",\"seconds\":60,\"speed\":6,\"tempC\":100}}]}}", t)
        assertEquals(400, bad.status)
        val ok = json(post("/api/recipes", "{\"recipe\":{\"title\":\"Purée\",\"steps\":[{\"text\":\"Mixer\",\"machine\":{\"program\":\"manuel\",\"seconds\":20,\"speed\":5}}]}}", t))
        val id = ok["id"] as String
        assertTrue(id.startsWith("user-"))
        assertNotNull(recipes[id])
        assertEquals(400, post("/api/recipes/delete", "{\"id\":\"soupe\"}", t).status)
        assertEquals(200, post("/api/recipes/delete", "{\"id\":\"$id\"}", t).status)
        assertNull(recipes[id])
        // persistance : relu au redémarrage
        val again = UserStore(File(dir, "web.json"))
        assertEquals("Bon", again.notesJson()["notes"].obj()["soupe"].obj()["note"])
        assertTrue(again.rev > 1)
    }

    // ------------------------------------------------------------------ WEB-N1 / WEB-N2 : chauffe à distance

    /** Recette qui chauffe dès sa première étape, chargée avant (« Mettre … » puis « Faire fondre. » enchaîné). */
    private fun fondre() {
        recipes["fondre"] = Recipe(id = "fondre", title = "Chocolat fondu",
            steps = listOf(Step("Mettre 80 g de chocolat.", weigh = Weigh("chocolat", 80)), Step("Faire fondre.", StepMachine(StepProgram.MANUAL, 180, 1, 50))))
    }

    /**
     * **WEB-N1** : une recette lancée **depuis l'écran du robot** n'est pas une chauffe à distance. L'écran passe
     * par `WebService.command(…, fromScreen = true)` (WebControl.cook) ; seul `Safety.kt` juge alors, comme
     * pour le mode manuel du robot. Le même lancement depuis le téléphone reste refusé.
     */
    @Test fun aRecipeLaunchedFromTheRobotScreenIsNotARemoteHeat() {
        recipes["chaud"] = Recipe(id = "chaud", title = "Beurre fondu", steps = listOf(Step("Faire fondre.", StepMachine(StepProgram.MANUAL, 120, 1, 100))))
        val t = token()
        // 80 g mesurés : accepté devant le robot, refusé du téléphone
        snap = snap.copy(weightG = 80, weightKnown = true, netLoadG = 80); engine.tick(0, snap)
        assertEquals(409, post("/api/cook", "{\"id\":\"chaud\"}", t).status)
        assertEquals(200, service.command("/api/cook", mapOf("id" to "chaud"), fromScreen = true)!!.status)
        assertEquals("robot", engine.view()!!["from"])
        engine.abort(); engine.control("clear")
        // poids inconnu (Smart jamais pesé) : même chose
        snap = snap.copy(weightG = 600, weightKnown = false, netLoadG = null); engine.tick(100, snap)
        assertEquals(WebService.WEIGHT_UNSUPERVISED, json(post("/api/cook", "{\"id\":\"chaud\"}", t))["code"])
        assertEquals(200, service.command("/api/cook", mapOf("id" to "chaud"), fromScreen = true)!!.status)
    }

    /** **WEB-B2** : le corps envoyé par le téléphone ne peut pas se dire « écran du robot ». */
    @Test fun thePhoneCannotClaimToBeTheRobotScreen() {
        recipes["chaud"] = Recipe(id = "chaud", title = "Beurre fondu", steps = listOf(Step("Faire fondre.", StepMachine(StepProgram.MANUAL, 120, 1, 100))))
        val t = token()
        snap = snap.copy(weightG = 80, weightKnown = true, netLoadG = 80); engine.tick(0, snap)
        assertEquals(409, post("/api/cook", "{\"id\":\"chaud\",\"screen\":true}", t).status)
        snap = snap.copy(weightG = 600, netLoadG = 600); engine.tick(100, snap)
        assertEquals(200, post("/api/cook", "{\"id\":\"chaud\",\"screen\":true}", t).status)
        assertEquals("téléphone", engine.view()!!["from"])
    }

    /** **WEB-N2** : Vapeur et Rissoler chauffent (niveaux 17 et 19), la garde distante les voit. */
    @Test fun steamAndToastAreRemoteHeatsToo() {
        val t = token()
        snap = snap.copy(weightG = 30, weightKnown = true, netLoadG = 30); engine.tick(0, snap)
        for (p in listOf("vapeur", "rissoler")) {
            val r = post("/api/manual", "{\"program\":\"$p\",\"seconds\":600}", t)
            assertEquals(p, 409, r.status)
            assertEquals(p, WebService.WEIGHT_UNSUPERVISED, json(r)["code"])
        }
        snap = snap.copy(weightG = 600, weightKnown = false, netLoadG = null); engine.tick(100, snap)
        assertEquals(409, post("/api/manual", "{\"program\":\"rissoler\",\"seconds\":600}", t).status)
        // le pétrissage ne chauffe pas : rien à prouver
        assertEquals(200, post("/api/manual", "{\"program\":\"petrir\",\"seconds\":60}", t).status)
    }

    /** **WEB-N2** : une chauffe enchaînée seule après une première étape à froid est jugée au lancement. */
    @Test fun aHeatChainedAfterAColdFirstStepIsGuardedAtLaunch() {
        recipes["chaine"] = Recipe(id = "chaine", title = "Chaîne",
            steps = listOf(Step("Mettre 50 g d'oignon.", weigh = Weigh("oignon", 50)), Step("Mixer.", StepMachine(StepProgram.MANUAL, 5, 5)), Step("Cuire.", StepMachine(StepProgram.MANUAL, 600, 1, 100))))
        val plan = app.toque.core.cook.StepAnalysis.plan(recipes["chaine"]!!)
        assertEquals("auto", plan.steps[2].stop)        // le cas décrit : la chauffe part sans geste
        val t = token()
        snap = snap.copy(weightG = 600, weightKnown = false, netLoadG = null); engine.tick(0, snap)
        // reprise à l'étape du mixage (« at » = 1) : l'étape 2 chaufferait sans personne
        assertEquals(409, post("/api/cook", "{\"id\":\"chaine\",\"at\":1}", t).status)
        assertNull(engine.view())
        // une première étape qui attend un geste ne chauffe rien au lancement
        assertEquals(200, post("/api/cook", "{\"id\":\"chaine\"}", t).status)
    }

    /**
     * **WEB-N2** : « J'ai ajouté » / « Reprendre » envoyés du téléphone, quand ils font partir une chauffe, sont
     * des chauffes à distance — jugées sur le bol **à cet instant**, c'est-à-dire avec ce qui vient d'être versé.
     * Le même geste sur l'écran du robot (WebControl.control → moteur) n'est pas concerné.
     */
    @Test fun addedFromThePhoneThatStartsAHeatIsGuarded() {
        fondre()
        val t = token()
        snap = snap.copy(weightG = 0, weightKnown = true, netLoadG = 0); engine.tick(0, snap)
        assertEquals(200, post("/api/cook", "{\"id\":\"fondre\"}", t).status)
        assertEquals("add", engine.view()!!["phase"])
        // rien n'a été versé : refus, et le moteur attend toujours
        val vide = post("/api/control", "{\"action\":\"added\"}", t)
        assertEquals(409, vide.status)
        assertEquals(SafetyPolicy.DRY_HEAT, json(vide)["code"])
        assertEquals("add", engine.view()!!["phase"])
        // 80 g versés : moins de 150 g, personne devant
        snap = snap.copy(weightG = 80, netLoadG = 80); engine.tick(100, snap)
        assertEquals(409, post("/api/control", "{\"action\":\"added\"}", t).status)
        // devant le robot, le même geste passe (Safety.kt seul juge)
        assertNull(engine.control("added"))
        engine.abort(); engine.control("clear")
        // et du téléphone avec un vrai contenu
        snap = snap.copy(weightG = 600, netLoadG = 600); engine.tick(200, snap)
        assertEquals(200, post("/api/cook", "{\"id\":\"fondre\"}", t).status)
        assertEquals(200, post("/api/control", "{\"action\":\"added\"}", t).status)
        // le Stop, lui, n'est jamais jugé
        snap = snap.copy(weightG = 0, netLoadG = 0); engine.tick(300, snap)
        assertEquals(200, post("/api/control", "{\"action\":\"stop\"}", t).status)
    }

    /** « Reprendre » une chauffe depuis le téléphone est une chauffe à distance ; depuis le robot, non. Hors pause, le moteur répond lui-même. */
    @Test fun resumingAHeatFromThePhoneIsGuarded() {
        val t = token()
        snap = snap.copy(weightG = 600, weightKnown = true, netLoadG = 600); engine.tick(0, snap)
        assertEquals(200, post("/api/manual", "{\"program\":\"rissoler\",\"seconds\":300}", t).status)
        repeat(60) { engine.tick(100L + it * 100L, snap) }          // fin du compte à rebours : ça cuit
        assertEquals("cooking", engine.view()!!["phase"])
        assertEquals("La cuisson n'est pas en pause.", json(post("/api/control", "{\"action\":\"resume\"}", t))["error"])
        assertEquals(200, post("/api/control", "{\"action\":\"pause\"}", t).status)
        snap = snap.copy(weightKnown = false, netLoadG = null); engine.tick(7_000, snap)
        assertEquals(WebService.WEIGHT_UNSUPERVISED, json(post("/api/control", "{\"action\":\"resume\"}", t))["code"])
        assertNull(engine.control("resume"))
    }

    /**
     * Référence de balance douteuse (net franchement négatif) : le contrôleur publie `weightKnown = true` mais
     * `netLoadG = null`. Cas réel : l'appli d'origine a taré un bol plein, la personne le vide, le net lit
     * −600 g. Aucune des trois raisons ne parlait et une chauffe lancée d'ici partait sur un bol vide.
     * Toutes les chauffes à distance — lancement, manuel, maintien, gestes — refusent.
     */
    @Test fun aDoubtfulScaleReferenceRefusesEveryRemoteHeat() {
        fondre()
        val t = token()
        snap = snap.copy(weightG = 600, weightKnown = true, netLoadG = 600); engine.tick(0, snap)
        assertEquals(200, post("/api/cook", "{\"id\":\"fondre\"}", t).status)
        assertEquals("add", engine.view()!!["phase"])
        snap = snap.copy(weightG = -600, weightKnown = true, netLoadG = null, scaleReferenceDoubtful = true); engine.tick(100, snap)
        val geste = post("/api/control", "{\"action\":\"added\"}", t)
        assertEquals(409, geste.status)
        assertEquals(WebService.WEIGHT_UNSUPERVISED, json(geste)["code"])
        assertTrue((json(geste)["error"] as String).contains("Peser le bol vide"))
        assertEquals("add", engine.view()!!["phase"])
        engine.abort(); engine.control("clear")
        repeat(60) { engine.tick(200 + it * 100L, snap) }
        assertEquals(409, post("/api/warm", "{\"minutes\":20}", t).status)
        assertEquals(409, post("/api/manual", "{\"program\":\"manuel\",\"seconds\":600,\"speed\":2,\"tempC\":100}", t).status)
        assertEquals(409, post("/api/cook", "{\"id\":\"soupe\",\"at\":1}", t).status)
        // un mixage à froid n'a rien à prouver
        assertEquals(200, post("/api/manual", "{\"program\":\"manuel\",\"seconds\":10,\"speed\":2}", t).status)
    }

    /**
     * W2-5 : un geste du téléphone refusé pendant une recette qui tourne déjà ne dit pas « Lance-la depuis
     * l'écran du robot » : la recette est lancée, le bon geste est de confirmer sur le robot.
     */
    @Test fun aRefusedGestureSaysToConfirmOnTheRobotNotToLaunch() {
        fondre()
        val t = token()
        snap = snap.copy(weightG = 600, weightKnown = true, netLoadG = 600); engine.tick(0, snap)
        assertEquals(200, post("/api/cook", "{\"id\":\"fondre\"}", t).status)
        snap = snap.copy(weightG = 80, netLoadG = 80); engine.tick(100, snap)
        val r = json(post("/api/control", "{\"action\":\"added\"}", t))
        val msg = r["error"] as String
        assertFalse(msg, msg.contains("Lance-la"))
        assertTrue(msg, msg.contains("Confirme sur le robot"))
        assertEquals(WebService.WEIGHT_UNSUPERVISED, r["code"])
    }

    // ------------------------------------------------------------------ réglages importés à vérifier (needsReview)

    private val mixer = "{\"program\":\"manuel\",\"seconds\":20,\"speed\":5}"
    private val cuire = "{\"program\":\"manuel\",\"seconds\":600,\"speed\":1,\"tempC\":100}"

    @Test fun importedSettingSavedFromTheDraftKeepsItsReviewMark() {
        val t = token()
        // brouillon d'un import Cookomix (robot ou téléphone) : le réglage lu dans le texte arrive marqué
        val res = json(post("/api/recipes", "{\"recipe\":{\"title\":\"Importée\",\"steps\":[{\"text\":\"Mixer\",\"machine\":$mixer,\"needsReview\":true},{\"text\":\"Cuire\",\"machine\":$cuire}]}}", t))
        val id = res["id"] as String
        assertEquals(listOf(true, false), recipes[id]!!.steps.map { it.needsReview })
    }

    @Test fun resavingAMarkedRecipeKeepsTheMarkUnlessValidatedOrChanged() {
        val t = token()
        val id = json(post("/api/recipes", "{\"recipe\":{\"title\":\"Importée\",\"steps\":[{\"text\":\"Mixer\",\"machine\":$mixer,\"needsReview\":true},{\"text\":\"Cuire\",\"machine\":$cuire,\"needsReview\":true}]}}", t))["id"] as String
        // simple ré-enregistrement sans les marques (ancienne appli, fiche « Modifier ») : elles restent
        assertEquals(200, post("/api/recipes", "{\"recipe\":{\"id\":\"$id\",\"title\":\"Importée\",\"steps\":[{\"text\":\"Mixer bien\",\"machine\":$mixer},{\"text\":\"Cuire\",\"machine\":$cuire}]}}", t).status)
        assertEquals(listOf(true, true), recipes[id]!!.steps.map { it.needsReview })
        // validé explicitement (« J'ai vérifié ») pour le premier ; réglage modifié à la main pour le second
        val cuireModifie = "{\"program\":\"manuel\",\"seconds\":900,\"speed\":1,\"tempC\":100}"
        assertEquals(200, post("/api/recipes", "{\"recipe\":{\"id\":\"$id\",\"title\":\"Importée\",\"steps\":[{\"text\":\"Mixer\",\"machine\":$mixer,\"reviewed\":true},{\"text\":\"Cuire\",\"machine\":$cuireModifie}]}}", t).status)
        assertEquals(listOf(false, false), recipes[id]!!.steps.map { it.needsReview })
    }

    /**
     * Robot qui ne demande pas la vérification (Monsieur Cuisine Connect, réglage éteint par défaut) : une recette
     * Lidl part du premier coup, sans 409, sans liste à montrer, et rien n'est enregistré comme vérifié.
     */
    @Test fun cookAsksNothingWhenTheRobotDoesNotRequireAReview() {
        engine.requireReview = false
        val t = token()
        recipes["lidl"] = recipes["soupe"]!!.let { r -> r.copy(id = "lidl", steps = r.steps.map { if (it.machine != null) it.copy(needsReview = true) else it }) }
        val res = post("/api/cook", "{\"id\":\"lidl\"}", t)
        assertEquals(200, res.status)
        assertNull(json(res)["review"])
        assertTrue(reviewLog.toString(), reviewLog.isEmpty())
    }

    @Test fun cookRefusesUnreviewedSettingsWithoutConfirmation() {
        val t = token()
        recipes["lidl"] = recipes["soupe"]!!.let { r -> r.copy(id = "lidl", steps = r.steps.map { if (it.machine != null) it.copy(needsReview = true) else it }) }
        val refused = post("/api/cook", "{\"id\":\"lidl\"}", t)
        assertEquals(409, refused.status)
        assertEquals(app.toque.core.cook.CookEngine.REVIEW_REFUSAL, json(refused)["error"])
        assertNull(engine.view())
        // la liste à montrer vient du robot, avec l'empreinte de chaque réglage
        val review = json(refused)["review"] as List<*>
        assertEquals(1, review.size)
        val item = review[0].obj()
        assertEquals(1L, item["step"]); assertEquals("Cuire.", item["text"]); assertEquals(600L, item["setting"].obj()["seconds"])
        // « reviewOk » seul ne vaut plus rien : il faut les réglages montrés
        assertEquals(409, post("/api/cook", "{\"id\":\"lidl\",\"reviewOk\":true}", t).status)
        assertEquals(200, post("/api/cook", "{\"id\":\"lidl\",\"reviewOk\":true,\"reviewed\":[\"${item["print"]}\"]}", t).status)
        assertTrue(backend.journal.lines.any { it.msg.contains("réglages importés vérifiés") })
    }

    /** « Vérifié » retenu par recette : une liste vérifiée en partie ne redemande que le reste, puis plus rien. */
    @Test fun cookAsksOnlyForSettingsNotYetVerified() {
        val t = token()
        val mix = StepMachine(StepProgram.MANUAL, 20, 5)
        recipes["lidl2"] = Recipe(id = "lidl2", title = "Velouté",
            steps = listOf(Step("Mettre 300 g de courgettes.", weigh = Weigh("courgettes", 300)), Step("Mixer.", mix, needsReview = true),
                Step("Cuire.", StepMachine(StepProgram.MANUAL, 600, 1, 100), needsReview = true), Step("Servir.")))
        val prints = (json(post("/api/cook", "{\"id\":\"lidl2\"}", t))["review"] as List<*>).map { it.obj()["print"] as String }
        assertEquals(2, prints.size)
        // entre-temps, le premier est vérifié sur le robot (pas à pas) ; le téléphone renvoie sa vieille liste, réduite
        // au premier : refus, et la réponse ne redonne que le second
        engine.reviews.record("lidl2", "Velouté", prints.take(1), "robot")
        val again = post("/api/cook", "{\"id\":\"lidl2\",\"reviewOk\":true,\"reviewed\":[\"${prints[0]}\"]}", t)
        assertEquals(409, again.status)
        assertEquals(listOf(prints[1]), (json(again)["review"] as List<*>).map { it.obj()["print"] })
        // une empreinte inventée en plus n'est pas enregistrée
        assertEquals(200, post("/api/cook", "{\"id\":\"lidl2\",\"reviewOk\":true,\"reviewed\":[\"${prints[1]}\",\"manuel/1/10/0/0/blade/0\"]}", t).status)
        assertEquals(prints.toSet(), engine.reviews.state.byRecipe["lidl2"])
        assertTrue(reviewLog.toString(), reviewLog.any { it.contains("depuis le téléphone") && it.contains("« Velouté »") && it.contains("1 réglage,") })
        assertTrue(backend.journal.lines.any { it.msg == "lancer « Velouté » (réglages importés vérifiés)" })
        post("/api/control", "{\"action\":\"stop\"}", t); post("/api/control", "{\"action\":\"clear\"}", t)
        // tout est vérifié : plus de fenêtre
        assertEquals(200, post("/api/cook", "{\"id\":\"lidl2\"}", t).status)
        post("/api/control", "{\"action\":\"stop\"}", t); post("/api/control", "{\"action\":\"clear\"}", t)
        // « Revérifier les réglages » depuis le téléphone : redemandé
        assertEquals(200, post("/api/reviews/forget", "{\"id\":\"lidl2\"}", t).status)
        assertEquals(2, (json(post("/api/cook", "{\"id\":\"lidl2\"}", t))["review"] as List<*>).size)
        engine.reviews.record("lidl2", "Velouté", prints, "robot")
        assertEquals(200, post("/api/reviews/forget", "{\"all\":true}", t).status)
        assertTrue(engine.reviews.state.byRecipe.isEmpty())
        assertEquals(400, post("/api/reviews/forget", "{}", t).status)
        assertEquals(401, post("/api/reviews/forget", "{\"all\":true}").status)
    }
}
