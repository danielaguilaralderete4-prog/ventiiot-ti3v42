'use strict';
// Gemelo digital del firmware esp32-ventilador/sketch.ino.
// Cada metodo corresponde a una funcion del firmware; las lineas de log son identicas
// a las que imprime Serial.printf en el ESP32 real.
const EventEmitter = require('events');
const P = require('./protocol');

const FW_VERSION = '1.0.0';
const BUFFER_LECTURAS = 60;
const MAX_CLIENTES = 8;
const PERIODO_SENSOR_MS = 2000;
const FALLAS_MAX = 3;
const BACKOFF_MIN_MS = 1000;
const BACKOFF_MAX_MS = 30000;
const TH_MIN = 15.0;
const TH_MAX = 45.0;
const INT_MIN = 2;
const INT_MAX = 60;
const HISTERESIS = 1.0;
const WIFI_TARDANZA_MS = 800;   // Tiempo simulado de asociacion Wi-Fi
const MQTT_TIMEOUT_MS = 8000;   // Guarda para un intento MQTT/TLS que no responde
const fr = Math.fround;

class Device extends EventEmitter {
  /**
   * @param {object} o
   * @param {object} o.config      host, port, user, pass, hmacKey, deviceId
   * @param {function} o.createClient  (opciones) => cliente estilo mqtt.js
   * @param {number} o.bootCount   contador de arranques ya incrementado
   */
  constructor({ config, createClient, bootCount }) {
    super();
    this.cfg = config;
    this.createClient = createClient;
    this.bootCount = bootCount;
    const base = `inacap/ti3v42/${config.deviceId}/`;
    this.TOPIC = { telemetry: base + 'telemetry', cmd: base + 'cmd', ack: base + 'ack', status: base + 'status' };
    this.CLIENT_ID = `esp32-${config.deviceId}`;

    // Entradas fisicas simuladas (lo que el usuario mueve en la interfaz)
    this.entrada = { t: 24.0, h: 55.0, bateriaPct: 50, sensorRoto: false, red: true };

    // Estado de control
    this.ventiladorOn = false;
    this.modoAuto = true;
    this.umbral = fr(28.0);
    this.intervaloSeg = 5;

    // Sensor
    this.ultimaT = NaN;
    this.ultimaH = NaN;
    this.fallasSeguidas = 0;
    this.fallaSensor = false;
    this.ultimoMuestreo = 0;

    // Telemetria
    this.seqDatos = 0;
    this.ultimaTelemetria = 0;
    this.publicarYa = false;
    this.fanPrevio = false;

    // Buffer circular offline (60 lecturas, se descarta la mas antigua)
    this.buffer = [];
    this.ultimoVaciado = 0;

    // Conexion
    this.ahora = 0;
    this.wifiEstado = 'down'; // down | connecting | up
    this.wifiProximoIntento = 0;
    this.wifiBackoff = BACKOFF_MIN_MS;
    this.wifiListoEn = 0;
    this.mqttProximoIntento = 0;
    this.mqttBackoff = BACKOFF_MIN_MS;
    this.mqttConectado = false;
    this.mqttConectando = false;
    this.mqttInicio = 0;
    this.mqttUltimoError = '';
    this.client = null;

    // Anti-replay (tabla de 8 clientes)
    this.tablaSeq = [];
    for (let i = 0; i < MAX_CLIENTES; i++) this.tablaSeq.push({ usada: false, cid: '', ultimoSeq: 0, marca: 0 });
    this.marcaSeq = 0;

    // Salidas
    this.out = { rele: false, ledFan: false, ledAlarm: false, ledConn: false };
  }

  // ------------------------------------------------------------------ log
  serial(linea) {
    this.emit('log', linea);
  }
  logTrama(etiqueta, trama) {
    this.serial(`[${etiqueta}] ${trama}`);
  }
  logRechazo(origen, motivo, trama) {
    this.serial(`[RECHAZADA][${origen}] motivo=${motivo} trama=${trama.slice(0, 120)}`);
  }

  // ------------------------------------------------------------------ setup
  setup() {
    this.serial(`=== VentiIoT ESP32 fw=${FW_VERSION} boot=${this.bootCount} ===`);
  }

  // ------------------------------------------------------------------ utilidades
  publicarTrama(topico, cuerpo, retenido, etiqueta) {
    const trama = P.construirTrama(this.cfg.hmacKey, cuerpo);
    if (trama === null) return false;
    let ok = false;
    if (this.mqttConectado && this.client) {
      try {
        this.client.publish(topico, trama, { qos: 0, retain: retenido }, () => {});
        ok = true;
      } catch (e) { ok = false; }
    }
    this.serial(`[${ok ? 'TX' : 'TX-FALLO'}][${etiqueta}] ${trama}`);
    return ok;
  }

  leerBateria() {
    // Potenciometro 12 bits: pct -> crudo -> map() entero de Arduino -> constrain
    const crudo = Math.min(4095, Math.ceil((this.entrada.bateriaPct * 4095) / 100));
    return Math.max(0, Math.min(100, Math.trunc((crudo * 100) / 4095)));
  }

  // ------------------------------------------------------------------ salidas y control
  aplicarSalidas() {
    const fan = this.ventiladorOn || this.fallaSensor;
    this.out = { rele: fan, ledFan: fan, ledAlarm: this.fallaSensor, ledConn: this.mqttConectado };
    if (fan !== this.fanPrevio) {
      this.fanPrevio = fan;
      this.publicarYa = true;
      this.serial(`[FAN] ventilador ${fan ? 'ON' : 'OFF'}`);
    }
  }

  controlAuto() {
    if (!this.modoAuto || Number.isNaN(this.ultimaT)) return;
    if (this.ultimaT >= this.umbral) this.ventiladorOn = true;
    else if (this.ultimaT <= fr(this.umbral - HISTERESIS)) this.ventiladorOn = false;
  }

  muestrearSensor(ahora) {
    if (ahora - this.ultimoMuestreo < PERIODO_SENSOR_MS) return;
    this.ultimoMuestreo = ahora;
    const invalida = this.entrada.sensorRoto || Number.isNaN(this.entrada.t) || Number.isNaN(this.entrada.h);
    if (invalida) {
      if (this.fallasSeguidas < 255) this.fallasSeguidas++;
      this.serial(`[SENSOR] lectura invalida (${this.fallasSeguidas}/${FALLAS_MAX})`);
      if (this.fallasSeguidas >= FALLAS_MAX && !this.fallaSensor) {
        this.fallaSensor = true;
        this.serial('[ALARMA] falla del DHT22: ventilador ON y LED de alarma (falla segura)');
      }
      return;
    }
    if (this.fallaSensor) this.serial('[SENSOR] DHT22 recuperado, se reanuda el control normal');
    this.fallasSeguidas = 0;
    this.fallaSensor = false;
    this.ultimaT = fr(this.entrada.t);
    this.ultimaH = fr(this.entrada.h);
    this.controlAuto();
  }

  // ------------------------------------------------------------------ buffer offline y telemetria
  bufferAgregar(l) {
    if (this.buffer.length === BUFFER_LECTURAS) this.buffer.shift();
    this.buffer.push(l);
  }

  construirDatos(l, buf) {
    return `DATA;seq=${l.seq};t=${P.f1(l.t)};h=${P.f1(l.h)};fan=${l.fan};mode=${l.modoAuto ? 'AUTO' : 'MANUAL'}` +
      `;th=${P.f1(l.th)};bat=${l.bat};int=${l.intervalo};buf=${buf ? 1 : 0}`;
  }

  vaciarBuffer(ahora) {
    if (this.buffer.length === 0 || !this.mqttConectado) return;
    if (ahora - this.ultimoVaciado < 100) return;
    this.ultimoVaciado = ahora;
    if (this.publicarTrama(this.TOPIC.telemetry, this.construirDatos(this.buffer[0], true), false, 'DATA-BUF')) {
      this.buffer.shift();
    }
  }

  gestionarTelemetria(ahora) {
    const vencido = ahora - this.ultimaTelemetria >= this.intervaloSeg * 1000;
    if (!vencido && !this.publicarYa) return;
    if (Number.isNaN(this.ultimaT) || this.fallaSensor) {
      if (vencido) this.ultimaTelemetria = ahora;
      this.publicarYa = false;
      return;
    }
    this.ultimaTelemetria = ahora;
    this.publicarYa = false;
    const l = {
      seq: ++this.seqDatos,
      t: this.ultimaT,
      h: this.ultimaH,
      fan: this.ventiladorOn || this.fallaSensor ? 1 : 0,
      modoAuto: this.modoAuto,
      th: this.umbral,
      bat: this.leerBateria(),
      intervalo: this.intervaloSeg,
    };
    if (this.mqttConectado && this.buffer.length === 0) {
      if (this.publicarTrama(this.TOPIC.telemetry, this.construirDatos(l, false), false, 'DATA')) return;
    }
    this.bufferAgregar(l);
    this.serial(`[BUFFER] lectura seq=${l.seq} guardada offline (${this.buffer.length}/${BUFFER_LECTURAS})`);
  }

  // ------------------------------------------------------------------ comandos
  verificarYGuardarSeq(cid, seq) {
    let idx = -1, libre = -1, antigua = 0;
    for (let i = 0; i < MAX_CLIENTES; i++) {
      const e = this.tablaSeq[i];
      if (e.usada && e.cid === cid) { idx = i; break; }
      if (!e.usada && libre < 0) libre = i;
      if (e.marca < this.tablaSeq[antigua].marca) antigua = i;
    }
    if (idx >= 0) {
      if (seq <= this.tablaSeq[idx].ultimoSeq) return false; // Replay
      this.tablaSeq[idx].ultimoSeq = seq;
      this.tablaSeq[idx].marca = ++this.marcaSeq;
      return true;
    }
    const dst = libre >= 0 ? libre : antigua;
    this.tablaSeq[dst] = { usada: true, cid, ultimoSeq: seq, marca: ++this.marcaSeq };
    return true;
  }

  // Devuelve { ok, msg }
  ejecutarCmd(c) {
    let msg = '';
    if (c.op === 'FAN') {
      if (c.val === 'ON') this.ventiladorOn = true;
      else if (c.val === 'OFF') this.ventiladorOn = false;
      else return { ok: false, msg: 'val invalido' };
      this.modoAuto = false;
      msg = this.fallaSensor ? 'ok-falla-sensor-fan-forzado' : 'ok';
    } else if (c.op === 'MODE') {
      if (c.val === 'AUTO') { this.modoAuto = true; this.controlAuto(); }
      else if (c.val === 'MANUAL') this.modoAuto = false;
      else return { ok: false, msg: 'val invalido' };
      msg = 'ok';
    } else if (c.op === 'TH') {
      const v = P.esDecimal(c.val);
      if (v === null) return { ok: false, msg: 'val invalido' };
      if (v < TH_MIN || v > TH_MAX) return { ok: false, msg: 'fuera de rango' };
      this.umbral = v;
      this.controlAuto();
      msg = 'ok';
    } else if (c.op === 'INT') {
      if (!P.soloDigitos(c.val, 2)) return { ok: false, msg: 'val invalido' };
      const v = parseInt(c.val, 10);
      if (v < INT_MIN || v > INT_MAX) return { ok: false, msg: 'fuera de rango' };
      this.intervaloSeg = v;
      msg = 'ok';
    } else if (c.op === 'PING') {
      if (c.val !== '0') return { ok: false, msg: 'val invalido' };
      msg = 'pong';
    } else {
      return { ok: false, msg: 'op no permitida' };
    }
    if (c.op !== 'PING') this.publicarYa = true;
    return { ok: true, msg };
  }

  enviarAck(c, ok, msg, local) {
    const opSeguro = c.op.length > 0 && /^[A-Za-z0-9]+$/.test(c.op) ? c.op : 'UNK';
    const cuerpo = `ACK;cid=${c.cid};seq=${c.seq};op=${opSeguro};res=${ok ? 'OK' : 'ERR'};msg=${msg}`;
    if (local) this.serial(`[LOCAL][ACK] ${cuerpo}`);
    else this.publicarTrama(this.TOPIC.ack, cuerpo, false, 'ACK');
  }

  procesarComando(trama, local) {
    const origen = local ? 'SERIAL' : 'MQTT';
    const len = Buffer.byteLength(trama);
    if (len === 0 || len >= P.TRAMA_MAX) { this.logRechazo(origen, 'largo invalido', trama); return; }
    let cuerpo = trama;
    const barra = trama.lastIndexOf('|');
    if (!local) {
      if (barra < 0 || trama.length - barra - 1 !== 64) { this.logRechazo(origen, 'formato (sin hmac)', trama); return; }
      cuerpo = trama.slice(0, barra);
      if (!P.hmacIgual(P.hmacHex(this.cfg.hmacKey, cuerpo), trama.slice(barra + 1))) {
        this.logRechazo(origen, 'HMAC invalido', trama);
        return;
      }
    } else if (barra >= 0) {
      cuerpo = trama.slice(0, barra);
    }
    const c = P.interpretarCmd(cuerpo);
    if (!c) { this.logRechazo(origen, 'campos faltantes o invalidos', trama); return; }
    if (!local && !this.verificarYGuardarSeq(c.cid, c.seq)) {
      this.logRechazo(origen, 'seq repetido o antiguo (replay)', trama);
      return;
    }
    this.serial(`[RX][CMD][${origen}] cid=${c.cid} seq=${c.seq} op=${c.op} val=${c.val}`);
    const r = this.ejecutarCmd(c);
    if (!r.ok) this.serial(`[RECHAZADA][${origen}] motivo=${r.msg} op=${c.op} val=${c.val}`);
    this.enviarAck(c, r.ok, r.msg, local);
  }

  alRecibirMqtt(topico, payload) {
    if (payload.length >= P.TRAMA_MAX) { this.logRechazo('MQTT', 'trama demasiado larga', '(omitida)'); return; }
    const trama = payload.toString('utf8');
    this.logTrama('RX', trama);
    if (topico === this.TOPIC.cmd) this.procesarComando(trama, false);
  }

  // Entrada por monitor Serial: misma sintaxis CMD, sin HMAC
  serialLinea(linea) {
    linea = String(linea).replace(/\r/g, '');
    if (linea.length === 0) return;
    if (linea.length >= P.TRAMA_MAX - 1) { this.logRechazo('SERIAL', 'linea demasiado larga', '(omitida)'); return; }
    this.logTrama('RX-SERIAL', linea);
    this.procesarComando(linea, true);
  }

  // Corta o restablece la red (interfaz). Al restablecer se reinicia el temporizador Wi-Fi
  // para que la demostracion no espere hasta 30 s; el backoff MQTT se conserva.
  setRed(activa) {
    this.entrada.red = !!activa;
    if (activa && this.wifiEstado === "down") { this.wifiProximoIntento = this.ahora; this.wifiBackoff = BACKOFF_MIN_MS; }
  }

  // ------------------------------------------------------------------ Wi-Fi / MQTT
  mantenerWifi(ahora) {
    if (this.wifiEstado === 'up') {
      if (!this.entrada.red) {
        this.wifiEstado = 'down';
        this.serial('[WIFI] conexion perdida');
        this.cerrarMqtt(true);
        this.wifiProximoIntento = ahora + this.wifiBackoff;
      }
      return;
    }
    if (this.wifiEstado === 'connecting') {
      if (!this.entrada.red) { this.wifiEstado = 'down'; return; }
      if (ahora >= this.wifiListoEn) {
        this.wifiEstado = 'up';
        this.wifiBackoff = BACKOFF_MIN_MS;
        this.serial('[WIFI] conectado, IP=10.10.0.2');
      }
      return;
    }
    if (ahora - this.wifiProximoIntento >= 0) {
      this.serial(`[WIFI] intentando conectar a Wokwi-GUEST (proximo reintento en ${this.wifiBackoff} ms)`);
      this.wifiProximoIntento = ahora + this.wifiBackoff;
      this.wifiBackoff = Math.min(this.wifiBackoff * 2, BACKOFF_MAX_MS);
      if (this.entrada.red) { this.wifiEstado = 'connecting'; this.wifiListoEn = ahora + WIFI_TARDANZA_MS; }
    }
  }

  // Cierra el cliente MQTT. Si 'abrupto', se destruye el socket sin DISCONNECT (caida de red:
  // el broker publicara el LWT al vencer el keepalive).
  cerrarMqtt(abrupto) {
    const c = this.client;
    this.client = null;
    const estabaConectado = this.mqttConectado;
    this.mqttConectado = false;
    this.mqttConectando = false;
    if (c) {
      try { c.removeAllListeners(); c.on('error', () => {}); c.end(abrupto, () => {}); } catch (e) { /* ignorado */ }
    }
    if (estabaConectado) {
      this.serial('[MQTT] conexion perdida; las lecturas se guardan en el buffer offline');
      this.mqttProximoIntento = this.ahora + this.mqttBackoff;
    }
  }

  mqttFallo(detalle) {
    this.cerrarMqtt(true);
    this.serial(`[MQTT] fallo (estado=-2${detalle ? ': ' + detalle : ''}); reintento en ${this.mqttBackoff} ms`);
    this.mqttProximoIntento = this.ahora + this.mqttBackoff;
    this.mqttBackoff = Math.min(this.mqttBackoff * 2, BACKOFF_MAX_MS);
  }

  mantenerMqtt(ahora) {
    if (this.mqttConectado) return;
    if (this.mqttConectando) {
      if (ahora - this.mqttInicio > MQTT_TIMEOUT_MS) this.mqttFallo('tiempo de espera agotado');
      return;
    }
    if (this.wifiEstado !== 'up') return;
    if (ahora - this.mqttProximoIntento < 0) return;

    // LWT retenido: STATUS OFFLINE firmado con HMAC
    const willTrama = P.construirTrama(this.cfg.hmacKey, `STATUS;state=OFFLINE;boot=${this.bootCount};fw=${FW_VERSION}`);
    this.serial(`[MQTT] conectando a ${this.cfg.host}:${this.cfg.port} ...`);
    const opts = {
      protocol: 'mqtts',
      host: this.cfg.host,
      port: this.cfg.port,
      clientId: this.CLIENT_ID,
      clean: true,
      keepalive: 60,
      protocolVersion: 4,
      reconnectPeriod: 0,
      connectTimeout: 5000,
      rejectUnauthorized: true,
      will: { topic: this.TOPIC.status, payload: willTrama, qos: 1, retain: true },
    };
    if (this.cfg.user && this.cfg.user.length > 0) { opts.username = this.cfg.user; opts.password = this.cfg.pass; }
    this.mqttConectando = true;
    this.mqttInicio = ahora;
    this.mqttUltimoError = '';
    const client = this.createClient(opts);
    this.client = client;
    client.on('error', (e) => { if (this.client === client) this.mqttUltimoError = (e && e.message) || String(e); });
    client.on('message', (t, p) => { if (this.client === client) this.alRecibirMqtt(t, p); });
    client.on('connect', () => {
      if (this.client !== client || this.mqttConectado) return;
      this.mqttConectado = true;
      this.mqttConectando = false;
      this.mqttBackoff = BACKOFF_MIN_MS;
      this.serial('[MQTT] conectado (TLS validado)');
      client.subscribe(this.TOPIC.cmd, { qos: 1 }, () => {});
      this.publicarTrama(this.TOPIC.status, `STATUS;state=ONLINE;boot=${this.bootCount};fw=${FW_VERSION}`, true, 'STATUS');
      this.publicarYa = true;
    });
    client.on('close', () => {
      if (this.client !== client) return;
      if (this.mqttConectado) this.cerrarMqtt(true);
      else this.mqttFallo(this.mqttUltimoError);
    });
  }

  // ------------------------------------------------------------------ lazo principal
  tick(ahora) {
    this.ahora = ahora;
    this.mantenerWifi(ahora);
    this.mantenerMqtt(ahora);
    this.muestrearSensor(ahora);
    this.aplicarSalidas();
    this.gestionarTelemetria(ahora);
    this.vaciarBuffer(ahora);
  }

  // Instantanea para la interfaz
  snapshot() {
    return {
      modo: this.modoAuto ? 'AUTO' : 'MANUAL',
      umbral: this.umbral,
      intervalo: this.intervaloSeg,
      fan: this.out.rele ? 1 : 0,
      boot: this.bootCount,
      seq: this.seqDatos,
      wifi: this.wifiEstado,
      mqtt: this.mqttConectado ? 'conectado' : this.mqttConectando ? 'conectando' : 'desconectado',
      tls: this.mqttConectado ? 'validado' : '-',
      buffer: this.buffer.length,
      bufferMax: BUFFER_LECTURAS,
      fallaSensor: this.fallaSensor,
      fallasSeguidas: this.fallasSeguidas,
      out: this.out,
      entrada: this.entrada,
      t: Number.isNaN(this.ultimaT) ? null : this.ultimaT,
      h: Number.isNaN(this.ultimaH) ? null : this.ultimaH,
      bat: this.leerBateria(),
      red: this.entrada.red,
    };
  }
}

module.exports = { Device, FW_VERSION, BUFFER_LECTURAS };
