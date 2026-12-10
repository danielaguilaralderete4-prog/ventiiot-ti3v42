package cl.inacap.ventiladoriot.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameCodecTest {
    private val codec = FrameCodec("cambia-esta-clave-compartida-ti3v42")
    private val data = DataFrame(12, 27.5, 55.0, true, "AUTO", 28.0, 80, 5, false)

    private fun rejected(r: ParseResult) = (r as ParseResult.Rejected).reason

    /** Reemplaza el HMAC de una cuerpo arbitrario (para probar campos faltantes con HMAC valido). */
    private fun signed(body: String) = body + "|" + HmacSigner("cambia-esta-clave-compartida-ti3v42").sign(body)

    @Test fun construyeDataConFormatoExacto() {
        val line = codec.build(data)
        assertTrue(line.startsWith("DATA;seq=12;t=27.5;h=55.0;fan=1;mode=AUTO;th=28.0;bat=80;int=5;buf=0|"))
        assertEquals(64, line.substringAfter('|').length)
    }

    @Test fun parseaDataRoundTrip() {
        val r = codec.parse(codec.build(data))
        assertEquals(data, (r as ParseResult.Ok).frame)
    }

    @Test fun parseaCmdAckYStatus() {
        val cmd = CmdFrame("app-abcd1234-0f3a", 7, "TH", "30.5")
        assertEquals(cmd, (codec.parse(codec.build(cmd)) as ParseResult.Ok).frame)
        val ack = AckFrame("app-abcd1234-0f3a", 7, "TH", true, "listo")
        assertEquals(ack, (codec.parse(codec.build(ack)) as ParseResult.Ok).frame)
        val st = StatusFrame(false, 3, "1.0.0")
        assertEquals(st, (codec.parse(codec.build(st)) as ParseResult.Ok).frame)
    }

    /** Vectores generados con el firmware ESP32 (firmware/esp32-ventilador/README.md): compatibilidad cruzada. */
    @Test fun compatibleConVectoresDelFirmware() {
        val cmd = codec.build(CmdFrame("app-a1b2c3d4-0f3a", 1, "FAN", "ON"))
        assertEquals("CMD;cid=app-a1b2c3d4-0f3a;seq=1;op=FAN;val=ON|79aba720537f61ba0a2121d4f39505784edff13e5ad8e1c29e527ea610990eb6", cmd)
        val dataFw = "DATA;seq=1;t=24.0;h=55.0;fan=0;mode=AUTO;th=28.0;bat=50;int=5;buf=0|89ff4a59445f161ed92b863e203f036d63809747d9e438468f0b24bd180c46d8"
        assertTrue(codec.parse(dataFw) is ParseResult.Ok)
        val statusFw = "STATUS;state=ONLINE;boot=1;fw=1.0.0|9a27eadda6de3c01ee5ccd61f16d695ee8e4ff2b23be88315a3f71a93d47a36f"
        assertTrue(codec.parse(statusFw) is ParseResult.Ok)
    }

    @Test fun hmacCoincideConVectorConocido() {
        // HMAC-SHA256("key", "The quick brown fox jumps over the lazy dog")
        val h = HmacSigner("key").sign("The quick brown fox jumps over the lazy dog")
        assertEquals("f7bc83f430538424b13298e6aa6fb143ef4d59a14946175997479dbc2d1a3cd8", h)
    }

    @Test fun hmacInvalidoSeRechaza() {
        val line = codec.build(data).replace("t=27.5", "t=99.5")
        assertEquals(RejectReason.BAD_HMAC, rejected(codec.parse(line)))
    }

    @Test fun claveDistintaSeRechaza() {
        val line = FrameCodec("otra-clave").build(data)
        assertEquals(RejectReason.BAD_HMAC, rejected(codec.parse(line)))
    }

    @Test fun hmacConFormatoInvalidoSeRechaza() {
        assertEquals(RejectReason.BAD_HMAC, rejected(codec.parse("DATA;seq=1|abc")))
    }

    @Test fun sinSeparadorEsMalformada() {
        assertEquals(RejectReason.MALFORMED, rejected(codec.parse("DATA;seq=1")))
    }

    @Test fun campoFaltanteSeRechaza() {
        val r = codec.parse(signed("DATA;seq=1;t=20.0;h=50.0;fan=0;mode=AUTO;th=28.0;bat=50;int=5"))
        assertEquals(RejectReason.MISSING_FIELD, rejected(r))
    }

    @Test fun valorFueraDeRangoSeRechaza() {
        val r = codec.parse(signed("DATA;seq=1;t=20.0;h=50.0;fan=0;mode=AUTO;th=28.0;bat=150;int=5;buf=0"))
        assertEquals(RejectReason.INVALID_VALUE, rejected(r))
    }

    @Test fun tipoDesconocidoSeRechaza() {
        assertEquals(RejectReason.UNKNOWN_TYPE, rejected(codec.parse(signed("FOO;a=1"))))
    }

    @Test fun cmdConOperacionNoPermitidaSeRechaza() {
        assertEquals(RejectReason.INVALID_VALUE, rejected(codec.parse(signed("CMD;cid=x;seq=1;op=FAN;val=MAYBE"))))
    }

    @Test fun antiReplayRechazaSeqRepetidoOAntiguo() {
        val g = ReplayGuard()
        assertTrue(g.accept("data", 10))
        assertFalse(g.accept("data", 10))
        assertFalse(g.accept("data", 9))
        assertTrue(g.accept("data", 11))
        g.reset("data") // reinicio del ESP32
        assertTrue(g.accept("data", 1))
    }

    @Test fun reglasDeComandos() {
        assertNull(CommandRules.validate("TH", "15.0"))
        assertNull(CommandRules.validate("TH", "45.0"))
        assertNotNull(CommandRules.validate("TH", "45.1"))
        assertNotNull(CommandRules.validate("INT", "1"))
        assertNull(CommandRules.validate("INT", "60"))
        assertNotNull(CommandRules.validate("REBOOT", "1"))
        assertNull(CommandRules.validate("PING", "0"))
    }

    @Test fun ackSaneaTextoConSeparadores() {
        val line = codec.build(AckFrame("c", 1, "FAN", false, "a;b|c"))
        val r = (codec.parse(line) as ParseResult.Ok).frame as AckFrame
        assertFalse(r.msg.contains(';') || r.msg.contains('|'))
    }
}
