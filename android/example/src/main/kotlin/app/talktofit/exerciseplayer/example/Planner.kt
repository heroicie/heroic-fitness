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
import kotlin.math.roundToInt
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Slider
import androidx.compose.foundation.layout.width

/** The planner's workout length in minutes, kept under "minutes". */
fun planMinutes(prefs: SharedPreferences) = prefs.getInt("minutes", SessionSeconds / 60).coerceIn(MinMinutes, MaxMinutes)

/** A fixed rest between sets in seconds, kept under "rest", or null to work it out. */
fun planRest(prefs: SharedPreferences): Int? = prefs.getInt("rest", 0).takeIf { it >= MinRest }?.coerceAtMost(MaxRest)

/** How many exercises: one number for area workouts and lists, another for mobility. */
fun planCount(prefs: SharedPreferences, mobility: Boolean) =
    (if (mobility) prefs.getInt("mobilityCount", MobilityExercises) else prefs.getInt("count", FocusExercises)).coerceIn(1, MaxCount)

/** A new session from what the planner last saved: areas or mobility, and the equipment at hand. */
fun buildSession(all: List<Exercise>, favourites: Set<String>, prefs: SharedPreferences): Session? {
    // Random from one of the user's lists, when that was the last choice.
    prefs.getString("list", null)?.let { name ->
        val list = Lists[name]
        val members = list?.members(all.associateBy { it.id }).orEmpty()
        if (list != null && members.isNotEmpty()) {
            return Session(name, planList(members, list.count ?: planCount(prefs, false), (list.minutes ?: planMinutes(prefs)) * 60, planRest(prefs)))
        }
    }
    val total = planMinutes(prefs) * 60
    if (prefs.getBoolean("mobility", false)) return Session("Mobility", planMobility(all, favourites, planCount(prefs, true), total, planRest(prefs)))
    val areas = loadAreas(prefs)
    if (areas.isEmpty()) return null
    val blocks = planFocus(all, favourites, areas.toSet(), Owned.load(prefs), planCount(prefs, false), total, planRest(prefs))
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
    var minutes by remember { mutableIntStateOf(planMinutes(prefs)) }
    var count by remember { mutableIntStateOf(planCount(prefs, false)) }
    var mobilityCount by remember { mutableIntStateOf(planCount(prefs, true)) }
    var rest by remember { mutableStateOf(planRest(prefs)) }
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
        Stepper("Time", minutes, MinMinutes..MaxMinutes, "$minutes min") { minutes = it; prefs.edit().putInt("minutes", it).apply() }
        val n = if (mobility) mobilityCount else count
        Stepper("Exercises", n, 1..MaxCount, "$n") {
            if (mobility) mobilityCount = it else count = it
            prefs.edit().putInt(if (mobility) "mobilityCount" else "count", it).apply()
        }
        // The first step is Auto; the rest are 5 to 90 seconds.
        val restStep = (rest ?: 0) / 5
        Stepper("Rest", restStep, 0..MaxRest / 5, rest?.let { "${it}s" } ?: "Auto") {
            rest = (it * 5).takeIf { s -> s >= MinRest }
            prefs.edit().putInt("rest", rest ?: 0).apply()
        }
        FitNote(n, minutes, rest)
        if (!mobility) {
            Text("Equipment I have", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            HaveEditor(owned, prefs) { owned = it }
            val fit = strength.count { it.area in focus && owned.allows(it) }
            Text("Bodyweight always counts. ${if (focus.isEmpty()) "" else "$fit exercises fit."}", color = Quiet, fontSize = 13.sp)
        } else {
            Text("$mobilityCount stretches and mobility drills, held for time, your favourites first.", color = Quiet, fontSize = 13.sp)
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
        MyLists(all, prefs, minutes, count, rest, onBuild)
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

/** Says when [n] exercises cannot keep to [minutes]: few cannot fill a long time without long waits, many need more than a short one. */
@Composable
fun FitNote(n: Int, minutes: Int, rest: Int? = null) {
    val real = (estimateSeconds(n, minutes * 60, rest) + 30) / 60
    val things = if (n == 1) "1 exercise" else "$n exercises"
    when {
        real < minutes - 1 -> Text("$things ${if (n == 1) "fills" else "fill"} about $real min. Add exercises to use the whole $minutes.", color = Accent, fontSize = 13.sp)
        real > minutes + 1 -> Text("$things ${if (n == 1) "needs" else "need"} about $real min. Fewer exercises keep to $minutes.", color = Accent, fontSize = 13.sp)
    }
}

/** A number to choose with a slider, or a step at a time with − and +. */
@Composable
fun Stepper(title: String, value: Int, range: IntRange, text: String, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Text(title, Modifier.width(84.dp), Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Pill("−", false, label = "Less: $title") { onChange((value - 1).coerceIn(range)) }
        Slider(
            value.toFloat(), { onChange(it.roundToInt().coerceIn(range)) }, Modifier.weight(1f),
            valueRange = range.first.toFloat()..range.last.toFloat(), steps = range.last - range.first - 1,
            colors = SliderDefaults.colors(
                thumbColor = Good, activeTrackColor = Good, inactiveTrackColor = Line,
                activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent,
            ),
        )
        Pill("+", false, label = "More: $title") { onChange((value + 1).coerceIn(range)) }
        Text(text, Modifier.width(60.dp), Ink, fontSize = 15.sp, textAlign = TextAlign.End)
    }
}
