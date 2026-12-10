package app.toque.core.cook

import app.toque.core.recipes.Recipe
import app.toque.core.recipes.StepMachine
import app.toque.core.recipes.StepProgram
import app.toque.core.recipes.Weigh
import java.text.Normalizer
import java.util.Locale

/** Texte en minuscules sans accents (norm() de tools/web-dev/autonomie.js). */
object Norm {
    private val MARKS = Regex("[̀-ͯ]")
    fun of(s: String?): String =
        MARKS.replace(Normalizer.normalize((s ?: "").lowercase(Locale.ROOT), Normalizer.Form.NFD), "").replace("œ", "oe").replace("æ", "ae")
}

/** Type d'arrêt d'une étape : ajout (attente du poids/couvercle), geste « à toi », enchaînée, après la fin machine. */
object Stop {
    const val ADD = "add"
    const val HAND = "hand"
    const val AUTO = "auto"
    const val END = "end"
}

/** Étape prête pour la cuisson autonome. */
class CookStep(
    val text: String,
    val machine: StepMachine?,
    val weigh: Weigh?,
    val stop: String,
    /** Mixage d'un contenu chaud (à confirmer). */
    val hot: Boolean,
    val timerMinutes: Int,
    val origText: String = "",
    val origWeighLabel: String = "",
)

/** Recette analysée : ce que le moteur de cuisson déroule. */
class CookPlan(
    val id: String,
    val title: String,
    val steps: List<CookStep>,
    val hotBlend: Boolean,
    /** Arrêts après le premier réglage machine (le chargement initial est attendu). */
    val stops: Int,
    val origTitle: String = "",
)

/** Portage d'analyze() de tools/web-dev/autonomie.js : type d'arrêt de chaque étape. */
object StepAnalysis {
    private val ADD_RE = Regex("""\b(ajout\w*|mettre|mets|verser|incorpor\w*|remettre|inserer|disposer|placer|peser|racler|retirer|vider|transvaser|parsemer|etaler|laver|deposer)\b""")
    private val BEFORE_RE = Regex("""^(si necessaire,?\s*)?(pousser|repousser|racler|installer|poser|fermer|couvrir|verifier|gouter|controler|ouvrir)\b|si necessaire|si besoin|sinon|le cas echeant""")
    private val STOP_WORDS = setOf("pour", "avec", "dans", "frais", "fraiche", "fraiches", "entier", "entiere", "cuits", "cuites", "moyenne", "gousse", "gousses",
        "feuilles", "feuille", "branche", "pincee", "bouquet", "bouquets", "poignee", "tranches", "tiges", "sachet", "morceaux", "liquide", "froid", "froide",
        "bien", "petit", "petits", "petite", "grosse", "gros", "rouge", "rouges", "vert", "verte", "verts", "blanc", "blanche", "noir", "noire", "concassees",
        "concasse", "seche", "seches", "nature", "fondu", "facultatif", "extrait")
    private val H_RE = Regex("""(\d+)\s*h\s*(\d+)?""")
    private val MIN_RE = Regex("""(\d+)\s*(?:a\s*\d+\s*)?min""")
    private val H_CTX = Regex("(laisser|reposer|lever|refrigerer|reserver|four|cuire)")
    private val MIN_CTX = Regex("(laisser|reposer|lever|refrigerer|reserver|four|cuire|couvrir)")
    private val SPLIT = Regex("[^a-z]+")
    private val PLURAL = Regex("(s|x)$")

    private fun stems(r: Recipe): List<String> {
        val out = LinkedHashSet<String>()
        for (i in r.allIngredients) for (w in Norm.of(i.name).split(SPLIT))
            if (w.length >= 4 && w !in STOP_WORDS) out += w.replace(PLURAL, "")
        return out.toList()
    }

    fun minutesIn(text: String): Int {
        val t = Norm.of(text)
        H_RE.find(t)?.let { m -> if (H_CTX.containsMatchIn(t)) return m.groupValues[1].toInt() * 60 + (m.groupValues[2].toIntOrNull() ?: 0) }
        MIN_RE.find(t)?.let { m -> if (MIN_CTX.containsMatchIn(t)) return m.groupValues[1].toInt() }
        return 0
    }

    fun plan(r: Recipe): CookPlan {
        val steps = r.steps
        val st = stems(r)
        val lastMachine = steps.indexOfLast { it.machine != null }
        val firstMachine = steps.indexOfFirst { it.machine != null }
        var content = 22
        var hotBlend = false
        val out = steps.mapIndexed { i, s ->
            val t = Norm.of(s.text)
            val verb = ADD_RE.containsMatchIn(t)
            val mentions = st.any { t.contains(it) }
            val m = s.machine
            val stop = when {
                m != null && m.program == StepProgram.TURBO -> Stop.HAND
                m != null -> {
                    val prev = steps.getOrNull(i - 1)
                    val loadedBefore = prev != null && prev.machine == null && (prev.weigh != null || ADD_RE.containsMatchIn(Norm.of(prev.text)))
                    // geste à faire AVANT que le moteur tourne (poser le batteur, racler, vérifier) : arrêt, pas d'enchaînement
                    if (i == firstMachine && !loadedBefore) Stop.ADD
                    else if (s.weigh != null || verb || mentions) Stop.ADD
                    else if (BEFORE_RE.containsMatchIn(t)) Stop.HAND else Stop.AUTO
                }
                i > lastMachine -> Stop.END
                else -> if (s.weigh != null || verb) Stop.ADD else Stop.HAND
            }
            var hot = false
            if (m != null) {
                if (((m.program == StepProgram.MANUAL && m.tempC == 0 && m.speed >= 4) || m.program == StepProgram.KNEAD) && content >= 60) { hot = true; hotBlend = true }
                if (m.tempC != 0) content = m.tempC else if (m.program == StepProgram.STEAM) content = 100 else if (m.program == StepProgram.TOAST) content = 130
            }
            CookStep(s.text, m, s.weigh, stop, hot, if (m != null) 0 else minutesIn(s.text))
        }
        val stops = out.withIndex().count { (i, s) -> i > firstMachine && (s.stop == Stop.ADD || s.stop == Stop.HAND) }
        return CookPlan(r.id, r.title, out, hotBlend, stops)
    }
}
