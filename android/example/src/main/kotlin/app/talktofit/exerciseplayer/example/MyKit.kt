package app.talktofit.exerciseplayer.example

import android.content.SharedPreferences
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.talktofit.exerciseplayer.Exercise
import app.talktofit.exerciseplayer.ExerciseHat
import app.talktofit.exerciseplayer.ExerciseSex

/**
 * Turns one of your own extras, such as Bike, into main equipment: every exercise that needed it
 * now has it as its main equipment, and whether you have it carries over.
 */
fun extraToMain(x: String, all: List<Exercise>, prefs: SharedPreferences) {
    val kit = Kit.add(x)
    val byId = all.associateBy { it.id }
    Overrides.update(
        Overrides.all.mapNotNull { (id, o) ->
            val extras = o.extras ?: return@mapNotNull null
            if (x !in extras) return@mapNotNull null
            val e = byId[id]
            val rest = extras - x
            id to o.copy(kit = kit.takeIf { e == null || it != e.autoKit }, extras = rest.takeIf { e == null || it != e.autoExtras })
        }.toMap(),
    )
    val owned = Owned.load(prefs)
    owned.copy(missingKits = if (owned.has(x)) owned.missingKits - kit.name else owned.missingKits + kit.name, missing = owned.missing - x).save(prefs)
    Extras.remove(x)
}

/** The other way: your own main equipment becomes something an exercise also needs, on top of what the app worked out. */
fun mainToExtra(kit: Kit, all: List<Exercise>, prefs: SharedPreferences) {
    val x = Extras.add(kit.name)
    val byId = all.associateBy { it.id }
    Overrides.update(
        Overrides.all.filterValues { it.kit == kit }.mapValues { (id, o) ->
            val e = byId[id]
            val extras = (e?.extras ?: o.extras.orEmpty()) + x
            o.copy(kit = null, extras = extras.takeIf { e == null || it != e.autoExtras })
        },
    )
    val owned = Owned.load(prefs)
    owned.copy(missingKits = owned.missingKits - kit.name, missing = if (owned.hasKit(kit)) owned.missing - x else owned.missing + x).save(prefs)
    Kit.remove(kit)
}

/** Tick the equipment you have. Shared by My kit and the workout planner. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HaveEditor(owned: Owned, prefs: SharedPreferences, onChange: (Owned) -> Unit) {
    Overrides.version.intValue
    fun set(o: Owned) { o.save(prefs); onChange(o) }
    Text("Main equipment", color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
        for (k in Kit.entries) if (k != Kit.BODYWEIGHT && k != Kit.STRETCH) Pill(k.short, owned.hasKit(k), color = Ink) { set(owned.toggleKit(k)) }
    }
    Text("Also needs", color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
        for (x in Extras.all) Pill(x, owned.has(x), color = Ink) { set(owned.toggle(x)) }
    }
}

/** What you have, what that lets you do, and the areas and equipment you added yourself. */
@Composable
fun MyKitScreen(all: List<Exercise>, prefs: SharedPreferences, onShowCanDo: () -> Unit, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val edits by Overrides.version
    var owned by remember { mutableStateOf(Owned.load(prefs)) }
    var name by remember { mutableStateOf("") }
    val canDo = remember(all, edits, owned) { all.count { owned.allows(it) } }

    Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp), Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("My kit", Modifier.weight(1f), Ink, fontSize = 28.sp, fontWeight = FontWeight.Bold)
            Pill("Close", false, onClick = onClose)
        }
        Text("Body", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (body in ExerciseSex.entries) Pill(if (body == ExerciseSex.MALE) "Male" else "Female", Wear.sex.value == body, color = Ink) { Wear.setSex(body) }
        }
        Text("Hat", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (h in listOf(null) + ExerciseHat.entries) Pill(h.title, Wear.hat.value == h, color = Ink) { Wear.setHat(h) }
        }
        Text("Every exercise and workout uses these, on the TV too.", color = Quiet, fontSize = 13.sp)
        Text("Equipment", Modifier.padding(top = 12.dp), Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Text("Tick what you have. Bodyweight and stretches always count.", color = Quiet, fontSize = 14.sp)
        HaveEditor(owned, prefs) { owned = it }
        Row(Modifier.padding(top = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Text("You can do $canDo of ${all.size} exercises", Modifier.weight(1f), Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Pill("Show them", true, color = Good, onClick = onShowCanDo)
        }

        Text("Add equipment", Modifier.padding(top = 12.dp), Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        TextBox(name, "For example Kettlebell", Modifier.fillMaxWidth()) { name = it.take(24) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("Add as main equipment", name.isNotBlank(), color = Calm) { if (name.isNotBlank()) { Kit.add(name); name = "" } }
            Pill("Add as also needs", name.isNotBlank(), color = Calm) { if (name.isNotBlank()) { Extras.add(name); name = "" } }
        }

        val kits = Kit.entries.filter { it.custom }
        val extras = Extras.custom
        val areas = Area.entries.filter { it.custom }
        if (kits.isNotEmpty() || extras.isNotEmpty() || areas.isNotEmpty()) {
            Text("Your additions", Modifier.padding(top = 12.dp), Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text("Move one between main equipment and also needs, and its exercises move with it.", color = Quiet, fontSize = 13.sp)
            for (k in kits) {
                val n = all.count { it.kit == k }.also { edits }
                Addition(k.title, "Main equipment · $n", n == 0, { Kit.remove(k) }) {
                    Pill("→ Also needs", false, color = Calm) { mainToExtra(k, all, prefs); owned = Owned.load(prefs) }
                }
            }
            for (x in extras) {
                val n = all.count { x in it.extras }.also { edits }
                Addition(x, "Also needs · $n", n == 0, { Extras.remove(x) }) {
                    Pill("→ Main", false, color = Calm) { extraToMain(x, all, prefs); owned = Owned.load(prefs) }
                }
            }
            for (a in areas) {
                val n = all.count { it.area == a }.also { edits }
                Addition(a.title, "Area · $n", n == 0, { Area.remove(a) }) {}
            }
        }
    }
}

/** One of your own areas or kit, with how many exercises use it. Only an unused one can be removed. */
@Composable
private fun Addition(title: String, detail: String, removable: Boolean, onRemove: () -> Unit, actions: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Ink, fontSize = 16.sp)
            Text(detail, color = Quiet, fontSize = 12.sp)
        }
        actions()
        if (removable) Pill("✕", false, label = "Remove $title", onClick = onRemove)
    }
}
