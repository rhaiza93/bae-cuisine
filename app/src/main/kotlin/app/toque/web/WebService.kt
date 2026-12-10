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
import app.toque.core.machine.Snapshot
import app.toque.core.recipes.Ingredient
import app.toque.core.recipes.IngredientGroup
import app.toque.core.recipes.Recipe
import app.toque.core.recipes.RecipeCleaner
import app.toque.core.recipes.RecipeSource
import app.toque.core.recipes.RecipeTranslator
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

    fun command(p: String, b: Map<String, Any?>): WebBackend.Outcome? = when (p) {
        "/api/cook" -> cook(b)
        "/api/control" -> engine.control(str(b["action"]), (b["minutes"])?.let { num(it) }).toOutcome()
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
        "/api/recipes/delete" -> {
            val id = str(b["id"])
            if (!id.startsWith("user-")) err(400, tr("Seules tes recettes peuvent être supprimées."))
            else { recipes.deleteUser(id); store.bump(); ok() }
        }
        else -> null
    }

    // ------------------------------------------------------------------ cuisson

    private fun cook(b: Map<String, Any?>): WebBackend.Outcome {
        val r0 = (b["id"] as? String)?.let { recipes.get(it) } ?: return err(404, tr("Recette introuvable"))
        val canon0 = recipes.getCanonical(r0.id) ?: r0
        val k = BowlLoad.factor(b["scale"])
        BowlLoad.check(canon0, k)?.let { return err(409, it) }
        val r = BowlLoad.scaled(r0, k)
        val rc = if (canon0 === r0) r else BowlLoad.scaled(canon0, k)
        val plan = if (rc === r) StepAnalysis.plan(r) else RecipeTranslator.translatePlan(StepAnalysis.plan(rc), r)
        val at = num(b["at"]).let { if (it.isNaN()) 0 else it.toInt().coerceIn(0, 500) }
        val left = num(b["remainingMs"]).let { if (it.isNaN()) 0L else it.toLong().coerceIn(0, 6 * 3_600_000L) }
        return engine.start(plan, truthy(b["hotBlendOk"]), if (b["screen"] == true) "robot" else "téléphone", k, at, left).toOutcome()
    }

    /**
     * ⚠ MODE MANUEL — une commande = une mini-recette d'une étape, lancée par le même moteur que les recettes :
     * couvercle fermé, limites Safety (safe), mixage chaud à confirmer ; MachineController revérifie tout.
     */
    private fun manual(b: Map<String, Any?>): WebBackend.Outcome {
        val m = when (val x = manualSetting(b)) { is String -> return err(400, x); else -> x as StepMachine }
        val s = snapshot()
        if (s.lidOpen) return err(409, tr("Ferme le couvercle avant de démarrer."))
        if (m.program == StepProgram.TURBO && s.actualTempC >= 60) return err(409, tr("Turbo refusé : le contenu est encore à %d °C (60 °C maximum).", s.actualTempC))
        val hot = ((m.program == StepProgram.MANUAL && m.tempC == 0 && m.speed >= 4) || m.program == StepProgram.KNEAD) && s.actualTempC >= 60
        val label = str(b["label"]).take(60)
        val text = label.ifEmpty { tr("Réglage manuel") }
        if (!RecipeCleaner.safe(Recipe(id = "manuel", title = "manuel", steps = listOf(Step(text, m))))) return err(400, tr("Réglage hors des limites de sécurité du robot."))
        val plan = CookPlan("manuel", tr("Mode manuel · %s", label.ifEmpty { tr("réglage libre") }), listOf(CookStep(text, m, null, Stop.AUTO, false, 0)), hot, 0)
        return engine.start(plan, truthy(b["hotBlendOk"]), "téléphone").toOutcome()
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
        if (s.weightG < 150) return err(409, tr("Le bol semble vide : pas de chauffe à vide (150 g minimum)."))
        val m = StepMachine(StepProgram.MANUAL, seconds = min * 60, speed = 1, tempC = 60, reverse = true)
        val text = tr("Maintien au chaud à 60 °C")
        if (!RecipeCleaner.safe(Recipe(id = "manuel", title = "manuel", steps = listOf(Step(text, m))))) return err(400, tr("Réglage hors des limites de sécurité du robot."))
        val plan = CookPlan("manuel", tr("Maintien au chaud · 60 °C"), listOf(CookStep(text, m, null, Stop.AUTO, false, 0)), false, 0)
        return engine.start(plan, false, "téléphone").toOutcome()
    }

    // ------------------------------------------------------------------ recettes créées

    private fun saveRecipe(b: Map<String, Any?>): WebBackend.Outcome {
        val steps = ArrayList<Step>()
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
            if (text.isNotEmpty() || machine != null) steps += Step(text, machine, weigh)
        }
        val idIn = str(b["id"])
        val id = if (Regex("^user-[a-z0-9-]{1,40}$").matches(idIn)) idIn else "user-" + java.lang.Long.toString(System.currentTimeMillis(), 36)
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
                "lancer « ${title(m["id"])} »" + (if (k != 1.0) " ×" + BowlLoad.jsNumber(k) else "") + (if (truthy(m["hotBlendOk"])) " (mixage chaud accepté)" else "")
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
            "/api/ntfy-test" -> "test d'alerte téléphone"
            else -> p
        }
    }

    companion object {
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
        fun err(status: Int, msg: String) = WebBackend.Outcome(status, linkedMapOf("error" to msg))
        private fun String?.toOutcome() = if (this == null) ok() else err(409, this)
    }
}
