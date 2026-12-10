# Gemelo digital del ESP32 · VentiIoT

Réplica local (Node.js) del firmware `firmware/esp32-ventilador/sketch.ino`. Reemplaza a Wokwi en la
demostración: implementa el mismo protocolo de `docs/arquitectura.md` (tramas DATA/CMD/ACK/STATUS con
HMAC-SHA256, anti-replay por `cid`, LWT retenido, histéresis de 1 °C, rangos de comandos, buffer offline
de 60 lecturas con `buf=1`, contador de arranques persistente y falla segura del sensor) y se conecta al
mismo broker por MQTT sobre TLS (puerto 8883, validación de certificado).

## Uso

1. Doble clic en `iniciar-simulador.bat` (instala dependencias si faltan, inicia el servidor y abre
   `http://localhost:8080`). Alternativa manual: `npm install` y `npm start`.
2. Configuración en `config.json` (se crea desde `config.example.json`; no se versiona): `host`, `port`,
   `user`, `pass`, `hmacKey` (debe ser idéntica a la de la app), `deviceId`, `caSeleccion`
   (1 = Amazon Root CA 1 para `broker.hivemq.com`, 2 = ISRG Root X1 para HiveMQ Cloud) y `webPort`.
3. En la interfaz: mueva temperatura, humedad y batería; active la falla del DHT22; corte y restablezca la
   conexión para observar el buffer offline y su reenvío con `buf=1`. El monitor serial muestra las mismas
   líneas del firmware y acepta comandos locales, por ejemplo `CMD;cid=local;seq=1;op=FAN;val=ON`
   (como en el firmware, `cid` y `seq` son obligatorios; el HMAC se ignora en el origen local).

## Pruebas

`npm test` ejecuta las pruebas de codec/HMAC (con los vectores del firmware) y del comportamiento del
dispositivo (histéresis, replay, rangos, buffer offline, falla segura). No requieren red.

## Notas

- El contador `boot` se guarda en `estado.json` (equivalente a NVS) y aumenta en cada arranque.
- Al "cortar la conexión" se destruye el socket sin DISCONNECT; el broker publica el LWT (OFFLINE) al
  vencer el keepalive (~90 s), igual que ante una caída real de Wi-Fi.
- Al restablecer, el temporizador de reintento Wi-Fi se reinicia para no esperar hasta 30 s; el backoff
  MQTT (1, 2, 4… 30 s) se conserva.
