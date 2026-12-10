# VentiIoT — Ventilador automático con monitoreo y control remoto

Proyecto de la asignatura **TI3V42 — INACAP** (Ingeniería en Informática), Unidad 3, evaluación individual.
**Autor:** Daniel Aguilar Alderete · **Profesor:** Antolín Muñoz.

## 📦 Entrega (Evaluación Sumativa U3)

| Entregable | Dónde |
|---|---|
| Informe completo (PDF / Word) | [docs/informe/](docs/informe/) · [Release v1.0.0](https://github.com/danielaguilaralderete4-prog/ventiiot-ti3v42/releases/tag/v1.0.0) |
| Video de demostración (2:40, sin audio) | [docs/evidencia/video/demo_ventiiot.mp4](docs/evidencia/video/demo_ventiiot.mp4) · Release |
| APK instalable (Android 7.0+) | [Release v1.0.0](https://github.com/danielaguilaralderete4-prog/ventiiot-ti3v42/releases/tag/v1.0.0) |
| Código de la app Android (Kotlin) | [android/](android/) |
| Firmware del microcontrolador ESP32 | [firmware/esp32-ventilador/](firmware/esp32-ventilador/) |
| Gemelo digital del ESP32 usado en las pruebas | [simulador/](simulador/) |
| Reglas de seguridad de Firestore | [firebase/firestore.rules](firebase/firestore.rules) |
| Evidencia de pruebas (capturas, Firestore) | [docs/evidencia/](docs/evidencia/) |
| Arquitectura y protocolo / mockups | [docs/arquitectura.md](docs/arquitectura.md) · [docs/mockups/](docs/mockups/) |

## 1. Descripción

VentiIoT es la continuación de la Unidad 2 (ventilador controlado por un sensor de temperatura que se
enciende automáticamente al superar un umbral programado). En esta unidad el sistema se extiende a una
solución IoT completa: un nodo **ESP32** (firmware para placa real o Wokwi; en las pruebas se usó su gemelo digital, ya que la evaluación es online) publica telemetría por **MQTT sobre TLS** y
una **aplicación Android** permite monitorear y, según el rol del usuario, controlar el ventilador de
forma remota. El sistema incorpora autenticación de usuarios, control de acceso por rol, integridad de
mensajes, operación sin conexión y registro de eventos de seguridad, conforme a **ISO/IEC 27400**.

Funcionalidades principales:

- Telemetría de temperatura, humedad, estado del ventilador, modo, umbral y batería simulada del nodo.
- Control remoto (rol administrador): encendido/apagado, modo AUTO/MANUAL, umbral (15–45 °C), intervalo de telemetría y prueba de enlace.
- Rol visor: solo monitoreo. Dos o más dispositivos reciben los datos en tiempo real.
- Historial con gráfico de temperatura y lista de lecturas; registro de eventos y de tramas rechazadas.
- Resiliencia: el ESP32 mantiene el control AUTO sin red y la app encola comandos y lecturas hasta reconectar.

## 2. Arquitectura

```mermaid
flowchart LR
    subgraph AND["Dispositivos Android"]
        A1["App VentiIoT<br/>(administrador)"]
        A2["App VentiIoT<br/>(visor)"]
    end
    B[("Broker HiveMQ<br/>MQTT 3.1.1 sobre TLS :8883")]
    E["ESP32 (Wokwi)<br/>DHT22, relé, LEDs"]
    subgraph FB["Firebase"]
        AU["Authentication"]
        FS["Cloud Firestore"]
    end
    A1 <-->|"cmd / telemetry / ack / status"| B
    A2 <-->|"telemetry / ack / status"| B
    E <-->|"telemetry / ack / status / cmd"| B
    A1 <-->|"login, rol, lecturas, eventos"| AU
    A2 <-->|"login, rol, lecturas, eventos"| AU
    A1 --> FS
    A2 --> FS
```

El detalle (tópicos, QoS, seguridad, resiliencia y Firestore) está en [`docs/arquitectura.md`](docs/arquitectura.md).
Los mockups de la interfaz y el diagrama de navegación están en [`docs/mockups/`](docs/mockups/).

## 3. Tecnologías

| Capa | Tecnología |
|---|---|
| App Android | Kotlin, Jetpack Compose (Material 3), arquitectura MVVM, minSdk 24, targetSdk 35 |
| Mensajería | MQTT 3.1.1 sobre TLS (Eclipse Paho), broker HiveMQ |
| Firmware | ESP32 (Arduino C++) simulado en Wokwi; DHT22, módulo relé, LEDs, potenciómetro |
| Autenticación y nube | Firebase Authentication, Cloud Firestore |
| Persistencia local | Room (SQLite), EncryptedSharedPreferences, WorkManager |

## 4. Estructura de carpetas

```
app/
├── android/                    Proyecto Android (Gradle, módulo app)
│   └── app/src/main/java/cl/inacap/ventiladoriot/
│       ├── data/               MQTT, Room, Firestore, repositorios
│       ├── security/           Tramas, HMAC, anti-replay, preferencias seguras
│       ├── ui/                 Pantallas, componentes, tema, ViewModels
│       ├── notify/ work/       Notificaciones y sincronización en segundo plano
│       └── model/              Modelos de dominio
├── firmware/esp32-ventilador/  Sketch Arduino, diagram.json (Wokwi), plantilla de secretos
├── firebase/                   Reglas de seguridad de Firestore
├── docs/                       Arquitectura, informe y mockups
└── README.md
```

## 5. Seguridad (resumen ISO/IEC 27400)

1. **Transporte cifrado:** MQTT sobre TLS 1.2+ (puerto 8883) con validación del certificado del broker.
2. **Autenticación:** usuario y clave del broker distintos para ESP32 y app; Firebase Authentication para los usuarios.
3. **Integridad y autenticidad:** HMAC-SHA256 en cada trama y protección anti-replay mediante número de secuencia.
4. **Control de acceso por rol:** `admin` controla; `viewer` solo monitorea. Reforzado por reglas de Firestore.
5. **Secretos fuera del repositorio:** `secrets.properties`, `google-services.json` y `secrets.h` están excluidos por `.gitignore`.
6. **Datos locales protegidos:** EncryptedSharedPreferences, `allowBackup=false`, tráfico en claro deshabilitado.
7. **Mínimo privilegio:** solo permisos INTERNET, ACCESS_NETWORK_STATE y POST_NOTIFICATIONS.
8. **Validación de entradas** y **registro de eventos de seguridad** (tramas rechazadas, inicios de sesión).
9. **Privacidad:** solo se almacenan correo y rol del usuario.

## 6. Protocolo de tramas

Formato ASCII de una línea: `<TIPO>;k1=v1;k2=v2;...|<hmac>`, donde `<hmac>` es HMAC-SHA256 (hex) calculado sobre el texto previo al `|`.

| Trama | Dirección | Tópico (`inacap/ti3v42/vent01/`) |
|---|---|---|
| DATA | ESP32 → app | `telemetry` |
| CMD | app → ESP32 | `cmd` |
| ACK | ESP32 → app | `ack` |
| STATUS | ESP32 → app (retained, incluye LWT) | `status` |

Ejemplo (el HMAC es ilustrativo):

```
DATA;seq=1042;t=27.4;h=58.0;fan=0;mode=AUTO;th=28.0;bat=82;int=5;buf=0|9f2c...e1a7
CMD;cid=app-3fa9c1d2-a1b2;seq=17;op=TH;val=29.0|4b7e...90cd
ACK;cid=app-3fa9c1d2-a1b2;seq=17;op=TH;res=OK;msg=umbral actualizado|c01d...5b3e
```

Operaciones de `CMD`: `FAN` (ON/OFF), `MODE` (AUTO/MANUAL), `TH` (15.0–45.0), `INT` (2–60 s), `PING`.
Se descartan las tramas con HMAC inválido, campos faltantes o `seq` repetido.

## 7. Compilación de la app Android

Requisitos: Android Studio reciente, JDK 17 y un proyecto Firebase propio.

1. **Secretos del broker y clave HMAC:** copiar `android/secrets.properties.example` a `android/secrets.properties` y completar `MQTT_HOST`, `MQTT_PORT`, `MQTT_USER`, `MQTT_PASS` y `HMAC_KEY` (la misma clave que el firmware).
2. **Firebase:** crear un proyecto, habilitar Authentication (correo y contraseña) y Firestore, registrar la app con el paquete `cl.inacap.ventiladoriot` y descargar `google-services.json` a `android/app/`. Publicar las reglas de `firebase/firestore.rules`.
3. **Rol administrador:** los usuarios nuevos se crean como `viewer`; para asignar `admin`, editar el campo `role` en `users/{uid}` desde la consola de Firebase.
4. Compilar desde `android/`: `./gradlew assembleDebug` (en Windows `gradlew.bat assembleDebug`) o ejecutar desde Android Studio.

Ninguno de estos archivos secretos se versiona.

## 8. Firmware en Wokwi

El sketch, el circuito (`diagram.json`) y las instrucciones de configuración (`secrets.h`, librerías, CA del broker) están en
[`firmware/esp32-ventilador/README.md`](firmware/esp32-ventilador/README.md).

## 9. Prueba con dos emuladores

1. Iniciar el firmware en Wokwi con las mismas credenciales de broker y la misma `HMAC_KEY` que la app.
2. Crear dos AVD en Android Studio y ejecutar la app en ambos.
3. En el primero iniciar sesión con una cuenta de rol `admin`; en el segundo, con una cuenta `viewer`.
4. Verificar que ambos muestran la telemetría y el chip "Conectado · TLS"; solo el administrador ve los controles.
5. Desde el administrador, cambiar el umbral o el modo y comprobar que el visor refleja el cambio y que el evento ACK aparece en la pantalla Eventos.
6. Probar la resiliencia: desconectar la red del emulador administrador, emitir un comando (queda en cola) y reconectar.

## 10. Datos académicos

- **Asignatura:** TI3V42, INACAP — Ingeniería en Informática.
- **Autor:** Daniel Aguilar.
