package app.toque.core.recipes

import app.toque.core.json.Json

/**
 * Import d'une recette publique de cookomix.com (idée de la communauté).
 * Les pages de recette décrivent la recette en schema.org (`application/ld+json`) : titre, portions, temps,
 * ingrédients (« Chocolat noir - 200 grammes ») et étapes. Les réglages Thermomix écrits dans les étapes
 * (« 15 sec/vitesse 10 », « 5 min/100°C/vitesse 1 ») sont reconnus ensuite par l'appli, puis passent par les
 * limites de sécurité du robot comme toute recette créée.
 */
object Cookomix {
    data class Imported(
        val title: String,
        val servings: Int,
        val totalMinutes: Int,
        /** « 200 g Chocolat noir » : quantité et unité en tête, comme une recette collée. */
        val ingredients: List<String>,
        val steps: List<String>,
        val image: String?,
        val source: String,
    )

    private val URL_RE = Regex("""^https://(www\.)?cookomix\.com/recettes/[a-z0-9][a-z0-9-]{0,150}/?$""")

    /** Seules les pages de recette de cookomix.com sont acceptées : le robot ne va chercher rien d'autre. */
    fun normalize(url: String): String? {
        val u = url.trim().substringBefore('#').substringBefore('?')
        if (!URL_RE.matches(u) || u.contains("/categories/")) return null
        return u.replace("://cookomix.com", "://www.cookomix.com").let { if (it.endsWith("/")) it else "$it/" }
    }

    fun parse(html: String, source: String): Imported? {
        val recipe = blocks(html).firstNotNullOfOrNull { findRecipe(it) } ?: return null
        val title = text(recipe["name"]).ifBlank { return null }
        val ingredients = (recipe["recipeIngredient"] as? List<*>).orEmpty().mapNotNull { (it as? String)?.let(::ingredient) }.filter { it.isNotBlank() }
        val steps = instructions(recipe["recipeInstructions"]).map { robot(clean(it)) }.filter { it.isNotBlank() && !THERMOMIX_ONLY.containsMatchIn(it) }
        if (steps.isEmpty()) return null
        val shortTitle = title.replace(Regex("""\s+(au|avec le|avec)\s+thermomix\b""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s*thermomix\b""", RegexOption.IGNORE_CASE), "").trim()
        val yieldText = text(recipe["recipeYield"].let { if (it is List<*>) it.firstOrNull() else it })
        return Imported(
            title = shortTitle.ifBlank { title },
            servings = Regex("""\d+""").find(yieldText)?.value?.toIntOrNull()?.coerceIn(1, 20) ?: 4,
            totalMinutes = minutes(text(recipe["totalTime"])).takeIf { it > 0 } ?: (minutes(text(recipe["prepTime"])) + minutes(text(recipe["cookTime"]))),
            ingredients = ingredients,
            steps = steps,
            image = image(recipe["image"]),
            source = source,
        )
    }

    // le gobelet doseur posé sur le couvercle n'a pas d'équivalent à garder comme étape
    private val THERMOMIX_ONLY = Regex("""^(ajoute[rz]? le couvercle|retire[rz]? le gobelet|placer le gobelet|mettre le gobelet)""", RegexOption.IGNORE_CASE)

    private fun blocks(html: String): List<Any?> =
        Regex("""<script[^>]*application/ld\+json[^>]*>(.*?)</script>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
            .findAll(html).mapNotNull { m -> try { Json.parse(m.groupValues[1].trim()) } catch (_: Throwable) { null } }.toList()

    @Suppress("UNCHECKED_CAST")
    private fun findRecipe(node: Any?): Map<String, Any?>? = when (node) {
        is Map<*, *> -> {
            val m = node as Map<String, Any?>
            val type = m["@type"]
            if (type == "Recipe" || (type is List<*> && "Recipe" in type)) m else findRecipe(m["@graph"])
        }
        is List<*> -> node.firstNotNullOfOrNull { findRecipe(it) }
        else -> null
    }

    private fun instructions(v: Any?): List<String> = when (v) {
        is String -> v.split(Regex("""\n+""")).map { it.trim() }
        is List<*> -> v.flatMap { s ->
            when (s) {
                is String -> listOf(s)
                is Map<*, *> -> if (s["itemListElement"] != null) instructions(s["itemListElement"]) else listOf(text(s["text"]).ifBlank { text(s["name"]) })
                else -> emptyList()
            }
        }
        else -> emptyList()
    }

    private val UNITS = listOf(
        Regex("""^kilogrammes?$""", RegexOption.IGNORE_CASE) to "kg", Regex("""^grammes?$""", RegexOption.IGNORE_CASE) to "g",
        Regex("""^millilitres?$""", RegexOption.IGNORE_CASE) to "ml", Regex("""^centilitres?$""", RegexOption.IGNORE_CASE) to "cl",
        Regex("""^décilitres?$""", RegexOption.IGNORE_CASE) to "dl", Regex("""^litres?$""", RegexOption.IGNORE_CASE) to "l",
    )

    /** « Chocolat noir - 200 grammes » → « 200 g Chocolat noir » ; « Sel » reste « Sel ». */
    fun ingredient(raw: String): String {
        val s = clean(raw)
        val cut = s.lastIndexOf(" - ")
        if (cut < 0) return s
        val name = s.substring(0, cut).trim()
        val amount = s.substring(cut + 3).trim()
        if (amount.isEmpty()) return name
        val m = Regex("""^(\d+(?:[.,]\d+)?|\d+/\d+)\s*(.*)$""").find(amount) ?: return "$name ($amount)"
        val unit = m.groupValues[2].trim()
        val short = UNITS.firstOrNull { it.first.matches(unit) }?.second ?: unit
        return listOf(m.groupValues[1], short, name).filter { it.isNotEmpty() }.joinToString(" ")
    }

    /**
     * Réglage du robot écrit dans le texte d'une étape (« 15 sec/vitesse 10 », « 5 min 30 sec/80°C/vitesse 1 »,
     * « Turbo », « pétrir 2 min ») : même lecture que l'appli téléphone (parseSetting dans app.js), ramené dans les
     * limites du robot. null : étape à la main (four, « préchauffer à 180 °C »…).
     */
    private val OVEN = Regex("""\b(four|enfourn\w*|prechauff\w*)\b""")
    // « 1 h 30 min », « 1 h 30 », « 0,5 h » ; pas « 1 h 90 °C » (90 est la température), pas le « 5 h » de « 0,5 h »
    private val HOURS = Regex("""(?<![\d,.])(\d+)(?:[,.](\d+))?\s*(?:heures?|h)(?![a-z])(?:\s*(\d{1,2})(?!\d)(?!\s*°|\s*degres?)(?!\s*(?:s|sec|secondes?)\b)(?:\s*(?:min|minutes|mn)\b)?)?""")
    private val MINUTES = Regex("""(?<![\d,.])(\d+(?:[.,]\d+)?)\s*(min|minutes|mn)\b""")
    private val SECONDS = Regex("""(?<![\d,.])(\d+)\s*(s|sec|secondes?)\b""")
    private val TEMP = Regex("""(\d{2,3})\s*(?:°|degres?\b)""")
    private val SPEED = Regex("""vitesse\s*(\d+)""")
    private val TURBO = Regex("""turbo""")
    private val NO_TURBO = Regex("""\b(sans|pas|jamais)\s+(\w+\s+){0,2}turbo""")

    fun setting(text: String): StepMachine? {
        val t = java.text.Normalizer.normalize(text.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("""\p{M}+"""), "")
        // four : jamais un réglage du robot, même à basse température (« Enfourner 25 min à 120° »)
        if (OVEN.containsMatchIn(t)) return null
        // plusieurs réglages dans l'étape (« 5 sec/vitesse 7, puis 3 min/100°C/vitesse 1 ») : rien de fusionné, à la main
        if (SPEED.findAll(t).count() > 1 || TEMP.findAll(t).count() > 1) return null
        val hr = HOURS.find(t)
        // la correspondance des heures est effacée (mêmes positions) pour lire le reste
        val rest = if (hr == null) t else t.replaceRange(hr.range, " ".repeat(hr.value.length))
        val mins = MINUTES.findAll(rest).toList()
        val secs = SECONDS.findAll(rest).toList()
        // « reposer 4 h, puis cuire 10 min » : des durées séparées ne s'additionnent jamais, étape à la main
        if (mins.size > 1 || secs.size > 1 || (hr != null && (mins.isNotEmpty() || secs.isNotEmpty()))) return null
        val mn = mins.firstOrNull()
        val sc = secs.firstOrNull()
        // les secondes ne comptent qu'accolées aux minutes (« 5 min 30 sec »)
        if (mn != null && sc != null && (sc.range.first <= mn.range.last || rest.substring(mn.range.last + 1, sc.range.first).isNotBlank())) return null
        val max = 24 * 3600L
        // texte hostile (nombres géants) : borné avant toute multiplication, jamais d'exception
        val hourSec = hr?.let {
            val h = "${it.groupValues[1]}.${it.groupValues[2].ifEmpty { "0" }}".toDoubleOrNull() ?: return null
            Math.round(minOf(h, 24.0) * 3600) + (it.groupValues[3].toLongOrNull() ?: 0) * 60
        } ?: 0
        val minSec = mn?.let { Math.round(minOf(it.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null, 24.0 * 60) * 60) } ?: 0
        val secSec = sc?.let { (it.groupValues[1].toLongOrNull() ?: return null).coerceAtMost(max) } ?: 0
        val seconds = (hourSec + minSec + secSec).coerceIn(0, max).toInt()
        val temp = TEMP.find(t)?.groupValues?.get(1)?.toInt()
        val sp = SPEED.find(t)?.groupValues?.get(1)?.toIntOrNull()
        if (TURBO.containsMatchIn(t.replace(NO_TURBO, " "))) return StepMachine(StepProgram.TURBO, pulses = (if (seconds > 0) seconds else 2).coerceIn(1, 10))
        if (Regex("""petri|malax""").containsMatchIn(t) && seconds > 0) return StepMachine(StepProgram.KNEAD, seconds.coerceAtMost(120))
        if (Regex("""vapeur|varoma""").containsMatchIn(t) && seconds > 0) return StepMachine(StepProgram.STEAM, seconds.coerceAtMost(99 * 60))
        if (seconds == 0 || (sp == null && temp == null)) return null
        var tempC = if (temp != null) Math.round(temp / 5.0).toInt() * 5 else 0
        if (tempC > 130) return null   // four : pas un réglage du robot
        if (tempC in 1..44) tempC = if ((temp ?: 0) <= 41) 37 else 45
        val reverse = t.contains("inverse")
        var speed = (sp ?: 1).coerceIn(1, 10)
        if (tempC > 0 || reverse) speed = minOf(3, speed)
        return StepMachine(StepProgram.MANUAL, seconds.coerceAtMost((if (speed > 6) 15 else 99) * 60), speed, tempC, reverse)
    }

    /** « le bol du Thermomix » → « le bol du robot ». */
    private fun robot(s: String): String =
        Regex("""\b(du|le|au|ton|votre) Thermomix\b""", RegexOption.IGNORE_CASE).replace(s) { it.groupValues[1] + " robot" }

    /** « PT1H20M » → 80. */
    fun minutes(iso: String): Int {
        val m = Regex("""^P(?:(\d+)D)?T?(?:(\d+)H)?(?:(\d+)M)?""").find(iso.trim()) ?: return 0
        val (d, h, mi) = m.destructured
        return (d.toIntOrNull() ?: 0) * 1440 + (h.toIntOrNull() ?: 0) * 60 + (mi.toIntOrNull() ?: 0)
    }

    private fun image(v: Any?): String? = when (v) {
        is String -> v
        is List<*> -> v.firstNotNullOfOrNull { image(it) }
        is Map<*, *> -> v["url"] as? String
        else -> null
    }?.takeIf { it.startsWith("https://") }

    private fun text(v: Any?): String = clean(v as? String ?: v?.toString() ?: "")

    /** Balises, entités HTML courantes et espaces. */
    private fun clean(s: String): String = s
        .replace(Regex("""<[^>]+>"""), " ")
        .replace("&nbsp;", " ").replace("&#039;", "'").replace("&rsquo;", "’").replace("&amp;", "&")
        .replace("&quot;", "\"").replace("&lt;", "<").replace("&gt;", ">").replace("&deg;", "°")
        .replace(Regex("""\s+"""), " ").trim()
}
