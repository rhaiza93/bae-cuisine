package app.toque

import android.content.Context
import android.content.SharedPreferences
import app.toque.core.machine.BoardModel
import app.toque.core.machine.NO_EMPTY_BOWL_REF
import app.toque.core.i18n.I18n
import app.toque.core.i18n.tr
import app.toque.core.i18n.trKey
import app.toque.machine.HardwareProbe
import java.io.File
import java.io.FileOutputStream

/**
 * Réglages persistants, lisibles par les deux processus (interface et machine).
 * Écriture synchrone (commit) : le processus machine relit le fichier juste après.
 */
class Prefs(context: Context) {
    @Suppress("DEPRECATION")
    private val p: SharedPreferences = context.getSharedPreferences("toque", Context.MODE_MULTI_PROCESS)
    // Écrit par le processus :machine : un fichier à lui, pour ne jamais réécrire « toque » avec une
    // copie périmée des réglages de l'interface.
    @Suppress("DEPRECATION")
    private val m: SharedPreferences = context.getSharedPreferences("toque-machine", Context.MODE_MULTI_PROCESS)

    enum class Mode(val key: String, private val fr: String) {
        DEMO("demo", trKey("Démo (base simulée)")),
        TWIN("twin", trKey("Jumeau numérique (PC)")),
        HARDWARE("hardware", trKey("Machine réelle"));

        val label: String get() = tr(fr)

        companion object {
            fun of(k: String?) = values().firstOrNull { it.key == k } ?: DEMO
        }
    }

    var mode: Mode
        get() = Mode.of(p.getString("mode", null))
        set(v) {
            p.edit().putString("mode", v.key).commit()
        }

    /** Langue de l'interface : « auto » (celle du système), « fr », « en » ou « de ». */
    var language: String
        get() = p.getString("language", I18n.AUTO) ?: I18n.AUTO
        set(v) {
            p.edit().putString("language", v).commit()
        }

    /** Traduire les recettes en français (titre, ingrédients, étapes) vers la langue de l'interface. */
    var translateRecipes: Boolean
        get() = p.getBoolean("translateRecipes", true)
        set(v) {
            p.edit().putBoolean("translateRecipes", v).commit()
        }

    var twinHost: String
        get() = p.getString("twinHost", "127.0.0.1") ?: "127.0.0.1"
        set(v) {
            p.edit().putString("twinHost", v).commit()
        }

    var twinPort: Int
        get() = p.getInt("twinPort", 8765)
        set(v) {
            p.edit().putInt("twinPort", v).commit()
        }

    var serialDevice: String
        get() = p.getString("serialDevice", "/dev/ttyMT0") ?: "/dev/ttyMT0"
        set(v) {
            p.edit().putString("serialDevice", v).commit()
        }

    /** Appli d'origine du robot : celle du modèle détecté tant qu'aucune n'a été enregistrée. */
    var vendorPackage: String
        get() = p.getString("vendorPackage", null) ?: defaultVendorPackage(HardwareProbe.model)
        set(v) {
            p.edit().putString("vendorPackage", v).commit()
        }

    var requireBowl: Boolean
        get() = p.getBoolean("requireBowl", false)
        set(v) {
            p.edit().putBoolean("requireBowl", v).commit()
        }

    /**
     * Demander la vérification des réglages lus automatiquement dans une recette importée.
     *
     * Éteint : sur un Monsieur Cuisine Connect, les réglages des recettes Lidl sont écrits pour lui, rien n'est
     * demandé. Un robot dont les réglages importés visent une autre machine l'allume.
     */
    var requireReview: Boolean
        get() = p.getBoolean("requireReview", false)
        set(v) {
            p.edit().putBoolean("requireReview", v).commit()
        }

    /** Montée progressive de la vitesse quand le contenu est chaud (≥ 60 °C). */
    var hotRamp: Boolean
        get() = p.getBoolean("hotRamp", true)
        set(v) {
            p.edit().putBoolean("hotRamp", v).commit()
        }

    /** Recettes : enchaîner sans appui les étapes machine qui se suivent sans geste à faire. */
    var chainSteps: Boolean
        get() = p.getBoolean("chainSteps", true)
        set(v) {
            p.edit().putBoolean("chainSteps", v).commit()
        }

    /** Serveur de l'appli téléphone (app.toque.web), éteint par défaut. */
    var webServer: Boolean
        get() = p.getBoolean("webServer", false)
        set(v) {
            p.edit().putBoolean("webServer", v).commit()
        }

    var webPort: Int
        get() = p.getInt("webPort", 8080)
        set(v) {
            p.edit().putInt("webPort", v).commit()
        }

    var sound: Boolean
        get() = p.getBoolean("sound", true)
        set(v) {
            p.edit().putBoolean("sound", v).commit()
        }

    /** Fuseau horaire : « auto » (d'après la connexion Internet) ou un identifiant IANA choisi à la main. */
    var timeZone: String
        get() = p.getString("timeZone", "auto") ?: "auto"
        set(v) {
            p.edit().putString("timeZone", v).commit()
        }

    /** Dernier fuseau appliqué avec succès (affiché dans les réglages). */
    var lastZone: String
        get() = p.getString("lastZone", "") ?: ""
        set(v) {
            p.edit().putString("lastZone", v).commit()
        }

    var autoSync: Boolean
        get() = p.getBoolean("autoSync", true)
        set(v) {
            p.edit().putBoolean("autoSync", v).commit()
        }

    var lastSyncMs: Long
        get() = p.getLong("lastSyncMs", 0)
        set(v) {
            p.edit().putLong("lastSyncMs", v).commit()
        }

    var lastSyncResult: String
        get() = p.getString("lastSyncResult", "") ?: ""
        set(v) {
            p.edit().putString("lastSyncResult", v).commit()
        }

    var vendorSession: Boolean
        get() = p.getBoolean("vendorSession", false)
        set(v) {
            p.edit().putBoolean("vendorSession", v).commit()
        }

    /**
     * Poids du bol vide **sans couvercle** relevé sur ce robot, en grammes, ou [NO_EMPTY_BOWL_REF] tant
     * qu'il est inconnu.
     *
     * **Il peut être négatif** (carte tarée bas), d'où une sentinelle hors domaine plutôt que le signe.
     * Un `-1` écrit par une version antérieure se relit « aucune référence » côté contrôleur, qui dit ce
     * que ce choix coûte.
     */
    var emptyBowlG: Int
        get() = m.getInt("emptyBowlG", NO_EMPTY_BOWL_REF)
        set(v) {
            m.edit().putInt("emptyBowlG", v).commit()
        }

    /**
     * Le même poids **couvercle posé**. La balance pèse aussi le couvercle, et le robot ne chauffe que
     * couvercle posé : c'est cette référence-là qui sert pendant une chauffe, et sans elle le poids y
     * reste inconnu.
     */
    var emptyBowlCoveredG: Int
        get() = m.getInt("emptyBowlCoveredG", NO_EMPTY_BOWL_REF)
        set(v) {
            m.edit().putInt("emptyBowlCoveredG", v).commit()
        }

    private val probeFile: File? = context.filesDir?.let { File(it, "probe_seen") }

    /** La sonde de température du bol a déjà répondu sur ce robot (fichier dédié, hors SharedPreferences multi-processus). */
    var probeSeen: Boolean
        get() = (probeFile?.exists() == true) || p.getBoolean("probeSeen", false)
        set(v) {
            val f = probeFile ?: run {
                p.edit().putBoolean("probeSeen", v).commit()
                return
            }
            if (v) {
                try {
                    f.parentFile?.mkdirs()
                    if (!f.exists()) {
                        val tmp = File(f.parentFile, "probe_seen.tmp")
                        FileOutputStream(tmp).use { out ->
                            out.write("1\n".toByteArray())
                            out.flush()
                            out.fd.sync()
                        }
                        if (!tmp.renameTo(f)) f.writeText("1\n")
                    }
                } catch (_: Throwable) {
                    p.edit().putBoolean("probeSeen", true).commit()
                }
            } else {
                try { f.delete() } catch (_: Throwable) {}
                p.edit().remove("probeSeen").commit()
            }
        }

    /** Volume des sons de l'appli, 0 à 10. */
    var soundLevel: Int
        get() = p.getInt("soundLevel", 8)
        set(v) {
            p.edit().putInt("soundLevel", v.coerceIn(0, 10)).commit()
        }

    /** Petits bruits quand on touche l'écran ou qu'on tourne le bouton. */
    var soundTouch: Boolean
        get() = p.getBoolean("soundTouch", true)
        set(v) {
            p.edit().putBoolean("soundTouch", v).commit()
        }

    /** Anneau lumineux animé selon l'état du robot. */
    var ledRing: Boolean
        get() = p.getBoolean("ledRing", true)
        set(v) {
            p.edit().putBoolean("ledRing", v).commit()
        }

    /** Délai de mise en veille déjà posé par Bae (défaut de 5 min) ou choisi par la personne : on n'y touche plus. */
    var screenSleepSet: Boolean
        get() = p.getBoolean("screenSleepSet", false)
        set(v) {
            p.edit().putBoolean("screenSleepSet", v).apply()
        }

    /** Lumière de l'anneau au repos, choisie dans Sons et lumière (le reste de l'anneau ne se choisit pas). */
    var ringTheme: app.toque.core.machine.RingTheme
        get() = app.toque.core.machine.RingTheme(
            app.toque.core.machine.IdleColor.of(p.getString("ringIdleColor", null)),
            p.getInt("ringIdleLevel", app.toque.core.machine.RingTheme.DEFAULT.level))
        set(v) {
            p.edit().putString("ringIdleColor", v.color.name).putInt("ringIdleLevel", v.level).apply()
        }

    /** Poids du couvercle, appris en l'ouvrant (0 : pas encore). */
    var lidWeight: Int
        get() = p.getInt("lidWeight", 0)
        set(v) {
            p.edit().putInt("lidWeight", v).apply()
        }

    /** Recettes mises de côté (JSON, voir Sessions). */
    var sessions: String
        get() = p.getString("sessions", "[]") ?: "[]"
        set(v) {
            p.edit().putString("sessions", v).commit()
        }

    /** Programme de batch cooking en cours ou préparé (JSON). */
    var batch: String
        get() = p.getString("batch", "{}") ?: "{}"
        set(v) {
            p.edit().putString("batch", v).apply()
        }

    /** Bouton « Retour à Toque » à afficher : Toque a ouvert une autre appli (robot sans bouton Accueil). */
    var returnBubble: Boolean
        get() = p.getBoolean("returnBubble", false)
        set(v) {
            p.edit().putBoolean("returnBubble", v).commit()
        }

    /** Ouvrir Toque au démarrage du robot (désactivé par « Revenir à l'appli d'origine »). */
    var bootLaunch: Boolean
        get() = p.getBoolean("bootLaunch", true)
        set(v) {
            p.edit().putBoolean("bootLaunch", v).commit()
        }

    var knobLeft: Int
        get() = p.getInt("knobLeft", -1)
        set(v) {
            p.edit().putInt("knobLeft", v).commit()
        }

    var knobRight: Int
        get() = p.getInt("knobRight", -1)
        set(v) {
            p.edit().putInt("knobRight", v).commit()
        }

    var knobPress: Int
        get() = p.getInt("knobPress", -1)
        set(v) {
            p.edit().putInt("knobPress", v).commit()
        }

    /** Minuteur de cuisine : lancé à / fin à (horloge `elapsedRealtime`), et sa durée (UI-N1). */
    var timerStartAt: Long
        get() = p.getLong("timerStartAt", 0)
        set(v) {
            p.edit().putLong("timerStartAt", v).commit()
        }

    var timerEndAt: Long
        get() = p.getLong("timerEndAt", 0)
        set(v) {
            p.edit().putLong("timerEndAt", v).commit()
        }

    var timerMinutes: Int
        get() = p.getInt("timerMinutes", 0)
        set(v) {
            p.edit().putInt("timerMinutes", v).commit()
        }

    /** Démarrage du robot où le minuteur a été lancé (`boot_id`) : un minuteur d'un autre démarrage est oublié. */
    var timerBootId: String
        get() = p.getString("timerBootId", "") ?: ""
        set(v) {
            p.edit().putString("timerBootId", v).commit()
        }

    /**
     * Instant du démarrage du robot lors du dernier essai de recompilation native
     * (`app.toque.update.DexCheck`), 0 si jamais. Tient l'« un seul essai par démarrage ».
     */
    var dexCheckBootMs: Long
        get() = p.getLong("dexCheckBootMs", 0)
        set(v) {
            p.edit().putLong("dexCheckBootMs", v).commit()
        }

    var welcomeDone: Boolean
        get() = p.getBoolean("welcomeDone", false)
        set(v) {
            p.edit().putBoolean("welcomeDone", v).commit()
        }

    var builtinVersion: Int
        get() = p.getInt("builtinVersion", 0)
        set(v) {
            p.edit().putInt("builtinVersion", v).commit()
        }

    /** Recette guidée en cours (id + étape), pour reprendre après un redémarrage. */
    var guidedRecipe: String
        get() = p.getString("guidedRecipe", "") ?: ""
        set(v) {
            p.edit().putString("guidedRecipe", v).commit()
        }

    var guidedStep: Int
        get() = p.getInt("guidedStep", 0)
        set(v) {
            p.edit().putInt("guidedStep", v).commit()
        }

    companion object {
        /**
         * Appli d'origine du modèle détecté. Robot non reconnu : celle du Connect, sans effet ailleurs (le
         * port série, lui, reste fermé). Sur un Smart, celle du Connect faisait viser un paquet absent.
         */
        fun defaultVendorPackage(model: BoardModel?): String = (model ?: BoardModel.CONNECT).stockPackage
    }
}
