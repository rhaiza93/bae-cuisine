package app.toque.core

import app.toque.core.update.AdbWifi
import app.toque.core.update.RootInstall
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Commandes root de l'installation silencieuse : dossier neuf, jamais de chemin fixe dans /data/local/tmp. */
class RootInstallTest {
    private val dir = RootInstall.dir("0123456789abcdef")

    /** ADB par le Wi-Fi : seulement si adbd exige une clé autorisée (`ro.adb.secure` = 1), comme les scripts. */
    @Test fun adbWifiSeulementAvecUnAdbdQuiExigeUneCle() {
        assertTrue(AdbWifi.mayEnable("1"))
        assertTrue(AdbWifi.mayEnable("1\n"))
        assertFalse(AdbWifi.mayEnable("0"))
        assertFalse(AdbWifi.mayEnable(""))
        assertFalse(AdbWifi.mayEnable(null))
    }

    @Test fun dossierAuNomAleatoire() {
        assertEquals("/data/local/tmp/bae-maj-0123456789abcdef", dir)
        for (bad in listOf("", "abc", "../../system", "0123456789ABCDEF", "01234567 89abcdef", "0123456789abcdeg"))
            assertTrue("« $bad » refusé", runCatching { RootInstall.dir(bad) }.isFailure)
    }

    @Test fun copieDansUnDossierCreeParRootSansSuivreDeLien() {
        val c = RootInstall.copy("/data/data/app.toque/cache/envoi/envoi-1.apk", dir)
        assertFalse("plus de chemin fixe", c.contains("bae-maj.apk"))
        assertTrue("noclobber", c.startsWith("set -C;"))
        assertTrue("mkdir échoue si le chemin existe (lien compris)", c.contains("mkdir '$dir' && chmod 711 '$dir' && cd '$dir' && [ -O . ]"))
        assertTrue("écriture relative dans le dossier vérifié", c.contains("> maj.apk"))
        assertFalse("pas d'option exotique", c.contains("mktemp") || c.contains("mkdir -p"))
    }

    @Test fun cheminSourceCite() {
        val c = RootInstall.copy("/a/b'c; rm -rf /", dir)
        assertTrue(c.contains("cat '/a/b'\\''c; rm -rf /' > maj.apk"))
    }

    @Test fun lancementEnArrierePlanAvecPidFinEtEffacement() {
        val s = RootInstall.start(dir, "am start -n app.toque/app.toque.ui.MainActivity", "app.toque")
        assertTrue(s.contains("pm install -r '$dir/maj.apk' > log 2>&1 & echo \$! > pid; wait \$!"))
        assertTrue(s.contains("R=\$?; echo \"${RootInstall.END} \$R\" >> log"))
        assertTrue("dossier effacé après pm", s.contains("rm -rf '$dir'"))
        assertTrue("APK effacé dès que pm a fini", s.contains(">> log; rm -f maj.apk;"))
        assertTrue(s.trimEnd().endsWith("&"))
        assertTrue(RootInstall.kill(dir).contains("kill \$(cat '$dir/pid'"))
    }

    /**
     * Le robot installe avec le filtre `quicken`, sous lequel son interpréteur rend `null` pour des
     * constantes de texte présentes dans le dex (mesuré : Réglages plante sous `quicken`, s'ouvre sous
     * `speed`, même APK). Chaque `pm install` ramenant ce filtre, la recompilation doit faire partie de la
     * même commande, avant la relance : relancée d'abord, l'appli repartirait sous `quicken`.
     */
    @Test fun recompilationNativeEnchaineeAvantLaRelance() {
        val launch = "am start -n app.toque/app.toque.ui.MainActivity"
        val s = RootInstall.start(dir, launch, "app.toque")
        val compile = RootInstall.compile("app.toque")
        assertEquals("cmd package compile -f -m speed 'app.toque'", compile)
        assertTrue("recompilation présente", s.contains(compile))
        assertTrue("seulement si pm a rendu 0", s.contains("[ \$R = 0 ] && $compile;"))
        assertTrue("avant la relance", s.indexOf(compile) < s.indexOf(launch))
        assertTrue("nom de paquet cité", RootInstall.compile("a'b").contains("'a'\\''b'"))
    }

    @Test fun etatDePmSelonSonJournal() {
        assertEquals(RootInstall.State.RUNNING, RootInstall.state(""))
        assertEquals(RootInstall.State.RUNNING, RootInstall.state("\tpkg: /data/local/tmp/x/maj.apk"))
        assertEquals(RootInstall.State.FAILED, RootInstall.state("Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE]\n== fin 1"))
        assertEquals(RootInstall.State.ENDED, RootInstall.state("== fin 143"))
    }
}
