package app.toque.ui.screens

import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import app.toque.core.i18n.tr
import app.toque.core.recipes.Cookomix
import app.toque.core.recipes.Recipe
import app.toque.core.recipes.StepMachine
import app.toque.core.recipes.StepProgram
import app.toque.ui.Icon
import app.toque.ui.KnobNav
import app.toque.ui.MainActivity
import app.toque.ui.Parts
import app.toque.ui.Screen
import app.toque.ui.Ui
import app.toque.web.WebControl

/** Créer ou modifier sa recette : mêmes règles que sur le téléphone (réglages vérifiés par les limites de sécurité). */
class CreateScreen(a: MainActivity, private val edit: Recipe? = null) : Screen(a) {
    override val title get() = if (edit == null) tr("Créer une recette") else tr("Modifier")
    override val tab = "recettes"

    private class Draft(var text: String, var machine: StepMachine?)

    private var name = edit?.title ?: ""
    private var servings = edit?.servings?.takeIf { it > 0 } ?: 4
    private var minutes = edit?.totalMinutes?.takeIf { it > 0 } ?: 30
    private var ingredients = edit?.allIngredients?.joinToString("\n") { i -> listOf(i.qty, i.unit, i.name).filter { it.isNotBlank() }.joinToString(" ") } ?: ""
    private val steps = ArrayList<Draft>().apply { edit?.steps?.forEach { add(Draft(it.text, it.machine)) } }
    private lateinit var stepBox: LinearLayout
    private lateinit var titleField: EditText
    private lateinit var ingField: EditText
    private val refresh = ArrayList<() -> Unit>()
    private var saved = false

    override fun build(): View {
        val root = Ui.horizontal(c, Gravity.TOP)
        root.setPadding(Ui.u(20), Ui.u(4), Ui.u(20), Ui.u(16))
        val left = Ui.vertical(c)
        // même import que sur le téléphone : une recette publique de cookomix.com, par son lien
        if (edit == null) left.addView(Ui.button(c, tr("Importer depuis Cookomix"), Ui.Style.SECONDARY, Icon.Kind.DOWNLOAD, height = 54, textSize = 18f) { cookomixSheet() },
            Ui.lp(Ui.MATCH, Ui.WRAP, b = 6))
        label(left, tr("Titre"))
        titleField = field(name, tr("Nom de la recette"), 1) { name = it }
        left.addView(titleField, Ui.lp(Ui.MATCH, Ui.u(58)))
        stepper(left, tr("Personnes"), { "$servings" }) { d -> servings = (servings + d).coerceIn(1, 20) }
        stepper(left, tr("Temps total"), { Parts.minutes(minutes) }) { d -> minutes = (minutes + d * 5).coerceIn(5, 600) }
        label(left, tr("Ingrédients, un par ligne"))
        ingField = field(ingredients, tr("200 g farine\n2 œufs\n50 cl lait"), 5) { ingredients = it }
        left.addView(ingField, Ui.lp(Ui.MATCH, Ui.u(170)))
        root.addView(Ui.scroll(c, left), LinearLayout.LayoutParams(0, Ui.MATCH, 0.9f).apply { rightMargin = Ui.u(22) })

        val right = Ui.vertical(c)
        label(right, tr("Étapes"))
        stepBox = Ui.vertical(c)
        right.addView(Ui.scroll(c, stepBox), LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        right.addView(Ui.button(c, tr("Enregistrer"), Ui.Style.PRIMARY, Icon.Kind.CHECK, height = 64) { save() }, Ui.lp(Ui.MATCH, Ui.WRAP, t = 12))
        root.addView(right, LinearLayout.LayoutParams(0, Ui.MATCH, 1f))
        drawSteps()
        return root
    }

    private fun label(box: LinearLayout, t: String) = box.addView(Ui.text(c, t, 17f, Ui.TEXT2, Ui.MEDIUM), Ui.lp(t = 6, b = 8))

    private fun field(value: String, hint: String, lines: Int, change: (String) -> Unit) = EditText(c).apply {
        setText(value)
        this.hint = hint
        setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.uf(19f))
        setTextColor(Ui.TEXT)
        setHintTextColor(Ui.TEXT3)
        background = Ui.round(Ui.SURFACE2, 16f, Ui.STROKE, 1f)
        setPadding(Ui.u(16), Ui.u(10), Ui.u(16), Ui.u(10))
        imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
        if (lines == 1) { setSingleLine(); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES } else {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            gravity = Gravity.TOP
        }
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c1: Int, a1: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c1: Int) {}
            override fun afterTextChanged(s: Editable?) = change(s?.toString() ?: "")
        })
    }

    private fun stepper(box: LinearLayout, label: String, value: () -> String, change: (Int) -> Unit) {
        val row = Ui.horizontal(c)
        row.addView(Ui.text(c, label, 18f, Ui.TEXT), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        val v = Ui.text(c, value(), 22f, Ui.TEXT, Ui.DISPLAY).apply { gravity = Gravity.CENTER }
        fun go(d: Int) { change(d); v.text = value() }
        refresh += { v.text = value() }
        row.addView(Ui.button(c, "", Ui.Style.SECONDARY, Icon.Kind.MINUS, height = 48) { go(-1) }, Ui.lp(Ui.u(60), Ui.WRAP))
        row.addView(v, LinearLayout.LayoutParams(Ui.u(110), Ui.WRAP))
        row.addView(Ui.button(c, "", Ui.Style.SECONDARY, Icon.Kind.PLUS, height = 48) { go(1) }, Ui.lp(Ui.u(60), Ui.WRAP))
        KnobNav.adjustable(row) { d -> go(d) }
        box.addView(row, Ui.lp(Ui.MATCH, Ui.WRAP, t = 12))
    }

    private fun drawSteps() {
        stepBox.removeAllViews()
        for ((i, s) in steps.withIndex()) {
            val row = Ui.horizontal(c)
            row.background = Ui.pressable(Ui.round(Ui.SURFACE, 18f), 18f)
            row.setPadding(Ui.u(16), Ui.u(12), Ui.u(6), Ui.u(12))
            row.addView(Ui.text(c, "${i + 1}", 22f, Ui.ACCENT, Ui.DISPLAY), LinearLayout.LayoutParams(Ui.u(34), Ui.WRAP))
            val col = Ui.vertical(c)
            col.addView(Ui.ellipsize(Ui.text(c, s.text.ifBlank { tr("(sans texte)") }, 18f, Ui.TEXT), 2))
            s.machine?.let { m -> col.addView(Ui.text(c, m.summary, 16f, Ui.ACCENT, Ui.MEDIUM), Ui.lp(t = 4)) }
            row.addView(col, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
            val x = Icon(c, Icon.Kind.CLOSE, Ui.TEXT2)
            x.setPadding(Ui.u(14), Ui.u(14), Ui.u(14), Ui.u(14))
            x.isClickable = true
            x.contentDescription = tr("Supprimer l'étape %d", i + 1)
            x.setOnClickListener { steps.removeAt(i); drawSteps() }
            row.addView(x, LinearLayout.LayoutParams(Ui.u(52), Ui.u(52)))
            row.isClickable = true
            row.setOnClickListener { stepSheet(s, false) }
            stepBox.addView(row, Ui.lp(Ui.MATCH, Ui.WRAP, b = 10))
        }
        stepBox.addView(Ui.button(c, tr("Ajouter une étape"), Ui.Style.GHOST, Icon.Kind.PLUS, height = 56, textSize = 18f) { stepSheet(Draft("", null), true) }, Ui.lp(Ui.MATCH, Ui.WRAP))
        if (steps.isEmpty()) stepBox.addView(Ui.text(c, tr("Au moins une étape doit utiliser le robot."), 16f, Ui.TEXT2), Ui.lp(t = 12))
    }

    /** Une étape : le texte, puis (si on veut) le réglage du robot. */
    private fun stepSheet(s: Draft, isNew: Boolean) {
        var text = s.text
        var m = s.machine
        val card = Ui.card(c, 26f, Ui.SURFACE2)
        card.setPadding(Ui.u(26), Ui.u(20), Ui.u(26), Ui.u(18))
        val input = field(text, tr("Ajouter l'oignon et l'ail…"), 2) { text = it }
        card.addView(input, Ui.lp(Ui.MATCH, Ui.u(88)))
        val box = Ui.vertical(c)
        card.addView(box, Ui.lp(Ui.MATCH, Ui.WRAP, t = 12))
        fun draw() {
            box.removeAllViews()
            val line = Ui.horizontal(c)
            val kinds = listOf<Pair<String, StepMachine?>>(tr("À la main") to null, tr("Manuel") to StepMachine(StepProgram.MANUAL, 60, 3, 100), tr("Pétrir") to StepMachine(StepProgram.KNEAD, 60),
                tr("Rissoler") to StepMachine(StepProgram.TOAST, 420), tr("Vapeur") to StepMachine(StepProgram.STEAM, 1200))
            for ((k, x) in kinds.withIndex()) {
                val t = Ui.toggleChip(c, x.first, m?.program == x.second?.program) { m = x.second; a.hideKeyboard(); draw() }
                t.gravity = Gravity.CENTER
                t.setPadding(0, 0, 0, 0)
                line.addView(t, LinearLayout.LayoutParams(0, Ui.u(48), 1f).apply { if (k < kinds.size - 1) rightMargin = Ui.u(8) })
            }
            box.addView(line)
            val cur = m ?: return
            stepper(box, tr("Durée"), { Ui.duration((m ?: cur).seconds) }) { d -> m = (m ?: cur).let { it.copy(seconds = nextSeconds(it, d)) } }
            if (cur.program == StepProgram.MANUAL) {
                stepper(box, tr("Température"), { (m ?: cur).tempC.let { if (it == 0) tr("sans") else "$it °C" } }) { d ->
                    m = (m ?: cur).let { x -> val t = TEMPS[(TEMPS.indexOf(x.tempC).coerceAtLeast(0) + d).coerceIn(0, TEMPS.size - 1)]; x.copy(tempC = t, speed = if (t > 0) minOf(3, x.speed) else x.speed) }
                }
                stepper(box, tr("Sens"), { if ((m ?: cur).reverse) tr("inverse") else tr("normal") }) { _ -> m = (m ?: cur).let { x -> val r = !x.reverse; x.copy(reverse = r, speed = if (r) minOf(3, x.speed) else x.speed) }; draw() }
                stepper(box, tr("Vitesse"), { "${(m ?: cur).speed}" }) { d ->
                    m = (m ?: cur).let { x -> val max = if (x.tempC > 0 || x.reverse) 3 else 10; x.copy(speed = (x.speed + d).coerceIn(1, max), seconds = minOf(x.seconds, if (x.speed + d > 6) 900 else 5940)) }
                }
            }
        }
        draw()
        val buttons = Ui.horizontal(c)
        buttons.addView(Ui.button(c, tr("Annuler"), Ui.Style.GHOST, height = 56) { a.closeOverlay() }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { rightMargin = Ui.u(12) })
        buttons.addView(Ui.button(c, tr("OK"), Ui.Style.PRIMARY, Icon.Kind.CHECK, height = 56) {
            if (text.isBlank() && m == null) { a.toast(tr("Écris ce qu'il faut faire"), Ui.WARN); return@button }
            s.text = text.trim()
            s.machine = m
            if (isNew) steps += s
            a.hideKeyboard()
            a.closeOverlay()
            drawSteps()
        }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        card.addView(buttons, Ui.lp(Ui.MATCH, Ui.WRAP, t = 16))
        a.showOverlay(card, 720, dismissOnScrim = false)
    }

    /** Lien d'une recette cookomix.com : le robot la lit, les réglages écrits dans les étapes deviennent des réglages du robot. */
    private fun cookomixSheet() {
        val card = Ui.card(c, 26f, Ui.SURFACE2)
        card.setPadding(Ui.u(26), Ui.u(20), Ui.u(26), Ui.u(18))
        card.addView(Ui.text(c, tr("Importer depuis Cookomix"), 24f, Ui.TEXT, Ui.MEDIUM))
        card.addView(Ui.text(c, tr("Colle le lien d'une recette cookomix.com. Les réglages écrits dans les étapes (« 15 sec/vitesse 10 », « 100 °C ») deviennent des réglages du robot, vérifiés à l'enregistrement."),
            16f, Ui.TEXT2).apply { setLineSpacing(0f, 1.1f) }, Ui.lp(t = 8, b = 12))
        var url = ""
        val input = field("", "https://www.cookomix.com/recettes/…", 1) { url = it }.apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI }
        card.addView(input, Ui.lp(Ui.MATCH, Ui.u(58)))
        val status = Ui.text(c, "", 16f, Ui.TEXT2)
        card.addView(status, Ui.lp(t = 8))
        val buttons = Ui.horizontal(c)
        var busy = false
        buttons.addView(Ui.button(c, tr("Annuler"), Ui.Style.GHOST, height = 56) { a.hideKeyboard(); a.closeOverlay() }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { rightMargin = Ui.u(12) })
        buttons.addView(Ui.button(c, tr("Importer"), Ui.Style.PRIMARY, Icon.Kind.DOWNLOAD, height = 56) {
            if (busy) return@button
            val page = Cookomix.normalize(url)
            if (page == null) { status.setTextColor(Ui.WARN); status.text = tr("Colle le lien d'une recette cookomix.com (https://www.cookomix.com/recettes/…)."); return@button }
            busy = true
            status.setTextColor(Ui.TEXT2); status.text = tr("Lecture de la recette…")
            a.hideKeyboard()
            Thread {
                val r = try {
                    Cookomix.parse(app.toque.Http.get(page, mapOf("Accept" to "text/html"), timeoutMs = 20_000, maxBytes = 3 * 1024 * 1024).body, page)
                } catch (e: Exception) { null.also { view.post { busy = false; status.setTextColor(Ui.WARN); status.text = tr("Cookomix ne répond pas : vérifie le Wi-Fi du robot, puis réessaie.") } }; return@Thread }
                view.post {
                    busy = false
                    if (r == null) { status.setTextColor(Ui.WARN); status.text = tr("Pas de recette lisible sur cette page."); return@post }
                    fill(r)
                    a.closeOverlay()
                    a.toast(tr("%d réglage(s) robot reconnu(s). Vérifie les étapes avant d'enregistrer.", steps.count { it.machine != null }), Ui.OK)
                }
            }.start()
        }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        card.addView(buttons, Ui.lp(Ui.MATCH, Ui.WRAP, t = 14))
        a.showOverlay(card, 720, dismissOnScrim = false)
        input.requestFocus()
    }

    private fun fill(r: Cookomix.Imported) {
        titleField.setText(r.title)
        servings = r.servings.coerceIn(1, 20)
        if (r.totalMinutes > 0) minutes = r.totalMinutes.coerceIn(5, 600)
        ingField.setText(r.ingredients.joinToString("\n"))
        steps.clear()
        r.steps.forEach { steps += Draft(it, Cookomix.setting(it)) }
        refresh.forEach { it() }
        drawSteps()
    }

    private fun nextSeconds(m: StepMachine, d: Int): Int {
        val step = if (m.seconds < 60 || (m.seconds == 60 && d < 0)) 5 else if (m.seconds < 600 || (m.seconds == 600 && d < 0)) 30 else 60
        val (lo, hi) = when (m.program) {
            StepProgram.KNEAD -> 30 to 120
            StepProgram.TOAST -> 180 to 840
            StepProgram.STEAM -> 300 to 3600
            else -> 5 to (if (m.speed > 6) 900 else 5940)
        }
        return (m.seconds + d * step).coerceIn(lo, hi)
    }

    private fun save() {
        a.hideKeyboard()
        val items = ingredients.split('\n').map { it.trim().replace(BULLET, "") }.filter { it.isNotEmpty() }.map { l ->
            val g = LINE.find(l)?.groupValues
            if (g == null) mapOf("qty" to "", "unit" to "", "name" to l) else mapOf("qty" to g[1].replace(',', '.'), "unit" to g[2], "name" to g[3].trim())
        }
        val (id, err) = WebControl.saveRecipe(linkedMapOf(
            "id" to (edit?.id ?: ""), "title" to name.trim(), "servings" to servings, "totalMinutes" to minutes, "ingredients" to items,
            "steps" to steps.map { s ->
                linkedMapOf("text" to s.text, "machine" to s.machine?.let { m ->
                    linkedMapOf("program" to m.program.key, "seconds" to m.seconds, "speed" to m.speed, "tempC" to m.tempC, "reverse" to m.reverse, "accessory" to m.accessory.name.lowercase(), "pulses" to m.pulses)
                })
            },
        ))
        if (id == null) { a.toast(err ?: tr("Refusé"), Ui.WARN); return }
        saved = true
        a.toast(tr("Recette enregistrée"), Ui.OK)
        a.back()
    }

    private companion object {
        val TEMPS = listOf(0, 37, 45, 50, 55, 60, 65, 70, 75, 80, 85, 90, 95, 100, 105, 110, 115, 120, 125, 130)
        val BULLET = Regex("^[-•*·]\\s*")
        val LINE = Regex("^(\\d+(?:[.,]\\d+)?|\\d+/\\d+)\\s*(kg|g|gr|ml|cl|dl|l|c\\. ?à ?s\\.?|c\\. ?à ?c\\.?|c\\.s\\.|c\\.c\\.|cuill[eè]res? à (?:soupe|café)|pinc[ée]es?|gousses?|sachets?|bo[iî]tes?|tranches?|brins?|bottes?|verres?)?\\.?\\s+(?:de\\s+|d['’])?(.+)$", RegexOption.IGNORE_CASE)
    }
}
