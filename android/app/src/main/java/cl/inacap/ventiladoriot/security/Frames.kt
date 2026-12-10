package cl.inacap.ventiladoriot.security

/** Tramas del protocolo serial-ASCII definido en docs/arquitectura.md, seccion 4. */
sealed interface Frame {
    val type: String
}

/** Telemetria ESP32 -> app. */
data class DataFrame(
    val seq: Long,
    val t: Double,
    val h: Double,
    val fan: Boolean,
    val mode: String,
    val th: Double,
    val bat: Int,
    val intervalSec: Int,
    val buffered: Boolean
) : Frame {
    override val type get() = "DATA"
}

/** Comando app -> ESP32. */
data class CmdFrame(val cid: String, val seq: Long, val op: String, val value: String) : Frame {
    override val type get() = "CMD"
}

/** Confirmacion ESP32 -> app. */
data class AckFrame(
    val cid: String,
    val seq: Long,
    val op: String,
    val ok: Boolean,
    val msg: String
) : Frame {
    override val type get() = "ACK"
}

/** Estado del dispositivo (retained, incluye LWT). */
data class StatusFrame(val online: Boolean, val boot: Long, val fw: String) : Frame {
    override val type get() = "STATUS"
}

/** Motivos de rechazo de una trama. */
enum class RejectReason { MALFORMED, BAD_HMAC, MISSING_FIELD, INVALID_VALUE, UNKNOWN_TYPE, REPLAY }

/** Resultado de analizar una trama recibida. */
sealed interface ParseResult {
    data class Ok(val frame: Frame) : ParseResult
    data class Rejected(val reason: RejectReason, val detail: String) : ParseResult
}

/** Reglas de validacion de comandos (lista blanca de op/val, seccion 4). */
object CommandRules {
    val OPS = setOf("FAN", "MODE", "TH", "INT", "PING")

    /** Devuelve null si el comando es valido, o un mensaje de error en caso contrario. */
    fun validate(op: String, value: String): String? = when (op) {
        "FAN" -> if (value == "ON" || value == "OFF") null else "FAN requiere ON u OFF"
        "MODE" -> if (value == "AUTO" || value == "MANUAL") null else "MODE requiere AUTO o MANUAL"
        "TH" -> {
            val v = value.toDoubleOrNull()
            if (v != null && v in 15.0..45.0) null else "TH debe estar entre 15.0 y 45.0"
        }
        "INT" -> {
            val v = value.toIntOrNull()
            if (v != null && v in 2..60) null else "INT debe estar entre 2 y 60 s"
        }
        "PING" -> if (value == "0") null else "PING requiere valor 0"
        else -> "Operacion no permitida: $op"
    }
}
