package de.matlen.bambulancontrol

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken
import org.eclipse.paho.client.mqttv3.MqttCallback
import org.eclipse.paho.client.mqttv3.MqttClient
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttException
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import org.json.JSONObject
import java.io.DataInputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket

enum class Link { OFF, CONNECTING, ONLINE, ERROR }
data class Telemetry(val link: Link = Link.OFF, val status: PrinterStatus = PrinterStatus(),
                     val receivedAt: Long? = null, val message: String = "")
data class CameraState(val link: Link = Link.OFF, val frame: Bitmap? = null, val message: String = "")

class PrinterSession(private val context: Context, private val config: PrinterConfig) {
    private val _telemetry = MutableStateFlow(Telemetry())
    val telemetry = _telemetry.asStateFlow()
    private val _camera = MutableStateFlow(CameraState())
    val camera = _camera.asStateFlow()

    private fun failure(e: Exception): String {
        val causes = generateSequence<Throwable>(e) { it.cause }.take(8).toList()
        return when {
            causes.any { it is SSLException || it is java.security.cert.CertificateException } ->
                "TLS-Zertifikat prüfen: Seriennummer, Firmware und Uhrzeit."
            e is MqttException && e.reasonCode in listOf(4, 5) ->
                "Anmeldung fehlgeschlagen. LAN Access Code und Developer Mode prüfen."
            causes.any { it is SocketTimeoutException } -> "Zeitüberschreitung. Drucker und WLAN prüfen."
            else -> "Verbindung fehlgeschlagen. IP, WLAN und LAN-/Developer Mode prüfen."
        }
    }

    suspend fun monitor() = withContext(Dispatchers.IO) {
        var backoff = 2_000L
        var lastFullRequest = 0L
        try {
            while (currentCoroutineContext().isActive) {
                val active = AtomicBoolean(true)
                var client: MqttClient? = null
                _telemetry.value = Telemetry(Link.CONNECTING)
                try {
                    val topic = "device/${config.serial}/report"
                    val mqtt = MqttClient("ssl://${config.ip}:8883",
                        "blc-" + UUID.randomUUID().toString().take(16), MemoryPersistence())
                    client = mqtt
                    mqtt.setTimeToWait(12_000)
                    mqtt.setCallback(object : MqttCallback {
                        override fun connectionLost(cause: Throwable?) {
                            if (active.get()) _telemetry.update { it.copy(link = Link.ERROR, message = "MQTT-Verbindung verloren") }
                        }
                        override fun deliveryComplete(token: IMqttDeliveryToken?) = Unit
                        override fun messageArrived(topicName: String, message: MqttMessage) {
                            if (!active.get() || topicName != topic || message.payload.size > 1_048_576) return
                            val report = runCatching { JSONObject(String(message.payload, Charsets.UTF_8)).optJSONObject("print") }
                                .getOrNull() ?: return
                            if (report.has("command") && report.optString("command") != "push_status") return
                            _telemetry.update { previous ->
                                if (active.get()) Telemetry(Link.ONLINE, previous.status.merge(report), System.currentTimeMillis())
                                else previous
                            }
                        }
                    })
                    val options = MqttConnectOptions().apply {
                        userName = "bblp"
                        password = config.code.toCharArray()
                        mqttVersion = MqttConnectOptions.MQTT_VERSION_3_1_1
                        isCleanSession = true
                        isAutomaticReconnect = false
                        connectionTimeout = 8
                        keepAliveInterval = 30
                        socketFactory = PrinterTls.factory(context, config.serial)
                        // The custom trust manager validates the CA and the printer serial (CN),
                        // rather than comparing the certificate with the numeric IPv4 address.
                        setHttpsHostnameVerificationEnabled(false)
                    }
                    mqtt.connect(options)
                    mqtt.subscribe(topic, 0)
                    _telemetry.update { it.copy(link = Link.ONLINE) }
                    var fullRequestedOnConnection = false
                    var sequence = 0
                    fun requestFull() {
                        val request = JSONObject().put("pushing", JSONObject()
                            .put("sequence_id", (sequence++).toString())
                            .put("command", "pushall").put("version", 1).put("push_target", 1))
                        mqtt.publish("device/${config.serial}/request", request.toString().toByteArray(Charsets.UTF_8), 0, false)
                        lastFullRequest = android.os.SystemClock.elapsedRealtime()
                        fullRequestedOnConnection = true
                    }
                    backoff = 2_000L
                    while (currentCoroutineContext().isActive && mqtt.isConnected) {
                        val sinceRequest = android.os.SystemClock.elapsedRealtime() - lastFullRequest
                        // Request the initial snapshot once per connection, but throttle rapid reconnects.
                        if (!fullRequestedOnConnection && (lastFullRequest == 0L || sinceRequest >= 30_000L)) {
                            requestFull()
                        } else if (_telemetry.value.receivedAt == null && sinceRequest >= 300_000L) {
                            requestFull()
                        }
                        delay(1_000)
                    }
                    _telemetry.update { it.copy(link = Link.ERROR, message = "MQTT-Verbindung verloren") }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _telemetry.value = Telemetry(Link.ERROR, message = failure(e))
                } finally {
                    active.set(false)
                    client?.let {
                        runCatching { if (it.isConnected) it.disconnectForcibly(0, 1000, false) }
                        runCatching { it.close(true) }
                    }
                }
                delay(backoff)
                backoff = (backoff * 2).coerceAtMost(30_000)
            }
        } finally {
            _telemetry.value = Telemetry()
        }
    }

    suspend fun streamCamera() = withContext(Dispatchers.IO) {
        var backoff = 2_000L
        try {
            while (currentCoroutineContext().isActive) {
                _camera.value = CameraState(Link.CONNECTING)
                try {
                    val factory = PrinterTls.factory(context, config.serial)
                    Socket().use { raw ->
                        raw.connect(InetSocketAddress(config.ip, 6000), 8_000)
                        raw.soTimeout = 12_000
                        (factory.createSocket(raw, config.serial, 6000, true) as SSLSocket).use { tls ->
                            tls.soTimeout = 12_000
                            tls.startHandshake()
                            tls.outputStream.apply { write(CameraProtocol.authentication(config.code)); flush() }
                            val input = DataInputStream(tls.inputStream.buffered())
                            while (currentCoroutineContext().isActive) {
                                val jpeg = CameraProtocol.readFrame(input)
                                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
                                if (bounds.outWidth !in 1..3840 || bounds.outHeight !in 1..2160)
                                    throw java.io.IOException("Unsupported frame dimensions")
                                val frame = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
                                    ?: throw java.io.IOException("JPEG decoding failed")
                                _camera.value = CameraState(Link.ONLINE, frame)
                                backoff = 2_000
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _camera.value = CameraState(Link.ERROR, message = if (e is SocketTimeoutException)
                        "Kein Kamerabild. Kamera vorhanden und aktiv? Andere Liveansicht schließen." else failure(e))
                }
                delay(backoff)
                backoff = (backoff * 2).coerceAtMost(30_000)
            }
        } finally {
            _camera.value = CameraState()
        }
    }
}
