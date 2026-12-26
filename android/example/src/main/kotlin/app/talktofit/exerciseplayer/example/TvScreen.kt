package app.talktofit.exerciseplayer.example

import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import app.talktofit.exerciseplayer.Exercise
import app.talktofit.exerciseplayer.ExerciseLibrary
import app.talktofit.exerciseplayer.ExerciseSex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.NetworkInterface

private fun localAddress(): String = runCatching {
    NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }
        .firstOrNull { it is Inet4Address && !it.isLoopbackAddress }?.hostAddress
}.getOrNull() ?: "?"

/** The TV side: waits for a phone, then shows the workout the phone sends and follows its commands. */
private val registration = object : NsdManager.RegistrationListener {
    override fun onServiceRegistered(info: NsdServiceInfo) {}
    override fun onRegistrationFailed(info: NsdServiceInfo, error: Int) {}
    override fun onServiceUnregistered(info: NsdServiceInfo) {}
    override fun onUnregistrationFailed(info: NsdServiceInfo, error: Int) {}
}

@Composable
fun TvHost(library: ExerciseLibrary) {
    val context = LocalContext.current
    val code = remember { "%04d".format(java.util.Random().nextInt(10000)) }
    var port by remember { mutableStateOf(0) }
    var address by remember { mutableStateOf("") }
    val exercises by produceState(emptyList<Exercise>()) {
        value = withContext(Dispatchers.IO) { Gear.load(context.assets); library.exercises() }
        Hub.catalog = value.associateBy { it.id }
    }
    val plan by Hub.plan.collectAsState()
    var running by remember { mutableStateOf(false) }

    val server = remember { RemoteServer(code, context.getSharedPreferences("tv", 0)) }
    var phones by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            server.start()
        }
        port = server.port
        phones = server.phones
        val nsd = context.getSystemService(NsdManager::class.java)
        runCatching {
            nsd.registerService(
                NsdServiceInfo().apply { serviceName = "Heroic Fitness TV"; serviceType = "_talktofit._tcp."; this.port = server.port },
                NsdManager.PROTOCOL_DNS_SD, registration,
            )
        }
    }
    // The network may come up after the app, for example when the TV wakes.
    LaunchedEffect(Unit) {
        while (true) {
            address = withContext(Dispatchers.IO) { localAddress() }
            kotlinx.coroutines.delay(if (address == "?") 3_000 else 30_000)
        }
    }
    DisposableEffect(Unit) {
        val nsd = context.getSystemService(NsdManager::class.java)
        onDispose {
            server.stop()
            runCatching { nsd.unregisterService(registration) }
            Hub.plan.value = null
            Hub.status.value = Status()
        }
    }
    LaunchedEffect(plan) {
        running = false
        Hub.status.value = plan?.let { Status("ready", count = it.blocks.size) } ?: Status()
    }
    LaunchedEffect(Unit) {
        Hub.commands.collect {
            when (it) {
                "start" -> if (Hub.plan.value != null) running = true
                "quit" -> { running = false; Hub.plan.value = null }
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Page)) {
        val current = plan
        when {
            current != null && running -> WorkoutScreen(current.session, library, current.sex) { running = false; Hub.plan.value = null }
            current != null -> WorkoutPreview(current.session, current.sex, null, { running = true }, null, { Hub.plan.value = null })
            else -> Column(Modifier.fillMaxSize().safeDrawingPadding(), Arrangement.Center, Alignment.CenterHorizontally) {
                HeroicLogo(56.dp, Modifier.padding(bottom = 20.dp))
                Text("On your phone, open the app and choose Control TV", color = Quiet, fontSize = 22.sp)
                Text(code, color = Accent, fontSize = 96.sp, fontWeight = FontWeight.Bold)
                Text("Code", color = Quiet, fontSize = 18.sp)
                Text(
                    if (exercises.isEmpty()) "Loading..." else "If the TV is not found, enter $address",
                    color = Color(0xff8a95a3), fontSize = 18.sp,
                )
                if (phones > 0) {
                    Text(
                        "Paired phones connect by themselves. ${if (phones == 1) "1 phone" else "$phones phones"} paired.",
                        Modifier.padding(top = 24.dp), color = Color(0xff8a95a3), fontSize = 16.sp,
                    )
                    Pill("Forget paired phones", false, Modifier.padding(top = 8.dp)) { server.forgetAll(); phones = 0 }
                }
            }
        }
    }
}
