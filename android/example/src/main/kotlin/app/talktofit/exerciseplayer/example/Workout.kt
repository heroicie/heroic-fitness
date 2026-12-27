package app.talktofit.exerciseplayer.example

import app.talktofit.exerciseplayer.Exercise
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * A body area. The built-in ones are named by the muscles of the catalog that belong to them; the
 * user can add their own, such as Cardio, kept under "customAreas". Two areas are the same when their names are.
 */
class Area(val name: String, val title: String, val muscles: Set<String> = emptySet()) {
    val custom get() = this !in builtIns
    override fun equals(other: Any?) = other is Area && other.name == name
    override fun hashCode() = name.hashCode()
    override fun toString() = name

    companion object {
        val LEGS = Area("LEGS", "Legs", setOf("Quads", "Hamstrings", "Calves", "Adductors", "Abductors", "Hip Flexors", "Tibialis"))
        val CHEST = Area("CHEST", "Chest", setOf("Chest"))
        val BACK = Area("BACK", "Back", setOf("Lats", "Upper Back", "Traps", "Lower Back"))
        val GLUTES = Area("GLUTES", "Glutes", setOf("Glutes"))
        val SHOULDERS = Area("SHOULDERS", "Shoulders", setOf("Front Delts", "Side Delts", "Rear Delts", "Neck"))
        val ARMS = Area("ARMS", "Arms", setOf("Biceps", "Triceps", "Forearms"))
        val CORE = Area("CORE", "Core", setOf("Core", "Obliques"))
        val base = listOf(LEGS, CHEST, BACK, GLUTES, SHOULDERS, ARMS, CORE)
        /** The seven above and the reviewed "areas" of tags.json, such as Running. */
        val builtIns get() = base + Gear.areas.map { Area(it, it) }
        val added = CustomNames("customAreas")
        val entries get() = builtIns + added.names.filter { it !in Gear.areas }.map { Area(it, it) }

        /** The area called [name]. One this device does not know is made up on the spot. */
        fun of(name: String?): Area? = when {
            name.isNullOrBlank() -> null
            else -> entries.firstOrNull { it.name == name } ?: cleanName(name).let { Area(it, it) }
        }

        /** Adds an area unless one has that name in any case, and returns the area. */
        fun add(name: String): Area {
            val clean = cleanName(name)
            entries.firstOrNull { it.name.equals(clean, ignoreCase = true) || it.title.equals(clean, ignoreCase = true) }?.let { return it }
            added.add(clean)
            return Area(clean, clean)
        }

        fun remove(a: Area) { if (a.custom) added.remove(a.name) }
    }
}

/** The area the user chose, or else the area of the muscle that works hardest. */
val Exercise.area: Area get() = Overrides[id]?.area ?: autoArea

/** The reviewed area the app ships, or else the area of the muscle that works hardest. */
val Exercise.autoArea: Area
    get() {
        Gear.tags[id]?.area?.let { Area.of(it)?.let { a -> return a } }
        val main = muscles.maxByOrNull { it.share }?.name
        return Area.entries.firstOrNull { main in it.muscles } ?: Area.CORE
    }

/**
 * One exercise of the session: [sets] times [work] seconds, with [rest] seconds after each, aiming at [reps] a set.
 * [ownRest] when the user set this exercise's rest, so a change to the whole workout's rest leaves it alone.
 */
data class Block(
    val exercise: Exercise, val area: Area, val sets: Int, val work: Int, val rest: Int, val reps: Int, val hold: Boolean = false,
    val ownRest: Boolean = false,
)

/** The rest the exercises without their own share: the most common one. */
fun workoutRest(blocks: List<Block>): Int =
    (blocks.filter { !it.ownRest }.ifEmpty { blocks }).groupingBy { it.rest }.eachCount().maxByOrNull { it.value }?.key ?: 20

const val SessionSeconds = 20 * 60
const val ReadySeconds = 10
const val MaxExercises = 8
const val MinWork = 20
const val MaxWork = 50

/**
 * Picks one or two favourites per body area, at most [MaxExercises], and sizes the sets
 * so that the whole session, with the start countdown, takes [total] seconds.
 */
fun plan(favourites: List<Exercise>, total: Int = SessionSeconds, random: Random = Random): List<Block> {
    val byArea = favourites.groupBy { it.area }.mapValues { it.value.shuffled(random) }
    val areas = Area.entries.filter { it in byArea }
    // One per area first, then a second one for random areas until the limit.
    val chosen = areas.associateWith { 1 }.toMutableMap()
    for (area in areas.shuffled(random)) {
        if (chosen.values.sum() >= MaxExercises) break
        if (byArea.getValue(area).size > 1) chosen[area] = 2
    }
    val picked = areas.flatMap { byArea.getValue(it).take(chosen.getValue(it)) }.take(MaxExercises)
    return sized(picked, total)
}

const val FocusExercises = 5
const val MaxFocusAreas = 2

/**
 * [count] exercises for one or two [areas], split 3 and 2 between two areas, the larger share at random.
 * Favourites in an area come first. The rest is filled from all exercises of the area, avoiding
 * two of the same kind (for example two bench presses) where it can.
 */
fun planFocus(
    all: List<Exercise>, favourites: Set<String>, areas: Set<Area>, owned: Owned? = null, count: Int = FocusExercises,
    total: Int = SessionSeconds, rest: Int? = null, random: Random = Random,
): List<Block> {
    if (areas.isEmpty()) return emptyList()
    return pick(all.filter { !it.isStretch && (owned == null || owned.allows(it)) }, favourites, areas, count, total, rest, random)
}

const val MobilityExercises = 10

/** Stretches and mobility drills for the whole body, held for time rather than counted. */
fun planMobility(
    all: List<Exercise>, favourites: Set<String>, count: Int = MobilityExercises, total: Int = SessionSeconds, rest: Int? = null,
    random: Random = Random,
): List<Block> {
    // Range of motion tests are for checking, not for a session.
    val pool = all.filter { it.isStretch && !Regex("\\btest\\b", RegexOption.IGNORE_CASE).containsMatchIn(it.name) }
    fun ordered(list: List<Exercise>) = list.filter { it.id in favourites }.shuffled(random) + list.filter { it.id !in favourites }.shuffled(random)
    // Favourites first, then one area after another, so the whole body gets a turn.
    val byArea = pool.groupBy { it.area }.mapValues { ordered(it.value).toMutableList() }
    val chosen = ordered(pool).filter { it.id in favourites }.take(count).toMutableList()
    val areas = byArea.keys.shuffled(random)
    while (chosen.size < count && byArea.values.any { list -> list.any { it !in chosen } }) {
        for (a in areas) {
            if (chosen.size >= count) break
            byArea.getValue(a).firstOrNull { it !in chosen }?.let { chosen += it }
        }
    }
    // From the feet up, roughly.
    val order = listOf(Area.LEGS, Area.GLUTES, Area.CORE, Area.BACK, Area.SHOULDERS, Area.ARMS, Area.CHEST)
    return sized(chosen.sortedBy { order.indexOf(it.area).let { i -> if (i < 0) order.size else i } }, total, rest)
}

private fun pick(all: List<Exercise>, favourites: Set<String>, areas: Set<Area>, count: Int, total: Int, rest: Int?, random: Random): List<Block> {
    val order = areas.toList().shuffled(random)
    val shares = order.associateWith { count / order.size }.toMutableMap()
    repeat(count - shares.values.sum()) { shares[order[it]] = shares.getValue(order[it]) + 1 }
    val pools = order.associateWith { area ->
        val inArea = all.filter { it.area == area }
        inArea.filter { it.id in favourites }.shuffled(random) + inArea.filter { it.id !in favourites }.shuffled(random)
    }
    val picked = ArrayList<Exercise>()
    val kinds = HashSet<String>()
    fun kind(e: Exercise) = e.name.substringAfterLast(' ').lowercase().removeSuffix("s")
    fun take(area: Area, n: Int): Int {
        val pool = pools.getValue(area).filter { it !in picked }
        var added = 0
        // Favourites as they are, then others of a new kind, then anything left.
        for (e in pool.filter { it.id in favourites }) if (added < n) { picked += e; kinds += kind(e); added++ }
        for (e in pool.filter { it.id !in favourites && kind(it) !in kinds }) if (added < n && kind(e) !in kinds) { picked += e; kinds += kind(e); added++ }
        for (e in pool.filter { it !in picked }) if (added < n) { picked += e; added++ }
        return added
    }
    var missing = 0
    for (area in order) missing += shares.getValue(area) - take(area, shares.getValue(area))
    for (area in order) if (missing > 0) missing -= take(area, missing)
    // Same area together, in the order of the areas.
    return sized(picked.sortedBy { order.indexOf(it.area) }, total, rest)
}

/**
 * A workout from one of the user's lists in [total] seconds: [count] of them at random, grouped by
 * area, or with no [count] the whole list in its own order.
 */
fun planList(members: List<Exercise>, count: Int?, total: Int = SessionSeconds, rest: Int? = null, random: Random = Random): List<Block> {
    if (count == null) return sized(members, total, rest)
    val order = Area.entries
    return sized(members.shuffled(random).take(count).sortedBy { order.indexOf(it.area) }, total, rest)
}

/** The shortest and longest workout the planner offers, in minutes, and the most exercises. */
const val MinMinutes = 5
const val MaxMinutes = 60
const val MaxCount = 15
/** Rest is kept to this, so few exercises in a long time make a shorter workout instead of long waits. */
const val MaxRest = 90

/** The rest the planner offers to fix, in seconds; otherwise it is worked out. */
const val MinRest = 5

/**
 * Sets, and seconds of work and rest a set, for [n] exercises in [total] seconds. With a fixed
 * [rest], the number of sets and the work around it fill the time instead.
 */
private fun sizing(n: Int, total: Int, rest: Int? = null): Triple<Int, Int, Int> {
    val slot = (total - ReadySeconds) / n
    if (rest != null) {
        val sets = (slot / (40f + rest)).roundToInt().coerceIn(1, 12)
        val work = ((slot / sets - rest) / 5f).roundToInt().times(5).coerceIn(MinWork, MaxWork)
        return Triple(sets, work, rest)
    }
    val sets = (slot / 60f).roundToInt().coerceIn(1, 12)
    val setTime = slot / sets
    val work = (setTime * 0.7f / 5).roundToInt().times(5).coerceIn(MinWork, MaxWork)
    val rest = (setTime - work).coerceIn(10, MaxRest)
    return Triple(sets, work, rest)
}

/** How long [n] exercises sized for [total] seconds really take, for the planner to show. */
fun estimateSeconds(n: Int, total: Int, fixedRest: Int? = null): Int {
    if (n <= 0) return 0
    val (sets, work, rest) = sizing(n, total, fixedRest)
    return ReadySeconds + n * sets * (work + rest) - rest
}

/** About how many reps of [e] fit in [work] seconds, at the pace of its clip. */
fun repsFor(e: Exercise, work: Int) = (work / (e.frames.toFloat() / e.fps)).roundToInt().coerceIn(3, 30)

/** Sizes the sets so that the whole session, with the start countdown, takes about [total] seconds. */
private fun sized(picked: List<Exercise>, total: Int, fixedRest: Int? = null): List<Block> {
    if (picked.isEmpty()) return emptyList()
    val (sets, work, rest) = sizing(picked.size, total, fixedRest)
    return picked.map { Block(it, it.area, sets, work, rest, repsFor(it, work), it.isStretch) }
}

enum class Kind { READY, WORK, REST }

/** One stretch of the session. [show] is the exercise on screen, which in a rest is the one that comes next. */
data class Step(val kind: Kind, val seconds: Int, val show: Block, val set: Int, val index: Int, val count: Int)

fun steps(blocks: List<Block>): List<Step> {
    if (blocks.isEmpty()) return emptyList()
    val out = ArrayList<Step>()
    out += Step(Kind.READY, ReadySeconds, blocks[0], 1, 0, blocks.size)
    blocks.forEachIndexed { i, b ->
        for (s in 1..b.sets) {
            out += Step(Kind.WORK, b.work, b, s, i, blocks.size)
            val last = i == blocks.lastIndex && s == b.sets
            if (!last) {
                // The rest after the last set shows the next exercise.
                val next = if (s == b.sets) blocks[i + 1] else b
                out += Step(Kind.REST, b.rest, next, if (s == b.sets) 1 else s + 1, if (s == b.sets) i + 1 else i, blocks.size)
            }
        }
    }
    return out
}
