package cl.inacap.ventiladoriot.model

/** Estado de conexion mostrado en el chip del panel (seccion 6). */
enum class LinkState { CONNECTED, RECONNECTING, NO_NETWORK, DEVICE_OFFLINE }

/** Estado de la conexion con el broker MQTT. */
enum class BrokerState { DISCONNECTED, CONNECTING, CONNECTED, RECONNECTING }

/** Rol del usuario (Firestore users/{uid}.role). */
enum class Role { ADMIN, VIEWER;
    companion object {
        fun from(s: String?) = if (s.equals("admin", ignoreCase = true)) ADMIN else VIEWER
    }
}

/** Usuario autenticado. */
data class UserInfo(val uid: String, val email: String)

/** Resultado de intentar emitir un comando. */
enum class CommandResult { SENT, QUEUED, INVALID, FORBIDDEN, NO_CONNECTION }

/** Tipos de evento registrados (log local y Firestore events). */
object EventType {
    const val LOGIN_OK = "LOGIN_OK"
    const val LOGIN_FAIL = "LOGIN_FAIL"
    const val LOGOUT = "LOGOUT"
    const val CMD = "CMD"
    const val CMD_QUEUED = "CMD_QUEUED"
    const val CMD_EXPIRED = "CMD_EXPIRED"
    const val ACK = "ACK"
    const val FRAME_REJECTED = "FRAME_REJECTED"
    const val DEVICE_ONLINE = "DEVICE_ONLINE"
    const val DEVICE_OFFLINE = "DEVICE_OFFLINE"
    const val ALERT = "ALERT"
}

/** Validaciones de entrada del formulario de acceso (seccion 5, punto 8). */
object InputValidator {
    private val EMAIL = Regex("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")

    fun emailError(email: String): String? = when {
        email.isBlank() -> "Ingrese su correo electrónico."
        !EMAIL.matches(email.trim()) -> "El correo no tiene un formato válido."
        else -> null
    }

    fun passwordError(pw: String): String? = when {
        pw.length < 8 -> "La contraseña debe tener al menos 8 caracteres."
        pw.none { it.isLetter() } || pw.none { it.isDigit() } ->
            "La contraseña debe combinar letras y números."
        else -> null
    }
}
