package cl.inacap.ventiladoriot.data.repository

import cl.inacap.ventiladoriot.model.Role
import cl.inacap.ventiladoriot.model.UserInfo
import cl.inacap.ventiladoriot.security.SecurePrefs
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.TimeoutCancellationException

/**
 * Autenticacion (Firebase Auth) y rol (Firestore users/{uid}.role).
 * Si Firebase no esta configurado ([firebaseReady] = false) no se toca ninguna API de Firebase.
 */
class AuthRepository(
    private val firebaseReady: Boolean,
    private val prefs: SecurePrefs,
    private val scope: CoroutineScope
) {
    private val _user = MutableStateFlow<UserInfo?>(null)
    val user: StateFlow<UserInfo?> = _user.asStateFlow()
    private val _role = MutableStateFlow(Role.VIEWER)
    val role: StateFlow<Role> = _role.asStateFlow()

    val isConfigured get() = firebaseReady

    init {
        if (firebaseReady) {
            val auth = FirebaseAuth.getInstance()
            apply(auth.currentUser)
            auth.addAuthStateListener { apply(it.currentUser) }
        }
    }

    private var roleListener: ListenerRegistration? = null

    private fun apply(u: FirebaseUser?) {
        val info = u?.let { UserInfo(it.uid, it.email ?: "") }
        if (info?.uid != _user.value?.uid) {
            _role.value = info?.let { Role.from(prefs.cachedRole(it.uid)) } ?: Role.VIEWER
            listenRole(info)
        }
        _user.value = info
        if (info != null) scope.launch { refreshRole() }
    }

    /**
     * Escucha en tiempo real users/{uid}: si el administrador cambia el rol desde la consola,
     * la app lo aplica al instante (sin cerrar sesion).
     */
    private fun listenRole(info: UserInfo?) {
        roleListener?.remove(); roleListener = null
        if (info == null) return
        roleListener = FirebaseFirestore.getInstance().collection("users").document(info.uid)
            .addSnapshotListener { snap, e ->
                if (e != null) { Log.w(TAG, "No se pudo escuchar el rol: ${e.message}"); return@addSnapshotListener }
                val r = snap?.getString("role") ?: return@addSnapshotListener
                prefs.saveRole(info.uid, r)
                _role.value = Role.from(r)
                Log.i(TAG, "Rol actualizado: $r")
            }
    }

    /** Lee el rol desde Firestore; si falla (sin red) conserva el valor en cache. */
    suspend fun refreshRole() {
        val u = _user.value ?: return
        try {
            val ref = FirebaseFirestore.getInstance().collection("users").document(u.uid)
            val snap = ref.get().await()
            if (snap.exists()) {
                val r = snap.getString("role") ?: "viewer"
                prefs.saveRole(u.uid, r)
                _role.value = Role.from(r)
            } else {
                ref.set(mapOf("email" to u.email, "role" to "viewer", "createdAt" to FieldValue.serverTimestamp())).await()
                _role.value = Role.VIEWER
            }
        } catch (e: Exception) { Log.w(TAG, "Rol no leido, se mantiene cache: ${e.message}") }
    }

    suspend fun login(email: String, password: String): Result<Unit> = runCatching {
        withTimeout(NET_TIMEOUT_MS) { FirebaseAuth.getInstance().signInWithEmailAndPassword(email.trim(), password).await() }
        prefs.lastEmail = email.trim()
        Unit
    }.mapError()

    suspend fun register(email: String, password: String): Result<Unit> = runCatching {
        val res = withTimeout(NET_TIMEOUT_MS) { FirebaseAuth.getInstance().createUserWithEmailAndPassword(email.trim(), password).await() }
        val uid = res.user!!.uid
        // Rol inicial siempre "viewer" (el admin se asigna desde la consola)
        FirebaseFirestore.getInstance().collection("users").document(uid)
            .set(mapOf("email" to email.trim(), "role" to "viewer", "createdAt" to FieldValue.serverTimestamp()))
            .await()
        prefs.lastEmail = email.trim()
        Unit
    }.mapError()

    fun logout() {
        if (firebaseReady) FirebaseAuth.getInstance().signOut()
    }

    private companion object {
        const val TAG = "VentiAuth"
        /** Tiempo maximo de espera de Firebase Auth: evita que el login quede cargando indefinidamente. */
        const val NET_TIMEOUT_MS = 20_000L
    }

    private fun <T> Result<T>.mapError(): Result<T> = recoverCatching { e ->
        throw Exception(messageFor(e))
    }

    private fun messageFor(e: Throwable): String = when (e) {
        is FirebaseAuthInvalidUserException -> "No existe una cuenta con ese correo."
        is FirebaseAuthInvalidCredentialsException -> "Correo o contraseña incorrectos."
        is FirebaseAuthUserCollisionException -> "Ya existe una cuenta con ese correo."
        is FirebaseAuthWeakPasswordException -> "La contraseña es demasiado débil."
        is FirebaseTooManyRequestsException -> "Demasiados intentos fallidos. Por seguridad, espere unos minutos e intente nuevamente."
        is FirebaseNetworkException -> "Sin conexión a Internet. Intente nuevamente."
        is TimeoutCancellationException -> "El servidor no respondió a tiempo. Revise su conexión e intente nuevamente."
        else -> "No fue posible completar la operación (${e.javaClass.simpleName})."
    }
}
