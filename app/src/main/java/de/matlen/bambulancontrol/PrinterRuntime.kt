package de.matlen.bambulancontrol

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Process-local owner of the single MQTT session.
 * Activity and foreground service both run their lifecycle callbacks on the main thread.
 * collectLatest waits for the old monitor to finish cancellation before starting another.
 */
object PrinterRuntime {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var config: PrinterConfig? = null
    private var visibleClients = 0
    private val _session = MutableStateFlow<PrinterSession?>(null)
    val session = _session.asStateFlow()
    private val _background = MutableStateFlow(false)
    val background = _background.asStateFlow()
    private val desired = MutableStateFlow<PrinterSession?>(null)

    init {
        scope.launch { desired.collectLatest { current -> current?.monitor() } }
    }

    fun matches(next: PrinterConfig?): Boolean =
        config?.ip == next?.ip && config?.serial == next?.serial && config?.code == next?.code

    fun configure(context: Context, next: PrinterConfig?) {
        if (matches(next)) return
        config = next
        _session.value = next?.let { PrinterSession(context.applicationContext, it) }
        reconcile()
    }

    fun visibleStarted() {
        visibleClients++
        reconcile()
        _session.value?.retryMqttIfOffline()
    }

    fun visibleStopped() {
        visibleClients = (visibleClients - 1).coerceAtLeast(0)
        reconcile()
    }

    fun setBackground(active: Boolean) {
        _background.value = active
        reconcile()
    }

    private fun reconcile() {
        desired.value = if (visibleClients > 0 || _background.value) _session.value else null
    }
}
