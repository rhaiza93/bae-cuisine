package app.toque

import android.content.Context
import app.toque.core.i18n.tr
import app.toque.core.i18n.trKey
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Journal du robot (Réglages > Journal, et sur le téléphone) : chaque action, chaque refus de sécurité,
 * chaque changement d'état et chaque incohérence détectée, pour retrouver un bug après coup.
 *
 * - Un fichier par jour dans filesDir/journal/AAAA-MM-JJ.txt, une ligne par entrée :
 *   « 2026-11-22 14:03:12.123 A [machine] message » (I = info, A = attention, E = erreur).
 *   Les lignes qui suivent en commençant par une tabulation prolongent l'entrée (trace d'un plantage).
 * - Écrit par les deux processus (interface et « :machine ») : ajout en fin de fichier, pas de verrou partagé.
 * - Nettoyage automatique : les jours plus vieux que [retentionDays] sont supprimés (1 à 90 jours, 7 par défaut),
 *   et le dossier ne dépasse jamais [MAX_TOTAL] octets ; au-delà de [MAX_DAY] dans la journée, seules les
 *   alertes et erreurs sont encore écrites (une boucle bavarde ne remplit pas la mémoire du robot).
 * - La durée de conservation est dans journal/jours.txt (lisible par les deux processus).
 */
class Logbook(context: Context) {
    enum class Level(val letter: Char, val key: String) {
        INFO('I', trKey("Info")), WARN('A', trKey("Attention")), ERROR('E', trKey("Erreur"));
        val label: String get() = tr(key)
    }

    data class Entry(val time: String, val level: Level, val tag: String, val message: String) {
        fun line() = "$time ${level.letter} [$tag] $message"
    }

    private val dir: File = File(context.filesDir, "journal").apply { mkdirs() }
    private val conf = File(dir, "jours.txt")
    private val external: File? = try { context.getExternalFilesDir(null) } catch (_: Throwable) { null }
    private val day = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT)
    private val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.ROOT)
    @Volatile private var lastPurge = 0L

    init {
        // ancien format (journal.txt / journal.1.txt à la racine) : remplacé
        try {
            File(context.filesDir, "journal.txt").delete()
            File(context.filesDir, "journal.1.txt").delete()
        } catch (_: Throwable) {
        }
        purge()
    }

    var retentionDays: Int
        get() = try { conf.readText().trim().toInt().coerceIn(1, 90) } catch (_: Throwable) { DEFAULT_DAYS }
        set(v) {
            try { conf.writeText(v.coerceIn(1, 90).toString()) } catch (_: Throwable) {}
            purge()
        }

    fun write(tag: String, line: String) = add(Level.INFO, tag, line)
    fun warn(tag: String, line: String) = add(Level.WARN, tag, line)
    fun error(tag: String, line: String) = add(Level.ERROR, tag, line)

    fun crash(tag: String, error: Throwable) {
        val sw = StringWriter()
        error.printStackTrace(PrintWriter(sw))
        add(Level.ERROR, tag, "PLANTAGE : $sw")
    }

    private val saturated = HashSet<String>()

    @Synchronized
    fun add(level: Level, tag: String, message: String) {
        try {
            val now = Date()
            if (now.time - lastPurge > PURGE_EVERY_MS) purge()
            val f = File(dir, day.format(now) + ".txt")
            if (level == Level.INFO && f.length() > MAX_DAY) return
            // attention/erreur aussi bornées (3 Mo par jour) : un téléphone qui enchaîne les refus ne remplit pas le disque
            if (f.length() > MAX_DAY_ALL) {
                if (!saturated.contains(f.name)) { saturated += f.name; f.appendText("${stamp.format(now)} A [journal] journal du jour saturé : la suite n'est plus notée\n") }
                return
            }
            // une entrée = une ligne ; les lignes suivantes d'un texte long (trace) sont indentées
            val clean = message.trimEnd().replace("\r", "").lines().joinToString("\n\t").take(MAX_ENTRY)
            f.appendText("${stamp.format(now)} ${level.letter} [${tag.take(24)}] $clean\n")
        } catch (_: Throwable) {
        }
    }

    /** Supprime les jours trop vieux, puis les plus anciens tant que le dossier est trop gros. */
    @Synchronized
    fun purge() {
        lastPurge = System.currentTimeMillis()
        try {
            val limit = day.format(Date(System.currentTimeMillis() - (retentionDays - 1) * DAY_MS))
            files().filter { it.name.removeSuffix(".txt") < limit }.forEach { it.delete() }
            var left = files()
            while (left.size > 1 && left.sumOf { it.length() } > MAX_TOTAL) {
                left.first().delete()
                left = files()
            }
        } catch (_: Throwable) {
        }
    }

    private fun files(): List<File> =
        (dir.listFiles { f -> DAY_FILE.matches(f.name) } ?: emptyArray()).sortedBy { it.name }

    /** Les [max] dernières entrées, de la plus récente à la plus ancienne, filtrées par niveau minimal et texte. */
    fun entries(min: Level = Level.INFO, query: String = "", max: Int = 400): List<Entry> {
        val out = ArrayList<Entry>()
        val q = query.trim().lowercase(Locale.ROOT)
        for (f in files().asReversed()) {
            val lines = try { f.readLines() } catch (_: Throwable) { continue }
            val more = ArrayList<String>()
            for (i in lines.indices.reversed()) {
                val l = lines[i]
                if (l.startsWith("\t")) { more.add(0, l.substring(1)); continue }
                val e = parse(l, more)
                more.clear()
                if (e == null || e.level.ordinal < min.ordinal) continue
                if (q.isNotEmpty() && !e.line().lowercase(Locale.ROOT).contains(q)) continue
                out += e
                if (out.size >= max) return out
            }
        }
        return out
    }

    private fun parse(l: String, more: List<String>): Entry? {
        val m = LINE.matchEntire(l) ?: return null
        val lv = Level.values().firstOrNull { it.letter == m.groupValues[2][0] } ?: Level.INFO
        val msg = if (more.isEmpty()) m.groupValues[4] else m.groupValues[4] + "\n" + more.joinToString("\n")
        return Entry(m.groupValues[1], lv, m.groupValues[3], msg)
    }

    /** Nombre d'entrées par niveau sur toute la période conservée (pour le résumé). */
    fun counts(): Map<Level, Int> {
        val c = Level.values().associateWith { 0 }.toMutableMap()
        for (f in files()) try {
            f.forEachLine { l ->
                LINE.matchEntire(l)?.let { m -> Level.values().firstOrNull { it.letter == m.groupValues[2][0] }?.let { c[it] = (c[it] ?: 0) + 1 } }
            }
        } catch (_: Throwable) {
        }
        return c
    }

    /** Taille occupée, en octets. */
    fun size(): Long = files().sumOf { it.length() }

    /** Tout le journal conservé, du plus ancien au plus récent (export). */
    fun fullText(): String = buildString {
        append("Journal Bae best bae cuisine · exporté le ${stamp.format(Date())} · conservation $retentionDays jour(s)\n")
        append("Niveaux : I = info, A = attention, E = erreur\n\n")
        for (f in files()) try { append(f.readText()) } catch (_: Throwable) {}
    }

    /**
     * Copie le journal dans le stockage de l'appli accessible par USB / adb
     * (Android/data/app.toque/files/journal-AAAA-MM-JJ-HHmm.txt) et renvoie le fichier, ou null.
     */
    fun export(): File? = try {
        val base = external ?: dir
        // on ne garde que les 3 derniers exports
        (base.listFiles { f -> f.name.startsWith("journal-") && f.name.endsWith(".txt") } ?: emptyArray())
            .sortedBy { it.name }.dropLast(2).forEach { it.delete() }
        val out = File(base, "journal-" + SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.ROOT).format(Date()) + ".txt")
        out.writeText(fullText())
        out
    } catch (_: Throwable) {
        null
    }

    /** Affichage texte brut, du plus ancien au plus récent (compatibilité). */
    fun read(maxChars: Int = 60_000): String {
        val text = entries(max = 2000).asReversed().joinToString("\n") { it.line() }
        return if (text.length > maxChars) text.substring(text.length - maxChars) else text
    }

    @Synchronized
    fun clear() {
        files().forEach { it.delete() }
        add(Level.INFO, "journal", "journal effacé")
    }

    companion object {
        const val DEFAULT_DAYS = 7
        const val MAX_DAY = 1_500_000L       // ~1,5 Mo d'infos par jour, ensuite alertes et erreurs seulement
        const val MAX_DAY_ALL = 3_000_000L   // plafond absolu par jour (alertes et erreurs comprises)
        const val MAX_TOTAL = 6_000_000L     // ~6 Mo pour tout le journal
        const val MAX_ENTRY = 8_000
        private const val DAY_MS = 24L * 3600 * 1000
        private const val PURGE_EVERY_MS = 30L * 60 * 1000
        private val DAY_FILE = Regex("""\d{4}-\d{2}-\d{2}\.txt""")
        private val LINE = Regex("""^(\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}\.\d{3}) ([IAE]) \[([^\]]*)\] (.*)$""")
    }
}
