package app.toque.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import app.toque.core.i18n.tr

/** Carte de réglage : libellé, grande valeur, boutons − / +, sélection pour le bouton rotatif. */
class ValueCard(c: Context, label: String, icon: Icon.Kind) : LinearLayout(c) {
    private val valueView = Ui.text(c, "", 72f, Ui.TEXT, Ui.DISPLAY)
    private val unitView = Ui.text(c, "", 26f, Ui.TEXT2, Ui.DISPLAY)
    private val subView = Ui.ellipsize(Ui.text(c, "", 17f, Ui.TEXT2))
    private val iconView = Icon(c, icon, Ui.TEXT2)
    private val minus: View
    private val plus: View
    var onMinus: () -> Unit = {}
    var onPlus: () -> Unit = {}
    var onSelect: () -> Unit = {}
    /** Répétition à l'appui long (désactivée pendant une cuisson pour vitesse et température). */
    var repeatEnabled = true
    private var isSel = false

    init {
        orientation = VERTICAL
        setPadding(Ui.u(20), Ui.u(18), Ui.u(20), Ui.u(16))
        val head = Ui.horizontal(c, Gravity.CENTER)
        head.addView(iconView, LayoutParams(Ui.u(24), Ui.u(24)).apply { rightMargin = Ui.u(10) })
        head.addView(Ui.text(c, label, 18f, Ui.TEXT2, Ui.MEDIUM))
        addView(head)
        addView(Ui.spacer(c, h = 0, weight = 1f))
        val row = Ui.horizontal(c, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        row.addView(valueView)
        row.addView(unitView, Ui.lp(Ui.WRAP, Ui.WRAP, l = 6, b = 10))
        addView(row)
        subView.gravity = Gravity.CENTER
        addView(subView, Ui.lp(t = 4))
        addView(Ui.spacer(c, h = 0, weight = 1f))
        val buttons = Ui.horizontal(c)
        minus = Ui.button(c, "", Ui.Style.SECONDARY, Icon.Kind.MINUS, height = 60) { onSelect(); onMinus() }
        plus = Ui.button(c, "", Ui.Style.SECONDARY, Icon.Kind.PLUS, height = 60) { onSelect(); onPlus() }
        repeatOnHold(minus, { repeatEnabled }) { onMinus() }
        repeatOnHold(plus, { repeatEnabled }) { onPlus() }
        buttons.addView(minus, LayoutParams(0, Ui.u(60), 1f).apply { rightMargin = Ui.u(10) })
        buttons.addView(plus, LayoutParams(0, Ui.u(60), 1f))
        addView(buttons, Ui.lp(t = 14))
        isClickable = true
        setOnClickListener { onSelect() }
        KnobNav.adjustable(this) { d -> onSelect(); if (d > 0) onPlus() else onMinus() }
        refreshBg()
    }

    fun set(value: String, unit: String = "", sub: String = "", color: Int = Ui.TEXT) {
        valueView.text = value
        valueView.setTextColor(color)
        unitView.text = unit
        subView.text = sub
    }

    fun select(sel: Boolean) {
        if (sel == isSel) return
        isSel = sel
        refreshBg()
    }

    fun setEditable(on: Boolean) {
        Ui.setButtonEnabled(minus, on)
        Ui.setButtonEnabled(plus, on)
    }

    private fun refreshBg() {
        background = Ui.round(Ui.SURFACE, 26f, if (isSel) Ui.ACCENT else Ui.STROKE, if (isSel) 2.5f else 1f)
        iconView.color = if (isSel) Ui.ACCENT else Ui.TEXT2
    }

    companion object {
        /**
         * Répète l'action tant que le bouton reste appuyé (après 450 ms). S'arrête de lui-même si
         * le bouton n'est plus enfoncé ou après 40 répétitions, même si le relâchement est perdu.
         */
        fun repeatOnHold(v: View, enabled: () -> Boolean = { true }, action: () -> Unit) {
            var count = 0
            // UI-B6 : le fil principal, pas la vue. Sur Android 7+ un postDelayed sur une vue détachée est mis en
            // attente jusqu'à son rattachement au lieu d'être exécuté ; ici la boucle s'arrête d'elle-même
            // (bouton relâché, 40 répétitions), où qu'en soit la vue.
            val h = android.os.Handler(android.os.Looper.getMainLooper())
            val r = object : Runnable {
                override fun run() {
                    if (!v.isPressed || !v.isAttachedToWindow || !enabled() || count >= 40) return
                    count++
                    action()
                    h.postDelayed(this, 110)
                }
            }
            v.setOnTouchListener { _, e ->
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> {
                        count = 0
                        h.removeCallbacks(r)
                        h.postDelayed(r, 450)
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> h.removeCallbacks(r)
                }
                false
            }
        }
    }
}

/**
 * Température du bol : la sonde touche le fond, elle ne dit rien sous 37 °C (elle envoie 0) et met plusieurs dizaines de
 * secondes à suivre quand on verse ou qu'on vide. On le montre au lieu d'afficher un chiffre qui paraît faux.
 */
object BowlTemp {
    private var last = -1
    private var changedAt = 0L
    private var up = false
    private var bowl = false

    fun feed(s: app.toque.core.machine.Snapshot) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (!s.hasSample) return
        if (s.bowlDetected && !bowl && last >= 0) changedAt = now
        bowl = s.bowlDetected
        if (s.actualTempC != last) {
            if (last >= 0 && bowl) { up = s.actualTempC > last; changedAt = now }
            last = s.actualTempC
        }
    }

    /** Valeur en train de bouger : à ne pas prendre pour la température du contenu. */
    val moving: Boolean get() = changedAt > 0 && android.os.SystemClock.elapsedRealtime() - changedAt < 45_000

    fun label(c: Int): String = if (c <= 0) "< 37°" else "$c°"
    fun hint(): String = if (!moving) "" else if (up) tr("monte encore") else tr("se stabilise")
}

/**
 * Poids affiché : le contenu seul, sans le couvercle ni la main qui le ferme.
 *
 * **Une seule chaîne de calcul par base, et c'est tout le propos de cet objet.**
 *
 * Sur une base qui pèse **net** (le Connect), la carte ne sait rien du couvercle : [LidTracker] le
 * déduit tout seul, en apprenant son poids d'une ouverture à l'autre, en reconnaissant un couvercle
 * posé-non-verrouillé à sa signature, et en tenant bon pendant qu'une main appuie. C'est le seul
 * mécanisme qui compense le couvercle là-bas, et il reste.
 *
 * Sur une base qui pèse **brut** (le Smart), le contrôleur sait déjà tout cela, et mieux : il a les deux
 * pesées du bol vide — nu et couvert —, donc le poids exact du couvercle, l'état du verrou, et le zéro
 * logiciel de « Zéro ». `Snapshot.weightG` est alors le poids du contenu, point final. Y empiler
 * [LidTracker] soustrayait **une seconde fois** un couvercle et un zéro, et c'est ce que le propriétaire
 * du robot voyait : un affichage qui retombe à −5 g puis −35 g au lieu de peser ce qu'on ajoute, et des
 * correctifs côté contrôleur qui ne changeaient rien, l'écran ne montrant pas le chiffre du contrôleur.
 * Le commentaire de `LidTracker.feed` disait déjà que les deux mécanismes ne s'évitaient que par un
 * « accident de valeur ». Sur cette base-là, on ne passe donc plus par lui du tout.
 */
object BowlScale {
    private val tracker = app.toque.core.machine.LidTracker()
    private var prefs: app.toque.Prefs? = null
    /** Vrai quand la base pèse brut : le contrôleur fait tout, et [tracker] est hors circuit. */
    private var gross = false
    private var passThrough = 0
    val grams: Int get() = if (gross) passThrough else tracker.net

    /** Le poids du couvercle est gardé d'une fois sur l'autre. */
    fun init(p: app.toque.Prefs, codec: app.toque.core.protocol.BoardCodec) {
        prefs = p
        gross = codec.scaleIsGross
        if (p.lidWeight > 0) tracker.lidWeight = p.lidWeight
    }

    fun feed(s: app.toque.core.machine.Snapshot) {
        if (gross) { passThrough = s.weightG; return }
        tracker.feed(android.os.SystemClock.elapsedRealtime(), s)
        val l = tracker.lidWeight ?: return
        val p = prefs ?: return
        if (p.lidWeight != l) p.lidWeight = l
    }

    /**
     * Remise à zéro demandée. Sur une base qui pèse brut, **elle ne fait rien ici** : le zéro appartient
     * au contrôleur, qui l'applique à l'instant de l'appui s'il le peut et l'abandonne sinon. Le remettre
     * à zéro d'avance côté interface était l'origine du « 0 g affiché tout de suite » — un zéro affirmé
     * avant d'être acquis, et parfois jamais acquis. Les écrans lisent `Snapshot.tareWaiting` et écrivent
     * « — » tant que ce n'est pas tranché.
     */
    fun reset() { if (!gross) tracker.tared() }
}

/** Anneau de température : valeur mesurée au centre, arc proportionnel, repère de consigne. */
class TempRing(c: Context) : View(c) {
    var actual = 0
    var target = 0
    var rpmLevel = 0
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val r = RectF()

    /** Texte écrit au centre à la place de la mesure quand elle ne veut rien dire (`BoardOffer.unreadableTemp`). */
    private var unreadable: String? = null

    fun set(actual: Int, target: Int, rpmLevel: Int, unreadable: String? = null) {
        if (actual == this.actual && target == this.target && rpmLevel == this.rpmLevel && unreadable == this.unreadable) return
        this.actual = actual
        this.unreadable = unreadable
        this.target = target
        this.rpmLevel = rpmLevel
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val size = minOf(width, height).toFloat()
        val sw = size * 0.07f
        val cx = width / 2f
        val cy = height / 2f
        val rad = size / 2f - sw
        r.set(cx - rad, cy - rad, cx + rad, cy + rad)
        arc.strokeWidth = sw
        arc.color = Ui.SURFACE3
        canvas.drawArc(r, 135f, 270f, false, arc)
        val frac = (actual / 130f).coerceIn(0f, 1f)
        arc.color = Ui.tempColor(actual)
        if (frac > 0f) canvas.drawArc(r, 135f, 270f * frac, false, arc)
        if (target > 0) {
            val a = Math.toRadians((135 + 270 * (target / 130f).coerceIn(0f, 1f)).toDouble())
            arc.strokeWidth = sw * 0.35f
            arc.color = Ui.TEXT
            val r1 = rad - sw * 0.9f
            val r2 = rad + sw * 0.9f
            canvas.drawLine(cx + (r1 * Math.cos(a)).toFloat(), cy + (r1 * Math.sin(a)).toFloat(),
                cx + (r2 * Math.cos(a)).toFloat(), cy + (r2 * Math.sin(a)).toFloat(), arc)
        }
        text.typeface = Ui.DISPLAY
        text.color = Ui.TEXT
        text.textSize = size * 0.27f
        // la sonde du robot ne sait rien dire sous 37 °C : elle envoie 0
        canvas.drawText(unreadable ?: BowlTemp.label(actual), cx + size * 0.02f, cy + size * 0.08f, text)
        text.typeface = Ui.REGULAR
        text.color = Ui.TEXT2
        text.textSize = size * 0.075f
        canvas.drawText(if (target > 0) tr("consigne %d °C", target) else tr("fond du bol"), cx, cy + size * 0.22f, text)
        // barres de vitesse réelle
        val bw = size * 0.035f
        val gap = size * 0.018f
        val total = 10 * bw + 9 * gap
        var x = cx - total / 2
        val base = cy + size * 0.40f
        for (i in 1..10) {
            arc.style = Paint.Style.FILL
            arc.color = if (i <= rpmLevel) Ui.COOL else Ui.SURFACE3
            val h = size * (0.03f + 0.006f * i)
            r.set(x, base - h, x + bw, base)
            canvas.drawRoundRect(r, bw / 3, bw / 3, arc)
            x += bw + gap
        }
        arc.style = Paint.Style.STROKE
    }
}

/** Bouton « maintenir pour Turbo ». */
class HoldButton(c: Context, label: String, private val onDown: () -> Unit, private val onUp: () -> Unit) : LinearLayout(c) {
    private val text: TextView

    init {
        orientation = HORIZONTAL
        setGravity(Gravity.CENTER)
        setPadding(Ui.u(22), 0, Ui.u(22), 0)
        minimumHeight = Ui.u(64)
        background = Ui.round(Ui.SURFACE3, 32f)
        addView(Icon(c, Icon.Kind.BOLT, Ui.WARN), LayoutParams(Ui.u(26), Ui.u(26)).apply { rightMargin = Ui.u(10) })
        text = Ui.text(c, label, 20f, Ui.TEXT, Ui.MEDIUM)
        addView(text)
        isClickable = true
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (e.action) {
            MotionEvent.ACTION_DOWN -> {
                background = Ui.round(Ui.WARN, 32f)
                text.setTextColor(0xFF1A1405.toInt())
                onDown()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                background = Ui.round(Ui.SURFACE3, 32f)
                text.setTextColor(Ui.TEXT)
                onUp()
            }
        }
        return true
    }
}
