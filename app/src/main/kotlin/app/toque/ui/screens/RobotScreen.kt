package app.toque.ui.screens

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import app.toque.core.i18n.tr
import app.toque.core.i18n.trKey
import app.toque.core.machine.Accessory
import app.toque.core.machine.BoardOffer
import app.toque.core.machine.JobSpec
import app.toque.core.machine.Programs
import app.toque.core.machine.Snapshot
import app.toque.core.protocol.Direction
import app.toque.core.protocol.Mcc
import app.toque.core.recipes.StepMachine
import app.toque.core.recipes.StepProgram
import app.toque.ui.BowlScale
import app.toque.ui.HoldButton
import app.toque.ui.Icon
import app.toque.ui.KitchenTimer
import app.toque.ui.KnobNav
import app.toque.ui.MainActivity
import app.toque.ui.Parts
import app.toque.ui.Screen
import app.toque.ui.Ui

/** Onglet Robot : la balance, les fonctions, les raccourcis par geste et le minuteur, comme sur le téléphone. */
class RobotScreen(a: MainActivity) : Screen(a) {
    override val title get() = tr("Le robot")
    override val tab = "robot"

    private lateinit var problem: TextView
    private lateinit var weight: TextView
    private lateinit var timerText: TextView
    private lateinit var timerIcon: Icon
    private var timerMin = 15

    override fun build(): View {
        val root = Ui.vertical(c)
        root.setPadding(Ui.u(20), Ui.u(4), Ui.u(20), Ui.u(16))

        // ---- trois mesures, une ligne
        val top = Ui.horizontal(c)
        val w = measure(tr("Balance"))
        weight = w.getChildAt(1) as TextView
        w.addView(Ui.spacer(c, weight = 1f), LinearLayout.LayoutParams(0, 1, 1f))
        problem = Ui.ellipsize(Ui.text(c, "", 17f, Ui.WARN, Ui.MEDIUM))
        w.addView(problem, Ui.lp(Ui.WRAP, Ui.WRAP, r = 14))
        val zero = Ui.text(c, tr("Zéro"), 18f, Ui.TEXT, Ui.MEDIUM).apply { gravity = Gravity.CENTER }
        zero.background = Ui.pressable(Ui.round(Ui.SURFACE3, 16f), 16f)
        zero.isClickable = true
        zero.contentDescription = tr("Remettre la balance à zéro")
        zero.setOnClickListener {
            val snap = a.machine.snapshot
            val blocker = zeroBlocker(snap)
            // Plus aucune confirmation : ce Zéro ne détruit plus rien. Il demandait avant, parce que la
            // tare partait à la carte et faisait déclasser les deux pesées du bol vide ; c'est désormais un
            // décalage logiciel (`MachineController.tareOffsetG`), et une question sans conséquence à la
            // clé n'apprend rien à personne. Seul `zeroBlocker` parle encore, quand le geste n'a pas de sens.
            if (blocker != null) a.toast(blocker, Ui.WARN) else startTare()
        }
        w.addView(zero, LinearLayout.LayoutParams(Ui.u(80), Ui.u(52)))
        top.addView(w, LinearLayout.LayoutParams(0, Ui.u(72), 1.6f).apply { rightMargin = Ui.u(14) })
        val m = measure(tr("Minuteur"))
        timerText = m.getChildAt(1) as TextView
        m.addView(Ui.spacer(c, weight = 1f), LinearLayout.LayoutParams(0, 1, 1f))
        timerIcon = Icon(c, Icon.Kind.TIMER, Ui.ACCENT)
        m.addView(timerIcon, LinearLayout.LayoutParams(Ui.u(28), Ui.u(28)))
        m.background = Ui.pressable(Ui.round(Ui.SURFACE, 20f), 20f)
        m.isClickable = true
        m.contentDescription = tr("Minuteur")
        m.setOnClickListener { timerSheet() }
        top.addView(m, LinearLayout.LayoutParams(0, Ui.u(72), 1f))
        root.addView(top, Ui.lp(Ui.MATCH, Ui.WRAP))

        // ---- fonctions : seules celles que la base de ce robot exécuterait (jamais un nom de modèle)
        val fns = listOf<Triple<Triple<String, String, String>, () -> Boolean, () -> Unit>>(
            Triple(Triple("chop", tr("Manuel"), tr("Tu règles tout")), { offered(Programs.manual(2, 0, Direction.CLOCKWISE, 60_000L)) }, { a.push(ManualScreen(a)) }),
            Triple(Triple("turbo", tr("Turbo"), tr("Par à-coups")), { BoardOffer.offersTurbo(a.codec) }, { turbo() }),
            Triple(Triple("knead", tr("Pétrir"), tr("Pâtes et pains")), { offered(KNEAD.make(KNEAD.seconds * 1000L)) }, { program(KNEAD) }),
            Triple(Triple("saute", tr("Rissoler"), tr("Dorer à 130 °C")), { offered(TOAST.make(TOAST.seconds * 1000L)) }, { program(TOAST) }),
            Triple(Triple("steam", tr("Vapeur"), tr("Cuve vapeur")), { offered(STEAM.make(STEAM.seconds * 1000L)) }, { program(STEAM) }),
            Triple(Triple("wash", tr("Nettoyer"), tr("Pas à pas")), { offered(m(60, 3, 50).toJob("")!!) }, { clean() }),
        ).filter { it.second() }.map { it.first to it.third }
        // Grille de trois par ligne, quel qu'en soit le nombre : une fonction masquée ne laisse pas de trou.
        for (row in fns.chunked(3)) {
            val line = Ui.horizontal(c, Gravity.TOP)
            for (k in 0 until 3) {
                val item = row.getOrNull(k)
                val v = if (item == null) View(c) else tile(item.first.first, item.first.second, item.first.third, item.second)
                line.addView(v, LinearLayout.LayoutParams(0, Ui.MATCH, 1f).apply { if (k < 2) rightMargin = Ui.u(14) })
            }
            root.addView(line, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f).apply { topMargin = Ui.u(14) })
        }

        // ---- raccourcis par geste
        val gest = Ui.horizontal(c)
        for (g in GESTURES.filter { g -> g.list.any { offeredStep(it.second) } }) {
            val b = Ui.vertical(c, Gravity.CENTER)
            val label = tr(g.name)
            b.addView(Icon(c, g.icon, Ui.TEXT2), LinearLayout.LayoutParams(Ui.u(28), Ui.u(28)))
            b.addView(Ui.text(c, label, 17f, Ui.TEXT, Ui.MEDIUM), Ui.lp(Ui.WRAP, Ui.WRAP, t = 8))
            b.background = Ui.pressable(Ui.round(0, 18f), 18f)
            b.isClickable = true
            b.contentDescription = label
            b.setOnClickListener { gesture(g) }
            gest.addView(b, LinearLayout.LayoutParams(0, Ui.u(88), 1f))
        }
        root.addView(gest, Ui.lp(Ui.MATCH, Ui.WRAP, t = 10))
        refreshTimer()
        return root
    }

    /**
     * La remise à zéro elle-même, les vérifications faites.
     *
     * [zeroBlocker] est **rejoué ici** : entre l'appui et l'envoi, un bol retiré ferait annoncer
     * « remise à zéro dans 1 seconde » pour une demande que le contrôleur abandonne
     * (`MachineController.observeTare`, branche sans bol).
     */
    private fun startTare() {
        val blocker = zeroBlocker(a.machine.snapshot)
        if (blocker != null) {
            a.toast(blocker, Ui.WARN)
            return
        }
        a.machine.tare()
        a.toast(tr("Retire ta main : remise à zéro dans 1 seconde"))
    }

    /**
     * Ce qui empêche une remise à zéro d'aboutir, en toutes lettres, ou `null` quand rien ne l'empêche.
     * Écrit une fois et appelé deux fois : à l'appui sur « Zéro » et de nouveau à l'envoi.
     */
    private fun zeroBlocker(s: Snapshot): String? = when {
        // Sans échantillon, ce n'est pas le bol qui manque mais la liaison : accuser le bol envoie son
        // propriétaire poser un bol déjà en place.
        !s.hasSample -> tr("Pas de mesure de la base : vérifie la liaison avant de remettre la balance à zéro")
        // Sur une balance qui pèse brut, la demande est abandonnée sans bol (cf. MachineController.observeTare) :
        // on le dit, au lieu d'annoncer une remise à zéro qui n'aura pas lieu.
        a.codec.scaleIsGross && !s.bowlDetected -> tr("Pose le bol avant de remettre la balance à zéro")
        else -> null
    }


    /**
     * La base de ce robot exécuterait-elle ce programme. Seul son avis masque : un refus qui tient à
     * l'état du moment (bol chaud, couvercle) reste un refus motivé à l'appui.
     */
    private fun offered(spec: JobSpec) = BoardOffer.offers(spec, a.codec)

    /** Même question pour un réglage de raccourci (le Turbo n'a pas de programme). */
    private fun offeredStep(m: StepMachine): Boolean =
        if (m.program == StepProgram.TURBO) BoardOffer.offersTurbo(a.codec)
        else m.toJob("")?.let { offered(it) } ?: false

    /** Une mesure : libellé, grande valeur. */
    private fun measure(label: String): LinearLayout {
        val row = Ui.horizontal(c)
        row.background = Ui.round(Ui.SURFACE, 20f)
        row.setPadding(Ui.u(20), 0, Ui.u(14), 0)
        row.addView(Ui.text(c, label, 16f, Ui.TEXT2), LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { rightMargin = Ui.u(12) })
        row.addView(Ui.text(c, "—", 30f, Ui.TEXT, Ui.DISPLAY).apply { maxLines = 1 })
        return row
    }

    private fun tile(img: String, name: String, sub: String, act: () -> Unit): View {
        val t = Ui.horizontal(c)
        t.background = Ui.pressable(Ui.round(Ui.SURFACE, 22f), 22f)
        Parts.clipRound(t, 22f)
        t.addView(Parts.scene(c, img), LinearLayout.LayoutParams(Ui.u(128), Ui.MATCH))
        val col = Ui.vertical(c)
        col.setPadding(Ui.u(18), 0, Ui.u(8), 0)
        col.addView(Ui.ellipsize(Parts.title(c, name, 26f)))
        col.addView(Ui.ellipsize(Ui.text(c, sub, 16f, Ui.TEXT2)), Ui.lp(t = 4))
        t.addView(col, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        t.isClickable = true
        t.contentDescription = name
        t.setOnClickListener { act() }
        return t
    }

    // ------------------------------------------------------------------ programmes

    private class Prog(val name: String, val scene: String, val text: String, val seconds: Int, val min: Int, val max: Int, val step: Int,
                       val go: String, val make: (Long) -> JobSpec)

    private fun program(p: Prog, preset: Int = p.seconds, label: String = tr(p.name)) {
        var sec = preset.coerceIn(p.min, p.max)
        val card = sheet(p.scene, label, tr(p.text))
        val col = card.getChildAt(1) as LinearLayout
        val value = Ui.text(c, Ui.duration(sec), 34f, Ui.TEXT, Ui.DISPLAY).apply { gravity = Gravity.CENTER }
        fun set(d: Int) { sec = (sec + d * p.step).coerceIn(p.min, p.max); value.text = Ui.duration(sec) }
        val dur = Ui.horizontal(c)
        dur.addView(Ui.button(c, "", Ui.Style.SECONDARY, Icon.Kind.MINUS, height = 56) { set(-1) }, Ui.lp(Ui.u(70), Ui.WRAP))
        dur.addView(value, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        dur.addView(Ui.button(c, "", Ui.Style.SECONDARY, Icon.Kind.PLUS, height = 56) { set(1) }, Ui.lp(Ui.u(70), Ui.WRAP))
        KnobNav.adjustable(dur) { d -> set(d) }
        col.addView(dur, Ui.lp(Ui.MATCH, Ui.WRAP, t = 14))
        buttons(col, tr(p.go)) {
            a.closeOverlay()
            a.startJob(p.make(sec * 1000L))
        }
        a.showOverlay(card, 760)
    }

    private fun turbo() {
        val card = sheet("turbo", tr("Turbo"), tr("Coups très courts à vitesse maximale, sans chauffe. Contenu froid, bol rempli à moitié au plus. 3 secondes maximum par appui. Reste appuyé sur l'écran.") +
            "\n" + tr("Avec la lame seulement : retire le fouet avant."))
        val col = card.getChildAt(1) as LinearLayout
        col.addView(HoldButton(c, tr("Maintenir pour Turbo"), onDown = {
            // MAC-B11, laissé ouvert à dessein : aucune base ne dit quel accessoire est monté (ni le Connect
            // ni le Smart n'ont de capteur ; `Snapshot.accessory` n'est que celui *déclaré* par le travail en
            // cours). Il n'y a donc pas d'« accessoire réel » à transmettre. Le Turbo se fait à la lame — le
            // fouet le refuse (`accessory_turbo`) — et c'est la feuille qui le dit à la personne ; l'écran
            // Manuel, lui, transmet l'accessoire qu'on y a choisi.
            a.turboPress(Accessory.BLADE)
        }, onUp = { a.machine.turboUp() }), Ui.lp(Ui.MATCH, Ui.u(76), t = 18))
        col.addView(Ui.button(c, tr("Fermer"), Ui.Style.GHOST, height = 56) { a.machine.turboUp(); a.closeOverlay() }, Ui.lp(Ui.MATCH, Ui.WRAP, t = 12))
        a.showOverlay(card, 760, dismissOnScrim = false)
    }

    /** Rendu du geste à gauche, texte et boutons à droite (colonne = second enfant). */
    private fun sheet(scene: String, name: String, text: String): LinearLayout {
        val card = Ui.horizontal(c, Gravity.CENTER_VERTICAL)
        card.background = Ui.round(Ui.SURFACE2, 26f)
        card.setPadding(Ui.u(18), Ui.u(18), Ui.u(24), Ui.u(18))
        card.addView(Parts.scene(c, scene), LinearLayout.LayoutParams(Ui.u(230), Ui.u(290)).apply { rightMargin = Ui.u(22) })
        val col = Ui.vertical(c)
        col.addView(Parts.title(c, name, 32f))
        col.addView(Ui.text(c, text, 18f, Ui.TEXT2).apply { setLineSpacing(0f, 1.15f) }, Ui.lp(t = 10))
        card.addView(col, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        return card
    }

    private fun buttons(col: LinearLayout, go: String, onGo: () -> Unit) {
        col.addView(Ui.button(c, go, Ui.Style.PRIMARY, Icon.Kind.PLAY, height = 64) { onGo() }, Ui.lp(Ui.MATCH, Ui.WRAP, t = 16))
        col.addView(Ui.button(c, tr("Annuler"), Ui.Style.GHOST, height = 52) { a.closeOverlay() }, Ui.lp(Ui.MATCH, Ui.WRAP, t = 10))
    }

    // ------------------------------------------------------------------ raccourcis par geste

    private class Gesture(val id: String, val name: String, val icon: Icon.Kind, val list: List<Pair<String, StepMachine>>)

    private fun gesture(g: Gesture) {
        val card = Ui.card(c, 26f, Ui.SURFACE2)
        card.setPadding(Ui.u(26), Ui.u(20), Ui.u(26), Ui.u(20))
        card.addView(Parts.title(c, tr(g.name), 30f))
        val items = ArrayList<Pair<String, () -> Unit>>()
        if (g.id == "heat" && offered(WARM.make(WARM.seconds * 1000L))) items += Pair(tr("Garder au chaud (60 °C)")) { program(WARM) }
        if (g.id == "clean") {
            items += Pair(tr("Nettoyage pas à pas")) { clean() }
            items += Pair(tr("Historique des cuissons")) { a.closeOverlay(); a.push(ActivityScreen(a)) }
            // Seulement sur une base qui pèse brut : ailleurs la carte est déjà tarée, il n'y a rien
            // à peser et le bouton n'aurait aucun sens.
            if (a.codec.scaleIsGross) items += Pair(tr("Peser le bol vide")) { weighEmptyBowl() }
            // Proposé seulement quand il a un sens : base sans mesure exploitable, et présomption armée.
            if (!a.codec.temperatureReliable && a.snapshot.contentMayBeHot)
                items += Pair(tr("Le bol n'est pas chaud")) { declareNotHot() }
        }
        // Un raccourci que la base de ce robot refuserait n'est pas proposé.
        for ((rawLabel, m) in g.list.filter { offeredStep(it.second) }) {
            val label = tr(rawLabel)
            items += Pair(label) {
                a.closeOverlay()
                if (m.program == StepProgram.STEAM) program(STEAM, m.seconds, tr("Vapeur · %s", label)) else a.push(ManualScreen(a, m, label))
            }
        }
        for (pair in items.chunked(2)) {
            val line = Ui.horizontal(c)
            for ((k, it) in pair.withIndex()) {
                val b = Ui.text(c, it.first, 18f, Ui.TEXT, Ui.MEDIUM).apply { gravity = Gravity.CENTER; setPadding(Ui.u(10), 0, Ui.u(10), 0) }
                b.background = Ui.pressable(Ui.round(Ui.SURFACE3, 16f), 16f)
                b.isClickable = true
                b.setOnClickListener { _ -> it.second() }
                line.addView(b, LinearLayout.LayoutParams(0, Ui.u(54), 1f).apply { if (k == 0) rightMargin = Ui.u(10) })
            }
            if (pair.size == 1) line.addView(View(c), LinearLayout.LayoutParams(0, 1, 1f))
            card.addView(line, Ui.lp(Ui.MATCH, Ui.WRAP, t = 10))
        }
        card.addView(Ui.text(c, tr("Le réglage s'ouvre prêt : tu peux tout changer avant de démarrer."), 15f, Ui.TEXT2), Ui.lp(t = 14))
        card.addView(Ui.button(c, tr("Fermer"), Ui.Style.GHOST, height = 50) { a.closeOverlay() }, Ui.lp(Ui.MATCH, Ui.WRAP, t = 10))
        a.showOverlay(card, 720)
    }

    /**
     * **Déclare que le bol ne contient rien de chaud.** Sur ce robot la sonde répond 0 °C bol bouillant
     * compris, et la balance éparpille de plusieurs centaines de grammes : ni l'une ni l'autre ne peut
     * dire si le bol a été vidé (mesures du 28/12, cf. `MachineController.updateHeatPresumption`). La
     * seule chose vraie dont on dispose est le regard de la personne dans le bol — alors on le lui
     * demande, une fois, et cela tient jusqu'à la chauffe suivante.
     *
     * Le texte demande de **vider le contenu chaud**, jamais de « soulever le bol » : soulever un bol plein
     * et le reposer ne refroidit rien.
     */
    private fun declareNotHot() {
        a.confirm(
            tr("Le bol n'est pas chaud"),
            tr("Ce robot ne sait pas mesurer si le bol a refroidi : il te le demande. Regarde dans le bol — s'il contient encore quelque chose de chaud, vide-le d'abord. Cela vaut jusqu'à la prochaine chauffe."),
            tr("Le bol n'est pas chaud"), icon = Icon.Kind.SPARKLES,
        ) {
            // Refus (`declare_heating`, `declare_hot`…) : `refusal` en affiche le motif tel que le contrôleur
            // l'écrit. Accord : on le dit aussi, sans quoi rien ne distinguait un appui pris en compte d'un appui perdu.
            a.machine.declareNotHot { v -> if (!v.ok) a.refusal(v) else a.toast(tr("C'est noté : le bol n'est pas chaud, jusqu'à la prochaine chauffe.")) }
        }
    }

    /**
     * Relève le poids du bol vide comme référence. Rien ne permet de mesurer qu'un bol est vide : c'est
     * l'utilisateur qui l'affirme, le contrôleur vérifiant tout le reste (bol détecté, couvercle retiré,
     * moteur arrêté, poids stable). Sans cette référence, le poids net reste inconnu.
     */
    private fun weighEmptyBowl() {
        a.confirm(
            tr("Peser le bol vide"),
            tr("1 sur 2 : bol vide et sec, posé dans le robot, couvercle retiré. Ne touche ni le bol ni l'écran."),
            tr("C'est bon, peser"), icon = Icon.Kind.SPARKLES,
        ) {
            a.machine.calibrateScale { v ->
                if (v.ok) weighCoveredBowl() else a.refusal(v)
            }
        }
    }

    /**
     * Seconde pesée, couvercle posé. Ce n'est pas un raffinement : la balance pèse aussi le couvercle et
     * **le robot ne chauffe que couvercle posé**, donc sans elle le poids est inconnu pendant toute
     * chauffe et la protection contre la chauffe à vide reste muette. On enchaîne les deux, un
     * propriétaire qui s'arrête après la première n'ayant qu'une moitié de balance.
     */
    private fun weighCoveredBowl() {
        a.confirm(
            tr("Peser le bol avec son couvercle"),
            tr("2 sur 2 : pose le couvercle sur le bol vide et verrouille-le, bouchon compris. C'est dans cette position que le robot chauffe, et la balance pèse aussi le couvercle."),
            tr("C'est bon, peser"), icon = Icon.Kind.SPARKLES, dismissOnScrim = false,
            // abandonner la 2ᵉ pesée laisse le poids inconnu couvercle posé : on le dit, sans fermer d'un toucher à côté
            onNo = { a.toast(tr("Seconde pesée abandonnée : sans elle, le poids reste inconnu couvercle posé, donc pendant toute chauffe. Refais « Peser le bol vide » jusqu'au bout."), Ui.WARN) },
        ) {
            a.machine.calibrateScaleCovered { v ->
                if (v.ok) a.toast(tr("Poids du bol vide enregistré")) else a.refusal(v)
            }
        }
    }

    private fun clean() {
        val steps = listOf(
            tr("Vide le bol et rince-le à l'eau tiède."),
            tr("1 litre d'eau, une goutte de liquide vaisselle, couvercle et gobelet en place."),
            tr("Prélavage : 1 min, 50 °C, vitesse 3."),
            tr("Vide, rince, essuie le bol ET son dessous : les contacts restent secs."),
        )
        val card = sheet("wash", tr("Nettoyer"), steps.withIndex().joinToString("\n") { "${it.index + 1}.  ${it.value}" })
        buttons(card.getChildAt(1) as LinearLayout, tr("Ouvrir le prélavage")) {
            a.closeOverlay()
            a.push(ManualScreen(a, m(60, 3, 50), tr("Prélavage")))
        }
        a.showOverlay(card, 800)
    }

    // ------------------------------------------------------------------ minuteur

    private fun timerSheet() {
        if (KitchenTimer.running) {
            a.confirm(tr("Minuteur"), tr("Encore %s.", Ui.clock(KitchenTimer.remainingMs())), tr("Arrêter"), tr("Fermer"), icon = Icon.Kind.TIMER) { KitchenTimer.cancel(a); refreshTimer() }
            return
        }
        val card = Ui.card(c, 26f, Ui.SURFACE2)
        card.setPadding(Ui.u(30), Ui.u(26), Ui.u(30), Ui.u(22))
        card.addView(Parts.title(c, tr("Minuteur"), 30f))
        val value = Ui.text(c, Parts.minutes(timerMin), 54f, Ui.TEXT, Ui.DISPLAY).apply { gravity = Gravity.CENTER }
        fun bump(d: Int) {
            timerMin = TIMES[(TIMES.indexOf(timerMin).coerceAtLeast(0) + d).coerceIn(0, TIMES.size - 1)]
            value.text = Parts.minutes(timerMin)
        }
        val row = Ui.horizontal(c)
        row.addView(Ui.button(c, "", Ui.Style.SECONDARY, Icon.Kind.MINUS, height = 64) { bump(-1) }, Ui.lp(Ui.u(90), Ui.WRAP))
        row.addView(value, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        row.addView(Ui.button(c, "", Ui.Style.SECONDARY, Icon.Kind.PLUS, height = 64) { bump(1) }, Ui.lp(Ui.u(90), Ui.WRAP))
        KnobNav.adjustable(row) { d -> bump(d) }
        card.addView(row, Ui.lp(Ui.MATCH, Ui.WRAP, t = 24))
        val buttons = Ui.horizontal(c)
        buttons.addView(Ui.button(c, tr("Fermer"), Ui.Style.GHOST, height = 60) { a.closeOverlay() }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { rightMargin = Ui.u(12) })
        buttons.addView(Ui.button(c, tr("Lancer"), Ui.Style.PRIMARY, Icon.Kind.PLAY, height = 60) { KitchenTimer.start(a, timerMin); a.closeOverlay(); refreshTimer() }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        card.addView(buttons, Ui.lp(Ui.MATCH, Ui.WRAP, t = 26))
        a.showOverlay(card, 560)
    }

    private fun refreshTimer() {
        timerText.text = if (KitchenTimer.running) Ui.clock(KitchenTimer.remainingMs()) else "—"
        timerIcon.color = if (KitchenTimer.running) Ui.ACCENT else Ui.TEXT2
    }

    private val tick = object : Runnable {
        override fun run() {
            refreshTimer()
            view.postDelayed(this, 500)
        }
    }

    override fun onShow() {
        view.removeCallbacks(tick)
        view.post(tick)
    }

    override fun onHide() {
        view.removeCallbacks(tick)
    }

    override fun onSnapshot(s: Snapshot) {
        // la base n'envoie pas de poids pendant un programme
        weight.text =
            if (!s.hasSample || s.running || !s.weightKnown || s.tareWaiting) "—" else "${BowlScale.grams} g"
        problem.text = when {
            !s.hasSample -> tr("Base non connectée")
            s.hasFault -> s.faultMessage
            !s.bowlDetected -> tr("Bol absent")
            // Les deux pesées manquent : la balance affiche « — » et une chauffe commandée à distance
            // est refusée. Sans ce rappel, cet état passe pour une panne de balance. Une seule
            // branche, les deux pesées étant indissociables.
            s.emptyBowlRefsMissing -> tr("2 pesées du bol vide à faire (Entretien)")
            // Net franchement négatif (MAC-N1) : la référence de bol vide ne vaut plus, le poids est inconnu
            // pour la chauffe à vide. Seul remède : refaire les deux pesées (Entretien › Peser le bol vide).
            s.scaleReferenceDoubtful -> tr("Balance douteuse : repèse le bol vide (Entretien)")
            else -> ""
        }
    }

    private companion object {
        val TIMES = listOf(1, 2, 3, 5, 8, 10, 12, 15, 20, 25, 30, 45, 60, 90, 120)

        fun m(seconds: Int, speed: Int, tempC: Int = 0, accessory: Accessory = Accessory.BLADE) =
            StepMachine(StepProgram.MANUAL, seconds, speed, tempC, false, accessory)

        fun steam(seconds: Int) = StepMachine(StepProgram.STEAM, seconds)

        val KNEAD = Prog(trKey("Pétrir"), "knead", trKey("Pâtes à pain, pizza, brioche. Lame en place, couvercle verrouillé. Alterne les deux sens à vitesse 4, sans chauffer."),
            45, 30, 120, 5, trKey("Démarrer")) { Programs.knead(it) }
        val TOAST = Prog(trKey("Rissoler"), "saute", trKey("Faire dorer oignons, lardons, viandes à 130 °C. Ajoute un peu de matière grasse. La lame remue doucement à l'envers."),
            420, 180, 840, 30, trKey("Démarrer")) { Programs.toast(it) }
        val STEAM = Prog(trKey("Vapeur"), "steam", trKey("Verse au moins 500 ml d'eau. Pose la cuve vapeur sur le bol à la place du couvercle, ferme-la avec son couvercle transparent. " +
            "La lame ne tourne pas. Attention à la vapeur en ouvrant."), 1200, 300, 3600, 60, trKey("Cuve posée, démarrer")) { Programs.steam(it) }
        val WARM = Prog(trKey("Garder au chaud"), "warm", trKey("60 °C en remuant doucement à l'envers. 60 minutes maximum, pour un plat déjà cuit."),
            1200, 300, 3600, 300, trKey("Démarrer")) { Programs.manual(1, Mcc.levelForCelsius(60), Direction.COUNTER_CLOCKWISE, it, label = tr("Garder au chaud")) }

        val GESTURES = listOf(
            Gesture("chop", trKey("Hacher"), Icon.Kind.SLICE, listOf(trKey("Oignon") to m(5, 5), trKey("Ail") to m(3, 7), trKey("Herbes fraîches") to m(4, 7), trKey("Carottes") to m(5, 5),
                trKey("Râper du parmesan") to m(10, 8), trKey("Noix, amandes") to m(8, 6), trKey("Viande crue") to m(10, 6), trKey("Chapelure (pain sec)") to m(15, 8))),
            Gesture("blend", trKey("Mixer"), Icon.Kind.BLEND, listOf(trKey("Soupe bien lisse") to m(60, 8), trKey("Smoothie") to m(45, 8), trKey("Compote") to m(30, 6),
                trKey("Purée pour bébé") to m(40, 7), trKey("Pâte à crêpes") to m(20, 5), trKey("Houmous") to m(60, 7))),
            Gesture("heat", trKey("Chauffer"), Icon.Kind.FLAME, listOf(trKey("Faire revenir oignon et ail") to m(180, 1, 120), trKey("Réchauffer une soupe") to m(300, 2, 90),
                trKey("Chauffer du lait") to m(300, 2, 80), trKey("Fondre du chocolat") to m(180, 2, 50), trKey("Fondre du beurre") to m(120, 1, 50), trKey("Lait à 37 °C (yaourts)") to m(300, 1, 37))),
            Gesture("pastry", trKey("Pâtisserie"), Icon.Kind.CAKE, listOf(trKey("Sucre glace") to m(15, 10), trKey("Monter des blancs") to m(240, 4, 0, Accessory.WHISK),
                trKey("Crème chantilly") to m(90, 4, 0, Accessory.WHISK), trKey("Mélanger une pâte à gâteau") to m(30, 4))),
            Gesture("steam", trKey("Vapeur"), Icon.Kind.STEAM, listOf(trKey("Légumes") to steam(1200), trKey("Poisson") to steam(900), trKey("Riz au panier") to steam(1080), trKey("Œufs durs") to steam(840))),
            Gesture("clean", trKey("Entretien"), Icon.Kind.SPARKLES, listOf(trKey("Prélavage du bol") to m(60, 3, 50))),
        )
    }
}
