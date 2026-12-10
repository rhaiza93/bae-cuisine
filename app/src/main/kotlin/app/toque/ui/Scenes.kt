package app.toque.ui

import android.content.Context
import app.toque.core.cook.CookStep
import app.toque.core.cook.Norm
import app.toque.core.cook.Stop
import app.toque.core.i18n.tr
import app.toque.core.json.Json
import app.toque.core.machine.Accessory
import app.toque.core.recipes.StepMachine
import app.toque.core.recipes.StepProgram

/** Traits animés posés sur le rendu 3D (bol vers le haut de l'image). S'arrête tout seul quand l'écran n'est plus affiché. */
class SceneMotion(c: Context, private val spin: Int, private val speed: Int, private val heat: Boolean, private val steam: Boolean, private val pour: Boolean) : android.view.View(c) {
    private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { style = android.graphics.Paint.Style.STROKE; strokeCap = android.graphics.Paint.Cap.ROUND }
    private val r = android.graphics.RectF()
    private val path = android.graphics.Path()

    override fun onDraw(canvas: android.graphics.Canvas) {
        val t = android.os.SystemClock.uptimeMillis()
        val w = width.toFloat()
        val h = height.toFloat()
        // le rendu est carré, recadré au centre
        val s = maxOf(w, h)
        val ox = (w - s) / 2
        val oy = (h - s) / 2
        fun x(v: Float) = ox + v * s
        fun y(v: Float) = oy + v * s
        if (spin != 0) {
            val turn = t * (0.06f + speed * 0.045f) * spin
            p.strokeWidth = s * 0.016f
            p.color = Ui.ACCENT
            r.set(x(0.36f), y(0.335f), x(0.64f), y(0.425f))
            for (k in 0..1) {
                val a = (turn % 360f + 360f + k * 180f) % 360f
                canvas.drawArc(r, a, 95f, false, p)
                // pointe de flèche dans le sens de rotation
                val tip = Math.toRadians((if (spin > 0) a + 95f else a).toDouble())
                val tx = r.centerX() + r.width() / 2 * Math.cos(tip).toFloat()
                val ty = r.centerY() + r.height() / 2 * Math.sin(tip).toFloat()
                p.style = android.graphics.Paint.Style.FILL
                canvas.drawCircle(tx, ty, s * 0.018f, p)
                p.style = android.graphics.Paint.Style.STROKE
            }
        }
        if (heat) {
            p.strokeWidth = s * 0.013f
            for (k in 0..2) {
                val f = ((t / 900f) + k / 3f) % 1f
                p.color = android.graphics.Color.argb((220 * (1 - Math.abs(f - 0.5f) * 2)).toInt(), 255, 90, 20)
                val cx = x(0.40f + k * 0.10f)
                val by = y(0.56f - f * 0.07f)
                path.reset()
                path.moveTo(cx, by)
                path.cubicTo(cx - s * 0.03f, by - s * 0.03f, cx + s * 0.03f, by - s * 0.05f, cx, by - s * 0.08f)
                canvas.drawPath(path, p)
            }
        }
        if (steam) {
            p.strokeWidth = s * 0.014f
            for (k in 0..2) {
                val f = ((t / 2200f) + k / 3f) % 1f
                p.color = android.graphics.Color.argb((150 * (1 - f)).toInt(), 255, 255, 255)
                val cx = x(0.42f + k * 0.08f)
                val by = y(0.20f - f * 0.14f)
                path.reset()
                path.moveTo(cx, by)
                path.cubicTo(cx - s * 0.03f, by - s * 0.03f, cx + s * 0.03f, by - s * 0.05f, cx, by - s * 0.09f)
                canvas.drawPath(path, p)
            }
        }
        if (pour) {
            p.style = android.graphics.Paint.Style.FILL
            p.color = Ui.ACCENT
            for (k in 0..3) {
                val f = ((t / 1100f) + k / 4f) % 1f
                canvas.drawCircle(x(0.47f + (k % 2) * 0.06f), y(0.06f + f * f * 0.28f), s * 0.016f, p)
            }
            p.style = android.graphics.Paint.Style.STROKE
        }
        if (isShown && (spin != 0 || heat || steam || pour)) postInvalidateDelayed(45)
    }
}

/** Petite animation en 8 images côte à côte (assets/robot/gestes), les mêmes dessins que sur le téléphone. */
class FrameStrip(c: Context, name: String) : android.view.View(c) {
    private val strip = load(c, name)
    private val src = android.graphics.Rect()
    private val dst = android.graphics.RectF()
    private val p = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
    private val step = if (name == "wait") 400L else 220L

    init {
        Parts.clipRound(this, 18f)
    }

    override fun onDraw(canvas: android.graphics.Canvas) {
        val b = strip ?: return
        val w = b.width / 8
        val i = (android.os.SystemClock.uptimeMillis() / step % 8).toInt()
        src.set(i * w, 0, (i + 1) * w, b.height)
        val k = maxOf(width.toFloat() / w, height.toFloat() / b.height)
        val x = (width - w * k) / 2
        val y = (height - b.height * k) / 2
        dst.set(x, y, x + w * k, y + b.height * k)
        canvas.drawBitmap(b, src, dst, p)
        if (isShown) postInvalidateDelayed(step)
    }

    companion object {
        private val cache = android.util.LruCache<String, android.graphics.Bitmap>(3)

        fun load(c: Context, name: String): android.graphics.Bitmap? = cache.get(name) ?: try {
            c.assets.open("robot/gestes/$name.webp").use { android.graphics.BitmapFactory.decodeStream(it, null, android.graphics.BitmapFactory.Options().apply { inPreferredConfig = android.graphics.Bitmap.Config.RGB_565 }) }
                ?.also { cache.put(name, it) }
        } catch (_: Throwable) {
            null
        }
    }
}

/** Geste du robot pour une étape : rendu 3D à montrer et phrase simple (mêmes règles que guide.js sur le téléphone). */
object Scenes {
    class Scene(val image: String?, val verb: String, val key: String, val note: String)

    fun of(m: StepMachine?, stop: String = "", weigh: Int = 0): Scene {
        if (m == null) return if (stop == Stop.ADD) Scene("add", tr("Ajouter"), if (weigh > 0) tr("%d g", weigh) else tr("Dans le bol"), tr("ouvre, verse, referme"))
        else Scene(null, tr("À toi"), tr("À la main"), tr("suis le texte de l'étape"))
        val t = Ui.duration(m.seconds)
        val rev = if (m.reverse) tr("lame à l'envers : remue sans couper") else ""
        return when (m.program) {
            StepProgram.TURBO -> Scene("turbo", tr("Turbo"), if (m.pulses > 1) tr("%d coups", maxOf(1, m.pulses)) else tr("1 coup"), tr("très court, lame à fond"))
            StepProgram.KNEAD -> Scene("knead", tr("Pétrir"), t, tr("dans les deux sens"))
            StepProgram.STEAM -> Scene("steam", tr("Vapeur"), t, tr("cuve vapeur sur le bol"))
            StepProgram.TOAST -> Scene("saute", tr("Dorer"), t, "130 °C")
            StepProgram.MANUAL -> {
                val s = m.speed
                val c = m.tempC
                val sub = listOf(t, tr("vitesse %d", s), rev).filter { it.isNotEmpty() }.joinToString(" · ")
                when {
                    m.accessory == Accessory.WHISK -> Scene("whisk", tr("Fouetter"), if (c > 0) "$c °C" else t, tr("fouet · %s", sub))
                    c >= 115 -> Scene("saute", tr("Faire revenir"), "$c °C", sub)
                    c in 1..45 -> Scene("warm", tr("Tiédir"), "$c °C", sub)
                    c > 0 && s >= 4 -> Scene("blend", tr("Mixer chaud"), "$c °C", sub)
                    c > 0 -> Scene(if (c < 60) "warm" else "simmer", if (c >= 95) tr("Mijoter") else tr("Chauffer"), "$c °C", sub)
                    m.reverse || s <= 3 -> Scene(if (m.reverse) "stir" else "chop", tr("Mélanger"), t, sub)
                    s <= 6 -> Scene("chop", if (m.seconds <= 15) tr("Hacher") else tr("Mixer"), t, sub)
                    else -> Scene("blend", if (m.seconds <= 15) tr("Hacher fin") else tr("Mixer lisse"), t, sub)
                }
            }
        }
    }

    /** Rendu 3D du geste, animé : la lame tourne, ça chauffe, ça fume, on verse. */
    fun animated(c: Context, scene: Scene, m: StepMachine?): android.widget.FrameLayout {
        val box = android.widget.FrameLayout(c)
        val img = scene.image ?: return box
        if (img.startsWith("geste_")) {
            box.addView(FrameStrip(c, img.removePrefix("geste_")), Ui.flp())
            return box
        }
        box.addView(Parts.scene(c, img), Ui.flp())
        val heat = m != null && (m.tempC >= 60 || m.program == StepProgram.TOAST)
        box.addView(SceneMotion(c, spin = if (m == null || m.program == StepProgram.STEAM) 0 else if (m.reverse) -1 else 1,
            speed = when (m?.program) { null -> 0; StepProgram.TURBO -> 10; StepProgram.KNEAD -> 4; StepProgram.TOAST -> 1; else -> m.speed },
            heat = heat, steam = m?.program == StepProgram.STEAM || (m != null && m.tempC >= 95), pour = m == null && img == "add"), Ui.flp())
        return box
    }

    fun of(s: CookStep): Scene = if (s.machine == null && s.stop != Stop.ADD) hand(s.text) else of(s.machine, s.stop, s.weigh?.grams ?: 0)

    /** Geste à la main reconnu dans le texte (même règle que guide.js). */
    fun hand(text: String): Scene {
        val t = Norm.of(text)
        fun has(vararg w: String) = w.any { it in t }
        return when {
            has("four", "enfourn", "oven", "bake", "backofen", "backen") -> Scene("geste_oven", tr("À toi"), tr("Au four"), tr("suis le texte de l'étape"))
            has("poele", "griller", "frire", "friteuse", "plancha", "barbecue", "skillet", "pan-fry", "pan fry", "pfanne", "braten") -> Scene("geste_pan", tr("À toi"), tr("À la poêle"), tr("suis le texte de l'étape"))
            has("refriger", "frigo", "congel", "au frais", "chill", "fridge", "freeze", "kuhl", "gefrier") -> Scene("geste_fridge", tr("À toi"), tr("Au frais"), tr("suis le texte de l'étape"))
            has("lever", "reposer", "attendre", "mariner", "proof", "rest", "marinate", "gehen lassen", "ruhen", "marinier") -> Scene("geste_wait", tr("Patiente"), tr("Repos"), tr("un minuteur est dans l'onglet Robot"))
            has("servir", "servez", "deguster", "dresser", "dressez", "parsemer", "garnir", "serve", "garnish", "servieren", "anrichten", "bestreuen") -> Scene("geste_serve", tr("À toi"), tr("Servir"), "")
            has("couper", "coupez", "eplucher", "epluchez", "emincer", "trancher", "laver", "lavez", "peler", "pelez", "tailler", "chop", "peel", "slice", "dice", "cut", "wash", "schneiden", "schalen", "waschen") -> Scene("geste_knife", tr("À toi"), tr("Préparer"), tr("planche et couteau, doigts repliés"))
            has("former", "formez", "faconner", "etaler", "etalez", "rouler", "abaisser", "boule", "shape", "roll out", "knead", "formen", "ausrollen") -> Scene("geste_shape", tr("À toi"), tr("Façonner"), tr("étaler, rouler, former"))
            else -> Scene("geste_hand", tr("À toi"), tr("À la main"), tr("suis le texte de l'étape"))
        }
    }

    // ------------------------------------------------------------------ remplaçants d'ingrédients

    private var subs: List<Pair<Regex, List<String>>>? = null

    /** Remplaçants possibles d'un ingrédient (table du téléphone), sans ceux déjà nommés dans l'ingrédient. */
    private val subsOf = java.util.concurrent.ConcurrentHashMap<String, List<String>>()

    fun substitutes(c: Context, name: String): List<String> = subsOf[name] ?: findSubstitutes(c, name).also { subsOf[name] = it }

    private fun findSubstitutes(c: Context, name: String): List<String> {
        val table = subs ?: try {
            val text = c.assets.open("robot/remplacants.json").use { it.readBytes().toString(Charsets.UTF_8) }
            (Json.parse(text) as List<*>).mapNotNull { e ->
                val p = e as? List<*> ?: return@mapNotNull null
                Regex(p[0] as String) to (p[1] as List<*>).map { it.toString() }
            }
        } catch (_: Throwable) {
            emptyList()
        }.also { subs = it }
        val n = Norm.of(name).trim()
        val alts = table.firstOrNull { it.first.containsMatchIn(n) }?.second ?: return emptyList()
        return alts.filter { Norm.of(it).substringBefore(" (") !in n }
    }
}
