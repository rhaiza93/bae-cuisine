package app.toque.core.machine

import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** Couleur de l'anneau lumineux du robot (rouge, vert, bleu de 0 à 255). */
data class Rgb(val r: Int, val g: Int, val b: Int)

/**
 * Ce que sont vraiment les trois LED d'un anneau : les fichiers s'appellent toujours `red`, `green`, `blue`.
 *
 * - [RGB] : rouge, vert, bleu ; la couleur part telle quelle (Connect, jamais mesuré).
 * - [RGW] : le **Smart**, mesuré à l'œil sur le robot de référence le 29/12/2026. La LED `blue` éclaire en
 *   **blanc** (froid) : aucun bleu, aucun violet n'est possible. La verte est bien plus forte que la rouge :
 *   rouge 255 + vert 4 donne de l'orange, + vert 30 du jaune, + vert 120 du vert. Et le blanc écrase le
 *   reste : rouge 255 + vert 12 + blanc 50 se voit blanc, rouge 255 + blanc 25 rose léger. Le pilote fait
 *   bien des dégradés (rouge 10 : rouge foncé). Envoyées comme sur un écran, les couleurs sortaient
 *   vertes ou blanches (braise jaune, bleu nuit bleu clair, blanc chaud vert).
 */
enum class RingLeds {
    RGB, RGW;

    companion object {
        fun of(model: BoardModel?): RingLeds = if (model == BoardModel.SMART) RGW else RGB
    }
}

/**
 * Type d'anneau **choisi par la personne** (Réglages › Sons et lumière), pour quand la carte ne le dit
 * pas : le type RGB/RGW est une propriété du **câblage des LED**, indépendante du SoC. Un Monsieur
 * Cuisine Connect peut avoir un anneau RGW comme le Smart (issue #39 : presque toutes les couleurs
 * sortaient vertes, l'intensité changeait la teinte — la signature d'un anneau RGW piloté en RGB).
 *
 * - [AUTO] : on suit la carte ([RingLeds.of]), le comportement d'avant ce réglage ;
 * - [RGB], [RGW] : on impose le type, quel que soit le modèle reconnu.
 */
enum class RingLedsChoice {
    AUTO, RGB, RGW;

    /** Le type d'anneau à appliquer vraiment, d'après ce choix et la carte reconnue. */
    fun resolve(model: BoardModel?): RingLeds = when (this) {
        AUTO -> RingLeds.of(model)
        RGB -> RingLeds.RGB
        RGW -> RingLeds.RGW
    }

    companion object {
        /** Lu dans les réglages ; inconnu ou absent : automatique. */
        fun of(name: String?): RingLedsChoice = values().firstOrNull { it.name == name } ?: AUTO
    }
}

/**
 * Couleur de l'anneau **au repos**, choisie par la personne (Réglages › Sons et lumière). Seul le repos se
 * personnalise : les couleurs qui disent quelque chose (bol chaud, alerte, à toi, tourne…) restent fixes,
 * pour qu'on les reconnaisse toujours.
 *
 * [rgb] : la teinte voulue (pastille, anneau [RingLeds.RGB]). [rgw] : ce qu'on écrit sur un anneau
 * [RingLeds.RGW], valeur **vue juste** sur le Smart le 29/12 ; `null` : impossible sur cet anneau.
 */
enum class IdleColor(val rgb: Rgb, val rgw: Rgb?) {
    EMBER(Rgb(255, 70, 0), Rgb(255, 2, 0)),
    SUN(Rgb(255, 200, 0), Rgb(255, 30, 0)),
    NIGHT_BLUE(Rgb(20, 60, 255), null),
    MINT(Rgb(0, 255, 140), Rgb(0, 255, 60)),
    GREEN(Rgb(0, 220, 40), Rgb(0, 255, 0)),
    VIOLET(Rgb(150, 0, 255), null),
    PINK(Rgb(255, 40, 150), Rgb(255, 0, 25)),
    WARM_WHITE(Rgb(255, 190, 120), null),
    WHITE(Rgb(240, 240, 240), Rgb(255, 12, 50)),
    RAINBOW(Rgb(255, 0, 0), Rgb(255, 0, 0)),
    OFF(Rgb(0, 0, 0), Rgb(0, 0, 0));

    companion object {
        /** Lu dans les réglages ; inconnu ou absent : la braise d'origine. */
        fun of(name: String?): IdleColor = values().firstOrNull { it.name == name } ?: EMBER

        /** Les pastilles offertes : sur le Smart, seulement ce que son anneau sait montrer. */
        fun palette(leds: RingLeds): List<IdleColor> = when (leds) {
            RingLeds.RGB -> listOf(EMBER, NIGHT_BLUE, MINT, VIOLET, PINK, WARM_WHITE, RAINBOW, OFF)
            RingLeds.RGW -> listOf(EMBER, SUN, PINK, GREEN, MINT, WHITE, RAINBOW, OFF)
        }

        /** Le choix tel qu'il s'applique sur [leds] : une teinte impossible là redevient la braise. */
        fun shown(c: IdleColor, leds: RingLeds): IdleColor = if (c in palette(leds)) c else EMBER
    }
}

/** Lumière au repos : [color] à [level] % (10 à 100). */
class RingTheme(val color: IdleColor, level: Int) {
    val level: Int = level.coerceIn(10, 100)

    companion object {
        /** La braise orange à 35 % : la lumière d'avant le choix. */
        val DEFAULT = RingTheme(IdleColor.EMBER, 35)
        /** Un tour d'arc-en-ciel. */
        const val RAINBOW_MS = 24_000L
    }
}

/** Ce que montre l'anneau lumineux, du plus urgent au moins urgent. */
enum class LedMode { FAULT, HOT_LID, REFUSED, WEIGHING, COUNTDOWN, PHONE, YOUR_TURN, PAUSED, HEATING, RUNNING, DONE, ATTENTION, TOUCH, IDLE, OFF }

/** Choix de la lumière d'après l'état du robot : logique pure, testée, sans accès au matériel. */
object LedLogic {

    /** [phase] : étape de la cuisson pilotée (add, hand = à toi de jouer ; done = terminé), vide sinon. */
    fun mode(s: Snapshot, phase: String, doneMs: Long, touchMs: Long, refusedMs: Long = -1, phoneMs: Long = -1, weighing: Boolean = false): LedMode = when {
        s.hasFault || s.link == LinkState.LOST -> LedMode.FAULT
        s.hasSample && s.lidOpen && s.actualTempC >= Limits.HOT_C -> LedMode.HOT_LID
        refusedMs in 0 until REFUSED_MS -> LedMode.REFUSED
        phoneMs in 0 until PHONE_MS -> LedMode.PHONE
        phase == "add" && weighing -> LedMode.WEIGHING
        phase == "countdown" || (s.running && s.totalMs > 30_000 && s.remainingMs in 1..LAST_MS) -> LedMode.COUNTDOWN
        phase == "add" || phase == "hand" -> LedMode.YOUR_TURN
        s.state == JobState.PAUSED || phase == "paused" -> LedMode.PAUSED
        s.running && (s.heaterOn || s.jobTempLevel > 0) -> LedMode.HEATING
        s.running || s.turboActive -> LedMode.RUNNING
        phase == "done" || doneMs in 0 until DONE_MS -> LedMode.DONE
        s.link == LinkState.ARMING -> LedMode.ATTENTION
        touchMs in 0 until TOUCH_MS -> LedMode.TOUCH
        else -> LedMode.IDLE
    }

    /**
     * Couleur à l'instant [t] (ms).
     *
     * [hot] : contenu à traiter comme chaud, tel que le contrôleur le publie (`Snapshot.hot`). Seul
     * [LedMode.IDLE] s'en sert, pour le rouge « ne touche pas le fond » ; [tempC] ne sert plus qu'à
     * choisir la teinte de la chauffe, où une consigne est en cours et où la base mesure.
     *
     * **Sans valeur par défaut, volontairement** : un `false` implicite ramènerait la braise orange sur
     * un bol brûlant, en silence et sans erreur de compilation, sur une base qui n'a pas de mesure à
     * donner. Un appelant qui l'oublie doit être arrêté par le compilateur.
     */
    fun color(m: LedMode, tempC: Int, t: Long, ratio: Double, hot: Boolean, theme: RingTheme = RingTheme.DEFAULT,
              leds: RingLeds = RingLeds.RGB): Rgb {
        if (leds == RingLeds.RGB) return wanted(m, tempC, t, ratio, hot, theme)
        // anneau du Smart : la couleur du repos choisie est une valeur vue juste sur lui ; le reste se convertit
        if (m == LedMode.IDLE && !hot) {
            val c = IdleColor.shown(theme.color, leds)
            if (c != IdleColor.RAINBOW) return keep(c.rgw!!, theme.level / 100.0)
        }
        return toRgw(wanted(m, tempC, t, ratio, hot, theme))
    }

    /** La teinte voulue, telle qu'un écran la montrerait. */
    private fun wanted(m: LedMode, tempC: Int, t: Long, ratio: Double, hot: Boolean, theme: RingTheme): Rgb = when (m) {
        LedMode.REFUSED -> if (t / 120 % 2 == 0L) Rgb(255, 0, 0) else Rgb(0, 0, 0)
        LedMode.WEIGHING -> weigh(ratio, t)
        LedMode.COUNTDOWN -> scale(Rgb(255, 255, 255), if (t % 1000 < 350) 1.0 else 0.12)
        LedMode.PHONE -> scale(Rgb(0, 200, 255), if (t / 180 % 2 == 0L) 1.0 else 0.1)
        LedMode.FAULT -> if (t / 300 % 2 == 0L) Rgb(255, 0, 0) else Rgb(0, 0, 0)
        LedMode.HOT_LID -> if (t / 250 % 2 == 0L) Rgb(255, 30, 0) else Rgb(60, 5, 0)
        LedMode.YOUR_TURN -> scale(Rgb(255, 170, 0), pulse(t, 1000, 0.15))
        LedMode.PAUSED -> scale(Rgb(255, 170, 0), pulse(t, 3000, 0.25))
        LedMode.HEATING -> scale(heat(tempC), pulse(t, 2600, 0.55))
        LedMode.RUNNING -> scale(Rgb(0, 140, 255), pulse(t, 1800, 0.4))
        LedMode.DONE -> scale(Rgb(0, 255, 40), pulse(t, 1400, 0.2))
        LedMode.ATTENTION -> scale(Rgb(255, 255, 255), pulse(t, 1200, 0.2))
        LedMode.TOUCH -> Rgb(255, 110, 20)
        // au repos : braise orange ; bol encore chaud : rouge fixe, on sait qu'il ne faut pas toucher le
        // fond. Le verdict vient du contrôleur ([hot]) et non du seul [tempC] : une base qui annonce
        // 0 °C hors chauffe laissait l'anneau en braise orange sur un bol brûlant.
        // La couleur du repos est celle choisie ([theme]) ; le rouge du bol chaud, lui, ne se choisit pas.
        LedMode.IDLE -> if (hot) scale(Rgb(255, 0, 0), 0.5) else scale(idle(theme.color, t), theme.level / 100.0)
        LedMode.OFF -> Rgb(0, 0, 0)
    }

    /**
     * Écran en veille : l'anneau s'éteint avec lui quand rien ne se passe (repos, éclat du bouton,
     * « c'est prêt », liaison en attente). Tout ce qui demande la main ou signale un danger reste
     * visible, et le rouge « ne touche pas le fond » d'un bol dont la chaleur est **mesurée** aussi.
     *
     * [measuredHot] et non `Snapshot.hot` : sur le Smart, la présomption de contenu chaud reste armée
     * tant que personne n'a déclaré le bol froid (sa sonde ne mesure rien au repos). Elle gardait
     * l'anneau allumé, écran éteint, presque tout le temps : constaté sur le Smart de référence le
     * 29/12 (bouton Veille, anneau resté allumé). L'écran rallumé, le rouge de la présomption revient.
     */
    fun asleep(m: LedMode, screenOn: Boolean, measuredHot: Boolean): LedMode = when {
        screenOn -> m
        m == LedMode.IDLE && measuredHot -> m
        m == LedMode.IDLE || m == LedMode.TOUCH || m == LedMode.DONE || m == LedMode.ATTENTION -> LedMode.OFF
        else -> m
    }

    /**
     * Teinte voulue → valeurs d'un anneau [RingLeds.RGW] (Smart), d'après les mesures du 29/12 :
     * la part grise va surtout au rouge, un peu au vert, un cinquième au blanc (255,12,50 se voit blanc) ;
     * dans la part colorée, le bleu devient du blanc et le vert passe par une courbe (gamma 2,2), réduite à
     * 12 % à côté du rouge ou du blanc (jaune 255,255,0 → 255,31,0 ; orange 255,120,0 → 255,6,0) ; le blanc
     * à côté du rouge est réduit à 10 % (magenta → rose 255,0,25).
     */
    fun toRgw(c: Rgb): Rgb {
        val n = minOf(c.r, c.g, c.b)
        val r = c.r - n; val g = c.g - n; val b = c.b - n
        val m = maxOf(r, g, b)
        var green = n * 12 / 255.0
        var white = n * 0.2
        if (m > 0) {
            val rn = r / m.toDouble(); val bn = b / m.toDouble()
            green += m * (g / m.toDouble()).pow(2.2) * (1 - 0.88 * maxOf(rn, bn))
            white += m * bn.pow(2.2) * (1 - 0.9 * rn)
        }
        return Rgb((r + n).coerceIn(0, 255), green.roundToInt().coerceIn(0, 255), white.roundToInt().coerceIn(0, 255))
    }

    /** [c] à [k] ; une composante non nulle le reste, sinon la teinte changerait à faible intensité (vert 2 → 0). */
    private fun keep(c: Rgb, k: Double): Rgb {
        fun one(v: Int) = if (v == 0) 0 else maxOf(1, (v * k).roundToInt())
        return Rgb(one(c.r), one(c.g), one(c.b))
    }

    /**
     * Ligne de shell qui pose [c] sur les trois LED de [dir] (`/sys/class/leds`).
     *
     * L'espace avant `>` est **indispensable** : `echo 0>fichier` se lit « redirige l'entrée 0 vers
     * fichier » et n'écrit rien ; un chiffre seul collé à `>` est un numéro de descripteur. L'ancienne
     * ligne, sans espace, n'écrivait jamais une composante de 0 à 9 : l'anneau ne s'éteignait jamais et
     * gardait des teintes fausses (constaté sur le Smart le 29/12, et vrai aussi sur le Connect).
     */
    fun shellLine(c: Rgb, dir: String): String =
        "echo ${c.r} > $dir/red/brightness; echo ${c.g} > $dir/green/brightness; echo ${c.b} > $dir/blue/brightness\n"

    /** Couleur du repos à l'instant [t] : fixe, sauf l'arc-en-ciel qui tourne lentement. */
    private fun idle(c: IdleColor, t: Long): Rgb =
        if (c == IdleColor.RAINBOW) hue((t % RingTheme.RAINBOW_MS).toDouble() / RingTheme.RAINBOW_MS) else c.rgb

    /** Teinte pure, [h] de 0 à 1 (rouge, jaune, vert, cyan, bleu, magenta). */
    private fun hue(h: Double): Rgb {
        val x = h * 6
        val f = x - kotlin.math.floor(x)
        return when (x.toInt() % 6) {
            0 -> mix(Rgb(255, 0, 0), Rgb(255, 255, 0), f)
            1 -> mix(Rgb(255, 255, 0), Rgb(0, 255, 0), f)
            2 -> mix(Rgb(0, 255, 0), Rgb(0, 255, 255), f)
            3 -> mix(Rgb(0, 255, 255), Rgb(0, 0, 255), f)
            4 -> mix(Rgb(0, 0, 255), Rgb(255, 0, 255), f)
            else -> mix(Rgb(255, 0, 255), Rgb(255, 0, 0), f)
        }
    }

    /** Le repos est-il une lumière fixe avec ce thème ? (L'arc-en-ciel demande des images.) */
    fun stillIdle(theme: RingTheme) = theme.color != IdleColor.RAINBOW

    /** Lumière fixe : rien à rafraîchir. */
    fun still(m: LedMode) = m == LedMode.IDLE || m == LedMode.TOUCH || m == LedMode.OFF

    /** Du bleu (tiède) au rouge (130 °C) en passant par l'orange. */
    fun heat(tempC: Int): Rgb {
        val x = ((tempC - 25) / 95.0).coerceIn(0.0, 1.0)
        return if (x < 0.4) mix(Rgb(0, 110, 255), Rgb(255, 120, 0), x / 0.4) else mix(Rgb(255, 120, 0), Rgb(255, 0, 0), (x - 0.4) / 0.6)
    }

    /** Pesée : bleu quand il manque beaucoup, vert fixe dans la cible (± 5 %), rouge battant si on a dépassé. */
    fun weigh(ratio: Double, t: Long): Rgb = when {
        ratio > 1.05 -> scale(Rgb(255, 0, 0), pulse(t, 500, 0.2))
        ratio >= 0.95 -> Rgb(0, 255, 40)
        else -> mix(Rgb(0, 60, 255), Rgb(0, 220, 120), ratio.coerceIn(0.0, 1.0))
    }

    private fun pulse(t: Long, period: Long, low: Double): Double =
        low + (1 - low) * (0.5 + 0.5 * sin(2 * PI * (t % period) / period))

    private fun scale(c: Rgb, k: Double) = Rgb((c.r * k).roundToInt(), (c.g * k).roundToInt(), (c.b * k).roundToInt())

    private fun mix(a: Rgb, b: Rgb, x: Double) = Rgb(
        (a.r + (b.r - a.r) * x).roundToInt(), (a.g + (b.g - a.g) * x).roundToInt(), (a.b + (b.b - a.b) * x).roundToInt())

    const val DONE_MS = 60_000L
    const val TOUCH_MS = 500L
    const val REFUSED_MS = 720L
    const val PHONE_MS = 1_440L
    const val LAST_MS = 10_000L
}
