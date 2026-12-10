package cl.inacap.ventiladoriot.security

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.security.SecureRandom

/**
 * Ajustes y sesion en EncryptedSharedPreferences (clave en Android Keystore).
 * Guarda el contador `seq` de comandos para no repetirlo tras reiniciar la app.
 */
class SecurePrefs(private val context: Context) {
    private val prefs: SharedPreferences = create()

    private fun create(): SharedPreferences {
        fun open(): SharedPreferences {
            val key = MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
            return EncryptedSharedPreferences.create(
                context, FILE, key,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        }
        return try {
            open()
        } catch (e: Exception) {
            // Archivo corrupto o clave invalidada: se recrea (solo contiene datos regenerables)
            context.deleteSharedPreferences(FILE)
            open()
        }
    }

    /** Siguiente `seq` de comando; se persiste de forma sincrona. */
    @Synchronized
    fun nextCmdSeq(): Long {
        val n = (prefs.getLong(K_SEQ, 0L) + 1) and 0xFFFFFFFFL
        prefs.edit().putLong(K_SEQ, n).commit()
        return n
    }

    /** Sufijo hexadecimal de 4 caracteres por instalacion (para el clientId MQTT). */
    @Synchronized
    fun installSuffix(): String {
        prefs.getString(K_INSTALL, null)?.let { return it }
        val b = ByteArray(2).also { SecureRandom().nextBytes(it) }
        val s = b.joinToString("") { "%02x".format(it) }
        prefs.edit().putString(K_INSTALL, s).apply()
        return s
    }

    fun cachedRole(uid: String): String? = prefs.getString("role_$uid", null)
    fun saveRole(uid: String, role: String) = prefs.edit().putString("role_$uid", role).apply()

    var lastEmail: String
        get() = prefs.getString(K_EMAIL, "") ?: ""
        set(v) = prefs.edit().putString(K_EMAIL, v).apply()

    private companion object {
        const val FILE = "ventiiot_secure"
        const val K_SEQ = "cmd_seq"
        const val K_INSTALL = "install_suffix"
        const val K_EMAIL = "last_email"
    }
}
