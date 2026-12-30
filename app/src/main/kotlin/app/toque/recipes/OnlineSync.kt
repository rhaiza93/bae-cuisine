package app.toque.recipes

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import app.toque.Logbook
import app.toque.Prefs
import app.toque.core.i18n.I18n
import app.toque.core.i18n.tr
import app.toque.core.io.SafeFile
import app.toque.core.json.Json
import app.toque.core.json.obj
import app.toque.core.json.str
import app.toque.core.recipes.McOnline
import app.toque.core.recipes.Recipe
import app.toque.core.recipes.SyncClock
import app.toque.core.recipes.SyncGuard
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Recettes officielles du Monsieur Cuisine connect, téléchargées directement depuis
 * monsieur-cuisine.com (API publique, sans compte) : la liste complète, puis seulement les
 * fiches nouvelles ou modifiées, et enfin les photos (réduites pour l'écran du robot).
 * Requêtes espacées pour ne pas charger les serveurs. Reprend où elle s'est arrêtée.
 */
class OnlineSync(private val context: Context, private val prefs: Prefs, private val repo: RecipeRepo, private val log: Logbook) {
    private val version = try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"
    } catch (_: Exception) {
        "?"
    }
    private val indexFile = File(context.filesDir, "recettes-en-ligne.json")

    fun sync(progress: (String) -> Unit = {}): LidlSync.Report {
        if (!running.compareAndSet(false, true)) return LidlSync.Report(false, tr("Synchronisation déjà en cours"))
        try {
            return finish(run(progress))
        } catch (e: Exception) {
            log.crash("synchro", e)
            return finish(LidlSync.Report(false, tr("Synchronisation impossible : %s", e.message ?: e.toString())))
        } finally {
            running.set(false)
        }
    }

    private fun run(progress: (String) -> Unit): LidlSync.Report {
        val language = McOnline.languageFor(I18n.code)
        val stored = readIndex()
        val index = if (stored.first == language) HashMap(stored.second) else HashMap()
        refusals = stored.third

        // 1. Liste complète (résumés).
        progress(tr("Liste des recettes…"))
        val entries = ArrayList<McOnline.Entry>()
        var page = 1
        var pages = 1
        while (page <= pages) {
            val p = try {
                McOnline.parsePage(get(McOnline.listUrl(page), language))
            } catch (e: IOException) {
                return LidlSync.Report(false, tr("Serveur de recettes injoignable : %s", e.message ?: e.toString()))
            }
            pages = p.totalPages.coerceIn(1, 1000)
            entries += p.entries
            progress(tr("Liste des recettes… %d / %d", page, pages))
            page++
            pause(300)
        }
        if (entries.isEmpty()) return LidlSync.Report(false, tr("Aucune recette reçue du serveur"))

        // 2. Fiches nouvelles ou modifiées ; pour les autres, seuls l'auteur et la note sont mis à jour.
        val present = repo.ids()
        // nouveautés (R0) : une fiche jamais vue (ni dans l'index ni au catalogue) est datée à son arrivée ; la première
        // synchro après la mise en place, ou celle qui remplit un catalogue vide, ne marque rien (Novelties.quiet)
        val indexedBefore = HashSet(index.keys)
        val quiet = repo.news.state.quiet(present.size)
        repo.news.update { it.started(System.currentTimeMillis()) }
        var arrivedNew = 0
        val todo = entries.filter { e ->
            McOnline.updatedOf(index[e.apiId.toString()]) != e.updated || McOnline.toqueId(e.apiId) !in present
        }
        val todoIds = todo.map { it.apiId }.toHashSet()
        val rescored = ArrayList<Recipe>()
        for (e in entries) {
            val key = e.apiId.toString()
            if (e.apiId in todoIds || index[key] == e.stamp) continue
            val r = repo.get(McOnline.toqueId(e.apiId)) ?: continue
            rescored += McOnline.withScore(r, e)
            index[key] = e.stamp
            if (rescored.size >= 100) save(rescored, index, language)
        }
        save(rescored, index, language)
        val batch = ArrayList<Recipe>()
        var failures = 0
        var inARow = 0
        for ((i, e) in todo.withIndex()) {
            progress(tr("Recettes : %d / %d", i + 1, todo.size))
            try {
                val r = McOnline.parseRecipe(get(McOnline.recipeUrl(e.apiId), language))
                if (r != null) {
                    batch += r
                    val id = McOnline.toqueId(e.apiId)
                    val known = e.apiId.toString() in indexedBefore || id in present
                    if (!known && !quiet) arrivedNew++
                    repo.news.update { it.arrived(id, known, quiet, System.currentTimeMillis()) }
                }
                index[e.apiId.toString()] = e.stamp
                inARow = 0
            } catch (ex: IOException) {
                failures++
                inARow++
                log.write("synchro", "recette ${e.apiId} : ${ex.message}")
                if (inARow >= 5) {
                    save(batch, index, language)
                    return LidlSync.Report(false, tr("Serveur de recettes injoignable : %s", ex.message ?: ex.toString()))
                }
            }
            if (batch.size >= 25) save(batch, index, language)
            pause(250)
        }
        save(batch, index, language)

        // 3. Le catalogue suit la liste du site (recettes retirées supprimées).
        // Seules les recettes venues de cette synchro sont retirées : celles des autres modèles, copiées depuis le PC,
        // n'y figurent pas et doivent rester.
        val listed = entries.map { McOnline.toqueId(it.apiId) }.toHashSet()
        val synced = index.keys.mapNotNull { it.toLongOrNull() }.map { McOnline.toqueId(it) }.toHashSet()
        val keep = HashSet(listed)
        val ids = repo.ids()
        for (id in ids) if (id !in synced) keep += id
        val missing = ids.filterTo(HashSet()) { it !in keep }
        var held = 0
        if (SyncGuard.mayRemove(synced.size, missing.size, missing, refusals)) {
            refusals = SyncGuard.Refusals()
            repo.removeAllExcept(keep, rebuild = false)
            val kept = entries.map { it.apiId.toString() }.toHashSet()
            index.keys.retainAll(kept)
        } else {
            // liste du site peut-être incomplète : on garde tout ; la même liste revue aux synchros suivantes passera
            refusals = refusals.next(missing)
            held = missing.size
            log.write("synchro", "${missing.size} recettes sur ${synced.size} absentes de la liste du site : suppression reportée (${refusals.count}/${SyncGuard.CONFIRMATIONS})")
        }
        // nouveautés expirées (30 jours) ou retirées du site : oubliées
        val now = System.currentTimeMillis()
        repo.news.update { n -> n.purged(now) { it in keep } }
        repo.news.save()?.let { log.write("synchro", "nouveautés non enregistrées : $it") }
        if (arrivedNew > 0) log.write("synchro", "$arrivedNew nouvelles recettes Lidl")
        writeIndex(language, index)
        repo.refresh()

        // 4. Photos manquantes (Lidl, puis recettes Bae).
        photos(listed, progress)
        baePhotos(progress)   // puis celles des recettes Bae

        val n = repo.count
        var note = if (failures > 0) " " + tr("(%d en échec, réessayées à la prochaine synchro)", failures) else ""
        if (held > 0) note += " " + tr("(%d recettes absentes de la liste du site, gardées par prudence)", held)
        return LidlSync.Report(true, tr("%d recettes Lidl à jour", n) + note, n)
    }

    private fun save(batch: MutableList<Recipe>, index: Map<String, String>, language: String) {
        if (batch.isNotEmpty()) repo.upsertAll(ArrayList(batch), rebuild = false)
        batch.clear()
        // nouveautés d'abord : une coupure entre les deux fichiers fait relire la fiche, jamais oublier sa date
        repo.news.save()?.let { log.write("synchro", "nouveautés non enregistrées : $it") }
        writeIndex(language, index)
    }

    private fun photos(ids: Collection<String>, progress: (String) -> Unit) {
        val missing = ArrayList<String>()
        for (id in ids) {
            val url = repo.get(id)?.image ?: continue
            if (url.startsWith("http") && repo.imageFile(url) == null) missing += url
        }
        var inARow = 0
        for ((i, url) in missing.withIndex()) {
            progress(tr("Photos : %d / %d", i + 1, missing.size))
            try {
                savePhoto(url)
                inARow = 0
            } catch (e: IOException) {
                log.write("synchro", "photo $url : ${e.message}")
                if (++inARow >= 5) return
            }
            pause(150)
        }
    }

    /**
     * Photos des recettes Bae (Wikimedia Commons) : téléchargées une seule fois en WebP avec leur vignette, puis
     * servies depuis le robot (sans internet, et plus vite). Une photo à la fois, 1 s entre deux ; arrêt après
     * 5 échecs de suite (pas de réseau). Renvoie le nombre de photos enregistrées.
     */
    fun baePhotos(progress: (String) -> Unit = {}): Int {
        if (!baeRunning.compareAndSet(false, true)) return 0
        try {
            val missing = repo.baePhotoUrls().filter { repo.imageFile(it) == null }
            var done = 0
            var inARow = 0
            for ((i, url) in missing.withIndex()) {
                progress(tr("Photos : %d / %d", i + 1, missing.size))
                try {
                    savePhoto(url)
                    done++
                    inARow = 0
                } catch (e: Exception) {
                    log.write("synchro", "photo $url : ${e.message}")
                    if (++inARow >= 5) break
                }
                pause(1000)
            }
            if (done > 0) log.write("synchro", "$done photos des recettes Bae enregistrées")
            return done
        } finally {
            baeRunning.set(false)
        }
    }

    /** Photo réduite (800 px de large au plus) en WebP, enregistrée sous le nom de fichier de l'URL, avec sa vignette. */
    private fun savePhoto(url: String) {
        val bytes = download(url, emptyMap(), 8 * 1024 * 1024)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IOException(tr("image illisible"))
        // APP-B9 : la hauteur est bornée aussi (une image très haute et étroite passait entière en mémoire,
        // 1 Go sur ce robot) ; un OutOfMemoryError n'est pas une Exception : il est rendu en IOException ici
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= MAX_WIDTH || bounds.outHeight / (sample * 2) >= MAX_HEIGHT) sample *= 2
        var bmp = try {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        } catch (e: OutOfMemoryError) {
            throw IOException(tr("image trop grande (%d×%d)", bounds.outWidth, bounds.outHeight))
        } ?: throw IOException(tr("image illisible"))
        if (bmp.width > MAX_WIDTH || bmp.height > MAX_HEIGHT) {
            val ratio = minOf(MAX_WIDTH.toDouble() / bmp.width, MAX_HEIGHT.toDouble() / bmp.height)
            val w = (bmp.width * ratio).toInt().coerceAtLeast(1)
            val h = (bmp.height * ratio).toInt().coerceAtLeast(1)
            val scaled = try {
                Bitmap.createScaledBitmap(bmp, w, h, true)
            } catch (e: OutOfMemoryError) {
                bmp.recycle()
                throw IOException(tr("image trop grande (%d×%d)", bounds.outWidth, bounds.outHeight))
            }
            if (scaled !== bmp) bmp.recycle()
            bmp = scaled
        }
        val name = RecipeRepo.photoName(url)
        // WebP (≈ 2 fois plus léger que le JPEG) + vignette 360 px pour les listes du téléphone
        val large = File(repo.imagesDir, name)
        Thumbs.saveLarge(bmp, large)
        bmp.recycle()
        if (large.isFile) Thumbs.makeSmall(large, File(repo.imagesDir, "small-$name"))
    }

    private fun get(url: String, language: String): String =
        String(download(url, McOnline.headers(language), 4 * 1024 * 1024), Charsets.UTF_8)

    /** GET avec reprises espacées si le serveur demande de ralentir (429) ou est indisponible (5xx). */
    private fun download(url: String, headers: Map<String, String>, maxBytes: Int): ByteArray {
        var attempt = 0
        while (true) {
            attempt++
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 20_000
                c.readTimeout = 30_000
                c.setRequestProperty("User-Agent", "BaeCuisine/$version (Android; +https://github.com/rhaiza93/bae-cuisine)")
                for ((k, v) in headers) c.setRequestProperty(k, v)
                val code = c.responseCode
                if ((code == 429 || code >= 500) && attempt < 4) {
                    pause(5_000L * attempt)
                    continue
                }
                if (code != 200) throw IOException(tr("réponse %d du serveur", code))
                c.inputStream.use { input ->
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        if (out.size() > maxBytes) throw IOException(tr("réponse trop grande"))
                    }
                    return out.toByteArray()
                }
            } finally {
                c.disconnect()
            }
        }
    }

    /** Suppressions refusées de suite par [SyncGuard], gardées dans l'index entre deux synchros. */
    private var refusals = SyncGuard.Refusals()

    private fun readIndex(): Triple<String, Map<String, String>, SyncGuard.Refusals> {
        val r = SafeFile.read(indexFile) { b ->
            val m = Json.parse(String(b, Charsets.UTF_8)) as? Map<*, *> ?: throw IllegalArgumentException("pas un objet JSON")
            val o = m.obj()
            Triple(o.str("language").orEmpty(), o["recipes"].obj().mapValues { (_, v) -> v?.toString().orEmpty() },
                SyncGuard.Refusals.fromMap(o["refusals"] as? Map<*, *>))
        }
        return (r as? SafeFile.Loaded.Ok)?.value ?: Triple("", emptyMap(), SyncGuard.Refusals())
    }

    private fun writeIndex(language: String, index: Map<String, String>) {
        try {
            SafeFile.writeText(indexFile, Json.write(linkedMapOf("language" to language, "recipes" to index, "refusals" to refusals.toMap())))
        } catch (e: Exception) {
            log.write("synchro", "index non enregistré : $e")
        }
    }

    private fun finish(r: LidlSync.Report): LidlSync.Report {
        val stamp = SimpleDateFormat(tr("dd/MM à HH:mm"), I18n.locale).format(Date())
        // Seule une synchro complète arme l'horloge des six heures : sans cette condition, un échec
        // qui passe par ici ferait refuser toute reprise des six heures suivantes. Le pourquoi est
        // dans [SyncClock.stampAfter].
        SyncClock.stampAfter(r.ok, System.currentTimeMillis())?.let { prefs.lastSyncMs = it }
        // Le résultat, lui, s'écrit toujours : le propriétaire doit voir qu'une tentative a échoué.
        prefs.lastSyncResult = "$stamp : ${r.message}"
        log.write("synchro", r.message)
        return r
    }

    private fun pause(ms: Long) {
        try {
            Thread.sleep(ms)
        } catch (_: InterruptedException) {
        }
    }

    companion object {
        private const val MAX_WIDTH = 800
        private const val MAX_HEIGHT = 1600
        private val running = AtomicBoolean(false)

        /** Une synchro est-elle en cours ? Lu par le travail de nuit, qui doit revenir, pas abandonner. */
        fun busy(): Boolean = running.get()
        private val baeRunning = AtomicBoolean(false)
    }
}
