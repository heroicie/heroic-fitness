package app.talktofit.exerciseplayer.example

import android.content.SharedPreferences
import app.talktofit.exerciseplayer.Exercise
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** A planned workout. [id] tells one run from the next, so it is only recorded once. */
data class Session(val title: String, val blocks: List<Block>, val id: String = UUID.randomUUID().toString())

fun List<Block>.json() = JSONArray(map {
    JSONObject().put("id", it.exercise.id).put("sets", it.sets).put("work", it.work).put("rest", it.rest).put("reps", it.reps).put("hold", it.hold).apply { if (it.ownRest) put("ownRest", true) }
})

/** Blocks back from JSON. Exercises that are no longer in the catalog are left out. */
fun blocksFrom(list: JSONArray, catalog: Map<String, Exercise>): List<Block> = (0 until list.length()).mapNotNull {
    val b = list.getJSONObject(it)
    val e = catalog[b.getString("id")] ?: return@mapNotNull null
    Block(
        e, e.area, b.getInt("sets").coerceIn(1, 12), b.getInt("work").coerceIn(5, 300), b.getInt("rest").coerceIn(0, 300),
        b.getInt("reps").coerceIn(1, 100), b.optBoolean("hold", e.isStretch), b.optBoolean("ownRest"),
    )
}

data class Saved(val name: String, val blocks: JSONArray, val created: Long)

data class Done(val id: String, val title: String, val at: Long, val seconds: Int, val names: List<String>, val blocks: JSONArray)

/** Saved workouts and the history of finished ones, kept as JSON in the preferences. */
class Store(private val prefs: SharedPreferences) {
    fun saved(): List<Saved> = array("saved").let { a ->
        (0 until a.length()).map { a.getJSONObject(it) }.map { Saved(it.getString("name"), it.getJSONArray("blocks"), it.getLong("created")) }
    }

    /** Saving under a name that exists replaces that workout. */
    fun save(name: String, blocks: List<Block>) {
        val rest = saved().filter { !it.name.equals(name, ignoreCase = true) }
        write("saved", rest.map { it.json() } + Saved(name, blocks.json(), System.currentTimeMillis()).json())
    }

    fun delete(name: String) = write("saved", saved().filter { it.name != name }.map { it.json() })

    fun history(): List<Done> = array("history").let { a ->
        (0 until a.length()).map { a.getJSONObject(it) }.map { o ->
            val names = o.getJSONArray("names")
            Done(o.getString("id"), o.getString("title"), o.getLong("at"), o.getInt("seconds"), (0 until names.length()).map { names.getString(it) }, o.getJSONArray("blocks"))
        }.sortedByDescending { it.at }
    }

    /** Records a finished session once. */
    fun finish(session: Session) {
        val old = history()
        if (old.any { it.id == session.id }) return
        val done = Done(
            session.id, session.title, System.currentTimeMillis(), steps(session.blocks).sumOf { it.seconds },
            session.blocks.map { it.exercise.name }, session.blocks.json(),
        )
        write("history", (listOf(done) + old).take(500).map { it.json() })
    }

    /** A workout done outside the app, or one the phone did not see finish, counted for the weekly goal. */
    fun log(title: String, at: Long) {
        val done = Done(UUID.randomUUID().toString(), title, at, 0, emptyList(), JSONArray())
        write("history", (listOf(done) + history()).sortedByDescending { it.at }.take(500).map { it.json() })
    }

    fun forget(id: String) = write("history", history().filter { it.id != id }.map { it.json() })

    private fun Saved.json() = JSONObject().put("name", name).put("blocks", blocks).put("created", created)
    private fun Done.json() = JSONObject().put("id", id).put("title", title).put("at", at).put("seconds", seconds)
        .put("names", JSONArray(names)).put("blocks", blocks)

    private fun array(key: String) = runCatching { JSONArray(prefs.getString(key, "[]")) }.getOrDefault(JSONArray())
    private fun write(key: String, items: List<JSONObject>) = prefs.edit().putString(key, JSONArray(items).toString()).apply()
}
