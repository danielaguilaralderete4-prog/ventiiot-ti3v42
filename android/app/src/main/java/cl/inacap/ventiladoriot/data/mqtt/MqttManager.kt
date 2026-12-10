package cl.inacap.ventiladoriot.data.mqtt

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import cl.inacap.ventiladoriot.BuildConfig
import cl.inacap.ventiladoriot.model.BrokerState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken
import org.eclipse.paho.client.mqttv3.MqttAsyncClient
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import javax.net.ssl.SSLContext

/** Mensaje MQTT entrante (topico + carga util ASCII). */
data class MqttIn(val topic: String, val payload: String)

/**
 * Conexion MQTT unica y compartida (Eclipse Paho Java sobre TLS 8883).
 * - automaticReconnect = true, cleanSession = false, keepAlive = 60 s.
 * - Certificado del broker validado con el almacen de confianza del sistema.
 * - Expone estado de broker, disponibilidad de red y mensajes como Flow.
 */
class MqttManager(private val context: Context, private val scope: CoroutineScope) {
    private val _brokerState = MutableStateFlow(BrokerState.DISCONNECTED)
    val brokerState: StateFlow<BrokerState> = _brokerState.asStateFlow()

    private val _network = MutableStateFlow(true)
    val networkAvailable: StateFlow<Boolean> = _network.asStateFlow()

    private val _messages = MutableSharedFlow<MqttIn>(extraBufferCapacity = 128)
    val messages: SharedFlow<MqttIn> = _messages.asSharedFlow()

    @Volatile private var client: MqttAsyncClient? = null
    private var job: Job? = null
    private var clientId: String = ""

    init {
        registerNetworkCallback()
    }

    private fun registerNetworkCallback() {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        _network.value = cm.activeNetwork != null
        try {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) { _network.value = true }
                override fun onLost(network: Network) { _network.value = false }
            })
        } catch (_: Exception) { /* sin permiso/servicio: se mantiene el valor inicial */ }
    }

    /** Inicia la conexion (idempotente). Reintenta con backoff hasta lograr la primera conexion. */
    fun start(clientId: String) {
        if (job?.isActive == true && this.clientId == clientId) return
        stop()
        this.clientId = clientId
        job = scope.launch(Dispatchers.IO) { connectLoop(clientId) }
    }

    private suspend fun connectLoop(id: String) {
        var backoff = 1_000L
        _brokerState.value = BrokerState.CONNECTING
        // Se usa el contexto de la propia corrutina (no la variable job, que puede no estar asignada aun)
        while (currentCoroutineContext().isActive) {
            try {
                val c = MqttAsyncClient("ssl://${BuildConfig.MQTT_HOST}:${BuildConfig.MQTT_PORT}", id, MemoryPersistence())
                c.setCallback(callback())
                client = c
                c.connect(options()).waitForCompletion(15_000)
                return // a partir de aqui la reconexion la gestiona Paho (automaticReconnect)
            } catch (e: Exception) {
                runCatching { client?.close() }
                client = null
                _brokerState.value = BrokerState.RECONNECTING
                delay(backoff)
                backoff = (backoff * 2).coerceAtMost(30_000L)
            }
        }
    }

    private fun options() = MqttConnectOptions().apply {
        isAutomaticReconnect = true
        isCleanSession = false
        keepAliveInterval = 60
        connectionTimeout = 15
        maxReconnectDelay = 30_000
        if (BuildConfig.MQTT_USER.isNotEmpty()) {
            userName = BuildConfig.MQTT_USER
            password = BuildConfig.MQTT_PASS.toCharArray()
        }
        // TLS 1.2+ con el almacen de confianza del sistema (valida la cadena del certificado)
        socketFactory = SSLContext.getInstance("TLS").apply { init(null, null, null) }.socketFactory
    }

    private fun callback() = object : MqttCallbackExtended {
        override fun connectComplete(reconnect: Boolean, serverURI: String?) {
            _brokerState.value = BrokerState.CONNECTED
            runCatching { client?.subscribe(Topics.subscriptions, IntArray(Topics.subscriptions.size) { 1 }) }
        }
        override fun connectionLost(cause: Throwable?) { _brokerState.value = BrokerState.RECONNECTING }
        override fun messageArrived(topic: String, message: MqttMessage) {
            _messages.tryEmit(MqttIn(topic, String(message.payload, Charsets.US_ASCII)))
        }
        override fun deliveryComplete(token: IMqttDeliveryToken?) {}
    }

    /** Publica (QoS 1, no retained). Devuelve false si no hay conexion. */
    fun publish(topic: String, payload: String): Boolean {
        val c = client ?: return false
        if (!c.isConnected) return false
        return try {
            c.publish(topic, MqttMessage(payload.toByteArray(Charsets.US_ASCII)).apply { qos = 1; isRetained = false })
            true
        } catch (e: Exception) { false }
    }

    /** Cierra la conexion (al cerrar sesion). */
    fun stop() {
        job?.cancel(); job = null
        val c = client; client = null
        if (c != null) scope.launch(Dispatchers.IO) {
            runCatching { if (c.isConnected) c.disconnect(2_000).waitForCompletion(3_000) }
            runCatching { c.close() }
        }
        _brokerState.value = BrokerState.DISCONNECTED
    }
}

/** Topicos del dispositivo (seccion 3). */
object Topics {
    const val PREFIX = "inacap/ti3v42/vent01/"
    const val TELEMETRY = PREFIX + "telemetry"
    const val CMD = PREFIX + "cmd"
    const val ACK = PREFIX + "ack"
    const val STATUS = PREFIX + "status"
    val subscriptions = arrayOf(TELEMETRY, ACK, STATUS)
}
