package app.talktofit.exerciseplayer.example

import android.app.UiModeManager
import android.content.res.Configuration
import android.graphics.Color.TRANSPARENT
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.talktofit.exerciseplayer.Exercise
import app.talktofit.exerciseplayer.ExerciseLibrary
import app.talktofit.exerciseplayer.ExerciseSex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class ExampleActivity : ComponentActivity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val bars = SystemBarStyle.light(TRANSPARENT, TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        val library = ExerciseLibrary(assets)
        val tv = (getSystemService(UI_MODE_SERVICE) as UiModeManager).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
        setContent { if (tv) TvHost(library) else Example(library) }
    }
}

private enum class Screen { LIST, PLAN, PREVIEW, RUN, REMOTE, HISTORY, KIT, GOAL }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Example(library: ExerciseLibrary) {
    val context = LocalContext.current
    val exercises by produceState(emptyList<Exercise>()) {
        value = withContext(Dispatchers.IO) { Gear.load(context.assets); library.exercises() }
    }
    val prefs = remember { context.getSharedPreferences("favourites", 0).also { Kit.added.load(it); Area.added.load(it); Extras.load(it); Overrides.load(it); Lists.load(it) } }
    val store = remember { Store(prefs) }
    // Edits that the app now ships as its own values stop being edits.
    LaunchedEffect(exercises) { if (exercises.isNotEmpty()) Overrides.tidy(exercises) }
    // Keeps the weekly goal's daily check set, and redraws the week when coming back to the list.
    LaunchedEffect(Unit) { Reminders.schedule(context) }
    var goalTick by remember { mutableIntStateOf(0) }
    val edits by Overrides.version
    val favourites = remember { mutableStateListOf<String>().apply { addAll(prefs.getStringSet("ids", emptySet()).orEmpty()) } }
    fun toggle(id: String) {
        if (id in favourites) favourites.remove(id) else favourites.add(id)
        prefs.edit().putStringSet("ids", favourites.toSet()).apply()
    }
    var screen by remember { mutableStateOf(Screen.LIST) }
    var open by remember { mutableStateOf<Exercise?>(null) }
    var session by remember { mutableStateOf<Session?>(null) }
    /** Whether Shuffle can make a new one: not for a saved or repeated workout. */
    var fresh by remember { mutableStateOf(true) }
    var sex by remember { mutableStateOf(ExerciseSex.valueOf(prefs.getString("sex", "MALE") ?: "MALE")) }
    var search by remember { mutableStateOf("") }
    val list = rememberLazyListState()
    var area by remember { mutableStateOf<Area?>(null) }
    var kit by remember { mutableStateOf<Kit?>(null) }
    var extra by remember { mutableStateOf<String?>(null) }
    var onlyFavourites by remember { mutableStateOf(false) }
    var onlyEdited by remember { mutableStateOf(false) }
    var onlyCanDo by remember { mutableStateOf(false) }
    var showKit by remember { mutableStateOf(false) }
    val owned = remember(edits) { Owned.load(prefs) }
    val areaOf = remember(exercises, edits) { exercises.associate { it.id to it.area } }
    val totals = remember(exercises, edits) { exercises.groupingBy { areaOf.getValue(it.id) }.eachCount() }
    val kitTotals = remember(exercises, edits) { exercises.groupingBy { it.kit }.eachCount() }
    val favouriteCounts = favourites.mapNotNull { areaOf[it] }.groupingBy { it }.eachCount()
    val favouriteTotal = favouriteCounts.values.sum()
    val shown = exercises.filter {
        it.name.contains(search.trim(), ignoreCase = true) && (area == null || areaOf[it.id] == area) &&
            (kit == null || it.kit == kit) && (extra == null || extra in it.extras) && (!onlyFavourites || it.id in favourites) && (!onlyEdited || it.edited) &&
            (!onlyCanDo || owned.allows(it))
    }.sortedByDescending { it.id in favourites }
    fun show(s: Session, canShuffle: Boolean) { session = s; fresh = canShuffle; screen = Screen.PREVIEW }

    Box(Modifier.fillMaxSize().background(Page)) {
        val current = session
        when {
            screen == Screen.REMOTE -> RemoteScreen(exercises, favourites.toSet(), sex, store) { screen = Screen.LIST }
            screen == Screen.KIT -> MyKitScreen(exercises, prefs, onShowCanDo = { onlyCanDo = true; screen = Screen.LIST }) { screen = Screen.LIST }
            screen == Screen.GOAL -> GoalScreen(prefs, store, onChange = { goalTick++ }) { goalTick++; screen = Screen.LIST }
            screen == Screen.HISTORY -> HistoryScreen(exercises, store, onRepeat = { show(it.copy(id = java.util.UUID.randomUUID().toString()), false) }) { screen = Screen.LIST }
            screen == Screen.RUN && current != null -> WorkoutScreen(current, library, sex, onDone = { store.finish(current) }) {
                screen = Screen.LIST; session = null
            }
            screen == Screen.PREVIEW && current != null -> WorkoutPreview(
                current, sex, { sex = it; prefs.edit().putString("sex", it.name).apply() },
                onStart = { screen = Screen.RUN },
                onShuffle = if (fresh) ({ buildSession(exercises, favourites.toSet(), prefs)?.let { session = it } }) else null,
                onClose = { session = null; screen = Screen.PLAN },
                onSave = { name -> store.save(name, current.blocks); session = current.copy(title = name) },
                all = exercises, onEdit = { session = current.copy(blocks = it) },
            )
            screen == Screen.PLAN -> {
                BackHandler { screen = Screen.LIST }
                Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp), Arrangement.spacedBy(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Today's workout", Modifier.weight(1f), Ink, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                        Pill("Close", false) { screen = Screen.LIST }
                    }
                    Planner(exercises, favourites.toSet(), prefs, store) { s, new -> show(s, new) }
                }
            }
            open != null -> {
                val exercise = open!!
                BackHandler { open = null }
                fun step(by: Int) {
                    val from = shown.ifEmpty { exercises }
                    open = from[(from.indexOf(exercise) + by).mod(from.size)]
                }
                ExerciseScreen(exercise, exercises, library, exercise.id in favourites, { toggle(exercise.id) }, onPrevious = { step(-1) }, onNext = { step(1) })
            }
            else -> Column(Modifier.safeDrawingPadding()) {
                Column(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(12.dp)) {
                    Row(Modifier.padding(top = 16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                        HeroicLogo(34.dp)
                    }
                    SearchField(search) { search = it }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Pill("Workout", true, color = Good) { screen = Screen.PLAN }
                        Pill("Control TV", false) { screen = Screen.REMOTE }
                        Pill("History", false) { screen = Screen.HISTORY }
                        Pill("My kit", false) { screen = Screen.KIT }
                    }
                    LaunchedEffect(screen, session) { goalTick++; Reminders.settle(context) }
                    GoalStrip(prefs, store, goalTick) { screen = Screen.GOAL }
                }
                LazyColumn(Modifier.padding(horizontal = 8.dp), list) {
                    item(key = "filters") {
                        Column(Modifier.padding(horizontal = 12.dp, vertical = 12.dp), Arrangement.spacedBy(8.dp)) {
                            FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
                                AreaChip("★ Favourites", favouriteTotal, null, onlyFavourites, Accent) { onlyFavourites = !onlyFavourites }
                                AreaChip("All areas", favouriteTotal, exercises.size, area == null, Ink) { area = null }
                                for (a in Area.entries) {
                                    AreaChip(a.title, favouriteCounts[a] ?: 0, totals[a] ?: 0, area == a, Ink) { area = if (area == a) null else a }
                                }
                                // The same as the Stretch equipment filter: what the planner calls a mobility session.
                                val stretches = exercises.filter { it.isStretch }.also { edits }
                                AreaChip("Mobility", stretches.count { it.id in favourites }, stretches.size, kit == Kit.STRETCH, Calm) {
                                    kit = if (kit == Kit.STRETCH) null else Kit.STRETCH
                                }
                            }
                            FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Arrangement.spacedBy(6.dp)) {
                                // The equipment chips fold away behind one button, which names the one in use.
                                val using = listOfNotNull(kit?.short, extra).joinToString(" + ")
                                Pill(
                                    (if (using.isEmpty()) "Equipment" else "Equipment: $using") + if (showKit) " ▴" else " ▾",
                                    using.isNotEmpty(), color = Calm, label = if (showKit) "Hide equipment" else "Show equipment",
                                ) { showKit = !showKit }
                                val canDo = remember(exercises, edits) { exercises.count { owned.allows(it) } }
                                Pill("I can do $canDo", onlyCanDo, color = Good) { onlyCanDo = !onlyCanDo }
                                val editedCount = Overrides.all.size.also { edits }
                                if (editedCount > 0 || onlyEdited) Pill("Edited $editedCount", onlyEdited, color = Ink) { onlyEdited = !onlyEdited }
                            }
                            if (showKit) FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Arrangement.spacedBy(6.dp)) {
                                Pill("Any equipment", kit == null && extra == null, color = Calm) { kit = null; extra = null }
                                for (k in Kit.entries) {
                                    val n = kitTotals[k] ?: 0
                                    if (n > 0 || kit == k) Pill("${k.short} $n", kit == k, color = Calm) { kit = if (kit == k) null else k }
                                }
                                // Extra kit that at least one exercise needs, such as a bench.
                                val extraCounts = Extras.all.associateWith { x -> exercises.count { x in it.extras } }.also { edits }
                                for ((x, n) in extraCounts) if (n > 0 || extra == x) Pill("$x $n", extra == x, color = Calm) { extra = if (extra == x) null else x }
                            }
                            Text(
                                buildString {
                                    append(if (shown.size == 1) "1 exercise" else "${shown.size} exercises")
                                    area?.let { append(" in ${it.title}") }
                                    kit?.let { append(", ${it.title.lowercase()}") }
                                    extra?.let { append(", needs ${it.lowercase()}") }
                                    if (onlyCanDo) append(", with your kit")
                                    val favs = shown.count { it.id in favourites }
                                    if (!onlyFavourites) append(", $favs ${if (favs == 1) "favourite" else "favourites"}")
                                },
                                color = Quiet, fontSize = 13.sp,
                            )
                        }
                    }
                    items(shown, key = { it.id }) {
                        Row(Modifier.fillMaxWidth().clip(Rounded).clickable { open = it }, Arrangement.SpaceBetween, Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).padding(start = 12.dp, top = 9.dp, bottom = 9.dp)) {
                                Text(it.name, color = Ink, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    KitBadge(it)
                                    if (it.edited) Text("✎", color = Quiet, fontSize = 12.sp)
                                    Text(
                                        "${areaOf.getValue(it.id).title}  ·  ${it.muscles.take(2).joinToString { m -> m.name }}",
                                        color = Quiet, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Star(it.id in favourites) { toggle(it.id) }
                        }
                    }
                }
            }
        }
    }
}

/** A small coloured label for the equipment of an exercise. */
@Composable
fun KitBadge(e: Exercise) {
    Overrides.version.intValue // the exercise object stays the same after an edit
    val color = when (e.kit) {
        Kit.BODYWEIGHT -> Good
        Kit.STRETCH -> Calm
        Kit.MACHINE -> Quiet
        else -> Accent
    }
    Text(
        e.kitLabel, Modifier.clip(Rounded).background(color.copy(alpha = 0.12f)).padding(horizontal = 6.dp, vertical = 1.dp),
        color = color, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
    )
}

@Composable
private fun SearchField(text: String, onChange: (String) -> Unit) {
    BasicTextField(
        text, onChange, Modifier.fillMaxWidth(), textStyle = Body, singleLine = true, cursorBrush = SolidColor(Accent),
        decorationBox = { field ->
            Box(Modifier.panel().padding(horizontal = 18.dp, vertical = 13.dp)) {
                if (text.isEmpty()) Text("Search", color = Quiet, fontSize = 16.sp)
                field()
            }
        },
    )
}

@Composable
fun Star(on: Boolean, onClick: () -> Unit) {
    Box(Modifier.size(48.dp).clickable(onClick = onClick).semantics { contentDescription = if (on) "Remove favourite" else "Add favourite" }, Alignment.Center) {
        Text(if (on) "★" else "☆", color = if (on) Accent else Quiet, fontSize = 24.sp)
    }
}

/** A body area with its favourites and all its exercises. Grey when it has no favourites yet. */
@Composable
fun AreaChip(title: String, favourites: Int, total: Int?, active: Boolean, color: androidx.compose.ui.graphics.Color, onClick: () -> Unit) {
    val fill = if (active) color else Panel
    Column(
        Modifier.clip(Rounded).background(fill).border(1.dp, if (active) fill else Line, Rounded).clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, color = if (active) Panel else Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Text(
            if (total == null) "★ $favourites" else "★ $favourites  ·  $total",
            color = when { active -> Panel.copy(alpha = 0.85f); favourites == 0 -> Quiet.copy(alpha = 0.6f); else -> Accent },
            fontSize = 12.sp, maxLines = 1,
        )
    }
}
