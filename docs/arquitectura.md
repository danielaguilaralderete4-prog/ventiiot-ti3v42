# VentiIoT — Arquitectura y protocolo (documento del master, fuente de verdad)

Proyecto TI3V42 U3 (individual). Continuación de la U2: ventilador controlado por sensor de
temperatura, con encendido automático al superar un umbral programado.

## 1. Componentes

| Componente | Tecnología | Carpeta |
|---|---|---|
| App Android | Kotlin, Jetpack Compose (Material 3), MVVM, minSdk 24, targetSdk 35 | `android/` |
| Microcontrolador | ESP32 DevKit simulado en Wokwi (Arduino C++) | `firmware/esp32-ventilador/` |
| Broker | MQTT 3.1.1 sobre TLS (puerto 8883). Producción: HiveMQ Cloud (usuario/clave). Desarrollo: `broker.hivemq.com:8883` | — |
| Autenticación | Firebase Authentication (correo + contraseña) | — |
| Datos en la nube | Cloud Firestore | — |
| Datos locales / offline | Room (SQLite) | — |

Hardware virtual en Wokwi: DHT22 (temperatura/humedad) en GPIO 15; ventilador representado por
un relé (módulo `wokwi-relay-module`) en GPIO 26 + LED azul indicador en GPIO 27; LED rojo de
alarma en GPIO 2; LED verde "conectado" en GPIO 4; potenciómetro en GPIO 34 que simula el nivel
de batería del nodo (0–100 %).

## 2. Identificadores

- `deviceId` = `vent01`
- Paquete Android: `cl.inacap.ventiladoriot`, nombre visible "VentiIoT".
- `clientId` MQTT de la app: `app-<primeros 8 de uid Firebase>-<4 hex aleatorios por instalación>`.
- `clientId` del ESP32: `esp32-vent01`.

## 3. Tópicos MQTT (prefijo `inacap/ti3v42/vent01/`)

| Tópico | Dirección | QoS | Retained | Contenido |
|---|---|---|---|---|
| `telemetry` | ESP32 → apps | 1 | no | trama DATA |
| `cmd` | app → ESP32 | 1 | no | trama CMD |
| `ack` | ESP32 → apps | 1 | no | trama ACK |
| `status` | ESP32 → apps | 1 | sí | trama STATUS (incluye LWT OFFLINE) |

Nota de implementación: PubSubClient (ESP32) solo publica con QoS 0; las publicaciones del ESP32
(`telemetry`, `ack`, `status`) salen con QoS 0, mientras que el LWT y la suscripción a `cmd` usan
QoS 1. La app publica `cmd` con QoS 1. La pérdida eventual de telemetría se compensa con el
intervalo periódico y el `seq` (huecos detectables).

CA raíz para TLS: `broker.hivemq.com` → Amazon Root CA 1; HiveMQ Cloud → ISRG Root X1
(seleccionable en `secrets.h` con `MQTT_CA_SELECCION`).

Varias apps (≥ 2 dispositivos Android) se suscriben a la vez: una con rol admin controla y la otra
(viewer) monitorea, ambas reciben todo en tiempo real.

## 4. Formato de trama (estilo serial, ASCII, una línea)

```
<TIPO>;k1=v1;k2=v2;...|<hmac>
```

- `<hmac>` = HMAC-SHA256 en hex minúscula (64 caracteres) calculado sobre todo el texto
  ANTES del `|`, con la clave compartida `HMAC_KEY` (secreto, nunca en el repositorio).
- El receptor descarta (y registra en log) toda trama con HMAC inválido, campos faltantes,
  o `seq` repetido/antiguo (anti-replay).
- Separadores: `;` entre campos, `=` entre clave y valor. Sin espacios. Decimales con punto.

### DATA (telemetría, ESP32 → app)
`DATA;seq=<uint32>;t=<°C 1 decimal>;h=<% 1 decimal>;fan=<0|1>;mode=<AUTO|MANUAL>;th=<umbral 1 decimal>;bat=<0-100>;int=<intervalo s>;buf=<0|1>|<hmac>`
- `buf=1` indica lectura re-enviada desde el buffer offline del ESP32 tras reconectar.
- `seq` del ESP32 es monotónico; la app descarta `seq <= último seq aceptado` (excepto si el
  ESP32 reinicia: si llega STATUS ONLINE con `boot=<n>` nuevo, la app reinicia su contador).

### CMD (comando, app → ESP32)
`CMD;cid=<clientId>;seq=<uint32>;op=<OP>;val=<VAL>|<hmac>`

| op | val | Efecto |
|---|---|---|
| `FAN` | `ON`/`OFF` | Enciende/apaga ventilador (pasa automáticamente a modo MANUAL) |
| `MODE` | `AUTO`/`MANUAL` | En AUTO: fan=1 si t ≥ th, fan=0 si t ≤ th − 1.0 (histéresis 1 °C) |
| `TH` | 15.0–45.0 | Umbral de encendido automático |
| `INT` | 2–60 | Intervalo de telemetría en segundos (ahorro de energía) |
| `PING` | `0` | Solicita ACK inmediato (prueba de enlace) |

- El ESP32 guarda el último `seq` aceptado por cada `cid` (tabla de hasta 8 clientes) y rechaza
  repetidos. La app persiste su contador `seq` (DataStore) para no repetirlo tras reinicios.
- Validación de rango estricta en el ESP32 (lista blanca de `op` y `val`).

### ACK (ESP32 → app)
`ACK;cid=<clientId>;seq=<seq del CMD>;op=<OP>;res=<OK|ERR>;msg=<texto corto sin ; ni |>|<hmac>`

### STATUS (ESP32 → apps, retained)
- Al conectar: `STATUS;state=ONLINE;boot=<contador de arranques>;fw=1.0.0|<hmac>`
- LWT (configurado al conectar): `STATUS;state=OFFLINE;boot=<n>;fw=1.0.0|<hmac>`

## 5. Seguridad (ISO/IEC 27400 + familia 27000)

1. Transporte cifrado: MQTT sobre TLS 1.2+ (8883) con validación del certificado del broker
   (ESP32: CA raíz ISRG Root X1 embebida; Android: almacén de confianza del sistema).
2. Autenticación del broker: usuario/clave distintos para ESP32 y app (HiveMQ Cloud Access
   Management). Autenticación del usuario: Firebase Auth (contraseñas nunca se guardan en la app).
3. Integridad y autenticidad de mensajes: HMAC-SHA256 por trama + anti-replay por `seq`.
4. Control de acceso por rol (Firestore `users/{uid}.role` = `admin` | `viewer`): solo admin ve y
   envía comandos; viewer solo monitorea. Reglas de seguridad de Firestore lo refuerzan.
5. Secretos fuera del código: Android → `android/secrets.properties` (en .gitignore) → BuildConfig;
   ESP32 → `secrets.h` (en .gitignore) con plantilla `secrets.example.h`.
6. Datos sensibles locales: sesión/ajustes en EncryptedSharedPreferences (Android Keystore).
   `android:allowBackup="false"`, `usesCleartextTraffic="false"` + network_security_config.
7. Mínimo privilegio en permisos: INTERNET, ACCESS_NETWORK_STATE, POST_NOTIFICATIONS. No se usa
   Bluetooth (justificar en informe: el enlace es Wi-Fi/MQTT).
8. Validación de entradas (correo, contraseña ≥ 8 con letras y números, rangos de comandos).
9. Registro de eventos de seguridad (tramas rechazadas, logins) en Room + Firestore `events`.
10. Datos personales mínimos: solo correo y rol; no se recolecta ubicación ni otros datos.

## 6. Resiliencia, offline y contingencia

- ESP32: reconexión automática Wi-Fi y MQTT con backoff exponencial (1, 2, 4… máx 30 s).
  Buffer circular en RAM de 60 lecturas mientras no hay MQTT; al reconectar las publica con `buf=1`.
  **El control AUTO sigue funcionando localmente sin conexión** (modo seguro: si el DHT22 falla 3
  lecturas seguidas → ventilador ON + LED alarma, falla segura).
- App: Paho MQTT con `automaticReconnect` + `cleanSession=false`; indicador de estado de conexión
  (Conectado / Reconectando / Sin red / Dispositivo offline vía LWT).
  Toda lectura se guarda en Room (`readings`, campo `synced`). Un `SyncWorker` (WorkManager,
  restricción NETWORK_CONNECTED) sube a Firestore en lotes las no sincronizadas.
  Comandos emitidos sin conexión se encolan en Room (`pending_commands`) y se envían al reconectar
  (con nuevo `seq`), con expiración de 5 min.
- Alerta: notificación local si t ≥ th + 3 °C o si el dispositivo pasa a OFFLINE.

## 7. Energía

- ESP32: intervalo de telemetría configurable (`INT`), `WiFi.setSleep(true)` (modem sleep),
  publicación solo cuando cambia algo relevante o vence el intervalo, nivel de batería simulado.
- App: una sola conexión MQTT compartida, keepAlive 60 s, subida a Firestore por lotes vía
  WorkManager (no por cada lectura), sin servicios en primer plano permanentes.

## 8. Firestore

```
users/{uid}            { email, role: "viewer"|"admin", createdAt }
devices/vent01/readings/{autoId} { seq, t, h, fan, mode, th, bat, ts, buf, by(uid) }
devices/vent01/events/{autoId}   { type, detail, ts, uid }
```
Al registrarse, el usuario se crea con `role: "viewer"`; el admin se asigna desde la consola.

Reglas (`firebase/firestore.rules`):
- `users/{uid}`: leer/crear solo el propio; `role` en create debe ser "viewer"; no puede
  modificar su `role`.
- `readings` y `events`: leer y crear si autenticado; sin update/delete.

## 9. Pantallas de la app

1. Login (correo, contraseña, mostrar/ocultar, errores claros) 2. Registro
3. Panel (temp/hum grandes, estado ventilador, modo, umbral, batería nodo, chip de conexión;
   admin: botón ventilador, switch AUTO/MANUAL, slider umbral, selector intervalo)
4. Historial (gráfico simple de temperatura con Canvas + lista; filtro últimas 1h/24h)
5. Eventos y seguridad (log de comandos, ACKs, tramas rechazadas)
6. Ajustes (rol actual, estado TLS, intervalo, cerrar sesión, versión)
