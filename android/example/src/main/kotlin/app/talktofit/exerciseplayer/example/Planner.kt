package app.talktofit.exerciseplayer.example

import android.content.SharedPreferences
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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

/** A new session from what the planner last saved: areas or mobility, and the equipment at hand. */
fun buildSession(all: List<Exercise>, favourites: Set<String>, prefs: SharedPreferences): Session? {
    // Random from one of the user's lists, when that was the last choice.
    prefs.getString("list", null)?.let { name ->
        val members = Lists[name]?.members(all.associateBy { it.id }).orEmpty()
        if (members.isNotEmpty()) return Session(name, planList(members, FocusExercises))
    }
    if (prefs.getBoolean("mobility", false)) return Session("Mobility", planMobility(all, favourites))
    val areas = loadAreas(prefs)
    if (areas.isEmpty()) return null
    val blocks = planFocus(all, favourites, areas.toSet(), Owned.load(prefs))
    return if (blocks.isEmpty()) null else Session(areas.joinToString(" + ") { it.title }, blocks)
}

/** Chooses today's workout. [onBuild] gets a new session (true) or a saved one (false). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Planner(all: List<Exercise>, favourites: Set<String>, prefs: SharedPreferences, store: Store, onBuild: (Session, Boolean) -> Unit) {
    var focus by remember { mutableStateOf(loadAreas(prefs)) }
    var mobility by remember { mutableStateOf(prefs.getBoolean("mobility", false)) }
    var owned by remember { mutableStateOf(Owned.load(prefs)) }
    var saved by remember { mutableStateOf(store.saved()) }
    val catalog = remember(all) { all.associateBy { it.id } }
    val strength = all.filter { !it.isStretch }
    val stretches = all.filter { it.isStretch }
    fun setMobility(on: Boolean) { mobility = on; prefs.edit().putBoolean("mobility", on).remove("list").apply() }

    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
        Text("Pick one or two areas, or a mobility session", color = Quiet, fontSize = 14.sp)
        FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
            for (a in Area.entries) {
                val inArea = strength.filter { it.area == a }
                AreaChip(a.title, inArea.count { it.id in favourites }, inArea.count { owned.allows(it) }, !mobility && a in focus, Good) {
                    setMobility(false)
                    focus = if (a in focus) focus - a else (focus + a).takeLast(MaxFocusAreas)
                    saveAreas(prefs, focus)
                }
            }
            AreaChip("Mobility", stretches.count { it.id in favourites }, stretches.size, mobility, Calm) { setMobility(!mobility) }
        }
        if (!mobility) {
            Text("Equipment I have", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            HaveEditor(owned, prefs) { owned = it }
            val fit = strength.count { it.area in focus && owned.allows(it) }
            Text("Bodyweight always counts. ${if (focus.isEmpty()) "" else "$fit exercises fit."}", color = Quiet, fontSize = 13.sp)
        } else {
            Text("$MobilityExercises stretches and mobility drills, held for time, your favourites first.", color = Quiet, fontSize = 13.sp)
        }
        val label = when {
            mobility -> "Build mobility workout"
            focus.isEmpty() -> "Pick an area"
            else -> "Build workout: ${focus.joinToString(" + ") { it.title }}"
        }
        Pill(label, mobility || focus.isNotEmpty(), color = Good) {
            prefs.edit().remove("list").apply()
            buildSession(all, favourites, prefs)?.let { onBuild(it, true) }
        }
        MyLists(all, prefs, onBuild)
        if (saved.isNotEmpty()) {
            Text("Saved workouts", Modifier.padding(top = 8.dp), Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            for (s in saved.sortedBy { it.name.lowercase() }) {
                val blocks = blocksFrom(s.blocks, catalog)
                Row(
                    Modifier.fillMaxWidth().clip(Rounded).clickable { if (blocks.isNotEmpty()) onBuild(Session(s.name, blocks), false) }.padding(vertical = 6.dp),
                    Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(s.name, color = Ink, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "${blocks.size} exercises · ${steps(blocks).sumOf { it.seconds } / 60} min · ${blocks.map { it.area.title }.distinct().joinToString(" + ")}",
                            color = Quiet, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Pill("✕", false, label = "Delete ${s.name}") { store.delete(s.name); saved = store.saved() }
                }
            }
        }
    }
}

/** Blocks of a saved or finished workout. */
fun Saved.session(catalog: Map<String, Exercise>) = Session(name, blocksFrom(blocks, catalog))
fun Done.session(catalog: Map<String, Exercise>) = Session(title, blocksFrom(blocks, catalog))
