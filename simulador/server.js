'use strict';
// Servidor del gemelo digital: dispositivo simulado + interfaz web (HTTP + WebSocket) en localhost.
const fs = require('fs');
const path = require('path');
const http = require('http');
const { exec } = require('child_process');
const mqtt = require('mqtt');
const { WebSocketServer } = require('ws');
const { Device } = require('./lib/device');
const CA = require('./lib/ca');

const rutaConfig = path.join(__dirname, 'config.json');
const rutaEstado = path.join(__dirname, 'estado.json');

if (!fs.existsSync(rutaConfig)) {
  console.error('Falta config.json. Copie config.example.json como config.json y complete los datos.');
  process.exit(1);
}
const config = JSON.parse(fs.readFileSync(rutaConfig, 'utf8'));
for (const k of ['host', 'port', 'hmacKey', 'deviceId']) {
  if (config[k] === undefined || config[k] === '') { console.error(`config.json: falta el campo "${k}".`); process.exit(1); }
}
const WEB_PORT = Number(config.webPort) || 8080;

// Contador de arranques persistente (equivalente a Preferences/NVS del ESP32)
function siguienteBoot() {
  let n = 0;
  try { n = Number(JSON.parse(fs.readFileSync(rutaEstado, 'utf8')).boot) || 0; } catch (e) { n = 0; }
  n += 1;
  fs.writeFileSync(rutaEstado, JSON.stringify({ boot: n }));
  return n;
}

const ca = CA[config.caSeleccion === 2 ? 2 : 1];
const dev = new Device({
  config,
  bootCount: siguienteBoot(),
  createClient: (opts) => mqtt.connect({ ...opts, ca }), // TLS con validacion del certificado
});

// ----------------------------------------------------------------------- log
const historial = [];
dev.on('log', (linea) => {
  const ts = new Date().toLocaleTimeString('es-CL', { hour12: false });
  const item = { ts, linea };
  historial.push(item);
  if (historial.length > 500) historial.shift();
  console.log(`[${ts}] ${linea}`);
  difundir({ type: 'log', ...item });
});

// ----------------------------------------------------------------------- HTTP + WS
const html = () => fs.readFileSync(path.join(__dirname, 'public', 'index.html'));
const server = http.createServer((req, res) => {
  if (req.method === 'GET' && (req.url === '/' || req.url === '/index.html')) {
    res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8', 'Cache-Control': 'no-store' });
    res.end(html());
  } else {
    res.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' });
    res.end('No encontrado');
  }
});
const origenesOk = new Set(); // se completa al conocer el puerto efectivo
const wss = new WebSocketServer({ noServer: true });
server.on('upgrade', (req, socket, head) => {
  if (req.headers.origin && !origenesOk.has(req.headers.origin)) { socket.destroy(); return; }
  wss.handleUpgrade(req, socket, head, (ws) => wss.emit('connection', ws, req));
});

function difundir(obj) {
  const txt = JSON.stringify(obj);
  for (const c of wss.clients) if (c.readyState === 1) c.send(txt);
}

let rampa = null; // 'up' | 'down' | null
const num = (v, min, max, def) => {
  const x = Number(v);
  return Number.isFinite(x) ? Math.min(max, Math.max(min, x)) : def;
};

wss.on('connection', (ws) => {
  ws.send(JSON.stringify({ type: 'init', historial, estado: estado() }));
  ws.on('message', (data) => {
    let m;
    try { m = JSON.parse(data.toString()); } catch (e) { return; }
    const e = dev.entrada;
    switch (m.type) {
      case 'temp': e.t = Math.round(num(m.v, 10, 50, e.t) * 10) / 10; break;
      case 'hum': e.h = Math.round(num(m.v, 0, 100, e.h) * 10) / 10; break;
      case 'bat': e.bateriaPct = Math.round(num(m.v, 0, 100, e.bateriaPct)); break;
      case 'falla': e.sensorRoto = !!m.v; break;
      case 'red': dev.setRed(!!m.v); break;
      case 'rampa': rampa = m.v === 'up' || m.v === 'down' ? m.v : null; break;
      case 'serial': if (typeof m.v === 'string') dev.serialLinea(m.v.slice(0, 400)); break;
      default: break;
    }
  });
});

const estado = () => ({ ...dev.snapshot(), rampa });

// Rampa de temperatura (calentar / enfriar gradual)
setInterval(() => {
  if (!rampa) return;
  const e = dev.entrada;
  e.t = Math.round((e.t + (rampa === 'up' ? 0.1 : -0.1)) * 10) / 10;
  if (e.t >= 50) { e.t = 50; rampa = null; }
  if (e.t <= 10) { e.t = 10; rampa = null; }
}, 250);

// Lazo del firmware (loop) y difusion de estado
const t0 = Date.now();
dev.setup();
setInterval(() => dev.tick(Date.now() - t0), 20);
let ultimo = '';
setInterval(() => {
  const txt = JSON.stringify(estado());
  if (txt !== ultimo) { ultimo = txt; difundir({ type: 'estado', estado: JSON.parse(txt) }); }
}, 200);

// Si el puerto esta ocupado (p. ej. otro servicio en 8080) se prueba el siguiente
function escuchar(puerto, intentos) {
  server.listen(puerto, '127.0.0.1');
  server.once('error', (err) => {
    if ((err.code === 'EADDRINUSE' || err.code === 'EACCES') && intentos > 0) {
      console.log(`Puerto ${puerto} no disponible (${err.code}); se prueba ${puerto + 1}.`);
      escuchar(puerto + 1, intentos - 1);
    } else {
      console.error('No se pudo abrir el servidor web:', err.message);
      process.exit(1);
    }
  });
}
server.on('listening', () => {
  server.removeAllListeners('error');
  const puerto = server.address().port;
  origenesOk.add(`http://localhost:${puerto}`).add(`http://127.0.0.1:${puerto}`);
  const url = `http://localhost:${puerto}`;
  console.log(`Gemelo digital ESP32 · VentiIoT en ${url}`);
  if (process.argv.includes('--abrir')) exec(`start "" "${url}"`);
});
escuchar(WEB_PORT, 10);

// Apagado ordenado: publica STATUS OFFLINE retenido antes del DISCONNECT limpio (que no dispara
// el LWT), para que las apps no queden viendo el dispositivo como ONLINE.
function salir() {
  if (dev.mqttConectado) {
    dev.publicarTrama(dev.TOPIC.status, `STATUS;state=OFFLINE;boot=${dev.bootCount};fw=1.0.0`, true, 'STATUS');
  }
  setTimeout(() => { dev.cerrarMqtt(false); setTimeout(() => process.exit(0), 300); }, 500);
}
process.on('SIGINT', salir);
process.on('SIGTERM', salir);
