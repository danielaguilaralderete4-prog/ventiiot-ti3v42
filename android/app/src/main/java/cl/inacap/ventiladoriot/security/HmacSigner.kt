package cl.inacap.ventiladoriot.security

import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** HMAC-SHA256 con la clave compartida; salida en hexadecimal minuscula (64 caracteres). */
class HmacSigner(key: String) {
    private val keyBytes = key.toByteArray(Charsets.UTF_8)

    fun sign(data: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(keyBytes, "HmacSHA256"))
        return toHex(mac.doFinal(data.toByteArray(Charsets.UTF_8)))
    }

    /** Comparacion en tiempo constante para evitar ataques de temporizacion. */
    fun verify(data: String, hex: String): Boolean =
        MessageDigest.isEqual(sign(data).toByteArray(Charsets.US_ASCII), hex.toByteArray(Charsets.US_ASCII))

    private fun toHex(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            sb.append(HEX[v shr 4]).append(HEX[v and 0x0F])
        }
        return sb.toString()
    }

    private companion object {
        const val HEX = "0123456789abcdef"
    }
}
