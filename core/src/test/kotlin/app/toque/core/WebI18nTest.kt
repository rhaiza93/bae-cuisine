package app.toque.core

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * La page du téléphone traduit par T("…") avec les dictionnaires de i18n.js (en, de). Un texte sans
 * entrée reste en français sur un téléphone réglé en anglais ou en allemand : chaque texte littéral
 * passé à T(), y compris les deux branches d'un T(cond ? "a" : "b", …), doit avoir les deux.
 */
class WebI18nTest {
    private val web = File("../app/src/main/assets/web")
    private val str = """"((?:[^"\\]|\\.)*)""""
    private val single = Regex("""\bT\(\s*$str""")
    private val choice = Regex("""\bT\([^"()]*\?\s*$str\s*:\s*$str""")
    private val entry = Regex("""^\s*$str\s*:\s*$str,?\s*$""")

    private fun unescape(s: String) = s.replace(Regex("""\\(.)""")) { m ->
        when (val c = m.groupValues[1]) { "n" -> "\n"; "t" -> "\t"; else -> c }
    }

    private fun texts(src: String): Set<String> {
        val keys = LinkedHashSet<String>()
        single.findAll(src).forEach { keys += unescape(it.groupValues[1]) }
        choice.findAll(src).forEach { keys += unescape(it.groupValues[1]); keys += unescape(it.groupValues[2]) }
        return keys
    }

    /** Clés des blocs `en: {` et `de: {` de DICT (le bloc LABELS qui suit n'en fait pas partie). */
    private fun dictionaries(): Map<String, Set<String>> {
        val lines = File(web, "i18n.js").readLines()
        val en = lines.indexOf("    en: {")
        val de = lines.indexOf("    de: {")
        val end = lines.indexOfFirst { it.startsWith("  const LABELS") }
        assertTrue("blocs en/de introuvables dans i18n.js", en in 0 until de && de < end)
        fun keys(from: Int, to: Int) = lines.subList(from, to).mapNotNull { entry.find(it)?.groupValues?.get(1)?.let(::unescape) }.toSet()
        return mapOf("en" to keys(en, de), "de" to keys(de, end))
    }

    @Test fun everyPageTextIsTranslated() {
        val keys = texts(File(web, "app.js").readText())
        assertTrue("aucun T(\"…\") trouvé dans app.js", keys.size > 100)
        for ((lang, dict) in dictionaries()) {
            val missing = keys.filter { it !in dict }
            assertTrue("textes de app.js sans traduction « $lang » dans i18n.js :\n" + missing.joinToString("\n"), missing.isEmpty())
        }
    }

    @Test fun choiceBranchesAreBothRead() {
        val keys = texts("""T(n > 1 ? "{0} recettes" : "{0} recette", n); T("Seul")""")
        assertTrue(keys.toString(), keys.containsAll(listOf("{0} recettes", "{0} recette", "Seul")))
    }
}
