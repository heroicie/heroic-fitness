package app.talktofit.exerciseplayer.example

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.talktofit.exerciseplayer.Exercise

/** Sets, work and rest of one exercise of a workout, and moving or removing it. Reps follow the work time. */
@Composable
fun BlockEditor(b: Block, index: Int, size: Int, onChange: (Block) -> Unit, onMove: (Int) -> Unit, onRemove: () -> Unit) {
    fun work(w: Int) = b.copy(work = w, reps = repsFor(b.exercise, w))
    Column(Modifier.fillMaxWidth().panelBox().padding(12.dp), Arrangement.spacedBy(6.dp)) {
        Count("Sets", "${b.sets}", { onChange(b.copy(sets = (b.sets - 1).coerceAtLeast(1))) }) { onChange(b.copy(sets = (b.sets + 1).coerceAtMost(12))) }
        Count(if (b.hold) "Hold" else "Work", if (b.hold) "${b.work}s" else "${b.work}s · ${b.reps} reps",
            { onChange(work((b.work - 5).coerceAtLeast(5))) }) { onChange(work((b.work + 5).coerceAtMost(300))) }
        Count("Rest", "${b.rest}s", { onChange(b.copy(rest = (b.rest - 5).coerceAtLeast(0))) }) { onChange(b.copy(rest = (b.rest + 5).coerceAtMost(300))) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Pill("↑", false, label = "Move up") { if (index > 0) onMove(-1) }
            Pill("↓", false, label = "Move down") { if (index < size - 1) onMove(1) }
            Text("", Modifier.weight(1f))
            // A workout keeps at least one exercise.
            if (size > 1) Pill("Remove", false, color = Accent, onClick = onRemove)
        }
    }
}

@Composable
private fun Count(title: String, value: String, onLess: () -> Unit, onMore: () -> Unit) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Text(title, Modifier.width(60.dp), Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Pill("−", false, label = "Less: $title", onClick = onLess)
        Text(value, Modifier.weight(1f), Ink, fontSize = 15.sp, textAlign = TextAlign.Center)
        Pill("+", false, label = "More: $title", onClick = onMore)
    }
}

/** Find an exercise by name and add it to the end of the workout. */
@Composable
fun AddExercise(all: List<Exercise>, have: Set<String>, onAdd: (Exercise) -> Unit) {
    var search by remember { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), Arrangement.spacedBy(6.dp)) {
        Text("Add exercise", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        TextBox(search, "Search, for example lunge", Modifier.fillMaxWidth()) { search = it }
        val words = search.trim()
        if (words.length >= 2) {
            val found = all.filter { it.id !in have && it.name.contains(words, ignoreCase = true) }.take(12)
            if (found.isEmpty()) Text("No exercise matches.", color = Quiet, fontSize = 13.sp)
            for (e in found) Row(
                Modifier.fillMaxWidth().clip(Rounded).clickable { onAdd(e); search = "" }.padding(vertical = 8.dp, horizontal = 4.dp),
                Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(e.name, color = Ink, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${e.area.title} · ${e.kitLabel}", color = Quiet, fontSize = 12.sp, maxLines = 1)
                }
                Text("+", color = Good, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
