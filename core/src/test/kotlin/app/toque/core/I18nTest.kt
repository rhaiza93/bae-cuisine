package app.toque.core

import app.toque.core.i18n.I18n
import app.toque.core.i18n.Language
import app.toque.core.i18n.tr
import app.toque.core.machine.Accessory
import app.toque.core.machine.JobKind
import app.toque.core.machine.LinkState
import app.toque.core.machine.PauseReason
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Vérifie les fichiers de langue (app/src/main/assets/lang/<code>.json) par rapport aux textes
 * passés à tr()/trKey() dans le code : l'anglais doit être complet ; toute langue ne doit contenir
 * que des textes existants, avec les mêmes paramètres (%s, %d…). Un texte manquant reste en français.
 */
class I18nTest {
    @After fun reset() {
        I18n.install(emptyList())
        I18n.select("fr")
    }

    private val roots = listOf(File("src/main/kotlin"), File("../app/src/main/kotlin"))
    private val langDir = File("../app/src/main/assets/lang")
    private val call = Regex("""\btr(?:Key)?\(\s*""")
    private val placeholder = Regex("""%(?:\d+\$)?[-#+ 0,(]*\d*(?:\.\d+)?[a-zA-Z%]""")

    private fun languageFiles(): List<Language> {
        assertTrue("dossier introuvable : ${langDir.absolutePath}", langDir.isDirectory)
        return langDir.listFiles()!!.filter { it.name.endsWith(".json") }.sortedBy { it.name }
            .map { I18n.parse(it.name.removeSuffix(".json"), it.readText()) }
    }

    /** Textes du code → fichiers où ils apparaissent. */
    private fun sourceKeys(): Map<String, MutableList<String>> {
        val keys = LinkedHashMap<String, MutableList<String>>()
        for (root in roots) {
            assertTrue("dossier introuvable : ${root.absolutePath}", root.isDirectory)
            root.walk().filter { it.extension == "kt" }.forEach { f ->
                val src = f.readText()
                for (m in call.findAll(src)) {
                    var i = m.range.last + 1
                    if (src[i] != '"') continue
                    val key = StringBuilder()
                    while (true) {
                        val (raw, end) = literal(src, i)
                        assertTrue("gabarit \$ dans un texte à traduire (${f.name}) : $raw", !Regex("""(?<!\\)\$[{A-Za-z_]""").containsMatchIn(raw))
                        key.append(unescape(raw))
                        var k = end
                        while (src[k].isWhitespace()) k++
                        if (src[k] == '+') {
                            k++
                            while (src[k].isWhitespace()) k++
                            if (src[k] == '"') { i = k; continue }
                        }
                        break
                    }
                    keys.getOrPut(key.toString()) { ArrayList() } += f.name
                }
            }
        }
        return keys
    }

    private fun literal(src: String, start: Int): Pair<String, Int> {
        var j = start + 1
        val b = StringBuilder()
        while (true) {
            val ch = src[j]
            if (ch == '\\') { b.append(src, j, j + 2); j += 2; continue }
            if (ch == '"') break
            b.append(ch); j++
        }
        return b.toString() to j + 1
    }

    private fun unescape(s: String): String {
        val b = StringBuilder()
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            if (ch == '\\') {
                b.append(when (s[i + 1]) { 'n' -> '\n'; 't' -> '\t'; 'r' -> '\r'; else -> s[i + 1] })
                i += 2
            } else { b.append(ch); i++ }
        }
        return b.toString()
    }

    private fun params(s: String) = placeholder.findAll(s).map { it.value }.toList()

    @Test fun languageFilesMatchTheCode() {
        val keys = sourceKeys()
        assertTrue("trop peu de textes trouvés (${keys.size})", keys.size > 300)
        val files = languageFiles()
        assertTrue("lang/en.json manquant", files.any { it.code == "en" })
        assertTrue("lang/de.json manquant", files.any { it.code == "de" })
        for (l in files) {
            val unknown = l.texts.keys.filter { it !in keys }
            assertEquals("${l.code}.json : textes inconnus dans le code :\n" + unknown.joinToString("\n"), 0, unknown.size)
            val bad = l.texts.filter { (fr, t) -> params(fr) != params(t) }
            assertEquals("${l.code}.json : paramètres différents :\n" + bad.entries.joinToString("\n"), 0, bad.size)
            val missing = keys.keys.filter { it !in l.texts }
            if (l.code == "en" || l.code == "de") assertEquals("${l.code}.json : textes sans traduction :\n" + missing.joinToString("\n"), 0, missing.size)
            else if (missing.isNotEmpty()) println("${l.code}.json : ${missing.size} texte(s) restent en français")
        }
    }

    @Test fun switchingLanguage() {
        I18n.install(languageFiles())
        val en = I18n.find("en")!!
        assertEquals("English", en.name)
        I18n.select("en")
        assertEquals("Settings", tr("Réglages"))
        assertEquals("When heating, speed 3 maximum", tr("En chauffe, vitesse %d maximum", 3))
        val labels: () -> List<String> = {
            Accessory.values().map { it.label } + JobKind.values().map { it.label } +
                LinkState.values().map { it.label } + PauseReason.values().map { it.label }
        }
        val english = labels()
        I18n.select("fr")
        val french = labels()
        assertEquals(french.map { en.texts[it] }, english)
        val de = I18n.find("de")!!
        assertEquals("Deutsch", de.name)
        I18n.select("de")
        assertEquals("Einstellungen", tr("Réglages"))
        assertEquals(french.map { de.texts[it] }, labels())
        I18n.select("fr")
        assertEquals("Réglages", tr("Réglages"))
        assertEquals("Pétrir", JobKind.KNEAD.label)
    }

    @Test fun languageSetting() {
        I18n.install(listOf(I18n.parse("en", """{"_name":"English","Réglages":"Settings"}"""),
            I18n.parse("de", """{"_name":"Deutsch","Réglages":"Einstellungen"}""")))
        assertEquals(listOf("fr", "de", "en"), I18n.languages.map { it.code })
        assertEquals("fr", I18n.resolve("auto", "fr").code)
        assertEquals("de", I18n.resolve("auto", "de").code)
        assertEquals("en", I18n.resolve("auto", "ja").code)
        assertEquals("en", I18n.resolve(null, "en").code)
        assertEquals("fr", I18n.resolve("fr", "en").code)
        assertEquals("de", I18n.resolve("de", "fr").code)
        assertEquals("fr", I18n.resolve("xx", "en").code)
        I18n.select("de")
        assertEquals("Einstellungen", tr("Réglages"))
        assertEquals("Recettes", tr("Recettes"))
    }

    /**
     * Textes affichés sur l'écran du robot sans passer par tr(). Les anciens sont listés dans
     * src/test/resources/textes-hors-tr.txt (à vider peu à peu) ; un nouveau fait échouer le test, et un texte
     * corrigé doit être retiré de la liste. Repérés : premier argument texte de toast(), confirm(), Ui.text(),
     * Ui.button(), Ui.chip(), Ui.toggleChip(), setText(), affectations `.text = "…"` et `override val title = "…"`.
     */
    @Test fun noNewScreenTextOutsideTr() {
        val found = screenTextsOutsideTr()
        File("build").mkdirs()
        File("build/textes-hors-tr.txt").writeText(found.joinToString("\n", postfix = "\n"))
        val known = File(knownOutsideTr).readLines().filter { it.isNotBlank() && !it.startsWith("#") }.toSet()
        val added = found.filter { it !in known }
        assertEquals("Textes affichés hors tr() : les passer par tr(\"…\") et ajouter leur traduction dans en.json " +
            "(fichier<TAB>texte) :\n" + added.joinToString("\n"), 0, added.size)
        val fixed = known.filter { it !in found }
        assertEquals("Textes déjà traduits ou disparus : les retirer de $knownOutsideTr :\n" + fixed.joinToString("\n"), 0, fixed.size)
    }

    private val knownOutsideTr = "src/test/resources/textes-hors-tr.txt"
    private val shownText = Regex("""(?:\b(?:toast|confirm|setText)\(\s*|\bUi\.(?:text|button|chip|toggleChip)\(\s*\w+\s*,\s*|\.text\s*=\s*|\boverride val title(?:\s*:\s*String)?\s*=\s*)"""")

    /** « Fichier.kt<TAB>texte brut » pour chaque texte repéré dans l'interface du robot (app/…/ui). */
    private fun screenTextsOutsideTr(): List<String> {
        val ui = File("../app/src/main/kotlin/app/toque/ui")
        assertTrue("dossier introuvable : ${ui.absolutePath}", ui.isDirectory)
        val out = ArrayList<String>()
        ui.walk().filter { it.extension == "kt" }.sortedBy { it.path }.forEach { f ->
            val src = f.readText()
            for (m in shownText.findAll(src)) {
                val (raw, _) = literal(src, m.range.last)
                // gabarits retirés (${…}, $nom) : seul le texte écrit en dur compte
                val plain = raw.replace(Regex("""\$\{[^}]*\}?"""), "").replace(Regex("""\$\w+"""), "")
                if (plain.any { it.isLetter() }) out += f.name + "\t" + raw
            }
        }
        return out.distinct()
    }

    /** Un fichier de langue mal formé ne fait jamais planter un message (la boucle moteur en construit). */
    @Test fun badTranslationFallsBackToFrench() {
        I18n.install(listOf(Language("xx", "Test", mapOf("Liaison interrompue : %s" to "Link lost: %d"))))
        I18n.select("xx")
        assertEquals("Liaison interrompue : câble", tr("Liaison interrompue : %s", "câble"))
    }

    /** À la lecture, une traduction dont les paramètres ne correspondent pas est écartée. */
    @Test fun parseDropsTranslationsWithOtherPlaceholders() {
        val l = I18n.parse("xx", """{"_name":"Test","A %s":"B %d","C %d":"D %d","E %s %d":"F %d"}""")
        assertEquals(null, l.texts["A %s"])
        assertEquals("D %d", l.texts["C %d"])
        assertEquals(null, l.texts["E %s %d"])
    }
}
