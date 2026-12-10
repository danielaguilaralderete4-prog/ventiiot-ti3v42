'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const EventEmitter = require('events');
const { Device } = require('../lib/device');
const P = require('../lib/protocol');

const KEY = 'cambia-esta-clave-compartida-ti3v42';
const CFG = { host: 'broker.test', port: 8883, user: '', pass: '', hmacKey: KEY, deviceId: 'vent01' };
const CMD_VECTOR = 'CMD;cid=app-a1b2c3d4-0f3a;seq=1;op=FAN;val=ON|79aba720537f61ba0a2121d4f39505784edff13e5ad8e1c29e527ea610990eb6';

class FakeClient extends EventEmitter {
  constructor(opts) { super(); this.opts = opts; this.connected = false; this.pub = []; this.subs = []; this.ended = false; }
  publish(topic, payload, o, cb) { this.pub.push({ topic, payload, retain: o.retain, qos: o.qos }); if (cb) cb(); }
  subscribe(t, o, cb) { this.subs.push({ t, o }); if (cb) cb(); }
  end(force, cb) { this.ended = true; this.connected = false; if (cb) cb(); }
  aceptar() { this.connected = true; this.emit('connect'); }
  recibir(topic, texto) { this.emit('message', topic, Buffer.from(texto)); }
}

function crear(boot = 1) {
  const clientes = [];
  const log = [];
  const dev = new Device({ config: CFG, bootCount: boot, createClient: (o) => { const c = new FakeClient(o); clientes.push(c); return c; } });
  dev.on('log', (l) => log.push(l));
  const h = {
    dev, clientes, log, ahora: 0,
    avanzar(ms) { const fin = h.ahora + ms; while (h.ahora < fin) { h.ahora += 50; dev.tick(h.ahora); } },
    cli() { return clientes[clientes.length - 1]; },
    conectar() { h.avanzar(1000); h.cli().aceptar(); h.avanzar(50); },
    pubs(topico) { return clientes.flatMap((c) => c.pub).filter((p) => p.topic.endsWith('/' + topico)); },
    cmd(cid, seq, op, val) { return P.construirTrama(KEY, `CMD;cid=${cid};seq=${seq};op=${op};val=${val}`); },
    enviarCmd(trama) { h.cli().recibir('inacap/ti3v42/vent01/cmd', trama); },
  };
  return h;
}

test('conexion: LWT retenido OFFLINE, suscripcion a cmd y STATUS ONLINE (vector boot=1)', () => {
  const h = crear(1);
  h.conectar();
  const o = h.cli().opts;
  assert.equal(o.clientId, 'esp32-vent01');
  assert.equal(o.rejectUnauthorized, true);
  assert.equal(o.protocol, 'mqtts');
  assert.equal(o.will.topic, 'inacap/ti3v42/vent01/status');
  assert.equal(o.will.retain, true);
  assert.equal(o.will.qos, 1);
  assert.equal(o.will.payload, P.construirTrama(KEY, 'STATUS;state=OFFLINE;boot=1;fw=1.0.0'));
  assert.deepEqual(h.cli().subs, [{ t: 'inacap/ti3v42/vent01/cmd', o: { qos: 1 } }]);
  const st = h.pubs('status');
  assert.equal(st.length, 1);
  assert.equal(st[0].retain, true);
  assert.equal(st[0].payload, 'STATUS;state=ONLINE;boot=1;fw=1.0.0|9a27eadda6de3c01ee5ccd61f16d695ee8e4ff2b23be88315a3f71a93d47a36f');
  assert.ok(h.log.includes('[MQTT] conectado (TLS validado)'));
});

test('telemetria: primera trama DATA coincide con el vector del firmware', () => {
  const h = crear();
  h.conectar();
  h.avanzar(6000);
  const d = h.pubs('telemetry');
  assert.ok(d.length >= 1);
  assert.equal(d[0].payload, 'DATA;seq=1;t=24.0;h=55.0;fan=0;mode=AUTO;th=28.0;bat=50;int=5;buf=0|89ff4a59445f161ed92b863e203f036d63809747d9e438468f0b24bd180c46d8');
});

test('histeresis AUTO: ON en t>=th, se mantiene hasta t<=th-1', () => {
  const h = crear();
  h.conectar();
  h.dev.entrada.t = 28.0; h.avanzar(2100);
  assert.equal(h.dev.out.rele, true);
  h.dev.entrada.t = 27.5; h.avanzar(2100);
  assert.equal(h.dev.out.rele, true, 'dentro de la banda sigue ON');
  h.dev.entrada.t = 27.1; h.avanzar(2100);
  assert.equal(h.dev.out.rele, true);
  h.dev.entrada.t = 27.0; h.avanzar(2100);
  assert.equal(h.dev.out.rele, false, 't<=th-1 apaga');
  h.dev.entrada.t = 27.9; h.avanzar(2100);
  assert.equal(h.dev.out.rele, false, 'bajo th no enciende');
  assert.ok(h.log.includes('[FAN] ventilador ON'));
  assert.ok(h.log.includes('[FAN] ventilador OFF'));
});

test('CMD firmado: FAN ON -> ACK OK, modo MANUAL; replay rechazado sin ACK', () => {
  const h = crear();
  h.conectar();
  h.enviarCmd(CMD_VECTOR);
  const acks = h.pubs('ack');
  assert.equal(acks.length, 1);
  assert.equal(acks[0].payload, P.construirTrama(KEY, 'ACK;cid=app-a1b2c3d4-0f3a;seq=1;op=FAN;res=OK;msg=ok'));
  assert.equal(h.dev.modoAuto, false);
  h.avanzar(100);
  assert.equal(h.dev.out.rele, true);
  h.enviarCmd(CMD_VECTOR);
  assert.equal(h.pubs('ack').length, 1);
  assert.ok(h.log.some((l) => l.startsWith('[RECHAZADA][MQTT] motivo=seq repetido o antiguo (replay)')));
  // seq menor tambien es replay; seq mayor es aceptado
  h.enviarCmd(h.cmd('app-a1b2c3d4-0f3a', 0, 'FAN', 'OFF'));
  assert.equal(h.pubs('ack').length, 1);
  h.enviarCmd(h.cmd('app-a1b2c3d4-0f3a', 2, 'FAN', 'OFF'));
  assert.equal(h.pubs('ack').length, 2);
});

test('anti-replay es independiente por cid', () => {
  const h = crear();
  h.conectar();
  h.enviarCmd(h.cmd('app-aaaa', 5, 'PING', '0'));
  h.enviarCmd(h.cmd('app-bbbb', 1, 'PING', '0'));
  assert.equal(h.pubs('ack').length, 2);
});

test('HMAC invalido o ausente: se rechaza sin ACK', () => {
  const h = crear();
  h.conectar();
  h.enviarCmd(CMD_VECTOR.replace('val=ON', 'val=OFF'));
  h.enviarCmd('CMD;cid=a;seq=9;op=FAN;val=ON');
  assert.equal(h.pubs('ack').length, 0);
  assert.ok(h.log.some((l) => l.includes('motivo=HMAC invalido')));
  assert.ok(h.log.some((l) => l.includes('motivo=formato (sin hmac)')));
});

test('rangos y lista blanca de comandos', () => {
  const h = crear();
  h.conectar();
  const ack = (op, val, seq) => {
    const antes = h.pubs('ack').length;
    h.enviarCmd(h.cmd('app-x', seq, op, val));
    const a = h.pubs('ack');
    assert.equal(a.length, antes + 1);
    return a[a.length - 1].payload.split('|')[0];
  };
  assert.match(ack('TH', '50', 1), /res=ERR;msg=fuera de rango$/);
  assert.match(ack('TH', '14.9', 2), /res=ERR;msg=fuera de rango$/);
  assert.match(ack('TH', '-5', 3), /res=ERR;msg=val invalido$/);
  assert.match(ack('TH', '30.5', 4), /res=OK;msg=ok$/);
  assert.equal(h.dev.umbral, 30.5);
  assert.match(ack('TH', '15.0', 5), /res=OK/);
  assert.match(ack('TH', '45.0', 6), /res=OK/);
  assert.match(ack('INT', '1', 7), /res=ERR;msg=fuera de rango$/);
  assert.match(ack('INT', '61', 8), /res=ERR;msg=fuera de rango$/);
  assert.match(ack('INT', 'ab', 9), /res=ERR;msg=val invalido$/);
  assert.match(ack('INT', '2', 10), /res=OK/);
  assert.match(ack('INT', '60', 11), /res=OK/);
  assert.equal(h.dev.intervaloSeg, 60);
  assert.match(ack('FAN', 'MAYBE', 12), /res=ERR;msg=val invalido$/);
  assert.match(ack('MODE', 'X', 13), /res=ERR;msg=val invalido$/);
  assert.match(ack('PING', '1', 14), /res=ERR;msg=val invalido$/);
  assert.match(ack('PING', '0', 15), /res=OK;msg=pong$/);
  assert.match(ack('REBOOT', '0', 16), /op=REBOOT;res=ERR;msg=op no permitida$/);
});

test('MODE AUTO reevalua el control con la ultima temperatura', () => {
  const h = crear();
  h.conectar();
  h.dev.entrada.t = 35; h.avanzar(2100);
  h.enviarCmd(h.cmd('app-x', 1, 'FAN', 'OFF'));
  h.avanzar(100);
  assert.equal(h.dev.out.rele, false);
  h.enviarCmd(h.cmd('app-x', 2, 'MODE', 'AUTO'));
  assert.equal(h.dev.ventiladorOn, true);
});

test('comando local por Serial: sin HMAC ni replay, ACK solo en consola', () => {
  const h = crear();
  h.conectar();
  h.dev.serialLinea('CMD;cid=local;seq=1;op=FAN;val=ON');
  h.dev.serialLinea('CMD;cid=local;seq=1;op=FAN;val=OFF');
  assert.equal(h.pubs('ack').length, 0);
  assert.ok(h.log.includes('[RX-SERIAL] CMD;cid=local;seq=1;op=FAN;val=ON'));
  assert.ok(h.log.includes('[RX][CMD][SERIAL] cid=local seq=1 op=FAN val=ON'));
  assert.ok(h.log.includes('[LOCAL][ACK] ACK;cid=local;seq=1;op=FAN;res=OK;msg=ok'));
  h.dev.serialLinea('CMD;op=FAN;val=ON');
  assert.ok(h.log.some((l) => l.startsWith('[RECHAZADA][SERIAL] motivo=campos faltantes o invalidos')));
});

test('buffer offline: guarda sin conexion y reenvia en orden con buf=1', () => {
  const h = crear();
  h.conectar();
  h.avanzar(5200);
  assert.equal(h.pubs('telemetry').length >= 1, true);
  const previos = h.pubs('telemetry').length;
  h.dev.setRed(false);
  h.avanzar(5000 * 4 + 200);
  assert.equal(h.dev.mqttConectado, false);
  assert.equal(h.cli().ended, true);
  assert.ok(h.dev.buffer.length >= 3, 'lecturas en buffer: ' + h.dev.buffer.length);
  assert.ok(h.log.some((l) => l.startsWith('[BUFFER] lectura seq=')));
  assert.ok(h.log.includes('[WIFI] conexion perdida'));
  const n = h.dev.buffer.length;
  const seqs = h.dev.buffer.map((l) => l.seq);
  h.dev.setRed(true);
  h.avanzar(4000);
  h.cli().aceptar();
  h.avanzar(n * 100 + 500);
  assert.equal(h.dev.buffer.length, 0);
  const nuevos = h.pubs('telemetry').slice(previos).map((p) => p.payload);
  const buf = nuevos.filter((p) => p.includes(';buf=1|'));
  // Durante la reconexion siguen llegando lecturas nuevas que tambien se encolan (orden preservado)
  const recibidas = buf.map((p) => Number(/seq=(\d+)/.exec(p)[1]));
  assert.ok(recibidas.length >= n);
  assert.deepEqual(recibidas.slice(0, n), seqs);
  assert.deepEqual(recibidas, [...recibidas].sort((a, b) => a - b));
  for (const p of buf) assert.equal(P.verificarTrama(KEY, p).ok, true);
});

test('buffer circular: capacidad 60, descarta la mas antigua', () => {
  const h = crear();
  h.conectar();
  h.dev.entrada.red = false;
  h.dev.intervaloSeg = 2;
  h.avanzar(2000 * 70 + 1000);
  assert.equal(h.dev.buffer.length, 60);
  assert.equal(h.dev.buffer[59].seq - h.dev.buffer[0].seq, 59);
  assert.ok(h.dev.buffer[0].seq > 1);
});

test('falla segura: 3 lecturas invalidas -> fan ON, LED alarma, sin DATA; recupera', () => {
  const h = crear();
  h.conectar();
  h.avanzar(5200);
  h.dev.entrada.sensorRoto = true;
  h.avanzar(2100 * 3);
  assert.equal(h.dev.fallaSensor, true);
  assert.equal(h.dev.out.rele, true);
  assert.equal(h.dev.out.ledAlarm, true);
  assert.ok(h.log.includes('[SENSOR] lectura invalida (3/3)'));
  assert.ok(h.log.includes('[ALARMA] falla del DHT22: ventilador ON y LED de alarma (falla segura)'));
  const antes = h.pubs('telemetry').length;
  h.avanzar(12000);
  assert.equal(h.pubs('telemetry').length, antes, 'no se publica sin dato valido');
  h.enviarCmd(h.cmd('app-x', 1, 'FAN', 'OFF'));
  assert.match(h.pubs('ack').pop().payload, /msg=ok-falla-sensor-fan-forzado\|/);
  assert.equal(h.dev.out.rele, true, 'la falla fuerza el ventilador');
  h.dev.entrada.sensorRoto = false;
  h.avanzar(2100);
  assert.equal(h.dev.fallaSensor, false);
  assert.equal(h.dev.out.ledAlarm, false);
  assert.ok(h.log.includes('[SENSOR] DHT22 recuperado, se reanuda el control normal'));
});

test('backoff MQTT: tras un fallo se duplica el reintento (1, 2, 4... max 30 s)', () => {
  const h = crear();
  h.avanzar(1000);
  const esperados = [1000, 2000, 4000, 8000, 16000, 30000, 30000];
  for (const ms of esperados) {
    h.cli().emit('close');
    assert.ok(h.log.some((l) => l.includes(`reintento en ${ms} ms`)), 'falta backoff ' + ms);
    h.avanzar(ms + 100);
  }
  assert.equal(h.clientes.length, esperados.length + 1);
});

test('bateria: porcentaje de la interfaz = valor en DATA', () => {
  const h = crear();
  for (const p of [0, 1, 37, 50, 99, 100]) { h.dev.entrada.bateriaPct = p; assert.equal(h.dev.leerBateria(), p); }
});
