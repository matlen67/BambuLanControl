package de.matlen.bambulancontrol

import android.Manifest
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings as AndroidSettings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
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
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
    // Always read Compose state, even before PrinterRuntime.configure() has installed
    // the configured session. A conditional delegated read can leave a cold start
    // unsubscribed to the first session update until an unrelated UI action recomposes.
    val sharedSession = PrinterRuntime.session.collectAsState().value
    val session = if (PrinterRuntime.matches(config)) sharedSession else null
    val monitoring by PrinterRuntime.background.collectAsState()
    var monitorStarting by remember { mutableStateOf(false) }
    var monitorMessage by remember { mutableStateOf("") }

    fun startMonitor() {
        if (config == null) return
        monitorMessage = ""
        if (!PrintMonitorService.canNotify(context)) {
            monitorMessage = "Benachrichtigungen in den Android-Einstellungen erlauben."
            return
        }
        runCatching { PrintMonitorService.start(context) }
            .onSuccess { monitorStarting = true }
            .onFailure { monitorMessage = "Hintergrundüberwachung konnte nicht gestartet werden." }
    }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startMonitor()
        else monitorMessage = "Benachrichtigungen wurden nicht erlaubt. Überwachung nicht gestartet."
    }
    fun toggleMonitor(enabled: Boolean) {
        if (!enabled) {
            monitorStarting = false
            monitorMessage = ""
            PrintMonitorService.stop(context)
        } else if (PrintMonitorService.canNotify(context)) {
            startMonitor()
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else monitorMessage = "Benachrichtigungen in den Android-Einstellungen erlauben."
    }

    fun testNotification(kind: PrintEventKind) {
        monitorMessage = runCatching { PrintMonitorService.sendTest(context, kind) }
            .fold(
                onSuccess = { if (it) "Testbenachrichtigung gesendet." else "Benachrichtigungskanal oder Berechtigung deaktiviert." },
                onFailure = { "Testbenachrichtigung konnte nicht gesendet werden." }
            )
    }

    fun testBackground() {
        monitorMessage = runCatching { PrintMonitorService.testBackground(context) }
            .fold(
                onSuccess = { "Test läuft: App jetzt schließen. Meldung nach 15 Sekunden." },
                onFailure = { "Bitte zuerst die Hintergrundüberwachung aktivieren." }
            )
    }

    fun openAppDetails() {
        val intent = Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS,
            android.net.Uri.fromParts("package", context.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    fun openNotificationSettings() {
        val intent = Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(AndroidSettings.EXTRA_APP_PACKAGE, context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    LaunchedEffect(monitorStarting, monitoring) {
        if (monitoring) { monitorStarting = false; monitorMessage = "" }
        else if (monitorStarting) {
            delay(5_000)
            if (!PrinterRuntime.background.value) {
                monitorStarting = false
                monitorMessage = "Überwachung konnte nicht gestartet werden. Berechtigung prüfen."
            }
        }
    }

    LaunchedEffect(config) {
        PrinterRuntime.configure(context, config)
        if (config == null) PrintMonitorService.stop(context)
    }
    LaunchedEffect(owner, config) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            PrinterRuntime.visibleStarted()
            try {
                // A previously enabled service may be restarted when the user visibly opens the app.
                if (config != null && MonitorPreferences.enabled(context) && !PrinterRuntime.background.value)
                    startMonitor()
                awaitCancellation()
            } finally {
                PrinterRuntime.visibleStopped()
            }
        }
    }
    LaunchedEffect(session, owner, cameraEnabled, settings) {
        if (cameraEnabled && !settings) session?.let { s ->
            owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { s.streamCamera() }
        }
    }
    val telemetry = key(session) { session?.telemetry?.collectAsState()?.value ?: Telemetry() }
    val camera = key(session) { session?.camera?.collectAsState()?.value ?: CameraState() }
    val command = key(session) { session?.command?.collectAsState()?.value ?: CommandFeedback() }
    val scope = rememberCoroutineScope()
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
            if (settings) Settings(config, error, monitoring || monitorStarting, monitorMessage,
                ::toggleMonitor, ::openNotificationSettings, ::testNotification, ::testBackground, ::openAppDetails,
                onCancel = if (config != null) ({ settings = false }) else null,
                onSave = { next ->
                    runCatching { store.save(next) }.onSuccess {
                        config = next; error = ""; settings = false
                    }.onFailure { error = "Einstellungen konnten nicht verschlüsselt gespeichert werden." }
                },
                onClear = {
                    runCatching { store.clear() }.onSuccess {
                        PrintMonitorService.stop(context)
                        monitorStarting = false; monitorMessage = ""
                        config = null; error = ""; fullscreen = false
                    }.onFailure { error = "Einstellungen konnten nicht gelöscht werden." }
                })
            else Dashboard(config!!, telemetry, camera, cameraEnabled, { cameraEnabled = it },
                { fullscreen = true }, command, { session?.retryMqttIfOffline() }, { action, expected ->
                    session?.let { current -> scope.launch { current.send(action, expected) } }
                })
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
private fun Settings(config: PrinterConfig?, storageError: String, monitoring: Boolean,
                     monitorMessage: String, toggleMonitor: (Boolean) -> Unit, openNotificationSettings: () -> Unit,
                     testNotification: (PrintEventKind) -> Unit, testBackground: () -> Unit, openAppDetails: () -> Unit,
                     onCancel: (() -> Unit)?,
                     onSave: (PrinterConfig) -> Unit, onClear: () -> Unit) {
    val isDebugBuild = (LocalContext.current.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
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
        if (config != null) PanelCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Benachrichtigungen", fontWeight = FontWeight.SemiBold)
                    Text("Druck fertig und Druckerfehler", color = Muted, fontSize = 12.sp)
                }
                Switch(checked = monitoring, onCheckedChange = toggleMonitor)
            }
            Text("Die lokale MQTT-Verbindung bleibt bei geschlossenem Bildschirm aktiv. Kamera nur im Vordergrund.",
                color = Muted, fontSize = 12.sp)
            if (monitorMessage.isNotBlank()) Text(monitorMessage, color = Warn, fontSize = 12.sp)
            if (isDebugBuild) {
                TextButton(onClick = { testNotification(PrintEventKind.FINISHED) }) { Text("Druckende testen") }
                TextButton(onClick = { testNotification(PrintEventKind.ERROR) }) { Text("Fehlermeldung testen") }
                TextButton(onClick = testBackground, enabled = monitoring) { Text("Hintergrundtest (15 Sekunden)") }
            }
            TextButton(onClick = openNotificationSettings) { Text("Android-Benachrichtigungen") }
            Text("Wenn die Überwachungsmeldung beim Schließen verschwindet, prüfe die Akku-Einstellungen (z. B. Keine Einschränkungen bei HyperOS).",
                color = Muted, fontSize = 12.sp)
            TextButton(onClick = openAppDetails) { Text("Android-App- und Akku-Einstellungen") }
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
                      cameraEnabled: Boolean, toggleCamera: (Boolean) -> Unit, full: () -> Unit,
                      command: CommandFeedback, retryMqtt: () -> Unit,
                      send: (PrinterAction, Telemetry) -> Unit) {
    val live = telemetry.link == Link.ONLINE && telemetry.receivedAt != null
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var elapsedNow by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            elapsedNow = SystemClock.elapsedRealtime()
            delay(1_000)
        }
    }
    val cameraLive = cameraEnabled && camera.link == Link.ONLINE && camera.frame != null &&
        camera.frameReceivedAt?.let { (elapsedNow - it).coerceAtLeast(0L) < 12_000L } == true
    val age = telemetry.receivedAt?.let { ((now - it) / 1000).coerceAtLeast(0) }
    val s = if (live) telemetry.status else PrinterStatus()
    val statusText = when (telemetry.link) {
        Link.ONLINE -> if (live) "MQTT verbunden" else "Warte auf Statusdaten"
        Link.CONNECTING -> "Verbindung wird aufgebaut"
        Link.ERROR -> "Nicht verbunden · neuer Versuch folgt"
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
            if (telemetry.link == Link.ERROR) TextButton(onClick = retryMqtt) { Text("Jetzt verbinden") }
        }
        PanelCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Live-Kamera", fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(8.dp))
                val cameraStatus = if (cameraLive) "Kamera live" else if (!cameraEnabled) "Kamera ausgeschaltet" else "Kein aktuelles Kamerabild"
                Box(Modifier.size(10.dp)
                    .background(if (cameraLive) Mint else Color(0xFFEF5350), CircleShape)
                    .semantics { contentDescription = cameraStatus })
                Spacer(Modifier.weight(1f))
                if (camera.frame != null) IconButton(onClick = full) { Icon(Icons.Default.Fullscreen, "Vollbild") }
                Switch(checked = cameraEnabled, onCheckedChange = toggleCamera)
            }
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)).background(Color(0xFF0A0E12)),
                contentAlignment = Alignment.Center) {
                val frame = camera.frame
                if (cameraEnabled && frame != null) {
                    Image(frame.asImageBitmap(), "Kamerabild des Druckers", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                } else {
                    Text(if (!cameraEnabled) "Kamera ausgeschaltet" else camera.message.ifBlank { "Warte auf Kamerabild…" },
                        color = Muted, modifier = Modifier.padding(14.dp))
                }
            }
        }
        ControlPanel(telemetry, age, command, send)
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
        if (s.ams.units.isNotEmpty()) {
            s.ams.units.values.sortedBy { it.id }.forEach { unit -> AmsPanel(unit, s.ams) }
        } else if (live) PanelCard {
            Text("AMS", fontWeight = FontWeight.SemiBold)
            Text(if (s.ams.reported) "Kein unterstütztes AMS erkannt" else "Warte auf AMS-Daten…", color = Muted, fontSize = 13.sp)
        }
        if (s.error != null && s.error != 0L) PanelCard {
            Text("Druckerfehler", color = ErrorColor)
            Text("Code: 0x" + s.error.toString(16).uppercase(), color = Muted)
        }
    }
}

@Composable
private fun ControlPanel(telemetry: Telemetry, age: Long?, command: CommandFeedback,
                         send: (PrinterAction, Telemetry) -> Unit) {
    val online = telemetry.link == Link.ONLINE && telemetry.connectionId != null
    val current = telemetry.status
    val available = online && !command.pending
    val printAvailable = available && age != null && age <= 90L
    var stopSnapshot by remember(telemetry.connectionId) { mutableStateOf<Telemetry?>(null) }
    LaunchedEffect(stopSnapshot) {
        if (stopSnapshot != null) { delay(30_000); stopSnapshot = null }
    }

    PanelCard {
        Text("Steuerung", fontWeight = FontWeight.SemiBold)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Lightbulb, contentDescription = null,
                tint = if (current.lightOn == true && online) Warn else Muted, modifier = Modifier.size(24.dp))
            Column(Modifier.padding(start = 9.dp).weight(1f)) {
                Text("Beleuchtung", style = MaterialTheme.typography.bodyMedium)
                Text(if (!online) "—" else when (current.lightOn) {
                    true -> "An"; false -> "Aus"; null -> "Status unbekannt"
                }, color = Muted, fontSize = 12.sp)
            }
            FilledTonalButton(onClick = { send(PrinterAction.LIGHT_ON, telemetry) },
                enabled = available && PrinterAction.LIGHT_ON.allowed(current),
                colors = ButtonDefaults.filledTonalButtonColors(containerColor = Mint, contentColor = Bg),
                contentPadding = PaddingValues(horizontal = 13.dp)) { Text("Ein") }
            Spacer(Modifier.width(6.dp))
            OutlinedButton(onClick = { send(PrinterAction.LIGHT_OFF, telemetry) },
                enabled = available && PrinterAction.LIGHT_OFF.allowed(current),
                contentPadding = PaddingValues(horizontal = 13.dp)) { Text("Aus") }
        }
        HorizontalDivider(color = Muted.copy(alpha = 0.18f))
        val resume = current.state == "PAUSE"
        val primary = if (resume) PrinterAction.RESUME else PrinterAction.PAUSE
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { send(primary, telemetry) },
                enabled = printAvailable && primary.allowed(current), modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp)) {
                Icon(if (resume) Icons.Default.PlayArrow else Icons.Default.Pause, null, Modifier.size(19.dp))
                Spacer(Modifier.width(5.dp))
                Text(if (resume) "Fortsetzen" else "Pausieren", fontSize = 13.sp)
            }
            OutlinedButton(onClick = { stopSnapshot = telemetry },
                enabled = printAvailable && PrinterAction.STOP.allowed(current), modifier = Modifier.weight(1f),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = ErrorColor),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp)) {
                Icon(Icons.Default.Stop, null, Modifier.size(19.dp))
                Spacer(Modifier.width(5.dp))
                Text("Abbrechen", fontSize = 13.sp)
            }
        }
        if (online && (age == null || age > 90L))
            Text("Drucksteuerung wartet auf aktuelle Statusdaten.", color = Muted, fontSize = 12.sp)
        if (command.message.isNotBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (command.pending) {
                    CircularProgressIndicator(modifier = Modifier.size(17.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(7.dp))
                }
                Text(command.message, color = when (command.phase) {
                    CommandPhase.CONFIRMED -> Mint
                    CommandPhase.REJECTED -> ErrorColor
                    CommandPhase.UNCONFIRMED -> Warn
                    else -> Muted
                }, fontSize = 12.sp)
            }
        }
    }

    stopSnapshot?.let { captured ->
        AlertDialog(onDismissRequest = { stopSnapshot = null },
            title = { Text("Druck wirklich abbrechen?") },
            text = { Text((captured.status.file?.let { "$it\n\n" } ?: "") +
                "Der aktuelle Druck wird beendet und kann anschließend nicht normal fortgesetzt werden.") },
            confirmButton = {
                TextButton(onClick = {
                    stopSnapshot = null
                    // The session rechecks the captured job and connection before publishing.
                    send(PrinterAction.STOP, captured)
                }, enabled = printAvailable && current.samePrintAs(captured.status) &&
                    PrinterAction.STOP.allowed(current)) {
                    Text("Druck abbrechen", color = ErrorColor)
                }
            },
            dismissButton = { TextButton(onClick = { stopSnapshot = null }) { Text("Zurück") } })
    }
}

@Composable
private fun AmsPanel(unit: AmsUnit, status: AmsStatus) {
    PanelCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(unit.modelName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("Einheit ${'A' + unit.id}", color = Muted, fontSize = 12.sp)
            }
            if (status.activeTray == 254) Text("Externe Spule", color = Muted, fontSize = 12.sp)
            else if (status.activeTray == 255) Text("Keine Spule aktiv", color = Muted, fontSize = 12.sp)
            else if (status.activeTray != null && status.activeTray / 4 == unit.id && status.isActive(unit.id, status.activeTray % 4)) {
                Text("Aktiv: ${'A' + unit.id}${status.activeTray % 4 + 1}", color = Mint, fontSize = 12.sp)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (slot in 0..3) {
                val tray = unit.trays[slot] ?: AmsTray(slot)
                TrayCard(tray, "${'A' + unit.id}${slot + 1}", status.isActive(unit.id, slot), Modifier.weight(1f))
            }
        }
        HorizontalDivider(color = Muted.copy(alpha = 0.18f))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Temperatur", color = Muted, fontSize = 12.sp)
                Text(temperature(unit.temperature), color = Mint, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            }
            Column(Modifier.weight(1f)) {
                Text("Luftfeuchtigkeit", color = Muted, fontSize = 12.sp)
                val percent = unit.humidityPercent?.let { NumberFormat.getNumberInstance(Locale.GERMANY)
                    .apply { maximumFractionDigits = 1 }.format(it) + " %" }
                Text(percent ?: unit.humidityLevel?.let { "Stufe $it/5" } ?: "—",
                    color = Mint, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                unit.humidityLevel?.let {
                    Text(if (percent != null) "Stufe $it/5 · 1 = trocken" else "1 = trocken, 5 = feucht",
                        color = Muted, fontSize = 11.sp)
                }
            }
        }
        if (unit.model == 3 || unit.dryingMinutes != null) {
            HorizontalDivider(color = Muted.copy(alpha = 0.18f))
            val dryingLabel = when (unit.dryingState) {
                0 -> if ((unit.dryingMinutes ?: 0) > 0) "Aktivität nicht bestätigt" else "Kein aktiver Status"
                1 -> "Vorbereitung"
                2 -> "Trocknet"
                3 -> "Kühlt ab"
                null -> "Status unbekannt"
                else -> "Statuscode ${unit.dryingState}"
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Trocknung", color = Muted, fontSize = 12.sp)
                    Text(dryingLabel, color = if (unit.dryingState == 2) Mint else Muted, fontWeight = FontWeight.Medium)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("Gemeldete Restzeit", color = Muted, fontSize = 11.sp)
                    Text(duration(unit.dryingMinutes), color = Mint, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
private fun TrayCard(tray: AmsTray, label: String, active: Boolean, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(12.dp)
    val color = tray.rgb?.takeIf { tray.present != false }?.let { Color((0xFF000000L or it).toInt()) }
    Column(
        modifier.clip(shape).background(Bg).border(1.dp, if (active) Mint else Muted.copy(alpha = 0.18f), shape)
            .padding(vertical = 9.dp, horizontal = 3.dp).heightIn(min = 114.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(label, color = if (active) Mint else Muted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Canvas(Modifier.size(42.dp)) {
            val radius = size.minDimension * 0.43f
            if (color != null) {
                drawCircle(color, radius)
                drawCircle(Muted.copy(alpha = 0.8f), radius, style = Stroke(width = 1.5.dp.toPx()))
                drawCircle(Bg, radius * 0.34f)
                drawCircle(Muted, radius * 0.34f, style = Stroke(width = 1.dp.toPx()))
            } else {
                drawCircle(Muted.copy(alpha = 0.45f), radius, style = Stroke(width = 2.dp.toPx()))
                drawCircle(Muted.copy(alpha = 0.45f), radius * 0.31f, style = Stroke(width = 1.5.dp.toPx()))
            }
        }
        Text(when {
            tray.present == false -> "Leer"
            tray.material != null -> tray.material
            tray.present == true -> "Unbekannt"
            else -> "—"
        }, fontWeight = FontWeight.Medium, fontSize = 12.sp, maxLines = 2,
            textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis)
        if (tray.present != false && tray.name != null && !tray.name.equals(tray.material, ignoreCase = true)) {
            Text(tray.name, color = Muted, fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center)
        }
        if (active) Text("Aktiv", color = Mint, fontSize = 10.sp, fontWeight = FontWeight.Bold)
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
