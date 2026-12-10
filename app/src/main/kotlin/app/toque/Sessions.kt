package app.toque

import app.toque.core.i18n.tr
import app.toque.core.json.Json
import app.toque.core.json.list
import app.toque.core.json.obj

/**
 * Recettes commencées : on peut en mettre plusieurs de côté et reprendre où on était, même après un redémarrage.
 * « auto » : le robot enchaîne (Lancer) ; sinon pas à pas.
 */
class Sessions(private val prefs: Prefs) {
    class Session(val recipeId: String, val title: String, val auto: Boolean, val step: Int, val steps: Int, val remainingMs: Long, val at: Long, val scale: Double = 1.0)

    @Volatile private var cached: List<Session>? = null

    @Synchronized
    fun all(): List<Session> = cached ?: try {
        Json.parse(prefs.sessions).list().map { it.obj() }.map { m ->
            fun n(k: String) = (m[k] as? Number)?.toLong() ?: 0L
            Session(m["id"].toString(), m["title"].toString(), m["auto"] == true, n("step").toInt(), n("steps").toInt(), n("remaining"), n("at"), (m["scale"] as? Number)?.toDouble() ?: 1.0)
        }
    } catch (_: Throwable) {
        emptyList()
    }.also { cached = it }

    fun of(recipeId: String): Session? = all().firstOrNull { it.recipeId == recipeId }

    /** La plus récente d'abord, cinq au plus. */
    @Synchronized
    fun put(s: Session) = save((listOf(s) + all().filter { it.recipeId != s.recipeId }).take(5))

    @Synchronized
    fun remove(recipeId: String) { if (of(recipeId) != null) save(all().filter { it.recipeId != recipeId }) }

    private fun save(l: List<Session>) {
        cached = l
        prefs.sessions = Json.write(l.map { linkedMapOf("id" to it.recipeId, "title" to it.title, "auto" to it.auto, "step" to it.step, "steps" to it.steps, "remaining" to it.remainingMs, "at" to it.at, "scale" to it.scale) })
    }

    companion object {
        /** « il y a 25 min » ; au-delà de 2 h, un rappel d'hygiène. */
        fun since(at: Long): String {
            val m = ((System.currentTimeMillis() - at) / 60_000).coerceAtLeast(0).toInt()
            return if (m < 1) tr("à l'instant") else if (m < 60) tr("il y a %d min", m) else if (m < 24 * 60) tr("il y a %d h", m / 60) else tr("il y a %d j", m / (24 * 60))
        }

        fun tooLong(at: Long) = System.currentTimeMillis() - at > 2 * 3_600_000L
    }
}
