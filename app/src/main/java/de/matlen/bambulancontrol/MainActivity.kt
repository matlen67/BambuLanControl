package de.matlen.bambulancontrol

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import java.text.NumberFormat
import java.util.Locale

private val Bg = Color(0xFF10171E)
private val Panel = Color(0xFF1D2A34)
private val Mint = Color(0xFF36B79E)
private val Muted = Color(0xFFA8B5C2)
private val Warn = Color(0xFFFFCB79)
private val ErrorColor = Color(0xFFFF9A9A)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Mint, onPrimary = Bg, background = Bg, surface = Panel,
                onBackground = Color(0xFFF1F5F9), onSurface = Color(0xFFF1F5F9),
                onSurfaceVariant = Muted, error = ErrorColor
            )) { LanApp() }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LanApp() {
    val context = LocalContext.current.applicationContext
    val owner = LocalLifecycleOwner.current
    val store = remember { ConfigStore(context) }
    val initial = remember { runCatching { store.load() } }
    var config by remember { mutableStateOf(initial.getOrNull()) }
    var settings by remember { mutableStateOf(config == null) }
    var cameraEnabled by remember { mutableStateOf(true) }
    var fullscreen by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(if (initial.isFailure) "Gespeicherte Einstellungen nicht lesbar. Bitte neu eingeben." else "") }
    val session = remember(config) { config?.let { PrinterSession(context, it) } }

    LaunchedEffect(session, owner) {
        session?.let { s -> owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { s.monitor() } }
    }
    LaunchedEffect(session, owner, cameraEnabled, settings) {
        if (cameraEnabled && !settings) session?.let { s ->
            owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { s.streamCamera() }
        }
    }
    val telemetry = key(session) { session?.telemetry?.collectAsState()?.value ?: Telemetry() }
    val camera = key(session) { session?.camera?.collectAsState()?.value ?: CameraState() }
    BackHandler(settings && config != null) { settings = false }

    Scaffold(
        containerColor = Bg,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = { Text("BambuLanControl") },
                navigationIcon = {
                    if (settings && config != null) IconButton(onClick = { settings = false }) {
                        Icon(Icons.Default.ArrowBack, "Zurück")
                    }
                },
                actions = {
                    if (!settings) IconButton(onClick = { settings = true }) {
                        Icon(Icons.Default.Settings, "Einstellungen")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Bg)
            )
        }
    ) { inset ->
        Column(Modifier.fillMaxSize().padding(inset).padding(horizontal = 16.dp)) {
            if (settings) Settings(config, error, onCancel = if (config != null) ({ settings = false }) else null,
                onSave = { next ->
                    runCatching { store.save(next) }.onSuccess {
                        config = next; error = ""; settings = false
                    }.onFailure { error = "Einstellungen konnten nicht verschlüsselt gespeichert werden." }
                },
                onClear = {
                    runCatching { store.clear() }.onSuccess {
                        config = null; error = ""; fullscreen = false
                    }.onFailure { error = "Einstellungen konnten nicht gelöscht werden." }
                })
            else Dashboard(config!!, telemetry, camera, cameraEnabled, { cameraEnabled = it },
                { fullscreen = true })
        }
    }
    if (fullscreen && !settings && cameraEnabled) Dialog(onDismissRequest = { fullscreen = false },
        properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(color = Bg, modifier = Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Kamera", modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = { fullscreen = false }) { Text("Schließen") }
                }
                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    camera.frame?.let {
                        Image(it.asImageBitmap(), "Aktuelles Kamerabild", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    } ?: Text(camera.message.ifBlank { "Warte auf Kamerabild…" }, color = Muted)
                }
            }
        }
    }
}

@Composable
private fun Settings(config: PrinterConfig?, storageError: String, onCancel: (() -> Unit)?,
                     onSave: (PrinterConfig) -> Unit, onClear: () -> Unit) {
    var ip by remember(config) { mutableStateOf(config?.ip.orEmpty()) }
    var serial by remember(config) { mutableStateOf(config?.serial.orEmpty()) }
    var code by remember(config) { mutableStateOf(config?.code.orEmpty()) }
    var showCode by remember { mutableStateOf(false) }
    var validation by remember { mutableStateOf("") }
    var confirmClear by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding(),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Drucker verbinden", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Text("Aktiviere LAN-Only und, falls vorhanden, den Developer Mode. Dein Smartphone muss den Drucker im lokalen Netzwerk erreichen können.", color = Muted)
        OutlinedTextField(ip, { ip = it }, Modifier.fillMaxWidth(), label = { Text("IP-Adresse") },
            placeholder = { Text("192.168.178.100") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
        OutlinedTextField(serial, { serial = it }, Modifier.fillMaxWidth(), label = { Text("Seriennummer") }, singleLine = true)
        OutlinedTextField(code, { code = it }, Modifier.fillMaxWidth(), label = { Text("LAN Access Code") }, singleLine = true,
            visualTransformation = if (showCode) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            trailingIcon = { TextButton(onClick = { showCode = !showCode }) { Text(if (showCode) "Verbergen" else "Zeigen") } })
        if (validation.isNotBlank()) Text(validation, color = ErrorColor)
        if (storageError.isNotBlank()) Text(storageError, color = ErrorColor)
        Button(onClick = {
            val next = PrinterConfig(ip.trim(), serial.trim(), code.trim())
            validation = next.validationError().orEmpty()
            if (validation.isBlank()) onSave(next)
        }, modifier = Modifier.fillMaxWidth()) { Text("Speichern und verbinden") }
        if (onCancel != null) OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("Zurück") }
        if (config != null || storageError.isNotBlank()) TextButton(onClick = { confirmClear = true }) {
            Text("Gespeicherte Verbindung löschen", color = ErrorColor)
        }
        Text("Die Zugangsdaten bleiben verschlüsselt auf diesem Gerät. Es wird keine Cloud-Verbindung hergestellt.", color = Muted, fontSize = 13.sp)
    }
    if (confirmClear) AlertDialog(onDismissRequest = { confirmClear = false },
        title = { Text("Verbindung löschen?") }, text = { Text("IP-Adresse, Seriennummer und Zugangscode werden entfernt.") },
        confirmButton = { TextButton(onClick = { confirmClear = false; onClear(); ip = ""; serial = ""; code = "" }) { Text("Löschen", color = ErrorColor) } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Abbrechen") } })
}

@Composable
private fun Dashboard(config: PrinterConfig, telemetry: Telemetry, camera: CameraState,
                      cameraEnabled: Boolean, toggleCamera: (Boolean) -> Unit, full: () -> Unit) {
    val live = telemetry.link == Link.ONLINE && telemetry.receivedAt != null
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1000) } }
    val age = telemetry.receivedAt?.let { ((now - it) / 1000).coerceAtLeast(0) }
    val s = if (live) telemetry.status else PrinterStatus()
    val statusText = when (telemetry.link) {
        Link.ONLINE -> if (live) "MQTT verbunden" else "Warte auf Statusdaten"
        Link.CONNECTING -> "Verbindung wird aufgebaut"
        Link.ERROR -> "Nicht verbunden"
        Link.OFF -> "Getrennt"
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PanelCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Print, contentDescription = null, tint = Mint, modifier = Modifier.size(30.dp))
                Column(Modifier.padding(start = 10.dp).weight(1f)) {
                    Text("Bambu Lab P1P", style = MaterialTheme.typography.titleMedium)
                    Text(config.ip, style = MaterialTheme.typography.bodySmall, color = Muted)
                    Text(statusText, style = MaterialTheme.typography.bodySmall, color = if (live) Mint else Warn)
                }
            }
            if (age != null && live) Text("Letzter Status: vor ${age} s", color = if (age > 90) Warn else Muted, fontSize = 12.sp)
            if (telemetry.message.isNotBlank()) Text(telemetry.message, color = Warn, fontSize = 12.sp)
        }
        PanelCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Live-Kamera", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (camera.frame != null) IconButton(onClick = full) { Icon(Icons.Default.Fullscreen, "Vollbild") }
                Switch(checked = cameraEnabled, onCheckedChange = toggleCamera)
            }
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)).background(Color(0xFF0A0E12)),
                contentAlignment = Alignment.Center) {
                val frame = camera.frame
                if (cameraEnabled && frame != null) {
                    Image(frame.asImageBitmap(), "Kamerabild des Druckers", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    Surface(color = Bg.copy(alpha = .85f), shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.align(Alignment.TopStart).padding(8.dp)) {
                        Text("● LIVE", color = Mint, fontSize = 11.sp, modifier = Modifier.padding(6.dp))
                    }
                } else {
                    Text(if (!cameraEnabled) "Kamera ausgeschaltet" else camera.message.ifBlank { "Warte auf Kamerabild…" },
                        color = Muted, modifier = Modifier.padding(14.dp))
                }
            }
        }
        PanelCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stateLabel(s.state), color = Mint, fontWeight = FontWeight.SemiBold)
                    Text(s.file ?: "Kein Druckauftrag bekannt", color = Muted, fontSize = 13.sp)
                }
                Text(s.progress?.let { "$it %" } ?: "—", color = Mint, fontSize = 30.sp, fontWeight = FontWeight.Bold)
            }
            if (s.progress != null) LinearProgressIndicator(progress = { s.progress / 100f },
                modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(8.dp)),
                color = Mint, trackColor = Bg)
            else LinearProgressIndicator(progress = { 0f }, modifier = Modifier.fillMaxWidth().height(7.dp),
                color = Mint, trackColor = Bg)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Metric("Restzeit", duration(s.remainingMinutes), Modifier.weight(1f))
            Metric("Schicht", "${s.layer ?: "—"} / ${s.totalLayers ?: "—"}", Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Metric("Düse", temperature(s.nozzle), Modifier.weight(1f), "Soll: " + temperature(s.nozzleTarget))
            Metric("Druckbett", temperature(s.bed), Modifier.weight(1f), "Soll: " + temperature(s.bedTarget))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Metric("Bauteillüfter", s.fan?.let { "$it %" } ?: "—", Modifier.weight(1f))
            Metric("Geschwindigkeit", when(s.speed) { 1 -> "Leise"; 2 -> "Standard"; 3 -> "Sport"; 4 -> "Turbo"; else -> "—" },
                Modifier.weight(1f))
        }
        if (s.error != null && s.error != 0L) PanelCard {
            Text("Druckerfehler", color = ErrorColor)
            Text("Code: 0x" + s.error.toString(16).uppercase(), color = Muted)
        }
    }
}

@Composable
private fun PanelCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Card(modifier = modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Panel)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp), content = content)
    }
}
@Composable
private fun Metric(label: String, value: String, modifier: Modifier = Modifier, detail: String? = null) {
    PanelCard(modifier) {
        Text(label, color = Muted, fontSize = 12.sp)
        Text(value, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = Mint)
        if (detail != null) Text(detail, color = Muted, fontSize = 12.sp)
    }
}
private fun stateLabel(value: String?) = when(value) {
    "IDLE" -> "Bereit"; "RUNNING" -> "Druck läuft"; "PAUSE" -> "Pausiert"
    "FINISH" -> "Druck fertig"; "FAILED" -> "Druck fehlgeschlagen"; "PREPARE" -> "Vorbereitung"
    null -> "Status unbekannt"; else -> value
}
private fun temperature(value: Double?): String = value?.let {
    NumberFormat.getNumberInstance(Locale.GERMANY).apply { maximumFractionDigits = 1 }.format(it) + " °C"
} ?: "—"
private fun duration(minutes: Int?): String = minutes?.let {
    if (it >= 60) "${it / 60} h ${it % 60} min" else "$it min"
} ?: "—"
