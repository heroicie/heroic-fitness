package app.talktofit.exerciseplayer.example

import app.talktofit.exerciseplayer.Exercise
import app.talktofit.exerciseplayer.ExerciseHat
import app.talktofit.exerciseplayer.ExerciseSex
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.Executors

/** A session sent by the phone to the TV. */
data class Plan(val session: Session, val sex: ExerciseSex, val hat: ExerciseHat? = null) {
    val blocks get() = session.blocks
}

/** What the TV shows now, for the phone to mirror. */
data class Status(
    val state: String = "idle", val kind: String = "", val name: String = "", val area: String = "",
    val set: Int = 0, val sets: Int = 0, val index: Int = 0, val count: Int = 0,
    val left: Int = 0, val reps: Int = 0, val target: Int = 0, val remaining: Int = 0, val paused: Boolean = false,
    /** The id and title of the session. [target] is 0 for a stretch that is held. */
    val plan: String = "", val title: String = "",
) {
    fun json(): String = JSONObject().put("state", state).put("kind", kind).put("name", name).put("area", area)
        .put("set", set).put("sets", sets).put("index", index).put("count", count).put("left", left)
        .put("reps", reps).put("target", target).put("remaining", remaining).put("paused", paused).put("plan", plan).put("title", title).toString()

    companion object {
        fun parse(text: String) = JSONObject(text).let {
            Status(
                it.getString("state"), it.getString("kind"), it.getString("name"), it.getString("area"),
                it.getInt("set"), it.getInt("sets"), it.getInt("index"), it.getInt("count"),
                it.getInt("left"), it.getInt("reps"), it.getInt("target"), it.getInt("remaining"), it.getBoolean("paused"),
                it.optString("plan"), it.optString("title"),
            )
        }
    }
}

/** Shared between the TV server and the screens of the TV. */
object Hub {
    val plan = MutableStateFlow<Plan?>(null)
    val status = MutableStateFlow(Status())
    val commands = MutableSharedFlow<String>(extraBufferCapacity = 16)
    @Volatile var catalog: Map<String, Exercise> = emptyMap()
}

fun Plan.json(): String = JSONObject().put("sex", sex.name).put("hat", hat?.name ?: "").put("id", session.id).put("title", session.title)
    .put("blocks", session.blocks.json())
    .put("overrides", Overrides.json(session.blocks.mapNotNull { b -> Overrides[b.exercise.id]?.let { b.exercise.id to it } }.toMap()))
    .toString()

private fun parsePlan(text: String, catalog: Map<String, Exercise>): Plan? {
    val json = JSONObject(text)
    val list = json.getJSONArray("blocks")
    if (list.length() !in 1..20) return null
    // The phone's reclassifications of these exercises, so the TV shows the same area and equipment.
    json.optJSONObject("overrides")?.let { o -> Overrides.merge(Overrides.parse(o.toString()).filterKeys { it in catalog }) }
    val blocks = blocksFrom(list, catalog)
    if (blocks.size != list.length()) return null
    val id = json.optString("id").take(64).ifEmpty { java.util.UUID.randomUUID().toString() }
    return Plan(Session(json.optString("title").take(80).ifEmpty { "Workout" }, blocks, id), ExerciseSex.valueOf(json.getString("sex")), Wear.hatOf(json.optString("hat")))
}

/**
 * A small HTTP server for the phone. Every request must carry the code that the TV shows, in `X-Code`.
 * After 5 wrong codes it refuses everything for a minute.
 */
class RemoteServer(private val code: String, private val prefs: android.content.SharedPreferences) {
    /** Phones that entered the code once. Each has a long random token that replaces the code. */
    private val trusted = prefs.getStringSet("trusted", emptySet()).orEmpty().toMutableSet()

    private val pool = Executors.newCachedThreadPool()
    private var socket: ServerSocket? = null
    private var failures = 0
    private var lockedUntil = 0L
    val port get() = socket?.localPort ?: 0

    fun start() {
        val server = try { ServerSocket(8765, 8) } catch (_: Exception) { ServerSocket(0, 8) }
        socket = server
        pool.execute {
            while (!server.isClosed) {
                val client = try { server.accept() } catch (_: Exception) { break }
                pool.execute { handle(client) }
            }
        }
    }

    /** Forgets every phone, so each needs the code again. */
    fun forgetAll() = synchronized(this) {
        trusted.clear()
        prefs.edit().remove("trusted").apply()
    }

    val phones get() = synchronized(this) { trusted.size }

    fun stop() {
        runCatching { socket?.close() }
        pool.shutdownNow()
    }

    private fun handle(client: Socket) = client.use {
        try {
            client.soTimeout = 5000
            val input = client.getInputStream().buffered()
            fun line(): String {
                val out = StringBuilder()
                while (out.length < 4096) {
                    val c = input.read()
                    if (c < 0 || c == '\n'.code) break
                    if (c != '\r'.code) out.append(c.toChar())
                }
                return out.toString()
            }
            val (method, path) = line().split(" ").let { it.getOrElse(0) { "" } to it.getOrElse(1) { "" } }
            var length = 0
            var given = ""
            var token = ""
            while (true) {
                val header = line()
                if (header.isEmpty()) break
                val name = header.substringBefore(":").trim().lowercase()
                val value = header.substringAfter(":", "").trim()
                if (name == "content-length") length = value.toIntOrNull()?.coerceIn(0, 65536) ?: 0
                if (name == "x-code") given = value
                if (name == "x-token") token = value
            }
            val body = ByteArray(length)
            var read = 0
            while (read < length) {
                val n = input.read(body, read, length - read)
                if (n < 0) break
                read += n
            }
            val (status, text) = respond(method, path, given, token, body.decodeToString())
            val bytes = text.toByteArray()
            client.getOutputStream().apply {
                write("HTTP/1.1 $status\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                write(bytes)
                flush()
            }
        } catch (_: Exception) {
        }
    }

    private fun allowed(given: String, token: String): Boolean = synchronized(this) {
        if (System.currentTimeMillis() < lockedUntil) return false
        val ok = if (token.isNotEmpty()) trusted.any { MessageDigest.isEqual(it.toByteArray(), token.toByteArray()) }
        else MessageDigest.isEqual(given.toByteArray(), code.toByteArray())
        if (ok) failures = 0 else if (++failures >= 5) { failures = 0; lockedUntil = System.currentTimeMillis() + 60_000 }
        ok
    }

    private fun respond(method: String, path: String, given: String, token: String, body: String): Pair<String, String> {
        if (!allowed(given, token)) return "403 Forbidden" to """{"error":"wrong code"}"""
        return try {
            when {
                method == "POST" && path == "/pair" -> {
                    val bytes = ByteArray(24).also { java.security.SecureRandom().nextBytes(it) }
                    val issued = bytes.joinToString("") { "%02x".format(it) }
                    synchronized(this) {
                        trusted += issued
                        prefs.edit().putStringSet("trusted", trusted.toSet()).apply()
                    }
                    "200 OK" to JSONObject().put("token", issued).toString()
                }
                method == "GET" && path == "/state" -> "200 OK" to Hub.status.value.json()
                method == "POST" && path == "/plan" -> {
                    val plan = parsePlan(body, Hub.catalog) ?: return "400 Bad Request" to """{"error":"bad plan"}"""
                    Hub.plan.value = plan
                    "200 OK" to "{}"
                }
                method == "POST" && path == "/cmd" -> {
                    val cmd = JSONObject(body).getString("cmd")
                    if (cmd !in setOf("start", "pause", "resume", "skip", "quit")) return "400 Bad Request" to """{"error":"bad command"}"""
                    Hub.commands.tryEmit(cmd)
                    "200 OK" to "{}"
                }
                else -> "404 Not Found" to "{}"
            }
        } catch (_: Exception) {
            "400 Bad Request" to """{"error":"bad request"}"""
        }
    }
}
