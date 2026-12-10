package cl.inacap.ventiladoriot.security

/**
 * Anti-replay: acepta una trama solo si su `seq` es mayor al ultimo aceptado del mismo canal.
 * Si el ESP32 reinicia (STATUS ONLINE con `boot` nuevo) se debe llamar a [reset].
 */
class ReplayGuard {
    private val last = HashMap<String, Long>()

    @Synchronized
    fun accept(channel: String, seq: Long): Boolean {
        val prev = last[channel]
        if (prev != null && seq <= prev) return false
        last[channel] = seq
        return true
    }

    @Synchronized
    fun reset(channel: String) {
        last.remove(channel)
    }

    @Synchronized
    fun resetAll() = last.clear()
}
