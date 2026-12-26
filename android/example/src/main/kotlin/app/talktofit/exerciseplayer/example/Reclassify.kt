package app.talktofit.exerciseplayer.example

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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.talktofit.exerciseplayer.Exercise

/** One line under the title: the area and equipment, and whether the user changed them. */
@Composable
fun ClassLine(e: Exercise, editing: Boolean, onEdit: () -> Unit) {
    Overrides.version.intValue // recompose after an edit
    Row(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Text(e.area.title, color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        KitBadge(e)
        if (e.edited) Text("edited", color = Quiet, fontSize = 12.sp)
        Pill(if (editing) "Done" else "Reclassify", editing, color = Calm, onClick = onEdit)
    }
}

/**
 * Choose the area and equipment of an exercise. A choice that matches what the app worked out is
 * stored as "no change", so the exercise follows any later fix to the automatic rules.
 * New extra kit, such as Bike, can be added here and is then offered everywhere.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Reclassify(e: Exercise, all: List<Exercise>) {
    Overrides.version.intValue
    /** Which row has its "+ New" open: "area", "kit" or "extra". */
    var adding by remember(e.id) { mutableStateOf<String?>(null) }
    fun save(area: Area = e.area, kit: Kit = e.kit, extras: Set<String> = e.extras) = Overrides.set(
        e.id,
        Override(area.takeIf { it != e.autoArea }, kit.takeIf { it != e.autoKit }, extras.takeIf { it != e.autoExtras }),
    )
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp).panelBox().padding(14.dp), Arrangement.spacedBy(8.dp)) {
        Text("Area", color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Arrangement.spacedBy(6.dp)) {
            for (a in Area.entries) Pill(a.title + if (a == e.autoArea) " ·" else "", e.area == a, color = Accent) { save(area = a) }
            NewPill(adding == "area") { adding = if (adding == "area") null else "area" }
        }
        if (adding == "area") NewName("For example Cardio") { save(area = Area.add(it)); adding = null }
        Text("Main equipment", color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Arrangement.spacedBy(6.dp)) {
            for (k in Kit.entries) Pill(k.short + if (k == e.autoKit) " ·" else "", e.kit == k, color = Calm) { save(kit = k) }
            NewPill(adding == "kit") { adding = if (adding == "kit") null else "kit" }
        }
        if (adding == "kit") NewName("For example Rowing machine") { save(kit = Kit.add(it)); adding = null }
        Text("Also needs", color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Arrangement.spacedBy(6.dp)) {
            for (x in Extras.all) {
                val on = x in e.extras
                Pill(x + if (x in e.autoExtras) " ·" else "", on, color = Ink) { save(extras = if (on) e.extras - x else e.extras + x) }
            }
            NewPill(adding == "extra") { adding = if (adding == "extra") null else "extra" }
        }
        if (adding == "extra") NewName("For example Box") { save(extras = e.extras + Extras.add(it)); adding = null }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("· marks what the app worked out.", Modifier.weight(1f), Quiet, fontSize = 12.sp)
            if (e.edited) Pill("Reset", false) { Overrides.set(e.id, Override()) }
        }
    }
}

@Composable
private fun NewPill(open: Boolean, onClick: () -> Unit) = Pill(if (open) "Cancel" else "+ New", false, onClick = onClick)

/** A name for a new area or kit. Your own ones can be moved or removed in My kit. */
@Composable
private fun NewName(hint: String, onAdd: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        TextBox(name, hint, Modifier.weight(1f)) { name = it.take(24) }
        Pill("Add", name.isNotBlank(), color = Good) { if (name.isNotBlank()) onAdd(name) }
    }
}
