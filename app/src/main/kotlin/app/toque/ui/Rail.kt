package app.toque.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.GradientDrawable
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.toque.core.i18n.tr
import app.toque.core.recipes.SearchIndex
import app.toque.recipes.RecipeRepo

/** Barre de gauche : les mêmes onglets que l'appli du téléphone. */
class Rail(private val a: MainActivity) : LinearLayout(a) {
    private class Tab(val key: String, val box: LinearLayout, val icon: Icon, val label: TextView)

    private val tabs = ArrayList<Tab>()

    init {
        orientation = VERTICAL
        setGravity(Gravity.CENTER_HORIZONTAL)
        setBackgroundColor(Ui.RAIL)
        setPadding(Ui.u(8), Ui.u(12), Ui.u(8), Ui.u(12))
        val logo = Ui.text(a, "Bae", 21f, Ui.ON_ACCENT, Ui.DISPLAY)
        logo.gravity = Gravity.CENTER
        logo.background = Ui.round(Ui.ACCENT, 16f)
        addView(logo, LayoutParams(Ui.u(56), Ui.u(56)))
        tab("accueil", tr("Accueil"), Icon.Kind.HOME)
        tab("recettes", tr("Recettes"), Icon.Kind.BOOK)
        tab("semaine", tr("Semaine"), Icon.Kind.CALENDAR)
        tab("robot", tr("Robot"), Icon.Kind.POT)
        addView(View(a), LayoutParams(1, 0, 1f))
        tab("reglages", tr("Réglages"), Icon.Kind.SETTINGS)
    }

    private fun tab(key: String, label: String, kind: Icon.Kind) {
        val box = Ui.vertical(a, Gravity.CENTER)
        val icon = Icon(a, kind, Ui.TEXT2)
        box.addView(icon, LayoutParams(Ui.u(27), Ui.u(27)))
        val t = Ui.text(a, label, 14f, Ui.TEXT2, Ui.MEDIUM)
        t.gravity = Gravity.CENTER
        box.addView(t, Ui.lp(Ui.WRAP, Ui.WRAP, t = 6))
        box.isClickable = true
        box.contentDescription = label
        box.setOnClickListener { a.openTab(key) }
        addView(box, LayoutParams(Ui.MATCH, Ui.u(74)).apply { topMargin = Ui.u(8) })
        tabs += Tab(key, box, icon, t)
    }

    fun select(key: String) {
        for (t in tabs) {
            val on = t.key == key
            t.box.background = Ui.pressable(Ui.round(if (on) Ui.ACCENT_BG else 0, 16f), 16f)
            t.icon.color = if (on) Ui.ACCENT else Ui.TEXT2
            t.label.setTextColor(if (on) Ui.ACCENT else Ui.TEXT2)
        }
    }
}

/** Éléments communs aux écrans refaits d'après les maquettes. */
object Parts {
    private val art = LruCache<String, Bitmap>(14)

    /** Rendu 3D du robot (le même que sur le téléphone), décodé à la taille utile. */
    fun scene(c: Context, name: String): ImageView = PhotoView(c, Ui.uf(18f)).apply {
        setImageBitmap(art.get(name) ?: if (name.startsWith("geste_")) FrameStrip.load(c, name.removePrefix("geste_"))?.let { b -> Bitmap.createBitmap(b, 0, 0, b.width / 8, b.height).also { art.put(name, it) } } else try {
            c.assets.open("web/img3d/$name.webp").use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = 2; inPreferredConfig = Bitmap.Config.RGB_565 })
            }?.also { b -> art.put(name, b) }
        } catch (_: Throwable) {
            null
        })
    }

    fun clipRound(v: View, radius: Float) {
        v.clipToOutline = true
        v.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, Ui.uf(radius))
            }
        }
    }

    /** Choix exclusif discret (onglets d'une page) : gris, un seul actif. */
    fun segments(c: Context, labels: List<String>, which: Int, height: Int = 50, click: (Int) -> Unit): LinearLayout {
        val row = Ui.horizontal(c)
        row.background = Ui.round(Ui.SURFACE2, 18f)
        row.setPadding(Ui.u(5), Ui.u(5), Ui.u(5), Ui.u(5))
        for ((k, n) in labels.withIndex()) {
            val t = Ui.text(c, n, 18f, if (k == which) Ui.TEXT else Ui.TEXT2, Ui.MEDIUM).apply { gravity = android.view.Gravity.CENTER; maxLines = 1 }
            t.background = Ui.pressable(Ui.round(if (k == which) Ui.SURFACE3 else 0, 14f), 14f)
            t.isClickable = true
            t.setOnClickListener { click(k) }
            row.addView(t, LinearLayout.LayoutParams(0, Ui.u(height), 1f))
        }
        return row
    }

    /** Carte de recette : photo, titre, une ligne d'infos. */
    fun recipeCard(c: Context, repo: RecipeRepo, e: SearchIndex.Entry, line: String = "", ok: Boolean = false, click: () -> Unit): LinearLayout {
        val card = Ui.vertical(c)
        card.background = Ui.pressable(Ui.round(Ui.SURFACE, 22f), 22f)
        card.addView(photo(c, repo, e.title, e.image, 22f, Ui.u(240), true), LinearLayout.LayoutParams(Ui.MATCH, Ui.u(124)))
        card.addView(Ui.ellipsize(Ui.text(c, e.title, 18f, Ui.TEXT, Ui.MEDIUM), 2).apply { minLines = 2 }, Ui.lp(l = 16, t = 12, r = 14))
        card.addView(Ui.ellipsize(Ui.text(c, line.ifEmpty { meta(e) }, 15f, if (ok) Ui.OK else Ui.TEXT2)), Ui.lp(l = 16, t = 4, r = 14, b = 14))
        card.isClickable = true
        card.contentDescription = e.title
        card.setOnClickListener { click() }
        return card
    }

    /** Photo de recette arrondie, avec un fond coloré si elle manque. */
    fun photo(c: Context, repo: RecipeRepo, title: String, image: String, radius: Float, width: Int, topOnly: Boolean = false): FrameLayout {
        val box = FrameLayout(c)
        // fond coloré seulement si la photo manque
        if (repo.thumbFile(image) == null) box.background = Ui.gradient(Ui.placeholderColors(title), radius)
        val img = PhotoView(c, Ui.uf(radius), topOnly)
        box.addView(img, Ui.flp())
        ImageLoader.load(img, repo.thumbFile(image), width)
        return box
    }

    /** Voile sombre en bas d'une photo, pour lire le texte posé dessus. */
    fun shade(): GradientDrawable = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xE6000000.toInt(), 0x66000000, 0x00000000))

    fun stops(e: SearchIndex.Entry): String = when {
        e.stops <= 0 -> tr("Tout seul")
        e.stops == 1 -> tr("1 arrêt")
        else -> tr("%d arrêts", e.stops)
    }

    fun meta(e: SearchIndex.Entry): String = listOf(if (e.totalMinutes > 0) minutes(e.totalMinutes) else "", tr(e.cuisine)).filter { it.isNotEmpty() }.joinToString(" · ")

    fun minutes(m: Int): String = if (m < 60) tr("%d min", m) else if (m % 60 == 0) tr("%d h", m / 60) else tr("%d h %02d", m / 60, m % 60)

    fun title(c: Context, s: String, size: Float = 34f): TextView = Ui.text(c, s, size, Ui.TEXT, Ui.DISPLAY)
}
