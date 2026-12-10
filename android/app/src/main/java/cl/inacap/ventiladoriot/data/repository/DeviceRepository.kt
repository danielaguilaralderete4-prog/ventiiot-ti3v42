package cl.inacap.ventiladoriot.data.repository

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import cl.inacap.ventiladoriot.BuildConfig
import cl.inacap.ventiladoriot.data.local.AppDatabase
import cl.inacap.ventiladoriot.data.local.EventEntity
import cl.inacap.ventiladoriot.data.local.PendingCommandEntity
import cl.inacap.ventiladoriot.data.local.ReadingEntity
import cl.inacap.ventiladoriot.data.mqtt.MqttManager
import cl.inacap.ventiladoriot.data.mqtt.Topics
import cl.inacap.ventiladoriot.model.BrokerState
import cl.inacap.ventiladoriot.model.CommandResult
import cl.inacap.ventiladoriot.model.EventType
import cl.inacap.ventiladoriot.model.LinkState
import cl.inacap.ventiladoriot.model.Role
import cl.inacap.ventiladoriot.notify.Notifier
import cl.inacap.ventiladoriot.security.AckFrame
import cl.inacap.ventiladoriot.security.CmdFrame
import cl.inacap.ventiladoriot.security.CommandRules
import cl.inacap.ventiladoriot.security.DataFrame
import cl.inacap.ventiladoriot.security.FrameCodec
import cl.inacap.ventiladoriot.security.ParseResult
import cl.inacap.ventiladoriot.security.RejectReason
import cl.inacap.ventiladoriot.security.ReplayGuard
import cl.inacap.ventiladoriot.security.SecurePrefs
import cl.inacap.ventiladoriot.security.StatusFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Orquesta MQTT + codec + Room + notificaciones. Unica fuente de verdad para las pantallas.
 */
class DeviceRepository(
    private val context: Context,
    private val scope: CoroutineScope,
    private val mqtt: MqttManager,
    private val db: AppDatabase,
    private val prefs: SecurePrefs,
    private val auth: AuthRepository,
    private val notifier: Notifier
) {
    private val codec = FrameCodec(BuildConfig.HMAC_KEY)
    private val guard = ReplayGuard()
    private var lastBoot: Long = -1
    private var insertCount = 0
    private var lastTempAlert = 0L
    private var clientId = ""

    private val _deviceOnline = MutableStateFlow<Boolean?>(null)
    val deviceOnline: StateFlow<Boolean?> = _deviceOnline.asStateFlow()
    private val _firmware = MutableStateFlow("")
    val firmware: StateFlow<String> = _firmware.asStateFlow()
    private val _acks = MutableSharedFlow<AckFrame>(extraBufferCapacity = 16)
    val acks: SharedFlow<AckFrame> = _acks.asSharedFlow()

    val latest = db.readings().latest()
    val events = db.events().recent()
    val rejectedCount = db.events().rejectedCount()
    val pendingCount = db.pending().count()
    fun readingsSince(since: Long) = db.readings().since(since)

    /** Estado combinado para el chip de conexion. */
    val link: StateFlow<LinkState> = combine(mqtt.networkAvailable, mqtt.brokerState, _deviceOnline) { net, broker, dev ->
        when {
            !net -> LinkState.NO_NETWORK
            broker != BrokerState.CONNECTED -> LinkState.RECONNECTING
            dev == false -> LinkState.DEVICE_OFFLINE
            else -> LinkState.CONNECTED
        }
    }.stateIn(scope, SharingStarted.Eagerly, LinkState.RECONNECTING)

    init {
        scope.launch { mqtt.messages.collect { onMessage(it.topic, it.payload) } }
        scope.launch {
            mqtt.brokerState.collect { if (it == BrokerState.CONNECTED) flushPending() }
        }
    }

    /** Inicia la conexion MQTT con el clientId app-<uid8>-<hex4>. */
    fun start(uid: String) {
        clientId = "app-${uid.take(8)}-${prefs.installSuffix()}"
        mqtt.start(clientId)
    }

    fun stop() {
        mqtt.stop()
        _deviceOnline.value = null
        guard.resetAll()
        lastBoot = -1
    }

    // ------------------------------------------------------------ recepcion
    private suspend fun onMessage(topic: String, payload: String) {
        when (val r = codec.parse(payload)) {
            is ParseResult.Rejected -> reject(topic, r.reason, r.detail)
            is ParseResult.Ok -> when (val f = r.frame) {
                is DataFrame -> {
                    if (topic != Topics.TELEMETRY) return reject(topic, RejectReason.MALFORMED, "DATA en topico incorrecto")
                    if (!guard.accept("data", f.seq)) return reject(topic, RejectReason.REPLAY, "seq=${f.seq} repetido/antiguo")
                    onData(f)
                }
                is AckFrame -> {
                    if (topic != Topics.ACK) return reject(topic, RejectReason.MALFORMED, "ACK en topico incorrecto")
                    if (!guard.accept("ack:${f.cid}", f.seq)) return reject(topic, RejectReason.REPLAY, "ACK seq=${f.seq} repetido")
                    log(EventType.ACK, "${f.op} seq=${f.seq} ${if (f.ok) "OK" else "ERR"}: ${f.msg}")
                    _acks.tryEmit(f)
                }
                is StatusFrame -> {
                    if (topic != Topics.STATUS) return reject(topic, RejectReason.MALFORMED, "STATUS en topico incorrecto")
                    onStatus(f)
                }
                is CmdFrame -> reject(topic, RejectReason.MALFORMED, "CMD inesperado")
            }
        }
    }

    private suspend fun reject(topic: String, reason: RejectReason, detail: String) {
        Log.w(TAG, "Trama rechazada en $topic: $reason ($detail)")
        log(EventType.FRAME_REJECTED, "${topic.substringAfterLast('/')}: $reason - $detail")
    }

    private suspend fun onData(f: DataFrame) {
        val now = System.currentTimeMillis()
        db.readings().insert(ReadingEntity(
            seq = f.seq, t = f.t, h = f.h, fan = f.fan, mode = f.mode, th = f.th,
            bat = f.bat, ts = now, buf = f.buffered, intervalSec = f.intervalSec
        ))
        // Subida por lotes: se agenda un Worker cada 30 lecturas (ademas del periodico)
        if (++insertCount % 30 == 0) SyncScheduler.syncNow(context)
        // Alerta de temperatura: t >= th + 3 (solo lecturas en vivo, con enfriamiento de 5 min)
        if (!f.buffered && f.t >= f.th + 3.0 && now - lastTempAlert > 5 * 60_000L) {
            lastTempAlert = now
            val msg = "Temperatura %.1f °C supera el umbral (%.1f °C) en 3 °C o más.".format(f.t, f.th)
            log(EventType.ALERT, msg)
            notifier.alert(1, "Alerta de temperatura", msg)
        }
    }

    private suspend fun onStatus(f: StatusFrame) {
        // Si el ESP32 reinicio (boot nuevo) su seq vuelve a 0: se reinicia el anti-replay
        if (f.boot != lastBoot) { guard.reset("data"); lastBoot = f.boot }
        val previous = _deviceOnline.value
        _deviceOnline.value = f.online
        _firmware.value = f.fw
        if (previous != f.online) {
            if (f.online) log(EventType.DEVICE_ONLINE, "Dispositivo en línea (boot=${f.boot}, fw=${f.fw})")
            else {
                log(EventType.DEVICE_OFFLINE, "Dispositivo fuera de línea (LWT)")
                notifier.alert(2, "Dispositivo sin conexión", "El ventilador vent01 dejó de responder (LWT).")
            }
        }
    }

    // ------------------------------------------------------------ comandos
    /** Emite un comando (solo admin). Sin conexion se encola en Room con expiracion de 5 min. */
    suspend fun sendCommand(op: String, value: String): CommandResult {
        if (auth.role.value != Role.ADMIN) return CommandResult.FORBIDDEN
        if (CommandRules.validate(op, value) != null) return CommandResult.INVALID
        if (publishCmd(op, value)) {
            log(EventType.CMD, "$op=$value")
            return CommandResult.SENT
        }
        if (op == "PING") return CommandResult.NO_CONNECTION
        db.pending().insert(PendingCommandEntity(op = op, value = value, createdAt = System.currentTimeMillis()))
        log(EventType.CMD_QUEUED, "$op=$value (sin conexión, en cola)")
        return CommandResult.QUEUED
    }

    private fun publishCmd(op: String, value: String): Boolean {
        val line = codec.build(CmdFrame(clientId, prefs.nextCmdSeq(), op, value))
        return mqtt.publish(Topics.CMD, line)
    }

    /** Al reconectar: envia los comandos pendientes con nuevo seq; descarta los de mas de 5 min. */
    private suspend fun flushPending() {
        val now = System.currentTimeMillis()
        for (c in db.pending().all()) {
            if (now - c.createdAt > 5 * 60_000L) {
                log(EventType.CMD_EXPIRED, "${c.op}=${c.value} expiró (>5 min)")
                db.pending().delete(c.id)
            } else if (auth.role.value == Role.ADMIN && publishCmd(c.op, c.value)) {
                log(EventType.CMD, "${c.op}=${c.value} (reenviado desde cola)")
                db.pending().delete(c.id)
            }
        }
    }

    // ------------------------------------------------------------ eventos
    suspend fun log(type: String, detail: String) {
        db.events().insert(EventEntity(type = type, detail = detail, ts = System.currentTimeMillis(), uid = auth.user.value?.uid ?: ""))
    }
    fun logAsync(type: String, detail: String) { scope.launch { log(type, detail) } }

    private companion object { const val TAG = "VentiIoT" }
}

/** Agenda la sincronizacion a Firestore con WorkManager (requiere red). */
object SyncScheduler {
    private val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    fun syncNow(context: Context) {
        val req = OneTimeWorkRequestBuilder<cl.inacap.ventiladoriot.work.SyncWorker>().setConstraints(constraints).build()
        WorkManager.getInstance(context).enqueueUniqueWork("sync-now", ExistingWorkPolicy.KEEP, req)
    }

    fun schedulePeriodic(context: Context) {
        val req = androidx.work.PeriodicWorkRequestBuilder<cl.inacap.ventiladoriot.work.SyncWorker>(
            15, java.util.concurrent.TimeUnit.MINUTES
        ).setConstraints(constraints).build()
        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork("sync-periodic", androidx.work.ExistingPeriodicWorkPolicy.KEEP, req)
    }
}
