package app.toque.ui

import android.content.Context
import app.toque.Prefs
import app.toque.core.i18n.tr
import app.toque.core.machine.HomeApp
import app.toque.core.machine.RootShell
import java.io.File

/**
 * « Ouvrir Bae au démarrage du robot » : désigne (ou rend) l'écran d'accueil Android.
 *
 * Pourquoi c'est un réglage **dans Bae** et pas une étape du script d'installation : le robot n'a
 * aucun bouton matériel. Une appli d'accueil qui ne démarre pas laisse un écran dont on ne sort
 * plus. Le réglage n'est donc atteignable que depuis une Bae qui tourne — elle a par construction
 * déjà démarré une fois — et jamais écrit par le PC sur une Bae qui n'a jamais été lancée.
 *
 * Le filet anti-enfermement est posé par `tools/robot/set-home.sh` : un script de démarrage Magisk,
 * indépendant de Bae, qui rend l'accueil à l'appli d'origine si Bae n'a ni écrit son témoin ni été
 * l'activité à l'écran deux minutes après un démarrage, puis tant qu'il est installé, si Bae compte trois
 * plantages à la suite (`app.toque.CrashStreak`, fichier `bae-crashes`). [markAlive] est ce que Bae lui
 * répond, après `CrashStreak.ALIVE_AFTER_MS` d'écran.
 *
 * **Le script est lancé en root** : il ne vient donc pas de `/data/local/tmp`, qui appartient à
 * l'utilisateur `shell` et où un chemin fixe peut être remplacé d'avance par un lien symbolique
 * (leçon déjà écrite dans `core/.../update/RootInstall.kt`, et d'autant plus vraie que le filet
 * laisse ADB joignable en Wi-Fi). Il voyage **dans l'APK**, donc signé avec elle, et Bae le recopie
 * à chaque appel dans son propre dossier privé (`/data/data/app.toque/files` ; le fichier sort en
 * 0600 sous l'umask de l'appli, le dossier n'étant de toute façon pas traversable par `shell`) avant
 * de le lancer.
 */
object HomeScreenSetting {

    /** Le script dans l'APK (app/build.gradle.kts le recopie depuis tools/robot/set-home.sh). */
    private const val ASSET = "robot/set-home.sh"

    /** Où Bae le dépose avant de le lancer : son dossier privé (0600), pas /data/local/tmp. */
    private fun script(context: Context) = File(context.filesDir, "set-home.sh")

    /** Le filet, tel que `set-home.sh` l'installe. */
    private const val GUARD = "/data/adb/service.d/bae-home.sh"

    /**
     * Ligne que seul un filet **complet et à jour** contient — la même que `GUARD_MARK` dans
     * `set-home.sh`, dernière ligne du filet, dans sa surveillance des plantages. On ne se contente pas
     * de l'existence du fichier : un `bae-home.sh` tronqué ou vide se présenterait comme un filet et ne
     * rattraperait rien. Un filet d'une version précédente (sans surveillance des plantages) ne l'a pas
     * non plus : [repairGuard] le remplace au lancement suivant.
     */
    private const val GUARD_MARK = "BAE_HOME_V3"

    /** Bae a affiché son écran : le filet anti-enfermement n'a pas à rendre l'accueil. */
    fun markAlive(context: Context) {
        try {
            File(context.filesDir, HomeApp.ALIVE_FILE).writeText("1")
        } catch (_: Throwable) {
            // sans conséquence : le filet regarde aussi qui est à l'écran avant de rendre l'accueil
        }
    }

    /** Ce vers quoi le robot démarre en ce moment. Jamais déduit d'une commande muette. */
    fun current(prefs: Prefs): HomeApp.Home {
        val r = RootShell.run(HomeApp.RESOLVE_COMMAND)
        if (!r.ok) return HomeApp.Home.UNKNOWN
        return HomeApp.read(r.out, prefs.vendorPackage)
    }

    /** Le filet est-il réellement en place, entier ? Constaté, jamais supposé d'un script muet. */
    fun guardInstalled(): Boolean =
        RootShell.run("grep -q $GUARD_MARK $GUARD && echo oui").out.contains("oui")

    /**
     * Retire le filet sans toucher à l'accueil. Seulement quand l'accueil a été **relu** comme celui de
     * l'appli d'origine (`VendorReturn`) : le filet n'y protège plus rien et rallumerait ADB en Wi-Fi à
     * chaque démarrage.
     */
    fun dropGuard() {
        RootShell.run("rm -f $GUARD")
    }

    /**
     * Demande que le robot démarre sur Bae ([on] vrai) ou sur l'appli d'origine de **ce** robot.
     * Renvoie `null` si tout s'est bien passé, sinon le message à montrer.
     *
     * Trois conditions, toutes constatées sur l'appareil : le script a rendu un code de succès,
     * l'accueil relu est bien celui demandé, et — quand c'est Bae — le filet est en place. Un seul
     * des trois qui manque et on ne dit **pas** que c'est fait : un message vert au-dessus d'un robot
     * sans filet est pire qu'une erreur, parce que son propriétaire arrête de chercher.
     */
    fun set(context: Context, prefs: Prefs, on: Boolean): String? {
        val file = try {
            script(context).also { f ->
                context.assets.open(ASSET).use { input -> f.outputStream().use { input.copyTo(it) } }
            }
        } catch (e: Throwable) {
            return tr("Script d'accueil illisible dans l'application : %s", e.message ?: "")
        }
        val stock = HomeApp.target(prefs.vendorPackage, stockActivity(prefs))
            ?: return tr("L'appli d'origine de ce robot n'est pas identifiée : rien n'a été changé.")
        val path = file.absolutePath
        val cmd = if (on) "sh $path ${HomeApp.BAE_COMPONENT} $stock" else "sh $path $stock"
        if (on) markAlive(context)
        val r = RootShell.run(cmd, 30_000)
        val said = (r.out + "\n" + r.err).trim().lines().lastOrNull { it.isNotBlank() }.orEmpty()
        return when (HomeApp.verdict(r.ok, current(prefs), on, !on || guardInstalled())) {
            HomeApp.Verdict.DONE -> null
            HomeApp.Verdict.HOME_UNCHANGED -> tr("L'écran d'accueil n'a pas changé. %s", said)
            HomeApp.Verdict.SCRIPT_ERROR -> tr("L'écran d'accueil a changé, mais le robot a signalé une erreur. %s", said)
            // Bae est l'accueil sans filet : on ne laisse pas le robot ainsi, on rend l'accueil
            // nous-mêmes, et on le relit avant de dire ce qui s'est passé.
            HomeApp.Verdict.NO_GUARD -> {
                RootShell.run("sh $path $stock", 30_000)
                if (current(prefs) == HomeApp.Home.STOCK) {
                    tr("Le filet de secours n'a pas pu être installé : le robot a été laissé sur l'appli d'origine, pas sur Bae Cuisine. %s", said)
                } else {
                    tr("Danger : Bae Cuisine est l'écran d'accueil SANS filet de secours, et l'accueil n'a pas pu être rendu. Depuis un PC : adb connect <IP>:5555 puis adb shell \"su -c 'cmd package set-home-activity %s'\". %s", stock, said)
                }
            }
        }
    }

    /**
     * Bae est l'accueil mais aucun filet entier n'est en place (Magisk réinstallé, qui vide `service.d` ;
     * coupure secteur pendant une écriture ; fichier supprimé) : réinstallé par le même chemin que le
     * réglage, qui rend l'accueil à l'appli d'origine s'il ne peut pas poser le filet. Renvoie la ligne
     * de journal, ou `null` s'il n'y avait rien à faire.
     */
    fun repairGuard(context: Context, prefs: Prefs): String? {
        if (!HomeApp.needsGuardRepair(current(prefs), guardInstalled())) return null
        return set(context, prefs, true)?.let { "filet d'accueil absent, réparation ratée : $it" } ?: "filet d'accueil absent : réinstallé"
    }

    /**
     * L'activité d'accueil de l'appli d'origine, quand elle est connue pour ce robot.
     *
     * Rien de connu ici : `set-home-activity` sait retrouver l'accueil d'un paquet seul, et on préfère le laisser
     * chercher plutôt qu'inventer un nom de classe. La tranche qui apporte `BoardModel` la renseignera pour les
     * robots où elle a été constatée.
     */
    @Suppress("UNUSED_PARAMETER")
    private fun stockActivity(prefs: Prefs): String? = null
}
