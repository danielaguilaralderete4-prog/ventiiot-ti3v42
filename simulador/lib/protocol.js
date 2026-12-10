'use strict';
// Codec del protocolo VentiIoT (docs/arquitectura.md, seccion 4).
// Replica las funciones de utilidad y validacion del firmware (sketch.ino).
const crypto = require('crypto');

const TRAMA_MAX = 320; // Largo maximo de una trama (bytes), igual que el firmware

// HMAC-SHA256 en hexadecimal minuscula (64 caracteres)
function hmacHex(clave, mensaje) {
  return crypto.createHmac('sha256', clave).update(mensaje, 'utf8').digest('hex');
}

// Comparacion en tiempo constante de dos cadenas hex
function hmacIgual(a, b) {
  const x = Buffer.from(a, 'utf8');
  const y = Buffer.from(b, 'utf8');
  if (x.length !== y.length) return false;
  return crypto.timingSafeEqual(x, y);
}

// "<cuerpo>|<hmac>"; devuelve null si no cabe en TRAMA_MAX
function construirTrama(clave, cuerpo) {
  const trama = cuerpo + '|' + hmacHex(clave, cuerpo);
  return Buffer.byteLength(trama) < TRAMA_MAX ? trama : null;
}

// Verifica "<cuerpo>|<hmac>". Devuelve { ok, cuerpo, motivo }
function verificarTrama(clave, trama) {
  const idx = trama.lastIndexOf('|');
  if (idx < 0 || trama.length - idx - 1 !== 64) return { ok: false, motivo: 'formato (sin hmac)' };
  const cuerpo = trama.slice(0, idx);
  if (!hmacIgual(hmacHex(clave, cuerpo), trama.slice(idx + 1))) return { ok: false, motivo: 'HMAC invalido' };
  return { ok: true, cuerpo };
}

// printf("%.1f") sobre un float de 32 bits
function f1(x) {
  return Math.fround(x).toFixed(1);
}

function soloDigitos(s, maxLen) {
  return s.length > 0 && s.length <= maxLen && /^[0-9]+$/.test(s);
}

// Decimal estricto: digitos con punto opcional (sin signo ni exponente), max 8 caracteres
function esDecimal(s) {
  if (s.length === 0 || s.length > 8) return null;
  if (!/^[0-9.]+$/.test(s)) return null;
  const puntos = (s.match(/\./g) || []).length;
  if (puntos > 1 || s[0] === '.' || s[s.length - 1] === '.') return null;
  if (!/[0-9]/.test(s)) return null;
  return Math.fround(parseFloat(s));
}

function cidValido(cid) {
  return cid.length > 0 && cid.length <= 40 && /^[A-Za-z0-9_-]+$/.test(cid);
}

// Interpreta "CMD;cid=..;seq=..;op=..;val=.." (equivalente a interpretarCmd del firmware).
// Devuelve { cid, seq, op, val } o null si el formato es invalido.
function interpretarCmd(cuerpo) {
  if (Buffer.byteLength(cuerpo) >= TRAMA_MAX) return null;
  // strtok_r ignora tokens vacios (separadores consecutivos)
  const toks = cuerpo.split(';').filter((t) => t.length > 0);
  if (toks.length === 0 || toks[0] !== 'CMD') return null;
  const campos = {};
  const limites = { cid: 40, seq: 10, op: 7, val: 15 };
  for (const tok of toks.slice(1)) {
    const eq = tok.indexOf('=');
    if (eq < 0) return null;
    const k = tok.slice(0, eq);
    const v = tok.slice(eq + 1);
    if (k in limites) {
      if (k in campos || v.length > limites[k]) return null;
      campos[k] = v;
    } // claves desconocidas: se ignoran
  }
  if (!('cid' in campos && 'seq' in campos && 'op' in campos && 'val' in campos)) return null;
  if (!cidValido(campos.cid) || !soloDigitos(campos.seq, 10)) return null;
  const s = Number(campos.seq);
  if (s > 4294967295) return null;
  return { cid: campos.cid, seq: s, op: campos.op, val: campos.val };
}

module.exports = {
  TRAMA_MAX, hmacHex, hmacIgual, construirTrama, verificarTrama,
  f1, soloDigitos, esDecimal, cidValido, interpretarCmd,
};
