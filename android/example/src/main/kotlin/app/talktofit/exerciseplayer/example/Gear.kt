package app.talktofit.exerciseplayer.example

import android.content.SharedPreferences
import android.content.res.AssetManager
import app.talktofit.exerciseplayer.Exercise
import org.json.JSONObject

/**
 * What an exercise is done with. The built-in ones are the six below and the "kits" of tags.json,
 * from tools/curated.json; the user can add their own, kept under "customKits". Two kits are the same when their names are.
 */
class Kit(val name: String, val title: String, val short: String = title) {
    val custom get() = this !in builtIns
    override fun equals(other: Any?) = other is Kit && other.name == name
    override fun hashCode() = name.hashCode()
    override fun toString() = name

    companion object {
        val BODYWEIGHT = Kit("BODYWEIGHT", "Bodyweight")
        val WEIGHTS = Kit("WEIGHTS", "Dumbbells & kettlebells", "Dumbbells")
        val BANDS = Kit("BANDS", "Bands & straps", "Bands")
        val BARBELL = Kit("BARBELL", "Barbell")
        val MACHINE = Kit("MACHINE", "Gym machines & cables", "Gym")
        val STRETCH = Kit("STRETCH", "Stretch & mobility", "Stretch")
        /** The kit tools/tags.py works out by itself. */
        val base = listOf(BODYWEIGHT, WEIGHTS, BANDS, BARBELL, MACHINE, STRETCH)
        val builtIns get() = base + Gear.kits.map { Kit(it, it) }
        val added = CustomNames("customKits")
        val entries get() = builtIns + added.names.filter { it !in Gear.kits }.map { Kit(it, it) }

        /** The kit called [name]. One this phone does not know, say from the phone on the TV, is made up on the spot. */
        fun of(name: String?): Kit? = when {
            name.isNullOrBlank() -> null
            else -> entries.firstOrNull { it.name == name } ?: cleanName(name).let { Kit(it, it) }
        }

        /** Adds a kit unless one has that name in any case, and returns the kit. */
        fun add(name: String): Kit {
            val clean = cleanName(name)
            entries.firstOrNull { listOf(it.name, it.title, it.short).any { n -> n.equals(clean, ignoreCase = true) } }?.let { return it }
            added.add(clean)
            return Kit(clean, clean)
        }

        fun remove(k: Kit) { if (k.custom) added.remove(k.name) }
    }
}

/** Names a user added, such as Bike or Cardio, kept in order as a JSON array under [key]. */
class CustomNames(private val key: String) {
    private var prefs: SharedPreferences? = null
    @Volatile var names: List<String> = emptyList()
        private set

    fun load(prefs: SharedPreferences) {
        this.prefs = prefs
        names = runCatching { org.json.JSONArray(prefs.getString(key, "[]")).let { a -> (0 until a.length()).map { a.getString(it) } } }
            .getOrDefault(emptyList())
    }

    fun add(name: String) { if (name !in names) { names = names + name; save() } }
    fun remove(name: String) { names = names - name; save() }

    private fun save() {
        prefs?.edit()?.putString(key, org.json.JSONArray(names).toString())?.apply()
        Overrides.version.intValue++
    }
}

fun cleanName(name: String) = name.trim().replace(Regex("\\s+"), " ").take(24)

/** An exercise's area (when reviewed), main kit and extra kit, as the app ships them. */
data class Tags(val kit: Kit, val extras: Set<String>, val area: String?)

/** tags.json, made by tools/tags.py: worked out from the clips, then the reviewed tools/curated.json on top. */
object Gear {
    @Volatile var tags: Map<String, Tags> = emptyMap()
    @Volatile var kits: List<String> = emptyList()
    @Volatile var areas: List<String> = emptyList()
    @Volatile var extras: List<String> = emptyList()

    /** Reads `tags.json` from the assets once. Call away from the main thread. */
    fun load(assets: AssetManager) {
        if (tags.isNotEmpty()) return
        val json = JSONObject(assets.open("tags.json").use { it.readBytes().decodeToString() })
        fun names(key: String) = json.optJSONArray(key)?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
        kits = names("kits")
        areas = names("areas")
        extras = names("extras")
        val all = json.getJSONObject("exercises")
        tags = all.keys().asSequence().associateWith { id ->
            val t = all.getJSONObject(id)
            val x = t.optJSONArray("extras")?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }.orEmpty()
            Tags(Kit.of(t.getString("kit"))!!, x, t.optString("area").ifEmpty { null })
        }
    }
}

val Exercise.autoKit get() = Gear.tags[id]?.kit ?: Kit.BODYWEIGHT
val Exercise.kit get() = Overrides[id]?.kit ?: autoKit
val Exercise.isStretch get() = kit == Kit.STRETCH

/** Extra kit as the app ships it: worked out (a bench or a pull-up bar) or reviewed. */
val Exercise.autoExtras: Set<String> get() = Gear.tags[id]?.extras.orEmpty()

/** Extra kit the exercise needs, on top of its main type, such as a bench or a bike. */
val Exercise.extras: Set<String>
    get() {
        val o = Overrides[id] ?: return autoExtras
        o.extras?.let { return it }
        // Edits made before extras existed only said bench or bar on or off.
        return autoExtras.toMutableSet().apply {
            o.bench?.let { if (it) add(Extras.BENCH) else remove(Extras.BENCH) }
            o.bar?.let { if (it) add(Extras.BAR) else remove(Extras.BAR) }
        }
    }
val Exercise.needsBench get() = Extras.BENCH in extras
val Exercise.needsBar get() = Extras.BAR in extras

/** A short line such as "Barbell + bench" or "Bodyweight + bike". */
val Exercise.kitLabel: String
    get() = buildString {
        append(kit.short)
        for (x in Extras.ordered(extras)) append(" + ").append(x.lowercase())
    }

/** Bench and pull-up bar, and any the user adds, such as Bike. Kept in order under "extras". */
object Extras {
    const val BENCH = "Bench"
    const val BAR = "Pull-up bar"
    private val added = CustomNames("extras")
    /** The user's own, not the ones the app ships. */
    val custom get() = added.names.filter { it !in Gear.extras }
    val all get() = listOf(BENCH, BAR) + Gear.extras + custom

    fun load(prefs: SharedPreferences) = added.load(prefs)

    /** Adds [name] unless it exists in any case, and returns the name as stored. */
    fun add(name: String): String {
        val clean = cleanName(name)
        all.firstOrNull { it.equals(clean, ignoreCase = true) }?.let { return it }
        added.add(clean)
        return clean
    }

    /** For an extra that no exercise uses, for example one with a typo, or one that became main equipment. */
    fun remove(name: String) = added.remove(name)

    fun ordered(of: Set<String>) = all.filter { it in of } + of.filter { it !in all }.sorted()
}

/**
 * The equipment someone has, as what they lack, so kit they add later counts as theirs until they
 * untick it. Bodyweight and stretches always work. [missingKits] are kit names, [missing] extras.
 */
data class Owned(val missingKits: Set<String>, val missing: Set<String>) {
    fun hasKit(k: Kit) = k == Kit.BODYWEIGHT || k == Kit.STRETCH || k.name !in missingKits
    fun has(extra: String) = extra !in missing
    fun allows(e: Exercise) = hasKit(e.kit) && e.extras.none { it in missing }
    fun toggleKit(k: Kit) = copy(missingKits = if (hasKit(k)) missingKits + k.name else missingKits - k.name)
    fun toggle(extra: String) = copy(missing = if (has(extra)) missing + extra else missing - extra)

    /** Saves, and tells the screens that count exercises to count again. */
    fun save(prefs: SharedPreferences) {
        prefs.edit().putStringSet("missingKits", missingKits).putStringSet("missingExtras", missing).apply()
        Overrides.version.intValue++
    }

    companion object {
        fun load(prefs: SharedPreferences): Owned {
            // Older versions kept the kit someone had under "ownedKits", and a bench and bar as booleans.
            val kits = prefs.getStringSet("missingKits", null)
                ?: prefs.getStringSet("ownedKits", null)?.let { have -> Kit.base.map { it.name }.filter { it !in have }.toSet() }
                ?: emptySet()
            val missing = prefs.getStringSet("missingExtras", null) ?: buildSet {
                if (!prefs.getBoolean("ownedBench", true)) add(Extras.BENCH)
                if (!prefs.getBoolean("ownedBar", true)) add(Extras.BAR)
            }
            return Owned(kits.toSet(), missing.toSet())
        }
    }
}
