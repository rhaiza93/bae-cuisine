package app.toque

import java.io.File

/**
 * Plantages de l'interface **à la suite**, sans vie saine entre eux.
 *
 * Fichier `files/bae-crashes`, deux lignes : le compteur, puis l'instant du dernier plantage sur
 * l'horloge `elapsedRealtime` (monotone, remise à zéro au démarrage du robot ; jamais l'horloge
 * murale, qui saute de 1970 à aujourd'hui à la mise à l'heure).
 *
 * Trois lecteurs :
 * - `app.toque.ui.MainActivity` : à partir de [SAFE_MODE_AT], mode sans échec (sortie de secours
 *   proposée à l'écran, synchro de nuit suspendue) ;
 * - le gestionnaire de plantage de [ToqueApp] : deux plantages à moins de [RELAUNCH_WINDOW_MS] sur
 *   le même démarrage = une boucle, on ne relance pas ;
 * - `bae-home.sh` (root, filet anti-enfermement écrit par `tools/robot/set-home.sh`) : lit la
 *   **première ligne seule** et rend l'accueil à l'appli d'origine au-delà de son seuil.
 *
 * Le compteur n'est remis à zéro que par [healthy], appelé après plusieurs minutes d'écran sans
 * plantage : afficher son écran une fois ne prouve pas qu'on est utilisable.
 */
class CrashStreak(private val file: File) {

    /** Plantages à la suite depuis la dernière vie saine. */
    val count: Int get() = read().first

    /** L'interface a planté plusieurs fois de suite : on propose la sortie de secours, rien de lourd ne démarre. */
    val safeMode: Boolean get() = count >= SAFE_MODE_AT

    /**
     * Enregistre un plantage survenu à [nowElapsed] (`SystemClock.elapsedRealtime()`).
     * Renvoie vrai si le précédent date de moins de [RELAUNCH_WINDOW_MS] **sur ce démarrage** :
     * l'appelant ne doit alors pas relancer l'interface.
     */
    fun record(nowElapsed: Long): Boolean {
        val (n, last) = read()
        val recent = n > 0 && last in 0..nowElapsed && nowElapsed - last < RELAUNCH_WINDOW_MS
        write(n + 1, nowElapsed)
        return recent
    }

    /** L'interface a vécu assez longtemps sans planter. */
    fun healthy() {
        if (count != 0) write(0, 0)
    }

    private fun read(): Pair<Int, Long> = try {
        val lines = if (file.isFile) file.readLines() else emptyList()
        val n = lines.getOrNull(0)?.trim()?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        val t = lines.getOrNull(1)?.trim()?.toLongOrNull() ?: -1L
        n to t
    } catch (_: Throwable) {
        0 to -1L
    }

    private fun write(n: Int, t: Long) {
        try {
            // dossier privé de l'appli : un renommage suffit à ne jamais laisser un fichier à moitié écrit
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText("$n\n$t\n")
            if (!tmp.renameTo(file)) { file.writeText("$n\n$t\n"); tmp.delete() }
            // lisible par root seulement en pratique (dossier 0700) ; rien à ouvrir de plus
        } catch (_: Throwable) {
            // jamais d'exception depuis un gestionnaire de plantage
        }
    }

    companion object {
        /** Nom du fichier dans `filesDir` ; `set-home.sh` lit `/data/data/app.toque/files/<FILE>`. */
        const val FILE = "bae-crashes"
        const val RELAUNCH_WINDOW_MS = 10_000L
        /** Plantages à la suite à partir desquels Bae propose de revenir à l'appli d'origine (le filet agit à 3). */
        const val SAFE_MODE_AT = 2
        /** Vie sans plantage après laquelle le compteur repart de zéro. */
        const val HEALTHY_AFTER_MS = 180_000L
        /** Vie sans plantage après laquelle Bae écrit le témoin du filet (`bae-alive`). */
        const val ALIVE_AFTER_MS = 30_000L
    }
}
