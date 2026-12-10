package cl.inacap.ventiladoriot.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import cl.inacap.ventiladoriot.AppContainer
import cl.inacap.ventiladoriot.VentiApp
import cl.inacap.ventiladoriot.model.CommandResult
import cl.inacap.ventiladoriot.model.EventType
import cl.inacap.ventiladoriot.model.InputValidator
import cl.inacap.ventiladoriot.model.Role
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private val Application.container: AppContainer get() = (this as VentiApp).container

data class AuthUiState(val loading: Boolean = false, val error: String? = null,
                       val emailError: String? = null, val passwordError: String? = null)

/** Login, registro y cierre de sesion. */
class AuthViewModel(app: Application) : AndroidViewModel(app) {
    private val c = app.container
    val configured = c.auth.isConfigured
    val user = c.auth.user
    val role = c.auth.role
    val lastEmail get() = c.prefs.lastEmail

    private val _state = MutableStateFlow(AuthUiState())
    val state: StateFlow<AuthUiState> = _state.asStateFlow()

    fun clear() { _state.value = AuthUiState() }

    fun login(email: String, pw: String) = submit(email, pw, register = false)
    fun register(email: String, pw: String) = submit(email, pw, register = true)

    private fun submit(email: String, pw: String, register: Boolean) {
        val eErr = InputValidator.emailError(email)
        // En el login solo se exige que la contraseña no este vacia; el registro aplica la politica completa
        val pErr = if (register) InputValidator.passwordError(pw) else if (pw.isEmpty()) "Ingrese su contraseña." else null
        if (eErr != null || pErr != null) {
            _state.value = AuthUiState(emailError = eErr, passwordError = pErr); return
        }
        if (!configured) {
            _state.value = AuthUiState(error = "Falta configurar Firebase (google-services.json)"); return
        }
        _state.value = AuthUiState(loading = true)
        viewModelScope.launch {
            val r = if (register) c.auth.register(email, pw) else c.auth.login(email, pw)
            r.onSuccess {
                _state.value = AuthUiState()
                c.device.logAsync(EventType.LOGIN_OK, (if (register) "Registro e inicio de sesión: " else "Inicio de sesión: ") + email.trim())
            }.onFailure {
                _state.value = AuthUiState(error = it.message)
                c.device.logAsync(EventType.LOGIN_FAIL, "Intento fallido: " + email.trim())
            }
        }
    }

    fun logout() {
        c.device.logAsync(EventType.LOGOUT, "Cierre de sesión")
        c.device.stop()
        c.auth.logout()
    }
}

/** Panel, historial, eventos y ajustes (datos del dispositivo). */
@OptIn(ExperimentalCoroutinesApi::class)
class DeviceViewModel(app: Application) : AndroidViewModel(app) {
    private val c = app.container
    private val repo = c.device

    val role = c.auth.role
    val email = c.auth.user.map { it?.email ?: "" }.stateIn(viewModelScope, SharingStarted.Eagerly, "")
    val latest = repo.latest.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val link = repo.link
    val events = repo.events.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val rejected = repo.rejectedCount.stateIn(viewModelScope, SharingStarted.Lazily, 0)
    val pending = repo.pendingCount.stateIn(viewModelScope, SharingStarted.Lazily, 0)
    val firmware = repo.firmware

    private val _rangeHours = MutableStateFlow(1)
    val rangeHours: StateFlow<Int> = _rangeHours.asStateFlow()
    val readings = _rangeHours.flatMapLatest { h ->
        repo.readingsSince(System.currentTimeMillis() - h * 3_600_000L)
    }.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    fun setRange(h: Int) { _rangeHours.value = h }

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()

    init {
        // El ACK del ESP32 se informa al usuario
        viewModelScope.launch {
            repo.acks.collect { a ->
                _messages.trySend(if (a.ok) "Confirmado: ${a.op} (${a.msg})" else "Rechazado por el dispositivo: ${a.op} (${a.msg})")
            }
        }
    }

    fun command(op: String, value: String) {
        viewModelScope.launch {
            val text = when (repo.sendCommand(op, value)) {
                CommandResult.SENT -> "Comando enviado: $op=$value"
                CommandResult.QUEUED -> "Sin conexión: comando en cola (vence en 5 min)"
                CommandResult.INVALID -> "Valor fuera de rango para $op"
                CommandResult.FORBIDDEN -> "Su rol no permite enviar comandos"
                CommandResult.NO_CONNECTION -> "Sin conexión con el broker"
            }
            _messages.trySend(text)
        }
    }

    val isAdmin: StateFlow<Boolean> = role.map { it == Role.ADMIN }.stateIn(viewModelScope, SharingStarted.Eagerly, false)
}
