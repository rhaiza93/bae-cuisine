package app.toque.ui

import android.content.Context
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.AbsListView
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.ScrollView

/**
 * Navigation au bouton du robot, commune à tous les écrans : tourner déplace un cadre orange d'un élément au suivant,
 * appuyer valide. Sur un réglage (durée, température…), l'appui entre en modification : tourner change la valeur,
 * appuyer à nouveau en sort. Un toucher de l'écran enlève le cadre.
 *
 * Sécurité : le Turbo (à maintenir) n'est jamais accessible au bouton ; « Démarrer » ne part que s'il est encadré.
 */
class KnobNav(private val roots: () -> List<View>, private val first: () -> View?) {
    private class Target(val view: View, val item: Int = -1)
    private class Adjuster(val onTurn: (Int) -> Unit)

    private var current: Target? = null
    private var index = -1
    private var editing = false
    private var painted: View? = null
    /** Moment où le cadre a sauté tout seul sur un autre élément (l'écran s'est reconstruit sous lui), 0 sinon. */
    private var relocatedAt = 0L
    private val frame = GradientDrawable().apply { setColor(0) }

    fun clear() {
        unpaint()
        current = null
        index = -1
        editing = false
    }

    fun rotate(delta: Int) {
        val t = current
        if (editing && t != null && t.view.isShown) {
            adjust(t.view, delta)
            repaintLater()
            return
        }
        val all = targets()
        if (all.isEmpty()) return
        if (t == null) {
            focus(all, start(all))
            return
        }
        val here = find(all, t).let { if (it >= 0) it else index.coerceIn(0, all.size - 1) }
        val next = here + delta
        if (next !in all.indices) {
            // bout de liste : on finit de faire défiler le texte
            scrollParent(all[here].view)?.smoothScrollBy(0, delta * Ui.u(160))
            return
        }
        // texte entre deux boutons : on le fait défiler avant de sauter plus loin
        val sp = scrollParent(all[next].view)
        if (sp != null && sp === scrollParent(all[here].view)) {
            val top = offsetIn(all[next].view, sp) - sp.scrollY
            val bottom = top + all[next].view.height
            if (delta > 0 && bottom > sp.height * 1.6f) { sp.smoothScrollBy(0, (sp.height * 0.6f).toInt()); return }
            if (delta < 0 && top < -sp.height * 0.6f) { sp.smoothScrollBy(0, -(sp.height * 0.6f).toInt()); return }
        }
        focus(all, next)
    }

    /** Appui court. Retourne faux si rien n'était encadré (l'écran décide alors). */
    fun press(): Boolean {
        val t = current ?: return false
        if (editing) {
            editing = false
            repaintLater()
            return true
        }
        // Le cadre vient de se poser seul sur un nouvel élément (par exemple « Lancer » qui prend la place
        // de « J'ai vérifié ») : un deuxième appui rapide ne doit pas le déclencher sans l'avoir vu.
        if (KnobGuard.ignorePress(SystemClock.uptimeMillis(), relocatedAt)) {
            repaintLater()
            return true
        }
        val v = t.view
        if (v.isShown && v.isEnabled) {
            if (t.item >= 0 && v is AbsListView) {
                val child = v.getChildAt(t.item - v.firstVisiblePosition)
                if (child != null) v.performItemClick(child, t.item, v.adapter.getItemId(t.item))
            } else if (v.tag is Adjuster || v is ScrollView) {
                editing = true
            } else if (v is EditText) {
                v.requestFocus()
                (v.context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(v, InputMethodManager.SHOW_IMPLICIT)
            } else {
                v.performClick()
            }
        }
        repaintLater()
        return true
    }

    /** Encadre l'élément de départ (premier appui sur un écran). */
    fun focusFirst() {
        val all = targets()
        if (all.isNotEmpty()) focus(all, start(all))
    }

    private fun start(all: List<Target>): Int {
        val f = first() ?: return 0
        return all.indexOfFirst { it.view === f }.coerceAtLeast(0)
    }

    private fun find(all: List<Target>, t: Target) = all.indexOfFirst { it.view === t.view && it.item == t.item }

    private fun focus(all: List<Target>, i: Int) {
        val t = all[i]
        current = t
        index = i
        editing = false
        relocatedAt = 0L   // la personne a choisi cet élément elle-même
        val v = t.view
        if (t.item >= 0 && v is AbsListView) {
            val child = v.getChildAt(t.item - v.firstVisiblePosition)
            if (child == null || child.top < 0 || child.bottom > v.height) v.setSelection(t.item)
        } else {
            v.requestRectangleOnScreen(Rect(0, -Ui.u(20), v.width, v.height + Ui.u(20)), false)
        }
        unpaint()
        repaintLater()
    }

    private fun adjust(v: View, delta: Int) {
        val a = v.tag as? Adjuster
        if (a != null) a.onTurn(delta) else (v as? ScrollView)?.smoothScrollBy(0, delta * Ui.u(140))
    }

    /** Après un clic, l'écran a pu reconstruire ses boutons : on retrouve la même place. */
    private fun repaintLater() {
        val anchor = roots().firstOrNull() ?: return
        anchor.post {
            val t = current ?: return@post
            if (!t.view.isShown) {
                val all = targets()
                if (all.isEmpty() || index < 0) clear()
                else {
                    index = index.coerceAtMost(all.size - 1)
                    current = all[index]
                    editing = false
                    relocatedAt = SystemClock.uptimeMillis()
                }
            }
            paint()
        }
    }

    private fun paint() {
        unpaint()
        val t = current ?: return
        val list = t.view as? AbsListView
        val v = (if (t.item >= 0 && list != null) list.getChildAt(t.item - list.firstVisiblePosition) else t.view) ?: return
        if (v.width == 0) return
        frame.setStroke(Ui.u(if (editing) 6 else 4), if (editing) Ui.COOL else Ui.ACCENT)
        frame.cornerRadius = minOf(v.height / 2f, Ui.uf(26f))
        frame.setBounds(v.scrollX, v.scrollY, v.scrollX + v.width, v.scrollY + v.height)
        v.overlay.add(frame)
        painted = v
    }

    private fun unpaint() {
        painted?.overlay?.remove(frame)
        painted = null
    }

    private fun targets(): List<Target> {
        val out = ArrayList<Target>()
        for (r in roots()) collect(r, out)
        return out
    }

    private fun collect(v: View, out: MutableList<Target>) {
        if (v.visibility != View.VISIBLE || v.width == 0 || v.height == 0 || v is HoldButton) return
        if (v.tag is Adjuster || v is EditText || v is CompoundButton) {
            if (v.isEnabled) out += Target(v)
            return
        }
        if (v is AbsListView) {
            for (i in 0 until (v.adapter?.count ?: 0)) out += Target(v, i)
            return
        }
        val before = out.size
        if (v is ViewGroup) for (i in 0 until v.childCount) collect(v.getChildAt(i), out)
        if (out.size > before) return
        if (v is ScrollView) {
            // texte seul : on peut s'y arrêter pour le faire défiler
            if (v.canScrollVertically(1) || v.canScrollVertically(-1)) out += Target(v)
            return
        }
        if (v.isEnabled && v.isClickable && v.hasOnClickListeners()) out += Target(v)
    }

    private fun scrollParent(v: View): ScrollView? {
        var p = v.parent
        while (p is View) {
            if (p is ScrollView) return p
            p = p.parent
        }
        return null
    }

    private fun offsetIn(v: View, sp: ScrollView): Int {
        var y = 0
        var c: View = v
        while (c !== sp) {
            y += c.top
            c = c.parent as? View ?: return y
        }
        return y
    }

    companion object {
        /** Déclare un réglage : appui = modifier, tourner = changer la valeur. */
        fun adjustable(v: View, onTurn: (Int) -> Unit) {
            v.tag = Adjuster(onTurn)
        }
    }
}

/** Garde de la molette après un déplacement du cadre que la personne n'a pas fait (fonction pure, testée). */
object KnobGuard {
    /** Un rebond ou un double appui tombe sous ce délai ; un appui voulu après avoir vu le cadre, au-delà. */
    const val RELOCATE_GUARD_MS = 700L

    /** [relocatedAt] : instant du dernier déplacement tout seul (horloge `uptimeMillis`), 0 s'il n'y en a pas. */
    fun ignorePress(now: Long, relocatedAt: Long): Boolean = relocatedAt > 0L && now - relocatedAt < RELOCATE_GUARD_MS
}
