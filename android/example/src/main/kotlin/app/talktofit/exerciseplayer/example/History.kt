package app.talktofit.exerciseplayer.example

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Finished workouts, newest first, grouped by day. */
@Composable
fun HistoryScreen(all: List<Exercise>, store: Store, onRepeat: (Session) -> Unit, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    var history by remember { mutableStateOf(store.history()) }
    val catalog = remember(all) { all.associateBy { it.id } }
    val day = remember { SimpleDateFormat("EEE d MMM yyyy", Locale.getDefault()) }
    val time = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val weekStart = remember {
        Calendar.getInstance().apply {
            set(Calendar.DAY_OF_WEEK, firstDayOfWeek); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0)
        }.timeInMillis
    }
    val week = history.filter { it.at >= weekStart }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp), Arrangement.spacedBy(10.dp)) {
        Text("History", Modifier.padding(top = 16.dp), Ink, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text(
            "This week: ${week.size} ${if (week.size == 1) "workout" else "workouts"}, ${week.sumOf { it.seconds } / 60} min.  All time: ${history.size}.",
            color = Quiet, fontSize = 14.sp,
        )
        if (history.isEmpty()) Text("Finished workouts show up here, with the date.", color = Quiet, fontSize = 14.sp)
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val byDay = history.groupBy { day.format(Date(it.at)) }
            for ((date, items) in byDay) {
                item(key = date) { Text(date, Modifier.padding(top = 12.dp), Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
                items(items, key = { it.id }) { d ->
                    Column(Modifier.fillMaxWidth().panelBox().padding(14.dp), Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(d.title, Modifier.weight(1f), Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                            Text(if (d.blocks.length() == 0) "logged" else "${time.format(Date(d.at))} · ${d.seconds / 60} min", color = Quiet, fontSize = 13.sp)
                        }
                        if (d.names.isNotEmpty()) Text(d.names.joinToString(", "), color = Quiet, fontSize = 13.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (d.blocks.length() > 0) Pill("Repeat", false) { d.session(catalog).takeIf { it.blocks.isNotEmpty() }?.let(onRepeat) }
                            Pill("Delete", false) { store.forget(d.id); history = store.history() }
                        }
                    }
                }
            }
        }
    }
}
