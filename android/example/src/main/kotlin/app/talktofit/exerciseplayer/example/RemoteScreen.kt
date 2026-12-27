package app.talktofit.exerciseplayer.example

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.talktofit.exerciseplayer.Exercise
import app.talktofit.exerciseplayer.ExerciseSex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

private data class Tv(val name: String, val host: String, val port: Int)

/** Talks to the server on the TV. Call away from the main thread. */
private class TvClient(val host: String, val port: Int, private val code: String, val token: String = "") {
    fun call(method: String, path: String, body: String? = null): Pair<Int, String> {
        val connection = URL("http://$host:$port$path").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 4000
            connection.readTimeout = 4000
            if (token.isNotEmpty()) connection.setRequestProperty("X-Token", token) else connection.setRequestProperty("X-Code", code)
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toByteArray()) }
            }
            val status = connection.responseCode
            val stream = if (status < 400) connection.inputStream else connection.errorStream
            return status to (stream?.use { it.readBytes().decodeToString() } ?: "")
        } finally {
            connection.disconnect()
        }
    }
}

@Composable
fun RemoteScreen(all: List<Exercise>, favourites: Set<String>, sex: ExerciseSex, store: Store, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("favourites", 0) }
    val scope = rememberCoroutineScope()
    val found = remember { mutableStateListOf<Tv>() }
    var host by remember { mutableStateOf(prefs.getString("tv", "") ?: "") }
    var port by remember { mutableStateOf(prefs.getInt("tvPort", 8765)) }
    var saved by remember { mutableStateOf(prefs.getString("tvToken", "") ?: "") }
    var code by remember { mutableStateOf("") }
    var client by remember { mutableStateOf<TvClient?>(null) }
    var current by remember { mutableStateOf<Session?>(null) }
    var naming by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var status by remember { mutableStateOf(Status()) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var newPlanSoon by remember { mutableStateOf(false) }

    fun saveTv(c: TvClient) {
        prefs.edit().putString("tv", c.host).putInt("tvPort", c.port).putString("tvToken", c.token).apply()
        saved = c.token
    }

    // With a saved token, try the last address, then every TV that is found, until one accepts it.
    val tried = remember { mutableSetOf<String>() }
    LaunchedEffect(saved, found.size) {
        if (saved.isEmpty() || client != null) return@LaunchedEffect
        val places = (listOf(host to port) + found.map { it.host to it.port }).filter { it.first.isNotEmpty() && "${it.first}:${it.second}" !in tried }
        for ((h, p) in places) {
            tried += "$h:$p"
            busy = true
            val next = TvClient(h, p, "", saved)
            val ok = withContext(Dispatchers.IO) { runCatching { next.call("GET", "/state").first == 200 }.getOrDefault(false) }
            busy = false
            if (ok) {
                host = h
                port = p
                saveTv(next)
                client = next
                newPlanSoon = true
                return@LaunchedEffect
            }
        }
    }

    DisposableEffect(Unit) {
        val stop = discover(context) { tv -> if (found.none { it.host == tv.host }) found.add(tv) }
        onDispose(stop)
    }

    fun send(path: String, body: String) {
        val c = client ?: return
        scope.launch {
            error = withContext(Dispatchers.IO) { runCatching { if (c.call("POST", path, body).first >= 400) "The TV refused that" else null }.getOrElse { "Cannot reach the TV" } }
        }
    }
    fun command(cmd: String) = send("/cmd", JSONObject().put("cmd", cmd).toString())
    fun sendSession(s: Session) {
        current = s
        name = s.title
        send("/plan", Plan(s, Wear.sex.value, Wear.hat.value).json())
    }
    fun newPlan() {
        current = null
        buildSession(all, favourites, prefs)?.let(::sendSession)
    }

    // A workout that ends on the TV goes into the history of this phone.
    LaunchedEffect(status.state, status.plan) {
        val s = current
        if (status.state == "done" && s != null && status.plan == s.id) store.finish(s)
    }

    LaunchedEffect(client, newPlanSoon) {
        if (client != null && newPlanSoon) {
            newPlanSoon = false
            // Keep a workout the TV already has, for example after the phone screen was locked.
            val state = withContext(Dispatchers.IO) { runCatching { Status.parse(client!!.call("GET", "/state").second) }.getOrNull() }
            if (state == null || state.state == "idle") newPlan()
        }
    }

    // Follow the TV while connected.
    LaunchedEffect(client) {
        val c = client ?: return@LaunchedEffect
        while (true) {
            runCatching { withContext(Dispatchers.IO) { c.call("GET", "/state") } }.onSuccess { (code, text) ->
                if (code == 200) { status = Status.parse(text); error = null } else error = "The TV refused that"
            }.onFailure { error = "Cannot reach the TV" }
            delay(700)
        }
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp), Arrangement.spacedBy(12.dp)) {
        Text("Control TV", Modifier.padding(top = 16.dp), Ink, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        if (client == null) {
            Text(
                if (saved.isNotEmpty()) (if (busy) "Connecting to your TV..." else "Looking for your TV. Open the app on the TV.") else "Open the app on the TV. It shows a code.",
                color = Quiet, fontSize = 14.sp,
            )
            if (found.isEmpty()) Text("Looking for a TV on this network...", color = Quiet, fontSize = 14.sp)
            for (tv in found) {
                Row(Modifier.fillMaxWidth().clip(Rounded).clickable { host = tv.host; port = tv.port }.padding(12.dp), Arrangement.SpaceBetween) {
                    Text(tv.name, color = Ink, fontSize = 16.sp)
                    Text(tv.host, color = Quiet, fontSize = 14.sp)
                }
            }
            Field(host, "TV address, for example 192.168.0.5") { host = it.trim() }
            Field(code, "Code on the TV") { code = it.filter(Char::isDigit).take(4) }
            error?.let { Text(it, color = Accent, fontSize = 14.sp) }
            Pill(if (busy) "Connecting..." else "Connect", true, color = Good) {
                if (busy || host.isEmpty() || code.length != 4) return@Pill
                busy = true
                val first = TvClient(host, port, code)
                scope.launch {
                    val (result, token) = withContext(Dispatchers.IO) {
                        runCatching { first.call("POST", "/pair", "{}") }.fold(
                            { (status, text) -> if (status == 200) null to JSONObject(text).getString("token") else "Wrong code" to "" },
                            { "Cannot reach the TV" to "" },
                        )
                    }
                    busy = false
                    error = result
                    if (result == null) {
                        val next = TvClient(host, port, "", token)
                        saveTv(next)
                        client = next
                        newPlan()
                    }
                }
            }
        } else {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                LiveCard(status)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (status.state == "ready" || status.state == "idle") Pill("Start", current != null, color = Good) { if (current != null) command("start") }
                    else if (status.state != "done") Pill(if (status.paused) "Resume" else "Pause", true, Modifier.width(110.dp), color = Good) { command(if (status.paused) "resume" else "pause") }
                    if (status.state == "running" || status.state == "paused") Pill("Skip", false) { command("skip") }
                    Pill(if (status.state == "done") "Close" else "Quit", false) { command("quit"); newPlanLater(scope) { current?.let { sendSession(it.copy(id = java.util.UUID.randomUUID().toString())) } ?: newPlan() } }
                }
                val idle = status.state == "ready" || status.state == "idle" || status.state == "done"
                current?.let { s ->
                    Text(s.title, color = Ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    for (b in s.blocks) {
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                            Text(b.area.title, Modifier.width(84.dp), Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Column(Modifier.weight(1f)) {
                                Text(b.exercise.name, color = Ink, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(b.exercise.kitLabel, color = Quiet, fontSize = 12.sp)
                            }
                            Text(if (b.hold) "${b.sets} × ${b.work}s" else "${b.sets} × ${b.reps}", color = Quiet, fontSize = 14.sp)
                        }
                    }
                    if (idle) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Pill("Shuffle", false) { newPlan() }
                        Pill("Save as...", naming) { naming = !naming }
                    }
                    if (naming) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextBox(name, "Name", Modifier.weight(1f)) { name = it.take(40) }
                        Pill("Save", true, color = Good) {
                            if (name.isNotBlank()) { store.save(name.trim(), s.blocks); naming = false; sendSession(s.copy(title = name.trim())) }
                        }
                    }
                }
                if (idle) {
                    Text("New workout", Modifier.padding(top = 8.dp), Ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Planner(all, favourites, prefs, store) { s, _ -> sendSession(s) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill("Disconnect", false, onClick = onClose)
                    Pill("Forget TV", false) {
                        prefs.edit().remove("tvToken").apply()
                        saved = ""
                        client = null
                        tried.clear()
                    }
                }
                error?.let { Text(it, color = Accent, fontSize = 14.sp) }
            }
        }
    }
}

/** After a quit the TV forgets the plan, so send a fresh one a moment later. */
private fun newPlanLater(scope: kotlinx.coroutines.CoroutineScope, action: () -> Unit) {
    scope.launch { delay(900); action() }
}

@Composable
private fun LiveCard(status: Status) {
    Column(Modifier.fillMaxWidth().panel().padding(18.dp), Arrangement.spacedBy(4.dp)) {
        when (status.state) {
            "running", "paused" -> {
                Text(
                    (if (status.paused) "PAUSED  " else "") + when (status.kind) { "WORK" -> "WORK"; "REST" -> "REST, NEXT UP"; else -> "GET READY" },
                    color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                )
                Text(status.name, color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    "${status.left}s   ·   " + (if (status.target == 0) "Hold" else if (status.kind == "WORK") "Rep ${minOf(status.reps + 1, status.target)} of ${status.target}" else "${status.target} reps") +
                        "   ·   Set ${status.set}/${status.sets}",
                    color = Ink, fontSize = 16.sp,
                )
                Text("Exercise ${status.index + 1} of ${status.count}   ·   ${status.remaining / 60}:${"%02d".format(status.remaining % 60)} left", color = Quiet, fontSize = 13.sp)
            }
            "done" -> Text("Workout done: ${status.title}. Saved to history.", color = Good, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            "ready" -> Text("Workout ready on the TV", color = Ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            else -> Text("Connected", color = Quiet, fontSize = 16.sp)
        }
    }
}

@Composable
private fun Field(text: String, hint: String, onChange: (String) -> Unit) {
    BasicTextField(
        text, onChange, Modifier.fillMaxWidth(), textStyle = Body, singleLine = true, cursorBrush = SolidColor(Accent),
        decorationBox = { field ->
            Box(Modifier.panel().padding(horizontal = 18.dp, vertical = 13.dp)) {
                if (text.isEmpty()) Text(hint, color = Quiet, fontSize = 16.sp)
                field()
            }
        },
    )
}

/** Looks for TVs until the returned function is called. */
private fun discover(context: Context, onFound: (Tv) -> Unit): () -> Unit {
    val nsd = context.getSystemService(NsdManager::class.java)
    val queue = ArrayDeque<NsdServiceInfo>()
    var resolving = false
    lateinit var next: () -> Unit
    next = {
        synchronized(queue) {
            if (!resolving && queue.isNotEmpty()) {
                resolving = true
                @Suppress("DEPRECATION")
                nsd.resolveService(queue.removeFirst(), object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo, error: Int) { resolving = false; next() }
                    override fun onServiceResolved(info: NsdServiceInfo) {
                        info.host?.hostAddress?.let { onFound(Tv(info.serviceName, it, info.port)) }
                        resolving = false
                        next()
                    }
                })
            }
        }
    }
    val listener = object : NsdManager.DiscoveryListener {
        override fun onServiceFound(info: NsdServiceInfo) { synchronized(queue) { queue.addLast(info) }; next() }
        override fun onServiceLost(info: NsdServiceInfo) {}
        override fun onDiscoveryStarted(type: String) {}
        override fun onDiscoveryStopped(type: String) {}
        override fun onStartDiscoveryFailed(type: String, error: Int) {}
        override fun onStopDiscoveryFailed(type: String, error: Int) {}
    }
    runCatching { nsd.discoverServices("_talktofit._tcp.", NsdManager.PROTOCOL_DNS_SD, listener) }
    return { runCatching { nsd.stopServiceDiscovery(listener) } }
}
