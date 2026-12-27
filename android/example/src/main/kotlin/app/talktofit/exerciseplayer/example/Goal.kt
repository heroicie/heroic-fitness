package app.talktofit.exerciseplayer.example

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

/**
 * A weekly commitment: [perWeek] workouts, planned on [days], with a check at [minuteOfDay]
 * that reminds when a planned day has no workout yet or the week is behind.
 */
data class Goal(val perWeek: Int, val days: Set<DayOfWeek>, val minuteOfDay: Int, val remind: Boolean) {
    fun save(prefs: SharedPreferences) = prefs.edit()
        .putInt("goalPerWeek", perWeek).putStringSet("goalDays", days.map { it.name }.toSet())
        .putInt("goalTime", minuteOfDay).putBoolean("goalRemind", remind).apply()

    companion object {
        val Default = Goal(3, setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY), 18 * 60, true)

        /** Null until the user sets a goal. */
        fun load(prefs: SharedPreferences): Goal? {
            if (!prefs.contains("goalPerWeek")) return null
            return Goal(
                prefs.getInt("goalPerWeek", 3).coerceIn(1, 7),
                prefs.getStringSet("goalDays", null)?.mapNotNull { n -> DayOfWeek.entries.firstOrNull { it.name == n } }?.toSet() ?: Default.days,
                prefs.getInt("goalTime", Default.minuteOfDay).coerceIn(0, 24 * 60 - 1),
                prefs.getBoolean("goalRemind", true),
            )
        }
    }
}

private val zone get() = ZoneId.systemDefault()

/** The days with at least one finished or logged workout. */
fun workoutDays(store: Store): Set<LocalDate> = store.history().map { Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate() }.toSet()

/** Weeks run Monday to Sunday. */
fun LocalDate.weekStart(): LocalDate = minusDays(dayOfWeek.value - 1L)

fun DayOfWeek.short(): String = getDisplayName(TextStyle.SHORT, Locale.getDefault())

/** How many days of the week starting [start] had a workout, up to and including [until]. */
fun doneIn(start: LocalDate, days: Set<LocalDate>, until: LocalDate = start.plusDays(6)) =
    (0..6).map { start.plusDays(it.toLong()) }.count { it <= until && it in days }

/** Weeks in a row, before this one, that met the goal. */
fun streak(goal: Goal, days: Set<LocalDate>, today: LocalDate): Int {
    var week = today.weekStart().minusWeeks(1)
    var n = 0
    while (doneIn(week, days) >= goal.perWeek) { n++; week = week.minusWeeks(1) }
    return n
}

/** What the daily check says on [today], or null when there is nothing to remind about. */
fun reminderText(goal: Goal, days: Set<LocalDate>, today: LocalDate): String? {
    val start = today.weekStart()
    val done = doneIn(start, days, today)
    if (done >= goal.perWeek || today in days) return null
    val left = 7 - today.dayOfWeek.value + 1
    val need = goal.perWeek - done
    val progress = "$done of ${goal.perWeek} done this week"
    // Planned days before today without a workout, as long as the week is short of what was planned by now.
    val plannedSoFar = goal.days.filter { it < today.dayOfWeek }.sorted()
    val missed = plannedSoFar.filter { start.plusDays(it.value - 1L) !in days }
    val behind = done < plannedSoFar.size.coerceAtMost(goal.perWeek)
    return when {
        need > left -> "$progress. The goal is out of reach this week, but a workout today still counts."
        need == left -> "$progress, and ${if (left == 1) "today is the last day" else "$left days left"}. A workout every day from now meets the goal."
        today.dayOfWeek in goal.days -> "Workout day. $progress."
        behind && missed.isNotEmpty() -> "You missed ${missed.joinToString(" and ") { it.getDisplayName(TextStyle.FULL, Locale.getDefault()) }}. $progress. Catch up today?"
        else -> null
    }
}

/** The daily check, on the phone only: an alarm at the goal's time that posts a reminder when one is due. */
object Reminders {
    private const val Channel = "goal"
    private const val Id = 1

    /** Sets the next check, or clears it when there is no goal or reminders are off. */
    fun schedule(context: Context) {
        val prefs = context.getSharedPreferences("favourites", 0)
        val alarms = context.getSystemService(AlarmManager::class.java)
        val pending = PendingIntent.getBroadcast(
            context, 0, Intent(context, ReminderReceiver::class.java).setAction(ReminderReceiver.Check),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val goal = Goal.load(prefs)
        if (goal == null || !goal.remind) { alarms.cancel(pending); return }
        val now = LocalDateTime.now()
        var next = now.toLocalDate().atStartOfDay().plusMinutes(goal.minuteOfDay.toLong())
        if (!next.isAfter(now)) next = next.plusDays(1)
        // Inexact, so no special permission; it may come a few minutes late.
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.atZone(zone).toInstant().toEpochMilli(), pending)
    }

    /** Posts today's reminder if one is due. */
    fun check(context: Context) {
        val prefs = context.getSharedPreferences("favourites", 0)
        val goal = Goal.load(prefs)?.takeIf { it.remind }
        val text = goal?.let { reminderText(it, workoutDays(Store(prefs)), LocalDate.now()) }
        // Nothing due, for example after a workout: an old reminder goes too.
        if (text == null) clear(context) else notify(context, text)
    }

    fun clear(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(Id)

    /** After a workout: takes the reminder away if it no longer applies. Never posts one. */
    fun settle(context: Context) {
        val prefs = context.getSharedPreferences("favourites", 0)
        val goal = Goal.load(prefs)
        if (goal == null || reminderText(goal, workoutDays(Store(prefs)), LocalDate.now()) == null) clear(context)
    }

    fun notify(context: Context, text: String) {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(Channel, "Workout reminders", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, ExampleActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val note = Notification.Builder(context, Channel)
            .setSmallIcon(R.drawable.ic_notify).setContentTitle("Heroic Fitness").setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text)).setContentIntent(open).setAutoCancel(true).build()
        manager.notify(Id, note)
    }
}

/** The alarm, and the restart after a reboot or an update, which clear alarms. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Check) Reminders.check(context)
        Reminders.schedule(context)
    }

    companion object {
        const val Check = "app.talktofit.exerciseplayer.example.GOAL_CHECK"
    }
}

/** One day of a week: a tick when there was a workout, a ring when one is planned, and today in bold. */
@Composable
private fun DayCell(day: LocalDate, today: LocalDate, done: Boolean, planned: Boolean, size: Int = 34) {
    val past = day < today
    val ring = when {
        done -> Good
        planned && past -> Accent
        planned -> Ink
        else -> Line
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(day.dayOfWeek.short().take(1), color = if (day == today) Ink else Quiet, fontSize = 12.sp, fontWeight = if (day == today) FontWeight.Bold else FontWeight.Normal)
        Box(
            Modifier.size(size.dp).clip(CircleShape).background(if (done) Good else Color.Transparent)
                .border(if (planned || done) 2.dp else 1.dp, ring, CircleShape),
            Alignment.Center,
        ) {
            if (done) Text("✓", color = Color.White, fontSize = (size / 2).sp, fontWeight = FontWeight.Bold)
        }
    }
}

/** A line for the home screen: this week against the goal. Tap it for the goal screen. */
@Composable
fun GoalStrip(prefs: SharedPreferences, store: Store, version: Int, onOpen: () -> Unit) {
    val goal = remember(version) { Goal.load(prefs) }
    val days = remember(version) { workoutDays(store) }
    val today = LocalDate.now()
    Row(
        Modifier.fillMaxWidth().clip(Rounded).clickable(onClick = onOpen).panelBox().padding(horizontal = 12.dp, vertical = 8.dp),
        Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
    ) {
        if (goal == null) {
            Text("Set a weekly goal and get reminders", Modifier.weight(1f), Ink, fontSize = 14.sp)
            Text("›", color = Quiet, fontSize = 18.sp)
            return@Row
        }
        val start = today.weekStart()
        for (i in 0..6) {
            val d = start.plusDays(i.toLong())
            DayCell(d, today, d in days, d.dayOfWeek in goal.days, 22)
        }
        val done = doneIn(start, days)
        Text(
            "$done of ${goal.perWeek}", Modifier.weight(1f).padding(start = 6.dp), if (done >= goal.perWeek) Good else Ink,
            fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
        )
        Text("›", color = Quiet, fontSize = 18.sp)
    }
}

/** The weekly goal: how many, which days, reminders, this week and the weeks before. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GoalScreen(prefs: SharedPreferences, store: Store, onChange: () -> Unit, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val context = LocalContext.current
    var goal by remember { mutableStateOf(Goal.load(prefs) ?: Goal.Default.also { it.save(prefs) }) }
    var days by remember { mutableStateOf(workoutDays(store)) }
    var asked by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { asked = true }
    fun allowed() = Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    fun set(g: Goal) {
        goal = g
        g.save(prefs)
        Reminders.schedule(context)
        if (g.remind && !allowed() && Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        onChange()
    }
    // A first visit sets the default goal, so the reminders start and need the permission.
    androidx.compose.runtime.LaunchedEffect(Unit) { set(goal) }
    val today = LocalDate.now()
    val start = today.weekStart()

    Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp), Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Weekly goal", Modifier.weight(1f), Ink, fontSize = 28.sp, fontWeight = FontWeight.Bold)
            Pill("Close", false, onClick = onClose)
        }

        val done = doneIn(start, days)
        Column(Modifier.fillMaxWidth().panelBox().padding(14.dp), Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("This week", Modifier.weight(1f), Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Text("$done of ${goal.perWeek}", color = if (done >= goal.perWeek) Good else Ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                for (i in 0..6) start.plusDays(i.toLong()).let { DayCell(it, today, it in days, it.dayOfWeek in goal.days) }
            }
            val next = (0..6).map { today.plusDays(it.toLong()) }.firstOrNull { it.weekStart() == start && it.dayOfWeek in goal.days && it !in days }
            Text(
                when {
                    done >= goal.perWeek -> "Goal met. Well done."
                    else -> reminderText(goal, days, today) ?: next?.let { "Next planned: ${if (it == today) "today" else it.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())}." } ?: "On track."
                },
                color = Quiet, fontSize = 13.sp,
            )
            val s = streak(goal, days, today)
            if (s > 0) Text("On target $s ${if (s == 1) "week" else "weeks"} in a row.", color = Good, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }

        Stepper("A week", goal.perWeek, 1..7, "${goal.perWeek}×") { set(goal.copy(perWeek = it)) }
        Text("Planned days", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Arrangement.spacedBy(6.dp)) {
            for (d in DayOfWeek.entries) {
                val on = d in goal.days
                Pill(d.short(), on, color = Good) { set(goal.copy(days = if (on) goal.days - d else goal.days + d)) }
            }
        }
        if (goal.days.size < goal.perWeek) Text("Plan ${goal.perWeek - goal.days.size} more, or fit the rest in any day.", color = Quiet, fontSize = 13.sp)

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Reminders", Modifier.weight(1f), Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Pill(if (goal.remind) "On" else "Off", goal.remind, color = Good) { set(goal.copy(remind = !goal.remind)) }
        }
        if (goal.remind) {
            // Quarter hours from 05:00 to 22:45.
            val q = (goal.minuteOfDay / 15).coerceIn(20, 91)
            Stepper("At", q, 20..91, "%02d:%02d".format(q / 4, q % 4 * 15)) { set(goal.copy(minuteOfDay = it * 15)) }
            Text(
                "At this time on a planned day without a workout yet, and on other days when you are behind. Nothing once the week's goal is met.",
                color = Quiet, fontSize = 13.sp,
            )
            if (!allowed()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (asked) "Notifications are off for this app. Turn them on in Android settings." else "Reminders need notifications.", Modifier.weight(1f), Accent, fontSize = 13.sp)
                if (Build.VERSION.SDK_INT >= 33 && !asked) Pill("Allow", true, color = Good) { permission.launch(Manifest.permission.POST_NOTIFICATIONS) }
            }
        }

        Text("Log a workout", Modifier.padding(top = 8.dp), Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Text("For a run, a class, or a TV workout the phone did not see finish.", color = Quiet, fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((label, day) in listOf("Today" to today, "Yesterday" to today.minusDays(1))) {
                val has = day in days
                Pill(if (has) "$label ✓" else label, has, color = Good) {
                    if (!has) {
                        store.log("Logged workout", day.atTime(12, 0).atZone(zone).toInstant().toEpochMilli())
                        days = workoutDays(store)
                        Reminders.settle(context)
                        onChange()
                    }
                }
            }
        }

        Text("Recent weeks", Modifier.padding(top = 8.dp), Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        for (w in 1..8) {
            val ws = start.minusWeeks(w.toLong())
            val n = doneIn(ws, days)
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Text("${ws.dayOfMonth} ${ws.month.getDisplayName(TextStyle.SHORT, Locale.getDefault())}", Modifier.width(72.dp), Quiet, fontSize = 13.sp)
                Row(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
                    for (i in 0 until maxOf(goal.perWeek, n)) {
                        Box(Modifier.size(14.dp).clip(CircleShape).background(if (i < n) Good else Line))
                    }
                }
                Text("$n of ${goal.perWeek}", color = if (n >= goal.perWeek) Good else Quiet, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
