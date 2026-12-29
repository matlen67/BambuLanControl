package de.matlen.bambulancontrol

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

/** Only a user opt-in starts this service. No camera, no polling loop, no cloud. */
class PrintMonitorService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watcher: Job? = null
    private var backgroundTest: Job? = null
    private var shownText = ""
    private val manager: NotificationManager get() = requireNotNull(getSystemService(NotificationManager::class.java))

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            MonitorPreferences.setEnabled(this, false)
            stopSelf()
            return START_NOT_STICKY
        }
        channels()
        // Promote immediately, before reading encrypted configuration or making any network calls.
        try {
            val notification = ongoing(shownText.ifBlank { "Verbindung wird aufgebaut…" })
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                startForeground(ONGOING_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            else startForeground(ONGOING_ID, notification)
        } catch (_: Exception) {
            MonitorPreferences.setEnabled(this, false)
            stopSelf()
            return START_NOT_STICKY
        }
        val config = runCatching { ConfigStore(this).load() }.getOrNull()
        if (!MonitorPreferences.enabled(this) || !canNotify(this) || config == null) {
            MonitorPreferences.setEnabled(this, false)
            stopSelf()
            return START_NOT_STICKY
        }
        PrinterRuntime.configure(this, config)
        PrinterRuntime.setBackground(true)

        if (watcher == null) {
            watcher = serviceScope.launch {
                PrinterRuntime.session.collectLatest { session ->
                    if (session == null) {
                        MonitorPreferences.setEnabled(this@PrintMonitorService, false)
                        stopSelf()
                        return@collectLatest
                    }
                    val detector = PrintEventDetector()
                    session.telemetry.collect { telemetry ->
                        val text = when (telemetry.link) {
                            Link.ONLINE -> if (telemetry.receivedAt != null)
                                "Bambu Lab P1P · MQTT verbunden" else "Warte auf Druckerstatus…"
                            Link.ERROR -> "Nicht verbunden · warte auf Wiederverbindung"
                            Link.CONNECTING -> "Verbindung wird aufgebaut…"
                            Link.OFF -> "Warte auf Verbindung…"
                        }
                        if (text != shownText) {
                            shownText = text
                            runCatching { manager.notify(ONGOING_ID, ongoing(text)) }
                        }
                        if (telemetry.link == Link.ONLINE && telemetry.receivedAt != null) {
                            detector.accept(telemetry.status).forEach { event -> notifyEvent(event) }
                        }
                    }
                }
            }
        }
        if (intent?.action == ACTION_TEST_BACKGROUND) {
            backgroundTest?.cancel()
            backgroundTest = serviceScope.launch {
                delay(15_000)
                notifyEvent(PrintEvent(PrintEventKind.FINISHED, "Test · Hintergrundüberwachung",
                    "Der Hintergrunddienst läuft. Dies ist keine echte Druckermeldung."))
            }
        }
        // A system-initiated process kill may recreate this opted-in foreground service
        // with a null intent. The configuration and opt-in are rechecked above.
        // Explicit stopSelf()/stopService() and Android force-stop remain respected.
        return START_STICKY
    }

    override fun onDestroy() {
        serviceScope.cancel()
        PrinterRuntime.setBackground(false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun channels() = createChannels(manager)

    private fun openApp(): PendingIntent = PendingIntent.getActivity(this, 1,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun ongoing(text: String): Notification {
        val stop = PendingIntent.getService(this, 2,
            Intent(this, PrintMonitorService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL_MONITOR)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("BambuLanControl · Überwachung aktiv")
            .setContentText(text)
            .setContentIntent(openApp())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .addAction(Notification.Action.Builder(R.drawable.ic_notification, "Beenden", stop).build())
            .build()
    }

    private fun notifyEvent(event: PrintEvent) {
        runCatching { postEvent(this, event) }
    }

    companion object {
        private const val ACTION_START = "de.matlen.bambulancontrol.START_MONITOR"
        private const val ACTION_STOP = "de.matlen.bambulancontrol.STOP_MONITOR"
        private const val ACTION_TEST_BACKGROUND = "de.matlen.bambulancontrol.TEST_BACKGROUND"
        private const val CHANNEL_MONITOR = "printer_monitor"
        private const val CHANNEL_FINISH = "print_finished"
        private const val CHANNEL_ERROR = "printer_errors"
        private const val ONGOING_ID = 100
        private val eventId = AtomicInteger((System.currentTimeMillis() % 1_000_000_000L).toInt() + 1_000)

        private fun createChannels(manager: NotificationManager) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL_MONITOR, "Druckerüberwachung",
                NotificationManager.IMPORTANCE_LOW).apply { description = "Laufende lokale MQTT-Verbindung" })
            manager.createNotificationChannel(NotificationChannel(CHANNEL_FINISH, "Druck fertig",
                NotificationManager.IMPORTANCE_HIGH).apply { description = "Benachrichtigung nach erfolgreichem Druck" })
            manager.createNotificationChannel(NotificationChannel(CHANNEL_ERROR, "Druckerfehler",
                NotificationManager.IMPORTANCE_HIGH).apply { description = "Druckfehler und ernste HMS-Meldungen" })
        }

        /** Uses the same notification path and channels as actual printer events. */
        private fun postEvent(context: Context, event: PrintEvent): Boolean {
            if (!canNotify(context)) return false
            val manager = context.getSystemService(NotificationManager::class.java) ?: return false
            val channel = if (event.kind == PrintEventKind.ERROR) CHANNEL_ERROR else CHANNEL_FINISH
            if (manager.getNotificationChannel(channel)?.importance == NotificationManager.IMPORTANCE_NONE)
                return false
            val open = PendingIntent.getActivity(context, 1,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val notification = Notification.Builder(context, channel)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(event.title)
                .setContentText(event.detail)
                .setStyle(Notification.BigTextStyle().bigText(event.detail))
                .setContentIntent(open)
                .setAutoCancel(true)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setCategory(if (event.kind == PrintEventKind.ERROR) Notification.CATEGORY_ERROR else Notification.CATEGORY_STATUS)
                .build()
            manager.notify(eventId.incrementAndGet(), notification)
            return true
        }

        fun sendTest(context: Context, kind: PrintEventKind): Boolean {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return false
            createChannels(manager)
            val title = if (kind == PrintEventKind.FINISHED) "Test · Druck fertig" else "Test · Druckerfehler"
            return postEvent(context, PrintEvent(kind, title, "Testbenachrichtigung – keine echte Druckermeldung."))
        }

        /** Schedule a one-off test inside the actual service, not in the Activity. */
        fun testBackground(context: Context) {
            check(PrinterRuntime.background.value && MonitorPreferences.enabled(context))
            check(canNotify(context))
            context.startForegroundService(Intent(context, PrintMonitorService::class.java).setAction(ACTION_TEST_BACKGROUND))
        }

        fun canNotify(context: Context): Boolean {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                return false
            return context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true
        }

        /** Call only from the visible Activity. */
        fun start(context: Context) {
            check(canNotify(context))
            MonitorPreferences.setEnabled(context, true)
            try {
                context.startForegroundService(Intent(context, PrintMonitorService::class.java).setAction(ACTION_START))
            } catch (e: Exception) {
                MonitorPreferences.setEnabled(context, false)
                throw e
            }
        }

        fun stop(context: Context) {
            MonitorPreferences.setEnabled(context, false)
            context.stopService(Intent(context, PrintMonitorService::class.java))
        }
    }
}

object MonitorPreferences {
    private fun prefs(context: Context) =
        context.getSharedPreferences("print_monitor", Context.MODE_PRIVATE)

    fun enabled(context: Context): Boolean = prefs(context).getBoolean("enabled", false)
    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("enabled", enabled).apply()
    }
}
