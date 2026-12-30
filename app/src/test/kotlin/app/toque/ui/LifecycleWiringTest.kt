package app.toque.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Ce qui existe sans être branché ne sert à rien : `Screen.pauseTicking` / `resumeTicking` existaient, rien ne
 * les appelait, et les écrans continuaient de se rafraîchir sous l'appli d'origine. L'activité ne se lance pas
 * dans un test JVM : on vérifie le branchement dans la source.
 */
class LifecycleWiringTest {
    private fun source(path: String): String =
        listOf(File("src/main/kotlin/app/toque/$path"), File("app/src/main/kotlin/app/toque/$path")).first { it.isFile }.readText()

    private fun body(src: String, signature: String): String {
        val start = src.indexOf(signature)
        assertTrue("$signature introuvable", start >= 0)
        return src.substring(start, src.indexOf("\n    }", start))
    }

    private val activity = source("ui/MainActivity.kt")

    @Test fun `l'ecran courant suspend ses rafraichissements quand Bae passe derriere`() {
        assertTrue("onStop ne suspend pas l'écran courant", "current?.pauseTicking()" in body(activity, "override fun onStop()"))
        assertTrue("onStart ne fait pas repartir l'écran courant", "current?.resumeTicking()" in body(activity, "override fun onStart()"))
    }

    @Test fun `le cache des photos rend sa place quand le systeme manque de memoire`() {
        assertTrue("onTrimMemory ne vide pas le cache des photos", "ImageLoader.trim(level)" in body(activity, "override fun onTrimMemory("))
    }

    @Test fun `une vignette sortie de l'ecran n'est pas decodee`() {
        val load = body(source("ui/ImageLoader.kt"), "fun load(")
        val check = load.indexOf("if (view.tag != file.absolutePath) return@execute")
        assertTrue("pas de contrôle de la vue avant le décodage", check >= 0)
        assertTrue("le contrôle doit précéder le décodage", check < load.indexOf("decode(file"))
    }

    @Test fun `l'accueil se rafraichit par startTicking, jamais par un postDelayed qui se reprogramme`() {
        val home = source("ui/screens/HomeScreen.kt")
        assertFalse("postDelayed qui se reprogramme dans HomeScreen", "postDelayed(this" in home)
        assertTrue("startTicking absent de l'accueil", "startTicking(" in body(home, "override fun onShow("))
        assertTrue("stopTicking absent de onHide", "stopTicking()" in body(home, "override fun onHide("))
    }
}
