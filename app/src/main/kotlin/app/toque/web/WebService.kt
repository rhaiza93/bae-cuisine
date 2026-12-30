package app.toque.web

import app.toque.core.cook.BowlLoad
import app.toque.core.cook.CookEngine
import app.toque.core.cook.CookPlan
import app.toque.core.cook.CookStep
import app.toque.core.cook.StepAnalysis
import app.toque.core.cook.Stop
import app.toque.core.i18n.tr
import app.toque.core.json.list
import app.toque.core.json.obj
import app.toque.core.machine.Accessory
import app.toque.core.machine.Limits
import app.toque.core.machine.LoadState
import app.toque.core.machine.SafetyPolicy
import app.toque.core.machine.Snapshot
import app.toque.core.recipes.Ingredient
import app.toque.core.recipes.IngredientGroup
import app.toque.core.recipes.Recipe
import app.toque.core.recipes.RecipeCleaner
import app.toque.core.recipes.RecipeSource
import app.toque.core.recipes.RecipeTranslator
import app.toque.core.recipes.ReviewMarks
import app.toque.core.recipes.Step
import app.toque.core.recipes.StepMachine
import app.toque.core.recipes.StepProgram
import app.toque.core.recipes.Weigh
import app.toque.web.UserStore.Companion.num
import app.toque.web.UserStore.Companion.str
import app.toque.web.UserStore.Companion.truthy

/** Recettes vues par les commandes du téléphone (RecipeRepo sur le robot, faux dans les tests). */
interface RecipeStore {
    fun get(id: String): Recipe?
    fun getCanonical(id: String): Recipe? = get(id)
    fun setFavorite(id: String, on: Boolean)
    /** Recette créée sur le téléphone (déjà validée). */
    fun saveUser(r: Recipe)
    fun deleteUser(id: String)
    /** Identifiants des recettes créées (plafond : 150). */
    fun userIds(): List<String> = emptyList()
    /** Identifiants des recettes favorites. */
    fun favoriteIds(): List<String> = emptyList()
}

/**
 * Commandes du téléphone (même comportement que tools/web-dev/robot-simule.js) : cuisson autonome, mode manuel,
 * balance, favoris, notes, réglages, semaine, recettes créées. Pur JVM. Rien ne pilote le matériel ici :
 * la cuisson passe par [CookEngine], qui soumet chaque réglage à MachineController (Safety.kt).
 */
class WebService(
    val engine: CookEngine,
    private val recipes: RecipeStore,
    val store: UserStore,
    private val snapshot: () -> Snapshot,
    private val tare: () -> Unit,
    /** Alerte ntfy (titre, message, priorité) ; null : pas d'envoi. */
    private val ntfy: ((String, String, Int) -> Unit)? = null,
) {
    /**
     * Recette publique de cookomix.com, lue par le robot (le navigateur du téléphone ne peut pas la lire lui-même).
     * Seules les pages /recettes/ de cookomix.com sont demandées ; rien n'est enregistré ici : le téléphone montre
     * la recette dans « Créer une recette », on vérifie, puis l'enregistrement passe par les limites de sécurité.
     */
    private fun importCookomix(url: String): WebBackend.Outcome {
        val page = app.toque.core.recipes.Cookomix.normalize(url)
            ?: return err(400, tr("Colle le lien d'une recette cookomix.com (https://www.cookomix.com/recettes/…)."))
        val html = try {
            app.toque.Http.get(page, mapOf("Accept" to "text/html"), timeoutMs = 20_000, maxBytes = 3 * 1024 * 1024).body
        } catch (e: Exception) {
            return err(502, tr("Cookomix ne répond pas : vérifie le Wi-Fi du robot, puis réessaie."))
        }
        val r = app.toque.core.recipes.Cookomix.parse(html, page)
            ?: return err(422, tr("Pas de recette lisible sur cette page."))
        return ok("recipe" to linkedMapOf(
            "title" to r.title, "servings" to r.servings, "totalMinutes" to r.totalMinutes,
            "ingredients" to r.ingredients, "steps" to r.steps, "image" to r.image, "source" to r.source,
        ))
    }

    /**
     * Commande du téléphone, ou de l'écran du robot quand [fromScreen] (WebControl.cook seulement). Ce drapeau
     * n'est **jamais** lu dans le corps JSON (WEB-B2) : un téléphone ne peut pas se dire « écran du robot ».
     */
    fun command(p: String, b: Map<String, Any?>, fromScreen: Boolean = false): WebBackend.Outcome? = when (p) {
        "/api/cook" -> cook(b, fromScreen)
        "/api/control" -> control(b)
        "/api/manual" -> manual(b)
        "/api/tare" -> { tare(); ok() }
        "/api/warm" -> warm(b)
        "/api/reminders" -> {
            val raw = b["reminders"]
            if (raw != null && (raw !is List<*> || raw.any { it !is Map<*, *> })) err(400, tr("Rappels invalides."))
            else store.addReminders((raw as? List<*>)?.map { it.obj() } ?: listOf(b))?.let { err(if (it == tr("Trop de rappels programmés (20 au plus).")) 409 else 400, it) } ?: ok()
        }
        "/api/reminders/delete" -> { store.deleteReminders(str(b["id"]), str(b["group"])); ok() }
        "/api/favorite" -> {
            val id = b["id"] as? String
            if (id == null || recipes.get(id) == null) err(404, tr("Recette introuvable"))
            else { recipes.setFavorite(id, truthy(b["on"])); ok() }
        }
        "/api/settings" -> { val s = store.saveSettings(b["settings"].obj()); WebBackend.Outcome(200, s) }
        "/api/ntfy-test" -> if (!store.ntfyOn()) err(409, tr("Active d'abord les alertes."))
            else { ntfy?.invoke("Bae Cuisine", tr("Test : les alertes arrivent bien sur ce téléphone."), 3); ok() }
        "/api/week" -> { val rev = store.saveWeek(b["week"]) { recipes.get(it) != null }; ok("rev" to rev) }
        "/api/notes" -> {
            val id = b["id"] as? String
            if (id == null || recipes.get(id) == null) err(404, tr("Recette introuvable"))
            else WebBackend.Outcome(200, linkedMapOf("ok" to true, "note" to store.note(id, b)))
        }
        "/api/recipes" -> saveRecipe(b["recipe"].obj())
        "/api/import/cookomix" -> importCookomix(str(b["url"]))
        "/api/reviews/forget" -> {
            // « Revérifier les réglages » d'une recette, ou de toutes : les réglages importés seront redemandés au lancement
            val id = b["id"] as? String
            when {
                b["all"] == true -> ok("recipes" to engine.reviews.clear("téléphone"))
                id != null && id.isNotEmpty() && id.length <= 200 -> ok("forgotten" to engine.reviews.forget(id, "téléphone"))
                else -> err(400, "Recette manquante.")
            }
        }
        "/api/recipes/delete" -> {
            val id = str(b["id"])
            if (!id.startsWith("user-")) err(400, tr("Seules tes recettes peuvent être supprimées."))
            else { recipes.deleteUser(id); store.bump(); ok() }
        }
        else -> null
    }

    // ------------------------------------------------------------------ export

    /**
     * **Export des données de l'utilisateur** (`GET /api/export`, téléphone appairé) : ce qu'il a lui-même
     * créé ou réglé sur ce robot, en un fichier qu'il garde. Lecture seule, rien n'est importé.
     *
     * Les recettes créées sont au format des fichiers de recettes (`RecipeCodec.FORMAT`), réutilisable tel
     * quel. Le canal des alertes ntfy n'est **pas** exporté : qui le connaît lit les alertes du robot, et un
     * fichier d'export se copie et se partage.
     */
    fun export(now: Long = System.currentTimeMillis()): Map<String, Any?> {
        val mine = recipes.userIds().mapNotNull { recipes.get(it) }
        val settings = LinkedHashMap(store.settingsJson(true)["settings"].obj())
        (settings["ntfy"] as? Map<*, *>)?.let { settings["ntfy"] = linkedMapOf("on" to it["on"], "topic" to "") }
        return linkedMapOf(
            "format" to EXPORT_FORMAT,
            "exportedAt" to now,
            "recipes" to linkedMapOf("format" to app.toque.core.recipes.RecipeCodec.FORMAT, "recipes" to mine.map { app.toque.core.recipes.RecipeCodec.toMap(it) }),
            "favorites" to recipes.favoriteIds().map { id -> linkedMapOf("id" to id, "title" to (recipes.get(id)?.title ?: "")) },
            "notes" to store.notesJson()["notes"],
            "week" to store.weekJson()["week"],
            "reminders" to store.remindersJson()["reminders"],
            "history" to store.historyJson()["history"],
            "settings" to settings,
        )
    }

    // ------------------------------------------------------------------ cuisson

    /** Dernier plan lancé par ce service (toutes les cuissons passent par ici) : de quoi savoir ce qu'un geste fera partir. */
    @Volatile private var lastPlan: CookPlan? = null

    private fun cook(b: Map<String, Any?>, fromScreen: Boolean): WebBackend.Outcome {
        val r0 = (b["id"] as? String)?.let { recipes.get(it) } ?: return err(404, tr("Recette introuvable"))
        val canon0 = recipes.getCanonical(r0.id) ?: r0
        val k = BowlLoad.factor(b["scale"])
        BowlLoad.check(canon0, k)?.let { return err(409, it) }
        val r = BowlLoad.scaled(r0, k)
        val rc = if (canon0 === r0) r else BowlLoad.scaled(canon0, k)
        val plan = if (rc === r) StepAnalysis.plan(r) else RecipeTranslator.translatePlan(StepAnalysis.plan(rc), r)
        val at = num(b["at"]).let { if (it.isNaN()) 0 else it.toInt().coerceIn(0, 500) }
        val left = num(b["remainingMs"]).let { if (it.isNaN()) 0L else it.toLong().coerceIn(0, 6 * 3_600_000L) }
        // Chauffe lancée d'ici (WEB-N2) : l'étape `at` si elle chauffe, et toute chauffe qui s'enchaînerait derrière
        // sans un geste de plus (Stop.AUTO) — y compris sur une reprise (`at` > 0), qui n'est qu'un « Reprendre »
        // de plus. Les chauffes situées après un arrêt « ajoute » ou « geste » sont jugées au moment où ce geste
        // est donné du téléphone ([control]), sur le bol tel qu'il est alors. L'écran du robot (WEB-N1) n'est pas
        // une chauffe à distance : la personne voit le bol, `Safety.kt` reste seul juge.
        if (!fromScreen && plan.steps.isNotEmpty()) {
            val i = at.coerceAtMost(plan.steps.size - 1)
            if (heats(plan.steps[i].machine) || (plan.steps[i].stop == Stop.AUTO && autoChainHeats(plan, i + 1)))
                remoteHeatRefusal(snapshot())?.let { return it }
        }
        // réglages importés (needsReview) pas encore vérifiés : le téléphone ou l'écran du robot les a montrés, l'utilisateur
        // a confirmé, et [reviewed] porte leurs empreintes. Le moteur décide sur sa propre liste (CookPlan.toCheck).
        val reviewed = if (b["reviewOk"] == true) b["reviewed"].list().filterIsInstance<String>().take(200) else null
        val e = engine.start(plan, truthy(b["hotBlendOk"]), if (fromScreen) "robot" else "téléphone", k, at, left, reviewed)
        if (e == null) lastPlan = plan
        if (e != CookEngine.REVIEW_REFUSAL) return e.toOutcome()
        // refus : la liste à montrer, calculée ici (le téléphone ne choisit pas ce qu'il fait vérifier)
        return WebBackend.Outcome(409, linkedMapOf("error" to e, "review" to plan.toCheck(engine.reviews.state).map {
            linkedMapOf("step" to it.index, "text" to it.text.take(300), "setting" to CookEngine.settingMap(it.machine), "print" to it.print)
        }))
    }

    /**
     * Commande de cuisson venue **du téléphone** (l'écran du robot appelle le moteur directement). Un geste qui
     * ferait partir une chauffe — « J'ai ajouté », « Reprendre », « Passer », un minuteur au bout duquel une
     * étape chauffante s'enchaîne — est une chauffe à distance (WEB-N2) : même garde que le lancement, jugée
     * sur le bol **maintenant**, avec ce qui vient d'y être versé. « Stop », « Pause », « Attendre » et
     * « Terminer » ne sont jamais retenus.
     */
    private fun control(b: Map<String, Any?>): WebBackend.Outcome {
        val action = str(b["action"])
        if (action in setOf("added", "resume", "skip", "timer") && controlWouldHeat(action)) remoteHeatRefusal(snapshot(), gesture = true)?.let { return it }
        return engine.control(action, (b["minutes"])?.let { num(it) }).toOutcome()
    }

    private fun controlWouldHeat(action: String): Boolean {
        val v = engine.view() ?: return false
        val plan = lastPlan
        // plan inconnu (ne devrait pas arriver) : on suppose qu'il chauffe, la garde décide
        if (plan == null || plan.id != v["recipeId"] || plan.steps.size != (v["steps"] as? Number)?.toInt()) return true
        val i = (v["step"] as? Number)?.toInt() ?: return true
        val phase = v["phase"]
        val waiting = phase == CookEngine.ADD || phase == CookEngine.HAND
        // hors de la phase où le geste a un sens, le moteur refuse lui-même, avec le bon message
        return when (action) {
            // le moteur fait tourner l'étape courante elle-même, puis ce qui s'enchaîne
            "added" -> if (phase == CookEngine.TIMER) autoChainHeats(plan, i + 1)
                else waiting && (heats(plan.steps.getOrNull(i)?.machine) || autoChainHeats(plan, i + 1))
            "resume" -> phase == CookEngine.PAUSED && (heats(plan.steps.getOrNull(i)?.machine) || autoChainHeats(plan, i + 1))
            "skip" -> waiting && autoChainHeats(plan, i + 1)
            // minuteur d'une étape « geste » : à son terme, l'étape suivante est entrée si elle part seule
            else -> phase == CookEngine.HAND && autoChainHeats(plan, i + 1)
        }
    }

    /**
     * ⚠ MODE MANUEL — une commande = une mini-recette d'une étape, lancée par le même moteur que les recettes :
     * couvercle fermé, limites Safety (safe), mixage chaud à confirmer ; MachineController revérifie tout.
     */
    private fun manual(b: Map<String, Any?>): WebBackend.Outcome {
        val m = when (val x = manualSetting(b)) { is String -> return err(400, x); else -> x as StepMachine }
        val s = snapshot()
        if (s.lidOpen) return err(409, tr("Ferme le couvercle avant de démarrer."))
        // `Snapshot.hot`, le verdict du contrôleur, et non `actualTempC >= 60` : sur une base qui annonce
        // 0 °C hors chauffe la comparaison est toujours fausse, de sorte que cette route laissait passer un
        // Turbo sur un bol bouillant et, surtout, ne marquait jamais le plan « mixage chaud » — le robot
        // refusait alors sans que le téléphone ait proposé la case à cocher qui permet de confirmer.
        // Le message ne cite une température que si c'en est une (`Snapshot.tempReadable`).
        // **Mesure chaude : refus sec.** Il y a un chiffre, rien à confirmer.
        if (m.program == StepProgram.TURBO && s.hot && s.tempReadable) return err(409,
            tr("Turbo refusé : le contenu est encore à %d °C (60 °C maximum).", s.actualTempC))
        // **Chaud seulement présumé : le Turbo se confirme**, comme le mixage rapide. Le refus sec d'avant
        // conseillait de « retirer le bol un instant » — un contresens (le retrait ne refroidit rien et ne
        // prouve rien) et, depuis le 28/12, une opération qui ne lève plus rien du tout : la présomption ne
        // tombe que sur déclaration **sur le robot**, où l'on voit dans le bol. D'ici on n'y voit pas ; ce
        // qu'on peut donner, c'est un accord pour cette action-ci.
        val hot = ((m.program == StepProgram.MANUAL && m.tempC == 0 && m.speed >= 4) ||
            m.program == StepProgram.KNEAD || m.program == StepProgram.TURBO) && s.hot
        val label = str(b["label"]).take(60)
        val text = label.ifEmpty { tr("Réglage manuel") }
        if (!RecipeCleaner.safe(Recipe(id = "manuel", title = "manuel", steps = listOf(Step(text, m))))) return err(400, tr("Réglage hors des limites de sécurité du robot."))
        // Après `safe` : un réglage hors limites reste un 400, il n'a pas à devenir un 409 de poids.
        if (heats(m)) remoteHeatRefusal(s)?.let { return it }
        // L'étape est marquée chaude (`CookStep.hot`) comme le fait l'analyse d'une recette : l'accord du
        // lancement vise ce geste-là, nommé, et non « toute étape machine d'un plan qui demandait un accord ».
        val plan = CookPlan("manuel", tr("Mode manuel · %s", label.ifEmpty { tr("réglage libre") }), listOf(CookStep(text, m, null, Stop.AUTO, hot, 0)), hot, 0)
        return engine.start(plan, truthy(b["hotBlendOk"]), "téléphone").also { if (it == null) lastPlan = plan }.toOutcome()
    }

    /**
     * ⚠ Refus propres aux chauffes **commandées à distance**, et à elles seules : trois raisons, dans cet
     * ordre, toutes en 409.
     *
     * 1. **Bol mesuré vide** : la règle commune de `Safety.kt`, celle de toutes les origines (écran du
     *    robot, recettes, programmes). La charge vient de `Snapshot.heatLoad`, seul endroit où cette
     *    traduction s'écrit : elle repose sur le verdict du contrôleur (`weightProvesLoad`) et surtout pas
     *    sur `weightKnown`, qui ne sait rien d'une tare — reconstruite ici, elle refusait sur un bol plein
     *    qu'on venait de tarer, alors que `startJob` l'acceptait.
     * 2. **Poids inconnu** : ce refus ne dit pas que le bol est vide, il dit que d'ici on ne peut pas le
     *    savoir. La règle commune se tait sur un poids inconnu, à juste titre — un refus fondé sur
     *    l'ignorance interdirait toute chauffe sur un Smart jamais calibré, et devant son robot
     *    l'utilisateur voit le bol. Personne ne le voit quand la commande vient du téléphone.
     * 3. **Moins de [Limits.MIN_HEAT_LOAD_G]** : ces 150 g ont toujours été l'exigence de cette route, et
     *    y restent. La règle locale ne juge, elle, qu'un zéro ([Limits.EMPTY_BOWL_G]) : faire fondre 80 g
     *    de beurre est une opération ordinaire devant le robot, mais « 99 min à 130 °C » lancé du
     *    téléphone sur 80 g, en étant sorti, ne l'est pas. Le seuil se tait quand le net ne prouve rien
     *    (bol taré sur le Connect, cf. 1) : refuser là-dessus était le défaut que
     *    `warmTrustsTheControllerVerdict…` garde.
     *
     * **Appelée aux seuls instants où une chauffe démarre d'ici** ([heats] : température, Vapeur ou
     * Rissoler) : `warm`, `manual`, `cook` quand l'étape de départ chauffe ou qu'une chauffe s'enchaîne
     * derrière sans geste, et `control` quand un geste du téléphone en fait partir une. Pas sur un mixage
     * à froid, qui n'a rien à prouver, ni pour une recette lancée sur l'écran du robot.
     *
     * Avant les trois : **référence de balance douteuse** (`scaleReferenceDoubtful`, net franchement négatif).
     * Le contrôleur publie alors `weightKnown = true` et `netLoadG = null`, et aucune des trois raisons ne
     * parlait : un bol plein taré par l'appli d'origine puis vidé lit −600 g, et la chauffe partait à vide.
     *
     * [gesture] : le refus vise un geste (« J'ai ajouté », « Reprendre »…) d'une recette **déjà lancée** —
     * le message ne dit donc pas de la lancer depuis le robot, mais d'y confirmer le geste.
     */
    private fun remoteHeatRefusal(s: Snapshot, gesture: Boolean = false): WebBackend.Outcome? {
        SafetyPolicy.checkDryHeatStart(s.heatLoad)?.let { return err(409, it.message, SafetyPolicy.DRY_HEAT) }
        if (s.scaleReferenceDoubtful) return err(
            409,
            tr("Balance douteuse : d'ici je ne peux pas savoir ce que contient le bol. Sur le robot, Robot › Entretien › « Peser le bol vide », puis réessaie."),
            WEIGHT_UNSUPERVISED,
        )
        if (!s.weightKnown) return err(
            409,
            tr("Poids inconnu : d'ici je ne peux pas voir si le bol est vide. Sur le robot, Robot › Entretien › « Peser le bol vide », puis réessaie."),
            WEIGHT_UNSUPERVISED,
        )
        // Le net **vrai** (`netLoadG`), jamais `weightG` : celui-ci porte le zéro logiciel posé par
        // « Zéro » en recette et retombe à 0 sur un bol plein. Inconnu, le seuil se tait — c'est le refus
        // de supervision juste au-dessus qui a déjà parlé.
        val net = s.netLoadG
        if (net != null && net < Limits.MIN_HEAT_LOAD_G) return err(
            409,
            if (gesture) tr("Chauffe à distance refusée : le bol contient moins de %d g et personne ne le surveille. Confirme sur le robot (ouvre puis referme le couvercle, ou touche le bouton de l'écran).", Limits.MIN_HEAT_LOAD_G)
            else tr("Chauffe à distance refusée : le bol contient moins de %d g et personne ne le surveille. Lance-la depuis l'écran du robot.", Limits.MIN_HEAT_LOAD_G),
            WEIGHT_UNSUPERVISED,
        )
        return null
    }

    /**
     * ⚠ MAINTIEN AU CHAUD À DISTANCE (accord explicite de l'utilisateur, 23/11) : réglage FIXÉ ici, jamais par le
     * téléphone : 60 °C, vitesse 1 sens inverse (remue sans hacher), 5 à 60 min. Bol en place, couvercle fermé,
     * contenu pesé (pas de chauffe à vide), aucune cuisson en cours ; Safety.kt revérifie tout.
     */
    private fun warm(b: Map<String, Any?>): WebBackend.Outcome {
        val min = num(b["minutes"]).let { if (it.isNaN()) 0 else Math.round(it).toInt() }
        if (min !in 5..60) return err(400, tr("Maintien au chaud : de 5 à 60 minutes."))
        val s = snapshot()
        if (!s.bowlDetected) return err(409, tr("Mets le bol en place."))
        if (s.lidOpen) return err(409, tr("Ferme le couvercle avant de démarrer."))
        // Chauffe à vide : la règle commune de `Safety.kt`, qui vaut désormais pour toutes les origines
        // (écran du robot, recettes, programmes) et plus seulement ici. Même statut 409 qu'avant, même
        // seuil ; ce qui change est qu'elle n'est plus refaite à la main sur un seuil recopié.
        // Le poids annoncé ne prouve plus la charge après une tare : le contrôleur le dit
        // (`netLoadG`), et la route s'y range au lieu de conclure « vide » d'un zéro fabriqué.
        remoteHeatRefusal(s)?.let { return it }
        val m = StepMachine(StepProgram.MANUAL, seconds = min * 60, speed = 1, tempC = 60, reverse = true)
        val text = tr("Maintien au chaud à 60 °C")
        if (!RecipeCleaner.safe(Recipe(id = "manuel", title = "manuel", steps = listOf(Step(text, m))))) return err(400, tr("Réglage hors des limites de sécurité du robot."))
        val plan = CookPlan("manuel", tr("Maintien au chaud · 60 °C"), listOf(CookStep(text, m, null, Stop.AUTO, false, 0)), false, 0)
        return engine.start(plan, false, "téléphone").also { if (it == null) lastPlan = plan }.toOutcome()
    }

    // ------------------------------------------------------------------ recettes créées

    private fun saveRecipe(b: Map<String, Any?>): WebBackend.Outcome {
        val drafts = ArrayList<ReviewMarks.Incoming>()
        for (x in b["steps"].list().take(40)) {
            val s = x as? Map<*, *> ?: continue
            val so = s.obj()
            val text = str(so["text"]).take(600)
            var machine: StepMachine? = null
            if (truthy(so["machine"])) {
                when (val m = manualSetting(so["machine"].obj())) { is String -> return err(400, m); else -> machine = m as StepMachine }
            }
            val w = so["weigh"].obj()
            val weigh = if (w.isNotEmpty() && num(w["grams"]) > 0) Weigh(str(w["label"]).take(40), Math.round(num(w["grams"])).toInt()) else null
            // marque « réglage à vérifier » : demandée par le brouillon (import), ou levée par une validation explicite
            if (text.isNotEmpty() || machine != null) drafts += ReviewMarks.Incoming(Step(text, machine, weigh), so["needsReview"] == true, so["reviewed"] == true)
        }
        val idIn = str(b["id"])
        val id = if (Regex("^user-[a-z0-9-]{1,40}$").matches(idIn)) idIn else "user-" + java.lang.Long.toString(System.currentTimeMillis(), 36)
        // ré-enregistrement : les marques de la version précédente restent sur les réglages inchangés (ReviewMarks)
        val steps = ReviewMarks.resolve(recipes.get(id)?.takeIf { it.source == RecipeSource.USER }, drafts)
        val items = b["ingredients"].list().take(60).map { it.obj() }.map {
            Ingredient(str(it["qty"]).take(12), str(it["unit"]).take(16), str(it["name"]).take(80), "")
        }.filter { it.name.isNotEmpty() }
        val servings = num(b["servings"]).let { if (it.isNaN() || it == 0.0) 4.0 else it }.coerceIn(1.0, 20.0).toInt()
        val r = Recipe(
            id = id, title = str(b["title"]).take(120).trim(), servings = servings,
            totalMinutes = num(b["totalMinutes"]).let { if (it.isNaN()) 0.0 else it }.coerceAtLeast(0.0).toInt(),
            difficulty = 1, source = RecipeSource.USER, image = "",
            tags = b["tags"].list().filterIsInstance<String>().take(10).map { it.take(30) },
            ingredients = listOf(IngredientGroup("", items)), steps = steps, author = tr("Moi"), notes = str(b["notes"]).take(1000),
        )
        if (r.title.isEmpty() || r.steps.isEmpty()) return err(400, tr("Il faut un titre et au moins une étape."))
        if (r.steps.none { it.machine != null }) return err(400, tr("Ajoute au moins une étape avec un réglage du robot."))
        if (!RecipeCleaner.safe(r)) return err(400, tr("Un réglage sort des limites de sécurité du robot (vitesse 3 max en chauffant, Turbo seulement à froid, 99 min max)."))
        // plafonds (mémoire du robot) : 150 recettes créées, 32 Ko de texte chacune
        val size = r.title.length + r.notes.length + r.steps.sumOf { it.text.length + 60 } + items.sumOf { it.name.length + it.qty.length + it.unit.length + 40 }
        if (size > 32_000) return err(413, tr("Recette trop longue (32 Ko de texte maximum)."))
        val ids = recipes.userIds()
        if (id !in ids && ids.size >= 150) return err(409, tr("150 recettes créées au maximum : supprimes-en une."))
        recipes.saveUser(r)
        store.bump()
        return ok("id" to id)
    }

    // ------------------------------------------------------------------ journal

    /** Ce que chaque commande a demandé, en clair (jamais le code d'appairage). */
    /** Résumé lisible pour le journal ; tout ce qui vient du téléphone est coupé (journal borné). */
    fun describe(p: String, m: Map<String, Any?>): String = describeRaw(p, m).take(300)

    private fun describeRaw(p: String, m: Map<String, Any?>): String {
        fun title(id: Any?) = (id as? String)?.take(200)?.let { recipes.get(it)?.title } ?: str(id).take(80)
        return when (p) {
            "/api/cook" -> {
                val k = BowlLoad.factor(m["scale"])
                "lancer « ${title(m["id"])} »" + (if (k != 1.0) " ×" + BowlLoad.jsNumber(k) else "") + (if (truthy(m["hotBlendOk"])) " (mixage chaud accepté)" else "") +
                    (if (m["reviewOk"] == true) " (réglages importés vérifiés)" else "")
            }
            "/api/control" -> "commande « ${str(m["action"])} »" + (if (m.containsKey("step")) " (étape ${num(m["step"]).toLong() + 1})" else "")
            "/api/manual" -> "mode manuel « " + str(m["label"]).take(60).ifEmpty { "réglage libre" } + " » : " + listOf(
                str(m["program"]),
                if (truthy(m["seconds"])) str(m["seconds"]) + " s" else if (truthy(m["pulses"])) str(m["pulses"]) + " coups" else "",
                if (truthy(m["speed"])) "vitesse " + str(m["speed"]) else "",
                if (truthy(m["tempC"])) str(m["tempC"]) + " °C" else "",
                if (truthy(m["reverse"])) "sens inverse" else "",
                if (m["accessory"] == "whisk") "fouet" else "",
            ).filter { it.isNotEmpty() }.joinToString(", ")
            "/api/tare" -> "balance remise à zéro"
            "/api/warm" -> "maintien au chaud 60 °C pendant " + str(m["minutes"]) + " min"
            "/api/reminders" -> "rappel programmé : " + ((m["reminders"] as? List<*>)?.mapNotNull { (it as? Map<*, *>)?.get("title")?.toString()?.take(60) }?.joinToString(" ; ") ?: str(m["title"]).take(60))
            "/api/reminders/delete" -> "rappel supprimé"
            "/api/favorite" -> (if (m["on"] == false) "retirer des favoris : " else "favori : ") + title(m["id"])
            "/api/settings" -> "réglages modifiés : " + m.keys.joinToString(", ")
            "/api/week" -> "semaine enregistrée"
            "/api/notes" -> "note sur « ${title(m["id"])} »"
            "/api/recipes" -> "recette enregistrée : « " + str(m["recipe"].obj()["title"]).take(60) + " »"
            "/api/recipes/delete" -> "recette supprimée : " + str(m["id"])
            "/api/reviews/forget" -> if (m["all"] == true) "toutes les vérifications de réglages oubliées" else "réglages à revérifier : « ${title(m["id"])} »"
            "/api/ntfy-test" -> "test d'alerte téléphone"
            else -> p
        }
    }

    companion object {
        /** Marque du fichier d'export des données (`GET /api/export`). */
        const val EXPORT_FORMAT = "bae-cuisine-donnees-1"

        /**
         * Un réglage chauffe : une température, ou un programme qui chauffe par lui-même (Vapeur : niveau 17,
         * Rissoler : niveau 19, cf. `Programs` dans Safety.kt) alors que son `tempC` vaut 0. À rapprocher de
         * `Setting.heated` dans core (règle partagée à créer là-bas, hors du périmètre web).
         */
        fun heats(m: StepMachine?): Boolean = m != null && (m.tempC > 0 || m.program == StepProgram.STEAM || m.program == StepProgram.TOAST)

        /** Une chauffe part-elle sans geste à partir de l'étape [from] (étapes enchaînées, Stop.AUTO) ? */
        private fun autoChainHeats(plan: CookPlan, from: Int): Boolean {
            var j = from
            while (j < plan.steps.size && plan.steps[j].stop == Stop.AUTO) { if (heats(plan.steps[j].machine)) return true; j++ }
            return false
        }

        private val TEMPS_OK = setOf(0, 37, 45, 50, 55, 60, 65, 70, 75, 80, 85, 90, 95, 100, 105, 110, 115, 120, 125, 130)

        /** Nombre ou chaîne numérique seulement (comme Setting.speed: Int) : pas de [5], true, null. NaN sinon. */
        private fun int(v: Any?): Double = when (v) {
            is Number -> Math.round(v.toDouble()).toDouble()
            is String -> if (v.isBlank()) Double.NaN else v.trim().toDoubleOrNull()?.let { Math.round(it).toDouble() } ?: Double.NaN
            else -> Double.NaN
        }

        /**
         * Réglage manuel demandé par le téléphone → réglage machine validé (types et bornes, manualSetting() du
         * simulateur). Renvoie un [StepMachine] ou le message d'erreur. Les règles croisées : RecipeCleaner.safe + Safety.kt.
         */
        fun manualSetting(b: Map<String, Any?>): Any {
            val program = str(b["program"])
            if (program == "turbo") {
                val n = int(b["pulses"])
                if (!(n >= 1 && n <= 10)) return tr("Turbo : de 1 à 10 impulsions.")
                if (b["accessory"] == "whisk") return tr("Pas de Turbo avec le fouet.")
                return StepMachine(StepProgram.TURBO, seconds = n.toInt(), speed = 10, pulses = n.toInt())
            }
            val seconds = int(b["seconds"])
            if (!(seconds >= 1)) return tr("Durée manquante.")
            val sec = seconds.coerceAtMost(1e6).toInt()
            when (program) {
                "petrir" -> return StepMachine(StepProgram.KNEAD, seconds = sec)
                "vapeur" -> return StepMachine(StepProgram.STEAM, seconds = sec)
                "rissoler" -> return StepMachine(StepProgram.TOAST, seconds = sec)
                "manuel" -> Unit
                else -> return tr("Programme inconnu.")
            }
            val speed = int(b["speed"])
            val t = b["tempC"]
            val tempC = if (t == null || t == 0L || t == "" || t == false || t == 0.0) 0.0 else int(t)
            if (!(speed >= 1 && speed <= 10)) return tr("Vitesse de 1 à 10.")
            if (tempC.isNaN() || tempC.toInt() !in TEMPS_OK) return tr("Température non proposée par le robot.")
            return StepMachine(StepProgram.MANUAL, seconds = sec, speed = speed.toInt(), tempC = tempC.toInt(), reverse = truthy(b["reverse"]),
                accessory = if (b["accessory"] == "whisk") Accessory.WHISK else Accessory.BLADE)
        }

        private fun ok(vararg extra: Pair<String, Any?>) = WebBackend.Outcome(200, linkedMapOf<String, Any?>("ok" to true).apply { putAll(extra) })
        /**
         * Refus de supervision de la route distante : « d'ici, je ne peux pas voir si le bol est vide ».
         * Distinct de `SafetyPolicy.DRY_HEAT`, qui affirme le bol vide, mesure à l'appui.
         */
        const val WEIGHT_UNSUPERVISED = "weight_unsupervised"

        /** [code] : raison lisible par la page, en plus du message. Absent quand il n'y en a pas. */
        fun err(status: Int, msg: String, code: String? = null) = WebBackend.Outcome(
            status, linkedMapOf<String, Any?>("error" to msg).apply { if (code != null) put("code", code) },
        )
        private fun String?.toOutcome() = if (this == null) ok() else err(409, this)
    }
}
