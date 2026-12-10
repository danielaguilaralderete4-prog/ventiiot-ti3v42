package cl.inacap.ventiladoriot.security

import java.util.Locale

/**
 * Construye y analiza tramas `<TIPO>;k=v;...|<hmac>` firmadas con HMAC-SHA256.
 * Es Kotlin puro (sin Android) para poder probarlo con JUnit.
 * El anti-replay es responsabilidad de [ReplayGuard] (estado aparte).
 */
class FrameCodec(hmacKey: String) {
    private val signer = HmacSigner(hmacKey)

    /** Serializa y firma una trama. */
    fun build(frame: Frame): String {
        val body = when (frame) {
            is DataFrame -> "DATA;seq=${frame.seq};t=${d1(frame.t)};h=${d1(frame.h)};" +
                "fan=${if (frame.fan) 1 else 0};mode=${frame.mode};th=${d1(frame.th)};" +
                "bat=${frame.bat};int=${frame.intervalSec};buf=${if (frame.buffered) 1 else 0}"
            is CmdFrame -> "CMD;cid=${frame.cid};seq=${frame.seq};op=${frame.op};val=${frame.value}"
            is AckFrame -> "ACK;cid=${frame.cid};seq=${frame.seq};op=${frame.op};" +
                "res=${if (frame.ok) "OK" else "ERR"};msg=${sanitize(frame.msg)}"
            is StatusFrame -> "STATUS;state=${if (frame.online) "ONLINE" else "OFFLINE"};" +
                "boot=${frame.boot};fw=${frame.fw}"
        }
        return body + "|" + signer.sign(body)
    }

    /** Analiza una linea recibida; valida formato, HMAC, campos requeridos y rangos. */
    fun parse(raw: String): ParseResult {
        val line = raw.trim()
        val bar = line.lastIndexOf('|')
        if (bar <= 0) return rej(RejectReason.MALFORMED, "sin separador |")
        val body = line.substring(0, bar)
        val mac = line.substring(bar + 1)
        if (mac.length != 64 || !mac.all { it in '0'..'9' || it in 'a'..'f' }) {
            return rej(RejectReason.BAD_HMAC, "formato de HMAC invalido")
        }
        if (!signer.verify(body, mac)) return rej(RejectReason.BAD_HMAC, "HMAC no coincide")

        val parts = body.split(';')
        val type = parts[0]
        val f = HashMap<String, String>()
        for (p in parts.drop(1)) {
            val eq = p.indexOf('=')
            if (eq <= 0) return rej(RejectReason.MALFORMED, "campo sin '=': $p")
            f[p.substring(0, eq)] = p.substring(eq + 1)
        }
        return try {
            when (type) {
                "DATA" -> parseData(f)
                "CMD" -> parseCmd(f)
                "ACK" -> parseAck(f)
                "STATUS" -> parseStatus(f)
                else -> rej(RejectReason.UNKNOWN_TYPE, "tipo $type")
            }
        } catch (e: MissingField) {
            rej(RejectReason.MISSING_FIELD, "falta ${e.name}")
        } catch (e: BadValue) {
            rej(RejectReason.INVALID_VALUE, "valor invalido en ${e.name}")
        }
    }

    private fun parseData(f: Map<String, String>): ParseResult {
        val bat = int(f, "bat")
        val fan = f.req("fan")
        val buf = f.req("buf")
        val mode = f.req("mode")
        if (bat !in 0..100) throw BadValue("bat")
        if (fan != "0" && fan != "1") throw BadValue("fan")
        if (buf != "0" && buf != "1") throw BadValue("buf")
        if (mode != "AUTO" && mode != "MANUAL") throw BadValue("mode")
        val interval = int(f, "int")
        if (interval <= 0) throw BadValue("int")
        return ok(
            DataFrame(
                seq = long(f, "seq"), t = dbl(f, "t"), h = dbl(f, "h"), fan = fan == "1",
                mode = mode, th = dbl(f, "th"), bat = bat, intervalSec = interval, buffered = buf == "1"
            )
        )
    }

    private fun parseCmd(f: Map<String, String>): ParseResult {
        val op = f.req("op")
        val value = f.req("val")
        if (CommandRules.validate(op, value) != null) throw BadValue("op/val")
        return ok(CmdFrame(f.req("cid"), long(f, "seq"), op, value))
    }

    private fun parseAck(f: Map<String, String>): ParseResult {
        val res = f.req("res")
        if (res != "OK" && res != "ERR") throw BadValue("res")
        return ok(AckFrame(f.req("cid"), long(f, "seq"), f.req("op"), res == "OK", f.req("msg")))
    }

    private fun parseStatus(f: Map<String, String>): ParseResult {
        val state = f.req("state")
        if (state != "ONLINE" && state != "OFFLINE") throw BadValue("state")
        return ok(StatusFrame(state == "ONLINE", long(f, "boot"), f.req("fw")))
    }

    // ---- utilidades ----
    private class MissingField(val name: String) : Exception()
    private class BadValue(val name: String) : Exception()

    private fun Map<String, String>.req(k: String): String = this[k] ?: throw MissingField(k)
    private fun long(f: Map<String, String>, k: String): Long {
        val v = f.req(k).toLongOrNull() ?: throw BadValue(k)
        if (v < 0 || v > 0xFFFFFFFFL) throw BadValue(k)
        return v
    }
    private fun int(f: Map<String, String>, k: String): Int = f.req(k).toIntOrNull() ?: throw BadValue(k)
    private fun dbl(f: Map<String, String>, k: String): Double {
        val v = f.req(k).toDoubleOrNull() ?: throw BadValue(k)
        if (v.isNaN() || v.isInfinite()) throw BadValue(k)
        return v
    }
    private fun ok(frame: Frame) = ParseResult.Ok(frame)
    private fun rej(r: RejectReason, d: String) = ParseResult.Rejected(r, d)
    private fun d1(v: Double) = String.format(Locale.US, "%.1f", v)
    private fun sanitize(s: String) = s.replace(';', ',').replace('|', '/').replace('=', ':')
}
