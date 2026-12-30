package app.toque.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import app.toque.ToqueApp
import app.toque.core.i18n.tr
import app.toque.core.machine.RootShell
import app.toque.core.update.Release
import app.toque.core.update.Releases
import app.toque.core.update.RootInstall
import app.toque.ui.MainActivity
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import javax.net.ssl.SSLException

/**
 * Mises à jour de Bae Cuisine depuis les versions publiées sur GitHub (rhaiza93/bae-cuisine).
 * Toutes les méthodes sont bloquantes : à appeler hors du fil de l'interface.
 */
class Updater(private val context: Context) {
    /**
     * Échec lisible. [keepPortSuspended] : `pm install` tourne peut-être encore (il n'a pas rendu la main après son
     * arrêt) ; l'appelant ne rend PAS le moteur (port série) : Android peut encore arrêter Bae pour l'installer.
     */
    class Failure(message: String, val keepPortSuspended: Boolean = false) : Exception(message)

    private val log = ToqueApp.of(context).log

    @Suppress("DEPRECATION")
    private val info = context.packageManager.getPackageInfo(context.packageName, 0)
    val installedVersion: String = info.versionName ?: "0"
    @Suppress("DEPRECATION")
    val installedCode: Int = info.versionCode

    /** Dernière version publiée (lève [Failure] avec un message lisible). */
    fun latest(): Release {
        val c = open(Releases.LATEST_URL, "application/vnd.github+json")
        try {
            when (val code = c.responseCode) {
                200 -> {}
                404 -> throw Failure(tr("Aucune version publiée sur GitHub pour l'instant"))
                403, 429 -> throw Failure(tr("GitHub limite les vérifications : réessayez dans une heure"))
                else -> throw Failure(tr("GitHub a répondu %d", code))
            }
            val text = c.inputStream.bufferedReader().use { it.readText() }
            val r = try { Releases.parse(text) } catch (e: IllegalArgumentException) { throw Failure(tr("Réponse GitHub illisible")) }
            log.write("maj", "dernière version publiée : ${r.version} (installée : $installedVersion)")
            return r
        } catch (e: IOException) {
            throw network(e)
        } finally {
            c.disconnect()
        }
    }

    fun isNewer(r: Release): Boolean = Releases.isNewer(r.version, installedVersion)

    /** Télécharge l'APK de la version et vérifie qu'il s'agit bien d'une version plus récente de Bae Cuisine. */
    fun download(r: Release, progress: (Int) -> Unit): File {
        val url = r.apkUrl ?: throw Failure(tr("Cette version ne contient pas d'appli à installer"))
        val dir = File(context.cacheDir, "maj")
        dir.mkdirs()
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, "maj.apk")   // nom fixe : rien de la réponse GitHub n'entre dans une commande root
        val c = open(url, "application/octet-stream")
        try {
            if (c.responseCode != 200) throw Failure(tr("Téléchargement refusé (code %d)", c.responseCode))
            val total = if (r.apkSize > 0) r.apkSize else c.contentLength.toLong()
            var done = 0L
            var shown = -1
            c.inputStream.use { input ->
                FileOutputStream(file).use { out ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (total > 0) {
                            val pct = (done * 100 / total).toInt().coerceIn(0, 100)
                            if (pct != shown) { shown = pct; progress(pct) }
                        }
                    }
                }
            }
            if (r.apkSize > 0 && done != r.apkSize) {
                file.delete()
                throw Failure(tr("Téléchargement incomplet, réessayez"))
            }
        } catch (e: IOException) {
            file.delete()
            throw network(e)
        } finally {
            c.disconnect()
        }
        verify(file)
        log.write("maj", "téléchargée : ${file.name} (${file.length() / 1024} Ko)")
        return file
    }

    @Suppress("DEPRECATION")
    private fun verify(file: File) {
        val pi = context.packageManager.getPackageArchiveInfo(file.path, 0)
        if (pi == null) { file.delete(); throw Failure(tr("Le fichier téléchargé n'est pas une appli valide")) }
        if (pi.packageName != context.packageName) { file.delete(); throw Failure(tr("Le fichier téléchargé n'est pas Bae Cuisine")) }
        if (pi.versionCode <= installedCode) { file.delete(); throw Failure(tr("Cette version n'est pas plus récente que celle installée")) }
    }

    /**
     * Installe l'APK. Robot rooté : installation silencieuse puis relance de Toque.
     * Sinon : installateur d'Android (une confirmation s'affiche).
     * En cas de succès Android arrête Toque : la fonction ne revient alors pas.
     */
    fun install(apk: File) {
        if (RootShell.available()) installRoot(apk) else installSession(apk)
    }

    /**
     * Installation silencieuse (root). Copie dans un dossier neuf créé par root ([RootInstall] : jamais de chemin fixe
     * dans /data/local/tmp, qui appartient à `shell`), puis l'APK de l'appli est effacé aussitôt. Au délai de 180 s,
     * pm est arrêté et on attend qu'il ait vraiment rendu la main avant de rendre le moteur ; sinon le moteur reste
     * suspendu ([Failure.keepPortSuspended]) jusqu'au redémarrage.
     */
    private fun installRoot(apk: File) {
        val dir = RootInstall.dir(ByteArray(8).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it.toInt() and 0xff) })
        val copy = RootShell.run(RootInstall.copy(apk.absolutePath, dir), 60_000)
        if (!copy.out.contains("ok")) {
            RootShell.run(RootInstall.remove(dir), 10_000)
            throw Failure(tr("Copie de la mise à jour impossible : %s", copy.err.trim()))
        }
        apk.delete()   // copié pour l'installation : plus rien à garder dans le cache de l'appli
        log.write("maj", "installation (root) depuis $dir")
        // Lancée en arrière-plan : Android arrête Toque pendant l'installation, puis `am start` le relance.
        val launch = "am start -n ${context.packageName}/${MainActivity::class.java.name}"
        RootShell.run(RootInstall.start(dir, launch, context.packageName), 10_000)
        val ended = watch(dir, 180_000)
            ?: run {
                log.write("maj", "pas de réponse de pm en 180 s : arrêt de pm")
                RootShell.run(RootInstall.kill(dir), 10_000)
                watch(dir, 30_000)
            }
            ?: run {
                log.write("maj", "pm ne rend pas la main : moteur laissé suspendu jusqu'au redémarrage")
                throw Failure(tr("L'installation ne répond pas. Redémarrez le robot puis réessayez."), keepPortSuspended = true)
            }
        // pm a rendu la main sans refus lisible : s'il a réussi, Android arrête Bae dans l'instant ; sinon, échec
        RootShell.run(RootInstall.remove(dir), 10_000)
        if (ended.contains("Success")) try { Thread.sleep(30_000) } catch (_: InterruptedException) {}
        log.write("maj", "fin de pm sans redémarrage : $ended")
        throw Failure(tr("L'installation ne répond pas. Redémarrez le robot puis réessayez."))
    }

    /**
     * Suit le journal de pm (horloge monotone) : le journal quand pm a rendu la main, null au délai dépassé.
     * Lève [Failure] si pm a refusé l'APK.
     */
    private fun watch(dir: String, ms: Long): String? {
        val deadline = SystemClock.elapsedRealtime() + ms
        while (SystemClock.elapsedRealtime() < deadline) {
            try { Thread.sleep(2_000) } catch (_: InterruptedException) { return null }
            val result = RootShell.run(RootInstall.read(dir), 5_000).out.trim()
            when (RootInstall.state(result)) {
                RootInstall.State.FAILED -> {
                    RootShell.run(RootInstall.remove(dir), 10_000)
                    log.write("maj", "échec : $result")
                    throw Failure(explain(result))
                }
                RootInstall.State.ENDED -> return result
                RootInstall.State.RUNNING -> {}
            }
        }
        return null
    }

    private fun installSession(apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName)
        params.setSize(apk.length())
        val id = installer.createSession(params)
        val session = installer.openSession(id)
        try {
            session.openWrite("toque.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            apk.delete()   // copié dans la session d'installation
            val intent = Intent(context, InstallResultReceiver::class.java)
            val pending = PendingIntent.getBroadcast(context, id, intent, PendingIntent.FLAG_UPDATE_CURRENT)
            log.write("maj", "installation (installateur Android) de ${apk.name}")
            session.commit(pending.intentSender)
        } catch (e: Exception) {
            session.abandon()
            throw Failure(tr("Installation impossible : %s", e.message))
        } finally {
            session.close()
        }
    }

    private fun open(url: String, accept: String): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "BaeCuisine/$installedVersion (Android; +https://github.com/rhaiza93/bae-cuisine)")
        c.setRequestProperty("Accept", accept)
        return c
    }

    private fun network(e: IOException): Failure {
        log.write("maj", "réseau : $e")
        return when (e) {
            is SSLException -> Failure(tr("Connexion sécurisée à GitHub impossible. Vérifiez la date et l'heure du robot."))
            else -> Failure(tr("Pas de connexion à GitHub. Vérifiez le Wi-Fi du robot."))
        }
    }

    companion object {
        /** Écran à prévenir d'un échec signalé par l'installateur d'Android (fil principal). */
        @Volatile var onInstallError: ((String) -> Unit)? = null

        fun explain(result: String): String = when {
            result.contains("UPDATE_INCOMPATIBLE") || result.contains("SIGNATURE") ->
                tr("La version installée n'a pas la même signature. Désinstallez Bae Cuisine une fois, puis installez la version de GitHub.")
            result.contains("INSUFFICIENT_STORAGE") -> tr("Espace de stockage insuffisant sur le robot")
            result.contains("VERSION_DOWNGRADE") -> tr("Cette version est plus ancienne que celle installée")
            result.contains("OLDER_SDK") -> tr("Cette version n'est pas compatible avec ce robot")
            else -> tr("Installation refusée : %s", result.lines().lastOrNull { it.isNotBlank() } ?: result)
        }
    }
}

/** Résultat de l'installateur d'Android (appareils non rootés). */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        val log = ToqueApp.of(c).log
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try { c.startActivity(confirm) } catch (e: Exception) { log.write("maj", "confirmation impossible : $e") }
            }
            PackageInstaller.STATUS_SUCCESS -> log.write("maj", "installée")
            else -> {
                val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "code $status"
                log.write("maj", "échec : $message")
                val text = if (status == PackageInstaller.STATUS_FAILURE_ABORTED) tr("Installation annulée") else Updater.explain(message)
                Handler(Looper.getMainLooper()).post { Updater.onInstallError?.invoke(text) }
            }
        }
    }
}
