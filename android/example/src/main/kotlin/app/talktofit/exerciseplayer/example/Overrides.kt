package app.talktofit.exerciseplayer.example

import android.content.SharedPreferences
import androidx.compose.runtime.mutableIntStateOf
import app.talktofit.exerciseplayer.Exercise
import org.json.JSONObject

/** The user's own area and equipment for an exercise. Null fields keep what the app worked out. */
data class Override(
    val area: Area? = null, val kit: Kit? = null, val extras: Set<String>? = null,
    /** From before [extras]: only read, never written. */
    val bench: Boolean? = null, val bar: Boolean? = null,
) {
    val empty get() = area == null && kit == null && extras == null && bench == null && bar == null

    fun json(): JSONObject = JSONObject().apply {
        area?.let { put("area", it.name) }
        kit?.let { put("kit", it.name) }
        extras?.let { put("extras", org.json.JSONArray(it.sorted())) }
        bench?.let { put("bench", it) }
        bar?.let { put("bar", it) }
    }

    companion object {
        fun from(o: JSONObject) = Override(
            Area.of(o.optString("area")),
            Kit.of(o.optString("kit")),
            o.optJSONArray("extras")?.let { a -> (0 until a.length()).map { a.getString(it).take(24) }.toSet() },
            if (o.has("bench")) o.getBoolean("bench") else null,
            if (o.has("bar")) o.getBoolean("bar") else null,
        )
    }
}

/**
 * Reclassifications, kept in the preferences as one JSON object under "overrides", by exercise id.
 * [version] changes on every edit, so screens that count areas and equipment can recompute.
 */
object Overrides {
    @Volatile private var map: Map<String, Override> = emptyMap()
    private var prefs: SharedPreferences? = null
    val version = mutableIntStateOf(0)

    operator fun get(id: String) = map[id]
    val all get() = map

    fun load(prefs: SharedPreferences) {
        this.prefs = prefs
        map = parse(prefs.getString("overrides", "{}").orEmpty())
        version.intValue++
    }

    fun set(id: String, o: Override) {
        map = if (o.empty) map - id else map + (id to o)
        prefs?.edit()?.putString("overrides", json(map).toString())?.apply()
        version.intValue++
    }

    /** Several edits at once, saved once. An empty one removes the edit. */
    fun update(changes: Map<String, Override>) {
        if (changes.isEmpty()) return
        map = (map + changes).filterValues { !it.empty }
        prefs?.edit()?.putString("overrides", json(map).toString())?.apply()
        version.intValue++
    }

    /**
     * Rewrites every edit as only what differs from the app's own values, so an edit that the app
     * now ships is no longer an edit. Also reads the old bench and bar switches into extras.
     */
    fun tidy(all: List<Exercise>) {
        val byId = all.associateBy { it.id }
        val changes = map.mapNotNull { (id, o) ->
            val e = byId[id] ?: return@mapNotNull null
            val now = Override(e.area.takeIf { it != e.autoArea }, e.kit.takeIf { it != e.autoKit }, e.extras.takeIf { it != e.autoExtras })
            if (now == o) null else id to now
        }.toMap()
        update(changes)
    }

    /** On the TV: the phone's changes for the exercises of a plan, for this run only. */
    fun merge(extra: Map<String, Override>) {
        if (extra.isEmpty()) return
        map = map + extra
        version.intValue++
    }

    fun json(of: Map<String, Override>) = JSONObject().apply { for ((id, o) in of) put(id, o.json()) }

    fun parse(text: String): Map<String, Override> = runCatching {
        val o = JSONObject(text)
        o.keys().asSequence().associateWith { Override.from(o.getJSONObject(it)) }
    }.getOrDefault(emptyMap())
}

val Exercise.edited get() = Overrides[id] != null
