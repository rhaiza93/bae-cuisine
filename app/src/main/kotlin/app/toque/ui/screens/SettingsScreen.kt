package app.toque.ui.screens

import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import app.toque.Prefs
import app.toque.ToqueApp
import app.toque.TimeSync
import app.toque.core.i18n.I18n
import app.toque.core.i18n.tr
import app.toque.core.i18n.trKey
import app.toque.core.machine.RootShell
import app.toque.core.machine.Snapshot
import app.toque.core.time.ZoneLookup
import app.toque.recipes.LidlSync
import app.toque.recipes.OnlineSync
import app.toque.ui.Icon
import app.toque.ui.MainActivity
import app.toque.ui.Screen
import app.toque.ui.Ui
import app.toque.web.WebControl
import app.toque.core.update.Release
import app.toque.update.Updater

class SettingsScreen(a: MainActivity) : Screen(a) {
    override val tab = "reglages"
    override val title = tr("Réglages")
    private lateinit var modeRow: LinearLayout
    private lateinit var twinBox: LinearLayout
    private lateinit var host: EditText
    private lateinit var port: EditText
    private lateinit var syncText: TextView
    private lateinit var bowlText: TextView
    private lateinit var linkText: TextView
    private lateinit var timeText: TextView
    private lateinit var webText: TextView
    private lateinit var wifiText: TextView
    private lateinit var webCode: TextView
    private lateinit var webLink: TextView
    private lateinit var webPort: EditText
    private var settingTime = false
    private var mode = a.prefs.mode
    private var syncing = false

    private enum class Upd { IDLE, CHECKING, UP_TO_DATE, AVAILABLE, DOWNLOADING, INSTALLING, ERROR }
    private val updater by lazy { Updater(a) }
    private lateinit var updText: TextView
    private lateinit var updButtons: LinearLayout
    private var upd = Upd.IDLE
    private var release: Release? = null
    private var updMessage = ""
    private var updPercent = 0

    override fun build(): View {
        val root = Ui.horizontal(c, Gravity.TOP)
        root.setPadding(Ui.u(20), Ui.u(4), Ui.u(20), Ui.u(14))
        menu = Ui.vertical(c)
        root.addView(Ui.scroll(c, menu), LinearLayout.LayoutParams(Ui.u(250), Ui.MATCH).apply { rightMargin = Ui.u(22) })
        pane = android.widget.FrameLayout(c)
        root.addView(pane, LinearLayout.LayoutParams(0, Ui.MATCH, 1f))
        val left = menu
        val right = menu

        // ---- Wi-Fi
        val wifi = section(left, tr("Wi-Fi"), Icon.Kind.WIFI)
        wifiText = Ui.text(c, "", 16f, Ui.TEXT2).apply { setLineSpacing(0f, 1.15f) }
        wifi.addView(wifiText)
        wifi.addView(Ui.button(c, tr("Choisir le réseau Wi-Fi"), Ui.Style.PRIMARY, Icon.Kind.WIFI, height = 58) {
            a.openAndroidSettings(android.provider.Settings.ACTION_WIFI_SETTINGS)
        }, Ui.lp(t = 12))
        renderWifi()

        // ---- Machine
        val machine = section(left, tr("Machine"), Icon.Kind.CPU)
        modeRow = Ui.horizontal(c)
        machine.addView(modeRow, Ui.lp(t = 4))
        twinBox = Ui.horizontal(c)
        host = field(a.prefs.twinHost, tr("Hôte"))
        port = field(a.prefs.twinPort.toString(), tr("Port")).apply { inputType = InputType.TYPE_CLASS_NUMBER }
        twinBox.addView(host, LinearLayout.LayoutParams(0, Ui.u(58), 1f).apply { rightMargin = Ui.u(10) })
        twinBox.addView(port, LinearLayout.LayoutParams(Ui.u(120), Ui.u(58)))
        machine.addView(twinBox, Ui.lp(t = 12))
        linkText = Ui.text(c, "", 16f, Ui.TEXT2).apply { setLineSpacing(0f, 1.15f) }
        machine.addView(linkText, Ui.lp(t = 12))
        machine.addView(Ui.button(c, tr("Appliquer"), Ui.Style.PRIMARY, Icon.Kind.CHECK, height = 58) { applyMode() }, Ui.lp(Ui.WRAP, Ui.WRAP, t = 14))
        renderModes()

        // ---- Sécurité
        val safety = section(left, tr("Sécurité"), Icon.Kind.SHIELD)
        safety.addView(toggle(tr("Exiger la détection du bol"), a.prefs.requireBowl) { on ->
            a.prefs.requireBowl = on
            a.machine.reconfigure { a.refusal(it) }
        })
        bowlText = Ui.text(c, "", 15f, Ui.TEXT3).apply { setLineSpacing(0f, 1.1f) }
        safety.addView(bowlText, Ui.lp(t = 6))
        safety.addView(toggle(tr("Montée progressive de la vitesse si le contenu est chaud"), a.prefs.hotRamp) { on ->
            a.prefs.hotRamp = on
            a.machine.reconfigure { a.refusal(it) }
        }, Ui.lp(t = 22))
        safety.addView(toggle(tr("Enchaîner les étapes machine des recettes"), a.prefs.chainSteps) { a.prefs.chainSteps = it }, Ui.lp(t = 22))

        // ---- Appli téléphone (serveur app.toque.web)
        val phone = section(left, tr("Appli téléphone"), Icon.Kind.PHONE)
        phone.addView(toggle(tr("Serveur pour l'appli téléphone"), a.prefs.webServer) { on ->
            a.prefs.webServer = on
            WebControl.apply(ToqueApp.of(a))
        })
        phone.addView(Ui.text(c, tr("Sur le même Wi-Fi, le téléphone ouvre l'adresse ci-dessous puis entre le code d'appairage. Il lance les recettes et le mode manuel ; chaque réglage passe par les mêmes sécurités qu'à l'écran."),
            15f, Ui.TEXT3).apply { setLineSpacing(0f, 1.1f) }, Ui.lp(t = 6))
        val portRow = Ui.horizontal(c, Gravity.CENTER_VERTICAL)
        webPort = field(a.prefs.webPort.toString(), tr("Port")).apply { inputType = InputType.TYPE_CLASS_NUMBER }
        portRow.addView(webPort, LinearLayout.LayoutParams(Ui.u(140), Ui.u(58)).apply { rightMargin = Ui.u(10) })
        portRow.addView(Ui.button(c, tr("Appliquer"), Ui.Style.SECONDARY, Icon.Kind.CHECK, height = 58) { applyWebPort() }, Ui.lp(Ui.WRAP, Ui.WRAP))
        phone.addView(portRow, Ui.lp(t = 12))
        webLink = Ui.text(c, "", 30f, Ui.ACCENT, Ui.MEDIUM)
        phone.addView(webLink, Ui.lp(t = 14))
        webText = Ui.text(c, "", 17f, Ui.TEXT2).apply { setLineSpacing(0f, 1.15f) }
        phone.addView(webText, Ui.lp(t = 6))
        webCode = Ui.text(c, "", 34f, Ui.ACCENT, Ui.MEDIUM)
        phone.addView(webCode, Ui.lp(t = 4))
        WebControl.onChange = { if (::webText.isInitialized) renderWeb() }
        renderWeb()

        // ---- Langue (titre trilingue : trouvable quelle que soit la langue affichée)
        val language = section(right, "Langue · Language · Sprache", Icon.Kind.GLOBE)
        val options = listOf(I18n.AUTO to tr("Automatique (langue du système)")) + I18n.languages.map { it.code to it.name }
        language.addView(dropdown(options, a.prefs.language) { code ->
            a.prefs.language = code
            a.applyLanguage()
        }, Ui.lp(Ui.MATCH, Ui.u(58), t = 4))
        language.addView(toggle(tr("Traduire les recettes (ingrédients et étapes)"), a.prefs.translateRecipes) { on ->
            a.prefs.translateRecipes = on
            a.app.recipes.reloadDisplay()
            WebControl.store?.bump()
        }, Ui.lp(t = 22))
        note(language, tr("Traduit les titres, ingrédients et étapes des recettes en français vers la langue choisie."))

        // ---- Date et heure
        val time = section(right, tr("Date et heure"), Icon.Kind.CLOCK)
        val zones = listOf(ZoneLookup.AUTO to tr("Automatique (d'après la connexion Internet)")) +
            (ZoneLookup.COMMON + listOf(TimeSync.current(), a.prefs.timeZone))
                .filter { it != ZoneLookup.AUTO }.distinct().map { it to it.replace('_', ' ') }
        time.addView(dropdown(zones, a.prefs.timeZone) { z ->
            a.prefs.timeZone = z
            setClock()
        }, Ui.lp(Ui.MATCH, Ui.u(58), t = 4))
        timeText = Ui.text(c, "", 16f, Ui.TEXT2).apply { setLineSpacing(0f, 1.15f) }
        time.addView(timeText, Ui.lp(t = 10))
        time.addView(Ui.button(c, tr("Mettre à l'heure"), Ui.Style.SECONDARY, Icon.Kind.SYNC, height = 52) { setClock() },
            Ui.lp(Ui.WRAP, Ui.WRAP, t = 10))
        refreshTime()

        // ---- Recettes Lidl
        val lidl = section(right, tr("Recettes Lidl"), Icon.Kind.DOWNLOAD)
        lidl.addView(Ui.text(c, tr("Bae Cuisine télécharge lui-même les recettes officielles du Monsieur Cuisine connect sur monsieur-cuisine.com (sans compte)."),
            16f, Ui.TEXT2).apply { setLineSpacing(0f, 1.15f) })
        syncText = Ui.text(c, "", 16f, Ui.TEXT)
        lidl.addView(syncText, Ui.lp(t = 10))
        val b1 = Ui.horizontal(c)
        b1.addView(Ui.button(c, tr("Synchroniser"), Ui.Style.PRIMARY, Icon.Kind.SYNC, height = 58) { sync(online = true) }, Ui.lp(Ui.WRAP, Ui.WRAP, r = 10))
        lidl.addView(b1, Ui.lp(t = 12))
        lidl.addView(Ui.text(c, tr("Autre source : les recettes déjà présentes dans l'appli d'origine du robot (remplacent celles du site)."),
            14f, Ui.TEXT3).apply { setLineSpacing(0f, 1.1f) }, Ui.lp(t = 12))
        val b2 = Ui.horizontal(c)
        b2.addView(Ui.button(c, tr("Importer de l'appli d'origine"), Ui.Style.SECONDARY, height = 52) { sync(online = false) }, Ui.lp(Ui.WRAP, Ui.WRAP, r = 10))
        lidl.addView(b2, Ui.lp(t = 6))
        lidl.addView(toggle(tr("Synchro automatique chaque nuit"), a.prefs.autoSync) { a.prefs.autoSync = it }, Ui.lp(t = 10))

        // ---- Mises à jour (versions publiées sur github.com/rhaiza93/bae-cuisine)
        val updates = section(right, tr("Mises à jour"), Icon.Kind.SYNC)
        updText = Ui.text(c, "", 16f, Ui.TEXT2).apply { setLineSpacing(0f, 1.15f) }
        updates.addView(updText)
        updButtons = Ui.horizontal(c)
        updates.addView(updButtons, Ui.lp(t = 12))
        Updater.onInstallError = { msg -> updateFailed(msg) }
        renderUpdate()

        // ---- Outils
        val tools = section(right, tr("Outils"), Icon.Kind.WRENCH)
        tools.addView(link(tr("Diagnostic de la base moteur")) { a.push(DiagnosticsScreen(a)) })
        tools.addView(link(tr("Bouton rotatif")) { a.push(KnobScreen(a)) })
        tools.addView(link(tr("Journal")) { a.push(LogScreen(a)) })
        tools.addView(link(tr("Paramètres Android")) { a.openAndroidSettings() })
        val version = try { a.packageManager.getPackageInfo(a.packageName, 0).versionName } catch (_: Exception) { "?" }
        tools.addView(Ui.text(c, tr("Bae Cuisine %s · protocole d'après le Monsieur Cuisine Developer SDK (licence MIT). " +
            "Projet indépendant, non affilié à Lidl ni à SilverCrest.", version), 14f, Ui.TEXT3).apply { setLineSpacing(0f, 1.1f) }, Ui.lp(t = 12))

        val vendor = section(right, tr("Appli d'origine"), Icon.Kind.SWAP)
        vendor.addView(Ui.button(c, tr("Ouvrir l'écran d'origine"), Ui.Style.PRIMARY, Icon.Kind.LINK, height = 64) { a.openVendorApp() }, Ui.lp(Ui.MATCH, Ui.WRAP))
        note(vendor, tr("Temporaire : un bouton « Retour à Bae Cuisine » reste affiché par-dessus. Le reste du temps, Bae referme l'appli d'origine, qui ralentit le robot."))
        vendor.addView(link(tr("Revenir définitivement à l'appli d'origine")) { restoreVendor() }, Ui.lp(t = 26))

        soundSection()
        foodSection()
        alertSection()
        order()
        open(0)
        return root
    }

    private class Page(val title: String, val icon: Icon.Kind, val body: LinearLayout)

    private lateinit var menu: LinearLayout
    private lateinit var pane: android.widget.FrameLayout
    private val pages = ArrayList<Page>()

    /** Une rubrique : une ligne dans la liste de gauche, son contenu seul à droite. */
    @Suppress("UNUSED_PARAMETER")
    private fun section(parent: LinearLayout, title: String, icon: Icon.Kind): LinearLayout {
        val body = Ui.vertical(c)
        body.setPadding(0, 0, 0, Ui.u(20))
        pages += Page(title, icon, body)
        return body
    }

    private class Cat(val title: String, val icon: Icon.Kind, val pages: List<Page>, val go: (() -> Screen)? = null)

    private val cats = ArrayList<Cat>()

    private fun order() {
        fun p(vararg t: String) = t.mapNotNull { x -> pages.firstOrNull { it.title == x } }
        cats += Cat(tr("Mon alimentation"), Icon.Kind.FOOD, p(tr("Régime alimentaire"), tr("Allergies et exclusions"), tr("Calories")))
        cats += Cat(tr("Téléphone"), Icon.Kind.PHONE, p(tr("Appli téléphone")))
        cats += Cat(tr("Connexion"), Icon.Kind.WIFI, p(tr("Wi-Fi"), tr("Notifications")))
        cats += Cat(tr("Sons et lumière"), Icon.Kind.VOLUME, p(tr("Sons et lumière")))
        cats += Cat(tr("Sécurité"), Icon.Kind.SHIELD, p(tr("Sécurité")))
        cats += Cat(tr("Recettes"), Icon.Kind.DOWNLOAD, p(tr("Recettes Lidl")))
        cats += Cat(tr("Mises à jour"), Icon.Kind.SYNC, p(tr("Mises à jour")))
        cats += Cat(tr("Mon activité"), Icon.Kind.CALENDAR, emptyList()) { ActivityScreen(a) }
        val used = cats.flatMap { it.pages }.toSet()
        cats += Cat(tr("Avancé"), Icon.Kind.WRENCH, pages.filter { it !in used }.sortedBy { if (it.title == tr("Appli d'origine")) 0 else 1 })
    }

    private fun open(which: Int) {
        menu.removeAllViews()
        for ((k, p) in cats.withIndex()) {
            val on = k == which
            val row = Ui.horizontal(c)
            row.setPadding(Ui.u(16), 0, Ui.u(12), 0)
            row.background = Ui.pressable(Ui.round(if (on) Ui.ACCENT_BG else 0, 16f), 16f)
            row.addView(Icon(c, p.icon, if (on) Ui.ACCENT else Ui.TEXT2), LinearLayout.LayoutParams(Ui.u(25), Ui.u(25)).apply { rightMargin = Ui.u(14) })
            row.addView(Ui.ellipsize(Ui.text(c, p.title, 19f, if (on) Ui.ACCENT else Ui.TEXT, Ui.MEDIUM)), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
            row.isClickable = true
            row.setOnClickListener { val g = cats[k].go; if (g != null) a.push(g()) else open(k) }
            menu.addView(row, LinearLayout.LayoutParams(Ui.MATCH, Ui.u(62)).apply { bottomMargin = Ui.u(6) })
        }
        val cat = cats[which]
        if (cat.pages.size == 1) showPage(cat.pages[0], null) else showList(cat, which)
    }

    /** Ce que contient une rubrique : une ligne par sujet, rien d'autre. */
    private fun showList(cat: Cat, which: Int) {
        val col = Ui.vertical(c)
        col.addView(app.toque.ui.Parts.title(c, cat.title, 30f), Ui.lp(b = 14))
        for (p in cat.pages) {
            val row = Ui.horizontal(c)
            row.setPadding(Ui.u(20), 0, Ui.u(16), 0)
            row.background = Ui.pressable(Ui.round(Ui.SURFACE, 18f), 18f)
            row.addView(Icon(c, p.icon, Ui.ACCENT), LinearLayout.LayoutParams(Ui.u(26), Ui.u(26)).apply { rightMargin = Ui.u(18) })
            val txt = Ui.vertical(c)
            txt.addView(Ui.text(c, p.title, 20f, Ui.TEXT, Ui.MEDIUM))
            val v = summary(p.title)
            if (v.isNotEmpty()) txt.addView(Ui.ellipsize(Ui.text(c, v, 16f, Ui.TEXT2)), Ui.lp(t = 3))
            row.addView(txt, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
            row.addView(Icon(c, Icon.Kind.CHEVRON, Ui.TEXT3), LinearLayout.LayoutParams(Ui.u(22), Ui.u(22)))
            row.isClickable = true
            row.setOnClickListener { showPage(p, which) }
            col.addView(row, LinearLayout.LayoutParams(Ui.MATCH, Ui.u(78)).apply { bottomMargin = Ui.u(12) })
        }
        pane.removeAllViews()
        pane.addView(Ui.scroll(c, col), Ui.flp())
    }

    private fun summary(title: String): String {
        val store = WebControl.store
        return when (title) {
            tr("Régime alimentaire") -> store?.diet()?.let { d -> a.app.recipes.regimes.diets.filter { it.id in d }.joinToString(", ") { tr(it.label) }.ifEmpty { tr("Aucun") } } ?: ""
            tr("Allergies et exclusions") -> store?.exclude()?.joinToString(", ") { tr(it) }?.ifEmpty { tr("Aucune") } ?: ""
            tr("Wi-Fi") -> WebControl.addresses().firstOrNull() ?: tr("Non connecté.")
            tr("Notifications") -> if (store?.ntfyOn() == true) tr("Activées") else tr("Désactivées")
            tr("Appli téléphone") -> if (!a.prefs.webServer) tr("Désactivée") else WebControl.links().firstOrNull()?.removePrefix("http://") ?: tr("Activée")
            tr("Machine") -> a.prefs.mode.label
            else -> ""
        }
    }

    private fun showPage(p: Page, from: Int?) {
        pane.removeAllViews()
        (p.body.parent as? ViewGroup)?.removeView(p.body)
        val col = Ui.vertical(c)
        val head = Ui.horizontal(c)
        if (from != null) {
            val back = Icon(c, Icon.Kind.BACK, Ui.TEXT)
            back.setPadding(Ui.u(10), Ui.u(10), Ui.u(10), Ui.u(10))
            back.background = Ui.pressable(Ui.round(Ui.SURFACE2, 24f), 24f)
            back.isClickable = true
            back.contentDescription = tr("Retour")
            back.setOnClickListener { open(from) }
            head.addView(back, LinearLayout.LayoutParams(Ui.u(46), Ui.u(46)).apply { rightMargin = Ui.u(14) })
        }
        head.addView(app.toque.ui.Parts.title(c, p.title, 30f))
        col.addView(head, Ui.lp(b = 18))
        col.addView(p.body)
        pane.addView(Ui.scroll(c, col), Ui.flp())
    }

    private fun stepper(parent: LinearLayout, label: String, value: () -> String, change: (Int) -> Unit) {
        val row = Ui.horizontal(c)
        row.addView(Ui.text(c, label, 19f, Ui.TEXT), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        val v = Ui.text(c, value(), 22f, Ui.TEXT, Ui.DISPLAY).apply { gravity = Gravity.CENTER }
        fun go(d: Int) { change(d); v.text = value() }
        row.addView(Ui.button(c, "", Ui.Style.SECONDARY, Icon.Kind.MINUS, height = 50) { go(-1) }, Ui.lp(Ui.u(64), Ui.WRAP))
        row.addView(v, LinearLayout.LayoutParams(Ui.u(120), Ui.WRAP))
        row.addView(Ui.button(c, "", Ui.Style.SECONDARY, Icon.Kind.PLUS, height = 50) { go(1) }, Ui.lp(Ui.u(64), Ui.WRAP))
        app.toque.ui.KnobNav.adjustable(row) { d -> go(d) }
        parent.addView(row, Ui.lp(Ui.MATCH, Ui.WRAP, t = 14))
    }

    private fun note(parent: LinearLayout, text: String) = parent.addView(Ui.text(c, text, 16f, Ui.TEXT2).apply { setLineSpacing(0f, 1.2f) }, Ui.lp(t = 6))

    private fun soundSection() {
        val b = section(menu, tr("Sons et lumière"), Icon.Kind.VOLUME)
        b.addView(toggle(tr("Sons"), a.prefs.sound) { a.prefs.sound = it })
        stepper(b, tr("Volume"), { "${a.prefs.soundLevel}" }) { d -> a.prefs.soundLevel += d; a.cue(app.toque.ui.Sounds.Cue.WEIGHT) }
        b.addView(toggle(tr("Bruit des touches et du bouton"), a.prefs.soundTouch) { a.prefs.soundTouch = it }, Ui.lp(t = 14))
        val cues = listOf(tr("À toi") to app.toque.ui.Sounds.Cue.YOUR_TURN, tr("C'est prêt") to app.toque.ui.Sounds.Cue.DONE, tr("Minuteur") to app.toque.ui.Sounds.Cue.TIMER, tr("Alerte") to app.toque.ui.Sounds.Cue.ALARM)
        b.addView(Ui.text(c, tr("Écouter"), 16f, Ui.TEXT2), Ui.lp(t = 18, b = 8))
        val row = Ui.horizontal(c)
        for ((l, cue) in cues) row.addView(Ui.button(c, l, Ui.Style.SECONDARY, null, height = 50, textSize = 17f) { a.cue(cue) }, Ui.lp(Ui.WRAP, Ui.WRAP, r = 8))
        b.addView(row)
        b.addView(toggle(tr("Anneau lumineux"), a.prefs.ledRing) { a.prefs.ledRing = it }, Ui.lp(t = 22))
        note(b, tr("Bleu : tourne. Orange à rouge : chauffe. Jaune : à toi. Vert : c'est prêt. Pesée : du bleu au vert, rouge si trop. Éclats blancs : 10 dernières secondes. Bleu clair : commande du téléphone. Rouge fixe : bol chaud. Rouge clignotant : alerte."))
    }

    private fun foodSection() {
        val diet = section(menu, tr("Régime alimentaire"), Icon.Kind.FOOD)
        val excl = section(menu, tr("Allergies et exclusions"), Icon.Kind.WARNING)
        val b = section(menu, tr("Calories"), Icon.Kind.SPEED)
        val store = WebControl.store
        if (store == null) {
            for (x in listOf(diet, excl, b)) note(x, tr("Active l'appli téléphone pour partager ces réglages."))
            return
        }
        dietBody(diet)
        excludeBody(excl)
        val n = (store.settingsJson(false)["settings"] as? Map<*, *>)?.get("nutrition") as? Map<*, *> ?: emptyMap<String, Any?>()
        fun num(k: String, d: Int) = (n[k] as? Number)?.toInt() ?: d
        var kcal = num("kcal", 2000)
        var share = num("dinnerShare", 35)
        var prot = num("protein", 0)
        fun save() = store.saveSettings(mapOf("nutrition" to mapOf("kcal" to kcal, "dinnerShare" to share, "protein" to prot, "persons" to n["persons"])))
        stepper(b, tr("Calories par jour"), { "$kcal" }) { d -> kcal = (kcal + d * 100).coerceIn(1000, 5000); save() }
        stepper(b, tr("Part du dîner"), { "$share %" }) { d -> share = (share + d * 5).coerceIn(15, 60); save() }
        stepper(b, tr("Protéines par repas"), { if (prot == 0) tr("libre") else tr("%d g", prot) }) { d -> prot = (prot + d * 5).coerceIn(0, 300); save() }
        b.addView(toggle(tr("Mode enfant (recettes faciles)"), store.kid()) { store.saveSettings(mapOf("kid" to it)); WebControl.syncProfile() }, Ui.lp(t = 22))
    }

    /** Un régime coché s'applique partout : recettes, idées, frigo, semaine. Partagé avec les téléphones. */
    private fun dietBody(box: LinearLayout) {
        val store = WebControl.store ?: return
        box.removeAllViews()
        val on = store.diet().toHashSet()
        chips(box, a.app.recipes.regimes.diets.map { tr(it.label) }, { i -> a.app.recipes.regimes.diets[i].id in on }) { i ->
            val id = a.app.recipes.regimes.diets[i].id
            if (!on.remove(id)) on += id
            store.saveSettings(mapOf("diet" to on.toList()))
            WebControl.syncProfile()
            dietBody(box)
        }
        note(box, tr("S'applique partout, sur le robot et les téléphones. Pour une allergie grave, lis toujours les étiquettes."))
    }

    private fun excludeBody(box: LinearLayout) {
        val store = WebControl.store ?: return
        box.removeAllViews()
        val now = store.exclude()
        fun set(l: List<String>) {
            store.saveSettings(mapOf("exclude" to l))
            WebControl.syncProfile()
            excludeBody(box)
        }
        val row = Ui.horizontal(c)
        val input = field("", tr("Ex. : kiwi, coriandre…"))
        row.addView(input, LinearLayout.LayoutParams(0, Ui.u(58), 1f).apply { rightMargin = Ui.u(12) })
        row.addView(Ui.button(c, tr("Ajouter"), Ui.Style.PRIMARY, Icon.Kind.PLUS, height = 58) {
            val words = input.text.toString().split(',', ';').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
            a.hideKeyboard()
            if (words.isNotEmpty()) set((now + words).distinct())
        })
        box.addView(row, Ui.lp(Ui.MATCH, Ui.WRAP))
        if (now.isNotEmpty()) {
            box.addView(Ui.text(c, tr("Exclus (toucher pour retirer)"), 16f, Ui.TEXT2), Ui.lp(t = 18, b = 10))
            chips(box, now.map { "${tr(it)}  ×" }, { true }) { i -> set(now - now[i]) }
        }
        val quick = listOf(trKey("champignon"), trKey("coriandre"), trKey("fruits de mer"), trKey("piment"), trKey("fromage"), trKey("noix"), trKey("oignon"), trKey("olive")).filter { it !in now }
        box.addView(Ui.text(c, tr("Ajout rapide"), 16f, Ui.TEXT2), Ui.lp(t = 18, b = 10))
        chips(box, quick.map { tr(it) }, { false }) { i -> set(now + quick[i]) }
    }

    /** Grille de choix à toucher, deux par ligne. */
    private fun chips(box: LinearLayout, labels: List<String>, on: (Int) -> Boolean, click: (Int) -> Unit) {
        for (pair in labels.indices.chunked(2)) {
            val line = Ui.horizontal(c)
            for ((k, i) in pair.withIndex()) {
                val t = Ui.toggleChip(c, labels[i], on(i)) { click(i) }
                t.gravity = Gravity.CENTER
                t.setPadding(Ui.u(8), 0, Ui.u(8), 0)
                line.addView(t, LinearLayout.LayoutParams(0, Ui.u(52), 1f).apply { if (k == 0) rightMargin = Ui.u(12) })
            }
            if (pair.size == 1) line.addView(View(c), LinearLayout.LayoutParams(0, 1, 1f))
            box.addView(line, Ui.lp(Ui.MATCH, Ui.WRAP, b = 12))
        }
    }

    private fun alertSection() {
        val b = section(menu, tr("Notifications"), Icon.Kind.BELL)
        val store = WebControl.store
        if (store == null) { note(b, tr("Active l'appli téléphone pour recevoir des alertes.")); return }
        b.addView(toggle(tr("Alertes sur le téléphone verrouillé"), store.ntfyOn()) { store.saveSettings(mapOf("ntfy" to mapOf("on" to it))) })
        note(b, tr("« À toi », « C'est prêt », rappels. Passe par l'appli gratuite ntfy, sur un canal secret."))
        b.addView(Ui.text(c, tr("Canal à ajouter dans ntfy"), 16f, Ui.TEXT2), Ui.lp(t = 18))
        b.addView(Ui.text(c, store.ntfyTopic(), 22f, Ui.ACCENT, Ui.MEDIUM), Ui.lp(t = 4))
    }

    private fun field(value: String, hint: String) = EditText(c).apply {
        setText(value)
        this.hint = hint
        setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.uf(19f))
        setTextColor(Ui.TEXT)
        setHintTextColor(Ui.TEXT3)
        setSingleLine()
        background = Ui.round(Ui.SURFACE2, 16f, Ui.STROKE, 1f)
        setPadding(Ui.u(14), 0, Ui.u(14), 0)
    }

    private fun toggle(label: String, initial: Boolean, onChange: (Boolean) -> Unit): LinearLayout {
        val row = Ui.horizontal(c)
        row.addView(Ui.text(c, label, 19f, Ui.TEXT), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        var state = initial
        val sw = Ui.text(c, "", 16f, Ui.TEXT, Ui.MEDIUM).apply { gravity = Gravity.CENTER }
        fun paint() {
            sw.text = if (state) tr("Oui") else tr("Non")
            sw.setTextColor(if (state) 0xFF1A0E05.toInt() else Ui.TEXT2)
            sw.background = if (state) Ui.round(Ui.ACCENT, 24f) else Ui.round(Ui.SURFACE3, 24f)
        }
        paint()
        sw.setOnClickListener { state = !state; paint(); onChange(state) }
        row.addView(sw, LinearLayout.LayoutParams(Ui.u(84), Ui.u(46)))
        return row
    }

    private fun link(label: String, onClick: () -> Unit): LinearLayout {
        val row = Ui.horizontal(c)
        row.setPadding(0, Ui.u(14), 0, Ui.u(14))
        row.addView(Ui.text(c, label, 18f, Ui.TEXT), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        row.addView(Icon(c, Icon.Kind.CHEVRON, Ui.TEXT3), LinearLayout.LayoutParams(Ui.u(20), Ui.u(20)))
        row.background = Ui.pressable(Ui.round(0, 8f), 8f)
        row.isClickable = true
        row.setOnClickListener { onClick() }
        return row
    }

    /** Menu déroulant : la valeur choisie, et la liste qui s'ouvre en dessous. */
    private fun dropdown(options: List<Pair<String, String>>, selected: String, onPick: (String) -> Unit): View {
        val box = Ui.horizontal(c)
        box.setPadding(Ui.u(16), 0, Ui.u(14), 0)
        box.background = Ui.pressable(Ui.round(Ui.SURFACE2, 16f, Ui.STROKE, 1f), 16f)
        val label = options.firstOrNull { it.first == selected }?.second ?: options.first().second
        box.addView(Ui.text(c, label, 19f, Ui.TEXT), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        box.addView(Icon(c, Icon.Kind.CHEVRON, Ui.TEXT2).apply { rotation = 90f }, LinearLayout.LayoutParams(Ui.u(22), Ui.u(22)))
        box.isClickable = true
        box.setOnClickListener {
            val list = Ui.vertical(c)
            list.setPadding(0, Ui.u(6), 0, Ui.u(6))
            val scroll = app.toque.ui.TapScrollView(c).apply {
                addView(list)
                background = Ui.round(Ui.SURFACE3, 16f, Ui.STROKE, 1f)
            }
            val height = if (options.size > 7) Ui.u(400) else ViewGroup.LayoutParams.WRAP_CONTENT
            val popup = PopupWindow(scroll, box.width, height, false)
            for ((code, name) in options) {
                val row = Ui.text(c, name, 19f, if (code == selected) Ui.ACCENT else Ui.TEXT)
                row.setPadding(Ui.u(16), Ui.u(14), Ui.u(16), Ui.u(14))
                row.background = Ui.pressable(Ui.round(0, 0f), 0f)
                row.isClickable = true
                row.setOnClickListener {
                    popup.dismiss()
                    if (code != selected) onPick(code)
                }
                list.addView(row, Ui.lp(Ui.MATCH, Ui.WRAP))
            }
            popup.setBackgroundDrawable(ColorDrawable(0))
            popup.isOutsideTouchable = true
            popup.elevation = Ui.uf(8f)
            popup.showAsDropDown(box, 0, Ui.u(6))
        }
        return box
    }

    private fun renderModes() {
        modeRow.removeAllViews()
        for (m in Prefs.Mode.values()) {
            modeRow.addView(Ui.toggleChip(c, when (m) {
                Prefs.Mode.DEMO -> tr("Démo")
                Prefs.Mode.TWIN -> tr("Jumeau (PC)")
                Prefs.Mode.HARDWARE -> tr("Machine réelle")
            }, mode == m) { mode = m; renderModes() }, Ui.lp(Ui.WRAP, Ui.WRAP, r = 8))
        }
        twinBox.visibility = if (mode == Prefs.Mode.TWIN) View.VISIBLE else View.GONE
        linkText.text = when (mode) {
            Prefs.Mode.DEMO -> tr("Base moteur simulée : pour essayer l'appli sur n'importe quel appareil Android.")
            Prefs.Mode.TWIN -> tr("Jumeau numérique du SDK lancé sur un PC (tools/twin.py). Avec « adb reverse tcp:8765 tcp:8765 », gardez 127.0.0.1.")
            Prefs.Mode.HARDWARE -> tr("Pilote le vrai moteur par le port série. Exige le root. L'appli d'origine est coupée du moteur (réversible).")
        }
    }

    private fun applyMode() {
        if (a.snapshot.busy) {
            a.toast(tr("Arrêtez d'abord le programme en cours"), Ui.WARN)
            return
        }
        if (mode == Prefs.Mode.HARDWARE && a.prefs.mode != Prefs.Mode.HARDWARE) {
            a.confirm(
                tr("Piloter la vraie machine"),
                tr("Bae Cuisine va prendre le contrôle du moteur et de la chauffe à la place de l'appli d'origine.\n\n" +
                    "Premier essai : bol vide, couvercle fermé, à portée de l'interrupteur principal. " +
                    "Si quoi que ce soit semble anormal, coupez l'interrupteur."),
                tr("Continuer"), danger = true,
            ) { prepareHardware() }
            return
        }
        save()
    }

    private fun save() {
        a.prefs.mode = mode
        a.prefs.bootLaunch = true
        a.prefs.twinHost = host.text.toString().trim().ifEmpty { "127.0.0.1" }
        a.prefs.twinPort = port.text.toString().trim().toIntOrNull() ?: 8765
        a.machine.reconfigure { v -> if (v.ok) a.toast(tr("Mode : %s", mode.label), Ui.OK) else a.refusal(v) }
        a.refreshTitle()
    }

    private fun prepareHardware() {
        a.toast(tr("Vérifications…"))
        Thread {
            val problems = ArrayList<String>()
            if (!RootShell.available()) problems += tr("accès root refusé")
            val sync = LidlSync(a, a.prefs, a.app.recipes, a.app.log)
            if (problems.isEmpty() && sync.installed()) {
                if (sync.components().hardwareService != null && !sync.setVendorHardware(false))
                    problems += tr("impossible de couper l'appli d'origine du moteur")
                sync.forceStop()
            }
            view.post {
                if (problems.isNotEmpty()) {
                    a.confirm(tr("Machine réelle indisponible"), problems.joinToString("\n") { "• $it" }, "OK", tr("Fermer")) {}
                } else save()
            }
        }.start()
    }

    private fun restoreVendor() {
        a.confirm(
            tr("Revenir à l'appli d'origine"),
            tr("Bae Cuisine libère le moteur, rend l'accès à l'appli Monsieur Cuisine d'origine et passe en mode Démo. " +
                "Bae Cuisine ne s'ouvrira plus au démarrage du robot."),
            tr("Revenir"),
        ) {
            a.prefs.mode = Prefs.Mode.DEMO
            a.prefs.bootLaunch = false
            a.machine.reconfigure {
                Thread {
                    val sync = LidlSync(a, a.prefs, a.app.recipes, a.app.log)
                    sync.setVendorHardware(true)
                    val launch = sync.components().launch
                    view.post {
                        if (launch != null) a.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        else a.toast(tr("Appli d'origine introuvable"), Ui.WARN)
                    }
                }.start()
            }
        }
    }

    private fun sync(online: Boolean) {
        if (syncing) return
        if (!online && a.prefs.mode != Prefs.Mode.HARDWARE) {
            a.toast(tr("Disponible une fois Bae Cuisine installé sur le robot (mode Machine réelle)"), Ui.WARN)
            return
        }
        syncing = true
        syncText.text = tr("Synchronisation en cours… (quelques minutes)")
        Thread {
            val r = if (online) OnlineSync(a, a.prefs, a.app.recipes, a.app.log).sync { msg -> view.post { syncText.text = msg } }
            else LidlSync(a, a.prefs, a.app.recipes, a.app.log).importNow { msg -> view.post { syncText.text = msg } }
            view.post {
                syncing = false
                refreshSync()
                a.toast(r.message, if (r.ok) Ui.OK else Ui.WARN)
            }
        }.start()
    }

    private fun refreshTime(message: String? = null) {
        val zone = TimeSync.current()
        val mode = if (a.prefs.timeZone == ZoneLookup.AUTO) tr("automatique") else tr("choisi à la main")
        timeText.text = tr("Il est %s · fuseau %s (%s)", TimeSync.clock(), zone.replace('_', ' '), mode) +
            (message?.let { "\n" + it } ?: "")
    }

    private fun setClock() {
        if (settingTime) return
        settingTime = true
        timeText.text = tr("Réglage de l'heure…")
        Thread {
            val r = try {
                TimeSync(a, a.prefs, a.app.log).run()
            } catch (e: Exception) {
                TimeSync.Result(false, TimeSync.current(), e.message ?: e.toString())
            }
            a.runOnUiThread {
                settingTime = false
                refreshTime(if (r.ok) null else r.message)
                if (r.ok) a.toast(r.message, Ui.OK)
            }
        }.start()
    }

    private fun refreshSync() {
        val last = a.prefs.lastSyncResult
        syncText.text = (if (last.isEmpty()) tr("Jamais synchronisé") else tr("Dernière synchro le %s", last)) +
            "\n" + tr("%d recettes dans Bae Cuisine", a.app.recipes.count)
    }

    // ------------------------------------------------------------------ mises à jour

    private fun renderUpdate() {
        val r = release
        val installed = tr("Version installée : %s", updater.installedVersion)
        updText.setTextColor(if (upd == Upd.ERROR) Ui.WARN else if (upd == Upd.AVAILABLE) Ui.TEXT else Ui.TEXT2)
        updText.text = when (upd) {
            Upd.IDLE -> installed + "\n" + tr("Les nouvelles versions sont publiées sur GitHub (rhaiza93/bae-cuisine). Le robot doit être sur le Wi-Fi.")
            Upd.CHECKING -> installed + "\n" + tr("Recherche sur GitHub…")
            Upd.UP_TO_DATE -> installed + "\n" + tr("Bae Cuisine est à jour.")
            Upd.AVAILABLE -> installed + "\n" + tr("Nouvelle version disponible : %s", r?.version) + notes(r)
            Upd.DOWNLOADING -> tr("Téléchargement de la version %s… %d %%", r?.version, updPercent)
            Upd.INSTALLING -> tr("Installation de la version %s… Bae Cuisine va redémarrer.", r?.version)
            Upd.ERROR -> installed + "\n" + updMessage
        }
        updButtons.removeAllViews()
        when (upd) {
            Upd.IDLE, Upd.UP_TO_DATE, Upd.ERROR ->
                updButtons.addView(Ui.button(c, tr("Rechercher une mise à jour"), Ui.Style.PRIMARY, Icon.Kind.SYNC, height = 58) { checkUpdate() })
            Upd.AVAILABLE -> {
                updButtons.addView(Ui.button(c, tr("Installer la version %s", r?.version), Ui.Style.PRIMARY, Icon.Kind.CHECK, height = 58) { installUpdate() },
                    Ui.lp(Ui.WRAP, Ui.WRAP, r = 10))
                updButtons.addView(Ui.button(c, tr("Plus tard"), Ui.Style.GHOST, height = 58) { upd = Upd.IDLE; renderUpdate() })
            }
            else -> {}
        }
    }

    private fun notes(r: Release?): String {
        val text = r?.notes?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() }?.take(4)?.joinToString("\n") ?: ""
        if (text.isEmpty()) return ""
        return "\n\n" + if (text.length > 280) text.substring(0, 280) + "…" else text
    }

    private fun checkUpdate() {
        if (upd == Upd.CHECKING || upd == Upd.DOWNLOADING || upd == Upd.INSTALLING) return
        upd = Upd.CHECKING
        renderUpdate()
        Thread {
            try {
                val r = updater.latest()
                view.post {
                    release = r
                    upd = if (updater.isNewer(r)) Upd.AVAILABLE else Upd.UP_TO_DATE
                    renderUpdate()
                    if (upd == Upd.AVAILABLE) installUpdate()
                }
            } catch (e: Updater.Failure) {
                view.post { upd = Upd.ERROR; updMessage = e.message ?: tr("Erreur"); renderUpdate() }
            } catch (e: Exception) {
                a.app.log.crash("maj", e)
                view.post { upd = Upd.ERROR; updMessage = tr("Erreur inattendue : %s", e.message); renderUpdate() }
            }
        }.start()
    }

    /** Propose l'installation dans une fenêtre ; jamais pendant un programme (le moteur reste arrêté). */
    private fun installUpdate() {
        val r = release ?: return
        if (a.snapshot.busy) {
            a.toast(tr("Arrêtez d'abord le programme en cours"), Ui.WARN)
            return
        }
        a.confirm(
            tr("Version %s disponible", r.version),
            notes(r).trim().let { if (it.isEmpty()) "" else it + "\n\n" } +
                tr("Bae Cuisine va la télécharger depuis GitHub, l'installer puis redémarrer (environ une minute). " +
                    "Le moteur reste arrêté pendant l'opération."),
            tr("Installer"), tr("Plus tard"), icon = Icon.Kind.SYNC,
        ) {
            a.machine.suspendPort { v ->
                if (!v.ok) { a.refusal(v); return@suspendPort }
                upd = Upd.DOWNLOADING
                updPercent = 0
                renderUpdate()
                Thread {
                    try {
                        val file = updater.download(r) { p -> view.post { updPercent = p; renderUpdate() } }
                        view.post { upd = Upd.INSTALLING; renderUpdate() }
                        updater.install(file)
                    } catch (e: Updater.Failure) {
                        view.post { updateFailed(e.message ?: tr("Erreur")) }
                    } catch (e: Exception) {
                        a.app.log.crash("maj", e)
                        view.post { updateFailed(tr("Erreur inattendue : %s", e.message)) }
                    }
                }.start()
            }
        }
    }

    private fun updateFailed(message: String) {
        a.machine.resumePort()
        upd = Upd.ERROR
        updMessage = message
        renderUpdate()
        a.toast(message, Ui.WARN)
    }

    private fun applyWebPort() {
        val p = webPort.text.toString().trim().toIntOrNull()
        if (p == null || p < 1024 || p > 65535) {
            a.toast(tr("Port invalide (1024 à 65535)."), Ui.WARN)
            return
        }
        a.prefs.webPort = p
        WebControl.apply(ToqueApp.of(a))
    }

    private fun renderWifi() {
        val ip = WebControl.addresses().firstOrNull()
        wifiText.text = if (ip == null) tr("Non connecté.") else tr("Connecté. Adresse du robot : %s", ip)
        wifiText.setTextColor(if (ip == null) Ui.WARN else Ui.TEXT2)
    }

    private fun renderWeb() {
        renderWifi()
        val links = WebControl.links()
        val on = WebControl.state == WebControl.State.ON && links.isNotEmpty()
        webLink.text = if (on) links.first().removePrefix("http://") else ""
        webLink.visibility = if (on) View.VISIBLE else View.GONE
        webText.text = when (WebControl.state) {
            WebControl.State.OFF -> tr("Serveur arrêté.")
            WebControl.State.STARTING -> tr("Démarrage…")
            WebControl.State.FAILED -> tr("Impossible d'ouvrir le port %d : choisissez-en un autre.", a.prefs.webPort)
            WebControl.State.ON -> if (links.isEmpty()) tr("En marche, mais le robot n'est relié à aucun réseau Wi-Fi.")
                else tr("À taper dans le navigateur du téléphone, sur le même Wi-Fi.") +
                    (if (links.size > 1) "\n" + tr("Si le nom ne marche pas sur ton téléphone : %s", links.drop(1).joinToString("  ·  ") { it.removePrefix("http://") }) else "")
        }
        val showCode = WebControl.state == WebControl.State.ON && WebControl.code.isNotEmpty()
        webCode.text = if (showCode) tr("Code d'appairage : %s", WebControl.code) else ""
        webCode.visibility = if (showCode) View.VISIBLE else View.GONE
    }

    override fun onHide() {
        WebControl.onChange = null
    }

    override fun onShow() {
        WebControl.onChange = { if (::webText.isInitialized) renderWeb() }
        if (::webText.isInitialized) renderWeb()
        mode = a.prefs.mode
        renderModes()
        if (!syncing) refreshSync()
    }

    override fun onSnapshot(s: Snapshot) {
        bowlText.text = if (s.hasSample) tr("Capteur du bol en ce moment : %s. Vérifiez qu'il change quand vous retirez le bol avant d'activer cette option.",
            if (s.bowlDetected) tr("bol détecté") else tr("bol NON détecté")) else tr("Base non connectée")
    }
}
