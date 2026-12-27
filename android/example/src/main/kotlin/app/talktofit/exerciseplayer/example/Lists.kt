package app.talktofit.exerciseplayer.example

import android.content.SharedPreferences
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.talktofit.exerciseplayer.Exercise
import org.json.JSONArray
import org.json.JSONObject

/**
 * A named list of exercises the user put together, in the order they were added. Its own workout
 * [minutes] and [count] for Random, when set; null follows the planner.
 */
data class ExerciseList(val name: String, val ids: List<String>, val minutes: Int? = null, val count: Int? = null)

/**
 * The user's lists, kept as JSON under "lists". An exercise can be in any number of them.
 * [version] changes on every edit, so the screens that show lists redraw.
 */
object Lists {
    private var prefs: SharedPreferences? = null
    @Volatile var all: List<ExerciseList> = emptyList()
        private set
    val version = mutableIntStateOf(0)

    operator fun get(name: String) = all.firstOrNull { it.name == name }

    fun load(prefs: SharedPreferences) {
        this.prefs = prefs
        all = runCatching {
            val a = JSONArray(prefs.getString("lists", "[]"))
            (0 until a.length()).map { a.getJSONObject(it) }.map { o ->
                val ids = o.getJSONArray("ids")
                fun int(key: String) = if (o.has(key)) o.getInt(key) else null
                ExerciseList(
                    o.getString("name"), (0 until ids.length()).map { ids.getString(it) },
                    int("minutes")?.coerceIn(MinMinutes, MaxMinutes), int("count")?.coerceIn(1, MaxCount),
                )
            }
        }.getOrDefault(emptyList())
        version.intValue++
    }

    /** Makes a list, or finds the one with that name in any case, and puts [id] in it. */
    fun create(name: String, id: String) {
        val clean = name.trim().replace(Regex("\\s+"), " ").take(30)
        if (clean.isEmpty()) return
        val existing = all.firstOrNull { it.name.equals(clean, ignoreCase = true) }
        if (existing == null) save(all + ExerciseList(clean, listOf(id)))
        else if (id !in existing.ids) save(all.map { if (it == existing) it.copy(ids = it.ids + id) else it })
    }

    fun toggle(name: String, id: String) =
        save(all.map { if (it.name != name) it else it.copy(ids = if (id in it.ids) it.ids - id else it.ids + id) })

    fun delete(name: String) = save(all.filter { it.name != name })

    /** The list's own time and number of exercises; null for both follows the planner again. */
    fun setPlan(name: String, minutes: Int?, count: Int?) = save(all.map { if (it.name == name) it.copy(minutes = minutes, count = count) else it })

    private fun save(lists: List<ExerciseList>) {
        all = lists
        val json = JSONArray(
            lists.map { l ->
                JSONObject().put("name", l.name).put("ids", JSONArray(l.ids)).apply {
                    l.minutes?.let { put("minutes", it) }
                    l.count?.let { put("count", it) }
                }
            },
        )
        prefs?.edit()?.putString("lists", json.toString())?.apply()
        version.intValue++
    }
}

/** On an exercise's page: tap a list to put the exercise in it or take it out. Stays put while you step through exercises. */
@Composable
fun ListRow(e: Exercise) {
    Lists.version.intValue
    var adding by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 4.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        Text("Lists", color = Quiet, fontSize = 13.sp)
        for (l in Lists.all) {
            val inList = e.id in l.ids
            Pill((if (inList) "✓ " else "") + l.name, inList, color = Good, label = (if (inList) "Remove from " else "Add to ") + l.name) {
                Lists.toggle(l.name, e.id)
            }
        }
        Pill(if (adding) "Cancel" else "+ New list", false) { adding = !adding }
    }
    if (adding) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            TextBox(name, "For example Push day", Modifier.weight(1f)) { name = it.take(30) }
            Pill("Add", name.isNotBlank(), color = Good) {
                if (name.isNotBlank()) { Lists.create(name, e.id); name = ""; adding = false }
            }
        }
    }
}

/** The exercises of a list that are still in the catalog, in the list's order. */
fun ExerciseList.members(catalog: Map<String, Exercise>) = ids.mapNotNull { catalog[it] }

/**
 * In the planner: start a workout from a list, either some of it at random or all of it, in the
 * list's own time and number when set, else the planner's [minutes] and [count]. Tap a list's name
 * to see what is in it and set its own time and number.
 */
@Composable
fun MyLists(all: List<Exercise>, prefs: SharedPreferences, minutes: Int, count: Int, rest: Int?, onBuild: (Session, Boolean) -> Unit) {
    Lists.version.intValue
    val catalog = remember(all) { all.associateBy { it.id } }
    var open by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<String?>(null) }
    Text("My lists", Modifier.padding(top = 8.dp), Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    if (Lists.all.isEmpty()) {
        Text("Make one on any exercise's page with + New list, then add exercises as you look through them.", color = Quiet, fontSize = 13.sp)
        return
    }
    for (l in Lists.all.sortedBy { it.name.lowercase() }) {
        val members = l.members(catalog)
        val m = l.minutes ?: minutes
        val c = l.count ?: count
        val whole = remember(members, m, rest) { planList(members, null, m * 60, rest) }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clip(Rounded).clickable { open = if (open == l.name) null else l.name }.padding(vertical = 6.dp)) {
                Text((if (open == l.name) "▾ " else "▸ ") + l.name, color = Ink, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${if (members.size == 1) "1 exercise" else "${members.size} exercises"} · ${members.map { it.area.title }.distinct().joinToString(" + ")}",
                    color = Quiet, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (members.size > c) Pill("Random $c", false, color = Good) {
                prefs.edit().putString("list", l.name).apply()
                onBuild(Session(l.name, planList(members, c, m * 60, rest)), true)
            }
            if (members.isNotEmpty()) Pill("All ${members.size} · ${steps(whole).sumOf { it.seconds } / 60} min", members.size <= c, color = Good) {
                prefs.edit().remove("list").apply()
                onBuild(Session(l.name, whole), false)
            }
        }
        if (open == l.name) {
            Column(Modifier.padding(start = 16.dp), Arrangement.spacedBy(4.dp)) {
                Stepper("Time", m, MinMinutes..MaxMinutes, "$m min") { Lists.setPlan(l.name, it, c) }
                if (members.size > 1) {
                    val most = members.size.coerceAtMost(MaxCount)
                    Stepper("Random", c.coerceAtMost(most), 1..most, "${c.coerceAtMost(most)}") { Lists.setPlan(l.name, m, it) }
                }
                FitNote(c.coerceAtMost(members.size), m, rest)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    val own = l.minutes != null || l.count != null
                    Text(if (own) "This list's own time and number" else "Following the planner", Modifier.weight(1f), Quiet, fontSize = 12.sp)
                    if (own) Pill("Use planner's", false) { Lists.setPlan(l.name, null, null) }
                }
            }
            for (e in members) Row(Modifier.fillMaxWidth().padding(start = 16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Text(e.name, Modifier.weight(1f), Ink, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Pill("✕", false, label = "Remove ${e.name} from ${l.name}") { Lists.toggle(l.name, e.id) }
            }
            val sure = confirm == l.name
            Pill(if (sure) "Tap again to delete ${l.name}" else "Delete list", sure, Modifier.padding(start = 16.dp), color = Accent) {
                if (sure) { Lists.delete(l.name); open = null; confirm = null } else confirm = l.name
            }
        }
    }
}
