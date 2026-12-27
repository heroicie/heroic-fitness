package app.talktofit.exerciseplayer.example

import android.app.Activity
import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import app.talktofit.exerciseplayer.Exercise
import app.talktofit.exerciseplayer.ExerciseLibrary
import app.talktofit.exerciseplayer.ExercisePlayer
import app.talktofit.exerciseplayer.ExerciseSex
import app.talktofit.exerciseplayer.ExerciseTheme
import kotlinx.coroutines.delay

private val Night = Color(0xff0d1420)
private val NightPanel = Color(0xff18243a)
private val Soft = Color(0xffa9b6c8)
private val Go = Color(0xff3ddc84)
private val Hot = Color(0xffff5a4e)
private val Cool = Color(0xff73b0ff)

/** Shows the planned session and starts it. */
@Composable
fun WorkoutPreview(
    session: Session, sex: ExerciseSex, onSex: ((ExerciseSex) -> Unit)?, onStart: () -> Unit, onShuffle: (() -> Unit)?, onClose: () -> Unit,
    onSave: ((String) -> Unit)? = null, all: List<Exercise> = emptyList(), onEdit: ((List<Block>) -> Unit)? = null,
) {
    BackHandler(onBack = onClose)
    val blocks = session.blocks
    val minutes = steps(blocks).sumOf { it.seconds } / 60
    var naming by remember(session.id) { mutableStateOf(false) }
    var name by remember(session.id) { mutableStateOf(session.title) }
    var saved by remember(session.id) { mutableStateOf(false) }
    var editing by remember(session.id) { mutableStateOf(false) }
    var changed by remember(session.id) { mutableStateOf(false) }
    var open by remember(session.id) { mutableStateOf<Int?>(null) }
    fun change(new: List<Block>) { onEdit?.invoke(new); changed = true; saved = false }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp), Arrangement.spacedBy(12.dp)) {
        Text(session.title, Modifier.padding(top = 16.dp), Ink, fontSize = 28.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(
            "About $minutes min, ${blocks.size} exercises: ${blocks.map { it.area }.distinct().joinToString(" + ") { it.title }}",
            color = Quiet, fontSize = 14.sp,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("Start", true, color = Good, onClick = onStart)
            if (onShuffle != null) Pill("Shuffle", false, onClick = onShuffle)
            if (onSave != null) Pill(if (saved) "Saved" else if (changed) "Save changes" else "Save", saved, color = Good) { naming = true }
            if (onEdit != null) Pill(if (editing) "Done" else "Edit", editing, color = Calm) { editing = !editing; open = null }
        }
        if (onSex != null) Row(Modifier.panel()) {
            for (body in ExerciseSex.entries) Pill(if (body == ExerciseSex.MALE) "Male" else "Female", sex == body) { onSex(body) }
        }
        if (naming && onSave != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextBox(name, "Name, for example Monday legs", Modifier.weight(1f)) { name = it.take(40) }
                Pill("Save", true, color = Good) {
                    if (name.isNotBlank()) { onSave(name.trim()); saved = true; naming = false }
                }
            }
        }
        if (editing) {
            WorkoutRest(blocks) { change(it) }
            Text("Tap an exercise to change it. Save keeps the changes.", color = Quiet, fontSize = 13.sp)
        }
        LazyColumn(Modifier.weight(1f)) {
            itemsIndexed(blocks) { i, b ->
                Row(
                    Modifier.fillMaxWidth().then(if (editing) Modifier.clip(Rounded).clickable { open = if (open == i) null else i } else Modifier).padding(vertical = 8.dp),
                    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                ) {
                    Text(b.area.title, Modifier.width(92.dp), Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Column(Modifier.weight(1f)) {
                        Text(b.exercise.name, color = Ink, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(b.exercise.kitLabel, color = Quiet, fontSize = 12.sp, maxLines = 1)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(if (b.hold) "${b.sets} × ${b.work}s" else "${b.sets} × ${b.reps}", color = Quiet, fontSize = 14.sp)
                        Text("${b.rest}s rest${if (b.ownRest) " ✎" else ""}", color = Quiet, fontSize = 12.sp)
                    }
                }
                if (editing && open == i) BlockEditor(b, i, blocks.size, workoutRest(blocks), onChange = { change(blocks.toMutableList().apply { set(i, it) }) }, onMove = { by ->
                    change(blocks.toMutableList().apply { add(i + by, removeAt(i)) }); open = i + by
                }) { change(blocks.toMutableList().apply { removeAt(i) }); open = null }
            }
            if (editing && all.isNotEmpty()) item(key = "add") {
                AddExercise(all, blocks.map { it.exercise.id }.toSet()) { e ->
                    val like = blocks.lastOrNull { it.hold == e.isStretch } ?: blocks.lastOrNull()
                    val work = like?.work ?: 40
                    change(blocks + Block(e, e.area, like?.sets ?: 3, work, workoutRest(blocks), repsFor(e, work), e.isStretch))
                }
            }
        }
    }
}

@Composable
fun TextBox(text: String, hint: String, modifier: Modifier = Modifier, onChange: (String) -> Unit) {
    androidx.compose.foundation.text.BasicTextField(
        text, onChange, modifier, textStyle = Body, singleLine = true, cursorBrush = androidx.compose.ui.graphics.SolidColor(Accent),
        decorationBox = { field ->
            Box(Modifier.panel().padding(horizontal = 18.dp, vertical = 13.dp)) {
                if (text.isEmpty()) Text(hint, color = Quiet, fontSize = 16.sp)
                field()
            }
        },
    )
}

/** The timed session, laid out for a wide screen such as a TV or a cast phone. */
@Composable
fun WorkoutScreen(session: Session, library: ExerciseLibrary, sex: ExerciseSex, onDone: () -> Unit = {}, onExit: () -> Unit) {
    val blocks = session.blocks
    val all = remember(blocks) { steps(blocks) }
    val total = remember(all) { all.sumOf { it.seconds } }
    var at by remember { mutableIntStateOf(0) }
    var left by remember { mutableIntStateOf(all.first().seconds * 1000) }
    var paused by remember { mutableStateOf(false) }
    var reps by remember { mutableIntStateOf(0) }
    var last by remember { mutableIntStateOf(0) }
    var confirm by remember { mutableStateOf(false) }
    val finished = at >= all.size

    // Landscape, screen on and a short beep at each change, while this screen is open.
    val activity = androidx.activity.compose.LocalActivity.current!!
    val tone = remember { Beeper() }
    DisposableEffect(Unit) {
        val before = activity.requestedOrientation
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        activity.window.decorView.keepScreenOn = true
        onDispose {
            activity.requestedOrientation = before
            activity.window.decorView.keepScreenOn = false
            tone.release()
        }
    }

    LaunchedEffect(at, paused) {
        if (finished || paused) return@LaunchedEffect
        var beeped = (left + 999) / 1000
        while (left > 0) {
            delay(100)
            left = (left - 100).coerceAtLeast(0)
            val second = (left + 999) / 1000
            if (second != beeped) {
                beeped = second
                if (second in 1..3) tone.tick()
            }
        }
        tone.change()
        at++
        reps = 0
        last = 0
        if (at < all.size) left = all[at].seconds * 1000
    }

    fun skip() {
        if (at >= all.size) return
        at++
        reps = 0
        last = 0
        if (at < all.size) left = all[at].seconds * 1000
    }

    // The phone can pause, resume and skip, and sees the same numbers.
    LaunchedEffect(Unit) {
        Hub.commands.collect {
            when (it) {
                "pause" -> paused = true
                "resume" -> paused = false
                "skip" -> skip()
            }
        }
    }
    val seconds = (left + 999) / 1000
    LaunchedEffect(at, seconds, paused, reps) {
        Hub.status.value = if (finished) Status("done", plan = session.id, title = session.title) else all[at].let { step ->
            Status(
                if (paused) "paused" else "running", step.kind.name, step.show.exercise.name, step.show.area.title, step.set, step.show.sets,
                step.index, step.count, seconds, reps, if (step.show.hold) 0 else step.show.reps, all.drop(at + 1).sumOf { it.seconds } + seconds, paused,
                session.id, session.title,
            )
        }
    }
    LaunchedEffect(finished) { if (finished) onDone() }

    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    BackHandler { if (finished) onExit() else confirm = !confirm }

    Box(
        Modifier.fillMaxSize().background(Night).focusRequester(focus).focusTarget().onPreviewKeyEvent { e ->
            if (e.type != KeyEventType.KeyUp) return@onPreviewKeyEvent false
            when (e.key) {
                Key.DirectionCenter, Key.Enter, Key.MediaPlayPause, Key.Spacebar -> { if (finished) onExit() else paused = !paused; true }
                Key.DirectionRight, Key.MediaNext -> { skip(); true }
                else -> false
            }
        },
    ) {
        if (finished) {
            Column(Modifier.fillMaxSize().safeDrawingPadding(), Arrangement.Center, Alignment.CenterHorizontally) {
                Text("Done", color = Go, fontSize = 72.sp, fontWeight = FontWeight.Bold)
                Text("${total / 60} minutes, ${blocks.size} exercises", color = Soft, fontSize = 24.sp)
                Pill("Close", true, Modifier.padding(top = 32.dp), color = Cool, onClick = onExit)
            }
            return@Box
        }
        val step = all[at]
        val block = step.show
        val color = when (step.kind) { Kind.WORK -> Go; Kind.REST -> Cool; Kind.READY -> Hot }
        val remaining = all.drop(at + 1).sumOf { it.seconds } + (left + 999) / 1000

        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
            val wide = maxWidth > maxHeight
            val player = @Composable { modifier: Modifier ->
                ExercisePlayer(
                    block.exercise, library, modifier, sex = sex, playing = !paused,
                    theme = ExerciseTheme.DARK,
                    onFrame = { f ->
                        if (step.kind == Kind.WORK && f < last - block.exercise.frames / 2) reps++
                        last = f
                    },
                )
            }
            val info = @Composable { modifier: Modifier ->
                Column(modifier.padding(horizontal = 24.dp, vertical = 16.dp), Arrangement.spacedBy(8.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                    Text(
                        when (step.kind) { Kind.READY -> "GET READY"; Kind.WORK -> "WORK"; Kind.REST -> "REST, NEXT UP" },
                        color = color, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                    )
                    Text(
                        block.exercise.name, color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                        lineHeight = 34.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "${block.area.title}: ${block.exercise.muscles.take(3).joinToString { it.name }}  ·  ${block.exercise.kitLabel}", color = Soft, fontSize = 16.sp,
                        textAlign = TextAlign.Center,
                    )
                    Box(Modifier.weight(1f, fill = false).heightIn(max = 190.dp).aspectRatio(1f), Alignment.Center) {
                        CircularProgressIndicator(
                            progress = { 1f - left / (step.seconds * 1000f) }, Modifier.fillMaxSize(), color, strokeWidth = 12.dp,
                            trackColor = NightPanel, gapSize = 0.dp,
                        )
                        Text("${(left + 999) / 1000}", color = Color.White, fontSize = 80.sp, fontWeight = FontWeight.Bold)
                    }
                    if (block.hold) {
                        Text(if (step.kind == Kind.WORK) "Hold and breathe" else "Stretch for ${block.work}s", color = if (step.kind == Kind.WORK) Color.White else Soft, fontSize = 28.sp, fontWeight = FontWeight.SemiBold)
                    } else if (step.kind == Kind.WORK) {
                        Text("Rep ${minOf(reps + 1, block.reps)} of ${block.reps}", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.SemiBold)
                    } else {
                        Text("${block.reps} reps", color = Soft, fontSize = 26.sp)
                    }
                    Text("Set ${step.set} of ${block.sets}   ·   Exercise ${step.index + 1} of ${step.count}", color = Soft, fontSize = 18.sp)
                    LinearProgressIndicator(
                        progress = { 1f - remaining / total.toFloat() }, Modifier.fillMaxWidth().height(8.dp), Go, NightPanel, gapSize = 0.dp,
                        drawStopIndicator = {},
                    )
                    Text("${remaining / 60}:${"%02d".format(remaining % 60)} left", color = Soft, fontSize = 16.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Pill(if (paused) "Resume" else "Pause", false, Modifier.width(110.dp)) { paused = !paused }
                        Pill("Skip", false) { skip() }
                        Pill("Quit", false) { confirm = true }
                    }
                }
            }
            if (wide) {
                Row(Modifier.fillMaxSize()) {
                    player(Modifier.weight(1.4f).fillMaxHeight())
                    info(Modifier.weight(1f).fillMaxHeight())
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    player(Modifier.weight(1f).fillMaxWidth())
                    info(Modifier.fillMaxWidth())
                }
            }
        }
        if (confirm) {
            Box(Modifier.fillMaxSize().background(Color(0xcc000000)), Alignment.Center) {
                Column(Modifier.background(NightPanel, Rounded).padding(28.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
                    Text("End the workout?", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Pill("Keep going", true, color = Go) { confirm = false }
                        Pill("End", false, onClick = onExit)
                    }
                }
            }
        }
    }
}
