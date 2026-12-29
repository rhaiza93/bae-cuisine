package app.toque.core.update

/**
 * Commandes root de l'installation silencieuse (Updater.installRoot), sans Android pour pouvoir les tester.
 *
 * Pourquoi un dossier neuf : `/data/local/tmp` appartient à l'utilisateur `shell` (adb). Un chemin fixe comme
 * l'ancien `/data/local/tmp/bae-maj.apk` pouvait être remplacé d'avance par un lien symbolique, et `cat … >` lancé
 * en root aurait écrit l'APK dans n'importe quel fichier du système. Ici :
 * - le dossier a un nom aléatoire (choisi par l'appli, hexadécimal) et `mkdir` échoue s'il existe déjà, lien compris ;
 * - on entre dedans (`cd`) puis on vérifie qu'il appartient bien à root (`[ -O . ]`) : à partir de là, tout est
 *   écrit par chemin relatif dans CE dossier, même s'il était renommé entre-temps ; personne d'autre n'y écrit (711) ;
 * - `set -C` (noclobber) : `>` ne remplace jamais un fichier existant ;
 * - le dossier est effacé après `pm install` (ou au délai dépassé, par [kill] puis la fin du script).
 * Pas de `mktemp -d` : absent du toybox de certains Android 6, et le busybox de Magisk n'est pas dans le PATH de `su`.
 * Seulement `mkdir`, `chmod`, `cd`, `cat`, `[`, `kill`, `wait` : présents dans le mksh/toybox d'Android 6.
 * Le dossier reste lisible par Android (711 / fichier 644) : c'est le service d'installation qui lit l'APK.
 */
object RootInstall {
    const val BASE = "/data/local/tmp"
    /** Ligne écrite dans le journal quand `pm install` a vraiment rendu la main (avec son code). */
    const val END = "== fin"

    /** Dossier de l'installation ; [random] : hexadécimal tiré par l'appli (rien du fichier reçu n'entre dans la commande). */
    fun dir(random: String): String {
        require(random.length in 8..64 && random.all { it in '0'..'9' || it in 'a'..'f' }) { "nom aléatoire invalide" }
        return "$BASE/bae-maj-$random"
    }

    private fun quote(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    /** Crée le dossier, y copie l'APK (maj.apk) ; affiche `ok` si tout s'est bien passé. */
    fun copy(src: String, dir: String): String =
        "set -C; umask 022; mkdir ${quote(dir)} && chmod 711 ${quote(dir)} && cd ${quote(dir)} && [ -O . ] && " +
            "cat ${quote(src)} > maj.apk && chmod 644 maj.apk && echo ok"

    /**
     * Recompile l'appli en code natif. Android 8.1 installe avec le filtre `quicken` (propriété
     * `pm.dexopt.install`), et sous ce filtre l'interpréteur du MT8167 rend `null` pour des constantes de
     * texte bien présentes dans le dex : mesuré sur le robot, `Réglages` plante sous `quicken` et s'ouvre
     * sous `speed`, même APK. La recompilation ne survit pas à une réinstallation (`pm install` repart du
     * filtre d'installation), d'où son enchaînement ici après chaque `pm install`.
     * Rien à forcer sur le Connect : son Android 6 compile déjà tout en natif à l'installation. La commande
     * y est au pire inconnue, et [start] l'enchaîne avec `;` en jetant sa sortie : un échec n'arrête rien.
     */
    fun compile(pkg: String): String = "cmd package compile -f -m speed ${quote(pkg)}"

    /**
     * Lance `pm install` en arrière-plan (Android arrête Bae pendant l'installation ; [launch] la relance) :
     * pid de pm dans `pid`, sortie dans `log`, puis [END] et le code quand pm a fini ; l'APK est effacé aussitôt, le
     * journal [KEEP_LOG_S] s après (l'appli le relit toutes les 2 s), puis le dossier entier.
     * [compile] tourne entre la fin de pm et [launch], si pm a rendu 0 : l'appli est alors déjà arrêtée par
     * Android, et elle redémarre donc d'emblée en natif (13 s mesurées sur le SKMS 1200 A1). Recompiler après
     * un refus de pm ne ferait que recompiler la version déjà installée, c'est donc une garde de confort.
     */
    fun start(dir: String, launch: String, pkg: String): String =
        "cd ${quote(dir)} && [ -O . ] && (set -C; pm install -r ${quote("$dir/maj.apk")} > log 2>&1 & echo \$! > pid; wait \$!; " +
            "R=\$?; echo \"$END \$R\" >> log; rm -f maj.apk; [ \$R = 0 ] && ${compile(pkg)}; " +
            "sleep 1; $launch > /dev/null 2>&1; sleep $KEEP_LOG_S; cd /; rm -rf ${quote(dir)}) " +
            "< /dev/null > /dev/null 2>&1 &"

    /** Durée de vie du journal après la fin de pm (l'appli l'efface elle-même dès qu'elle l'a lu). */
    const val KEEP_LOG_S = 20

    /** Journal de pm (vide si le dossier a déjà été effacé). */
    fun read(dir: String): String = "cat ${quote("$dir/log")} 2>/dev/null"

    /** Délai dépassé : arrête pm ; le script finit alors (ligne [END]) et efface le dossier. */
    fun kill(dir: String): String = "kill \$(cat ${quote("$dir/pid")} 2>/dev/null) 2>/dev/null; echo ok"

    /** Efface le dossier (copie ratée, fin de pm lue). */
    fun remove(dir: String): String = "rm -rf ${quote(dir)}"

    enum class State { RUNNING, FAILED, ENDED }

    /** Où en est pm d'après son journal : échec lisible, fini (sans échec lisible) ou en cours. */
    fun state(log: String): State = when {
        log.contains("Failure") || log.contains("Error") -> State.FAILED
        log.contains(END) -> State.ENDED
        else -> State.RUNNING
    }
}

/**
 * **ADB par le Wi-Fi (port 5555) : seulement sur un adbd qui exige une clé autorisée.** Avec
 * `ro.adb.secure` différent de 1, adbd accepte n'importe quel PC sans lui demander de clé : ouvrir le
 * port, c'est ouvrir un shell (et `su`) à tout le réseau local. Même règle que le filet d'accueil
 * (`tools/robot/set-home.sh`) ; l'appli la tient aussi, sans quoi son interrupteur la contournait. Couper le
 * port reste toujours permis.
 */
object AdbWifi {
    /** [adbSecure] : la valeur lue de `getprop ro.adb.secure` (null si illisible). */
    fun mayEnable(adbSecure: String?): Boolean = adbSecure?.trim() == "1"
}
