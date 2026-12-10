# VentiIoT: Sistema IoT de control de ventilador por temperatura con aplicación Android, ESP32 (Wokwi), MQTT/TLS y Firebase

**Institución:** INACAP — Carrera de Ingeniería en Informática
**Asignatura:** TI3V42 Aplicaciones Móviles para IoT
**Evaluación:** Unidad 3, evaluación sumativa (35 %), trabajo individual
**Estudiante:** [PENDIENTE: nombre y RUT]
**Docente:** [PENDIENTE: nombre del docente]
**Fecha:** [PENDIENTE]

---

## Resumen

El presente informe documenta el diseño, la implementación y la evaluación de VentiIoT, una solución de Internet de las Cosas que da continuidad al proyecto de la Unidad 2 (un ventilador controlado por un sensor de temperatura que se enciende automáticamente al alcanzar una temperatura programada). En esta unidad se incorpora una aplicación móvil Android desarrollada en Kotlin con Jetpack Compose, un microcontrolador ESP32 simulado en la plataforma Wokwi, comunicación mediante MQTT sobre TLS, autenticación con Firebase Authentication y persistencia en Room y Cloud Firestore. Se describen las decisiones tecnológicas, las medidas de seguridad alineadas con ISO/IEC 27400, los mecanismos de integridad (HMAC-SHA256 y anti-replay), la resiliencia ante fallas, el almacenamiento temporal, la estimación de consumo de energía, la compatibilidad y el plan de pruebas. Los resultados de las pruebas se encuentran marcados como pendientes de ejecución y no se reportan datos medidos que no hayan sido obtenidos.

**Palabras clave:** IoT, MQTT, TLS, ESP32, Android, Kotlin, Firebase, ISO/IEC 27400.

---

## 1. Introducción

La proliferación de dispositivos conectados ha trasladado el control de sistemas físicos cotidianos hacia aplicaciones móviles. Sin embargo, la conectividad introduce riesgos de seguridad, privacidad y disponibilidad que deben abordarse desde el diseño. En la Unidad 2 de la asignatura se construyó un sistema de ventilación automática: un sensor de temperatura determina cuándo debe encenderse un ventilador al alcanzar un umbral programado. Dicho sistema operaba de forma local y aislada, sin posibilidad de monitoreo ni de configuración remota.

En la Unidad 3 se extiende la solución hacia una arquitectura IoT completa, denominada VentiIoT, compuesta por (a) un nodo con microcontrolador ESP32 que ejecuta el control automático, (b) un bróker MQTT con cifrado TLS, (c) una aplicación Android con dos roles de usuario (administrador y visor) y (d) servicios de nube de Firebase para autenticación y almacenamiento histórico.

Dado que la evaluación se realiza en modalidad en línea, el hardware se implementa en forma virtual mediante Wokwi. Esta decisión corresponde a una práctica habitual de la industria, el prototipado virtual (simulación de hardware antes de la fabricación), que permite validar firmware y lógica de comunicación con bajo costo, reproducibilidad y sin riesgo eléctrico. Los dos dispositivos Android exigidos se representan mediante dos emuladores, o un emulador y un teléfono físico, con los roles de administrador y visor respectivamente.

El informe se organiza en trece capítulos y un conjunto de anexos, entre ellos una matriz de trazabilidad que relaciona cada criterio de la rúbrica con la sección donde se evidencia.

## 2. Objetivos

### 2.1 Objetivo general

Diseñar, implementar y evaluar un sistema IoT seguro para el monitoreo y control remoto de un ventilador activado por temperatura, integrando una aplicación Android, un nodo ESP32 simulado, comunicación MQTT sobre TLS y servicios Firebase, conforme a estándares de desarrollo Android y a las directrices de seguridad y privacidad de ISO/IEC 27400.

### 2.2 Objetivos específicos

1. Identificar la problemática, los dispositivos y los sistemas a conectar, y definir las funcionalidades clave de la solución.
2. Justificar la selección de herramientas y del método de comunicación inalámbrica mediante criterios comparativos.
3. Diseñar los mockups de la aplicación y el mecanismo de autenticación y control de acceso por roles.
4. Implementar la aplicación con una arquitectura MVVM organizada por paquetes y el firmware del nodo ESP32.
5. Aplicar medidas de seguridad (TLS, HMAC, anti-replay, permisos mínimos, protección de datos personales) asociadas a controles concretos.
6. Asegurar la continuidad operativa mediante reconexión automática, almacenamiento temporal y sincronización diferida.
7. Estimar el consumo de energía del nodo y de la aplicación, y proponer medidas de ahorro.
8. Definir y ejecutar un plan de pruebas que permita verificar los requisitos funcionales y de seguridad.

## 3. Problemática

### 3.1 Contexto y problema

Un ventilador controlado por termostato local resuelve el encendido automático, pero presenta limitaciones: (i) no existe visibilidad remota de la temperatura ni del estado del equipo; (ii) el umbral solo puede cambiarse de forma presencial; (iii) no hay registro histórico que permita analizar el comportamiento térmico del recinto; (iv) no existen alertas ante sobretemperatura o ante la caída del dispositivo; y (v) si se agrega conectividad sin controles, el sistema queda expuesto a suplantación, manipulación de comandos y repetición de mensajes capturados.

### 3.2 Dispositivos y sistemas a conectar

| Elemento | Descripción | Rol en el sistema |
|---|---|---|
| Sensor DHT22 (GPIO 15) | Temperatura y humedad | Entrada de medición |
| Relé (GPIO 26) y LED azul (GPIO 27) | Representan el ventilador y su indicador | Actuador |
| LED rojo (GPIO 2) | Alarma | Señalización local |
| LED verde (GPIO 4) | Dispositivo conectado | Señalización local |
| Potenciómetro (GPIO 34) | Simula el nivel de batería del nodo (0–100 %) | Entrada analógica |
| ESP32 DevKit (Wokwi) | Microcontrolador con Wi-Fi | Nodo IoT, control AUTO local |
| Bróker MQTT 3.1.1 sobre TLS (puerto 8883) | HiveMQ Cloud (producción); `broker.hivemq.com:8883` (desarrollo) | Intermediario de mensajes |
| App Android (administrador) | Monitorea y envía comandos | Cliente de control |
| App Android (visor) | Solo monitorea | Cliente de lectura |
| Firebase Authentication | Correo y contraseña | Identidad del usuario |
| Cloud Firestore | Historial, eventos y roles | Nube |
| Room (SQLite) | Base local | Almacenamiento temporal y offline |

### 3.3 Alcance

El sistema controla un único dispositivo (`deviceId = vent01`), y las pruebas se realizan en entorno simulado. No se contempla el control de potencia real del ventilador ni la certificación eléctrica; el relé simulado representa la etapa de conmutación.

## 4. Propuesta de solución y herramientas

### 4.1 Descripción de la solución

La solución consiste en un nodo ESP32 que mide temperatura y humedad, decide localmente el encendido del ventilador (modo AUTO con histéresis de 1 °C) y publica telemetría por MQTT. Las aplicaciones Android se suscriben a los tópicos del dispositivo, muestran el estado en tiempo real y, si el usuario es administrador, envían comandos. Cada mensaje viaja en una trama de texto de estilo serial, firmada con HMAC-SHA256, sobre un canal cifrado con TLS.

### 4.2 Funcionalidades clave

1. Registro e inicio de sesión de usuarios (Firebase Authentication), con rol `viewer` por defecto y `admin` asignado desde la consola.
2. Panel en tiempo real: temperatura, humedad, estado del ventilador, modo, umbral, batería del nodo y estado de conexión.
3. Control remoto (solo administrador): encendido y apagado manual, cambio de modo AUTO/MANUAL, ajuste del umbral (15,0 a 45,0 °C) e intervalo de telemetría (2 a 60 s).
4. Control automático local en el ESP32 con histéresis, incluso sin conexión.
5. Historial de temperatura con gráfico y lista, filtrable por última hora y últimas 24 horas.
6. Registro de eventos y seguridad (comandos, confirmaciones, tramas rechazadas, inicios de sesión).
7. Alertas locales por sobretemperatura (t ≥ umbral + 3 °C) o por caída del dispositivo.
8. Funcionamiento offline: almacenamiento en Room, cola de comandos pendientes y sincronización posterior con Firestore.
9. Modo seguro: si el sensor falla tres lecturas consecutivas, el ventilador se enciende y se activa el LED de alarma.

### 4.3 Justificación de herramientas

La selección se realizó considerando conformidad con la guía de arquitectura de aplicaciones de Android (Android Developers, s. f.-a), con Material Design 3 (Google, s. f.) y con la interoperabilidad de datos, entendida como el uso de formatos y protocolos abiertos que permitan intercambiar información entre componentes heterogéneos.

| Herramienta | Función | Justificación técnica | Estándar o interoperabilidad |
|---|---|---|---|
| Android Studio | Entorno de desarrollo oficial | IDE soportado por Google, con emulador, perfilador y firma de aplicaciones | Herramienta de referencia de Android Developers |
| Kotlin | Lenguaje de la app | Lenguaje preferido por Android; seguridad frente a nulos y corrutinas para asincronía | Recomendado por la guía oficial |
| Jetpack Compose | Interfaz declarativa | Menor código, estado unidireccional y soporte nativo de Material 3 | Material Design 3 mediante `androidx.compose.material3` |
| Paho MQTT (cliente Android/Java) | Cliente MQTT | Implementación abierta del protocolo OASIS MQTT 3.1.1 con reconexión automática y TLS | Interoperable con cualquier bróker estándar (OASIS, 2014) |
| Room | Persistencia local | Capa tipada sobre SQLite con validación de consultas en compilación y soporte de corrutinas y Flow | Componente de la guía de arquitectura (capa de datos) |
| Firebase Authentication | Identidad | Delegación de la gestión de credenciales a un servicio especializado | Estándares de autenticación basados en tokens |
| Cloud Firestore | Base de datos en la nube | Sincronización, escalabilidad gestionada y reglas de seguridad declarativas | Modelo documental con SDK multiplataforma |
| WorkManager | Trabajo diferido | Ejecución garantizada y con restricciones (red disponible) para la sincronización por lotes | API recomendada para trabajo persistente en segundo plano |
| Wokwi | Simulación del ESP32 | Permite validar firmware, sensores y relé sin hardware físico, con conectividad Wi-Fi simulada | Compatible con el framework Arduino para ESP32 |

La arquitectura MVVM con repositorios, ViewModel y flujo de datos unidireccional sigue directamente los principios de separación de responsabilidades y de fuente única de verdad de la guía oficial. En cuanto a interoperabilidad, las tramas utilizan texto ASCII con pares clave-valor, por lo que cualquier cliente MQTT (incluidos herramientas de depuración) puede leerlas, y el historial en Firestore usa campos primitivos (números, cadenas, marcas de tiempo) fácilmente exportables.

### 4.4 Propuesta y retroalimentación

La propuesta de la solución (problemática, dispositivos, funcionalidades y herramientas descritas en las secciones 3 y 4) fue presentada al docente para su revisión, de modo que sus observaciones sean incorporadas antes de la implementación final.

| Campo | Registro |
|---|---|
| Fecha de presentación | [PENDIENTE] |
| Medio de presentación (clase, correo, plataforma) | [PENDIENTE] |
| Observaciones del docente | [PENDIENTE: registrar observaciones] |
| Ajustes realizados al proyecto | [PENDIENTE: describir cambios derivados de la retroalimentación] |
| Fecha de validación de los ajustes | [PENDIENTE] |

## 5. Diseño

### 5.1 Selección del método de comunicación inalámbrica

Se compararon tres alternativas para vincular la aplicación con el nodo: Bluetooth (Classic/BLE) directo, Wi-Fi con conexión directa (por ejemplo, servidor HTTP o socket en el ESP32) y MQTT sobre Wi-Fi. Los valores corresponden a órdenes de magnitud típicos y no a mediciones propias.

| Criterio | Bluetooth (BLE/Classic) | Wi-Fi directo (HTTP/socket) | MQTT sobre Wi-Fi (elegido) |
|---|---|---|---|
| Distancia | Corta: del orden de 10 m en interiores (BLE puede llegar a más en condiciones favorables); exige proximidad física | Alcance de la red local (decenas de metros), limitado a la misma red | Alcance global mientras ambos extremos tengan Internet; no exige proximidad |
| Consumo de energía | Bajo en BLE; moderado en Classic | Alto si el nodo debe mantener un servidor escuchando | Moderado: una conexión persistente con keepAlive; admite modem sleep |
| Estabilidad | Sensible a interferencia y a obstáculos; emparejamiento y reconexión manuales; típicamente un cliente a la vez | Depende de la IP local y de NAT; sin reintentos ni mensajes pendientes integrados | Calidad de servicio (QoS 1), sesión persistente, mensaje de última voluntad (LWT) y reconexión automática |
| Múltiples clientes | Limitado | Requiere que cada cliente conozca la IP del nodo | Natural: publicación y suscripción desacoplada (varias apps a la vez) |
| Seguridad de transporte | Depende del emparejamiento | Requiere implementar TLS en el nodo | TLS 1.2 o superior en el bróker (puerto 8883) |

**Conclusión.** Se elige MQTT sobre Wi-Fi porque el requisito de dos o más dispositivos Android simultáneos y de acceso remoto se resuelve de forma natural con el modelo publicación/suscripción, y porque ofrece mecanismos nativos de resiliencia (QoS, sesión persistente, LWT) y cifrado TLS. La mayor distancia efectiva y la estabilidad compensan el consumo moderado, que se gestiona con las medidas de la sección 9.

### 5.2 Arquitectura general

El flujo es: sensor DHT22 → ESP32 (control AUTO local) → bróker MQTT (TLS) → aplicaciones Android → Room (local) → SyncWorker → Cloud Firestore. El canal de órdenes recorre el camino inverso (aplicación administradora → bróker → ESP32).

[FIGURA: diagrama de arquitectura general con flujo de tramas y servicios]

**Tópicos MQTT** (prefijo `inacap/ti3v42/vent01/`):

| Tópico | Dirección | QoS | Retained | Contenido |
|---|---|---|---|---|
| `telemetry` | ESP32 → apps | 1 | No | Trama DATA |
| `cmd` | app → ESP32 | 1 | No | Trama CMD |
| `ack` | ESP32 → apps | 1 | No | Trama ACK |
| `status` | ESP32 → apps | 1 | Sí | Trama STATUS (incluye LWT OFFLINE) |

Se utiliza QoS 1 (entrega al menos una vez) porque equilibra confiabilidad y costo; las posibles duplicaciones se neutralizan con el número de secuencia (`seq`). El tópico `status` es retenido para que un cliente que se conecta posteriormente conozca de inmediato el estado del dispositivo.

### 5.3 Validación del diseño y autenticación

Se evaluaron tres alternativas para autenticar usuarios:

| Criterio | SQLite local | API propia con MySQL | Firebase Authentication (elegido) |
|---|---|---|---|
| Seguridad | Baja: las credenciales residirían en el dispositivo; sin gestión central ni revocación | Depende de la implementación propia (hash, salting, protección contra fuerza bruta, TLS, parcheo del servidor) | Alta: contraseñas gestionadas por el proveedor, tokens firmados, límites ante intentos repetidos; la app nunca almacena contraseñas |
| Escalabilidad | Nula: los usuarios existen solo en un dispositivo | Alta si se dimensiona y mantiene la infraestructura | Alta y gestionada por el proveedor |
| Facilidad de implementación | Alta al inicio, pero inviable para multiusuario | Baja: exige desarrollar y operar backend, base de datos y despliegue | Alta: SDK oficial, registro e inicio de sesión en pocas líneas |
| Control de acceso por rol | No aplicable de forma centralizada | A implementar | Integrable con reglas de seguridad de Firestore |
| Mantenimiento | Bajo, sin funcionalidad compartida | Alto | Bajo |

**Conclusión.** Firebase Authentication reduce la superficie de ataque al no almacenar contraseñas en la app ni operar un servidor propio de credenciales, y permite que el rol (`admin` o `viewer`) se almacene en Firestore (`users/{uid}.role`) y sea reforzado por reglas de seguridad. Estas establecen que un usuario solo puede leer y crear su propio documento, que el rol en la creación debe ser `viewer` y que no puede modificar su propio rol. La validación del diseño se complementa con validaciones de entrada: correo con formato válido y contraseña de al menos 8 caracteres con letras y números.

### 5.4 Mockups y navegación

Se diseñaron seis pantallas con Material Design 3.

[FIGURA: mockup login]
[FIGURA: mockup registro]
[FIGURA: mockup panel (vista administrador)]
[FIGURA: mockup panel (vista visor)]
[FIGURA: mockup historial]
[FIGURA: mockup eventos y seguridad]
[FIGURA: mockup ajustes]

| Pantalla | Contenido | Acceso |
|---|---|---|
| Login | Correo, contraseña con opción mostrar/ocultar, mensajes de error claros, enlace a registro | Todos |
| Registro | Correo, contraseña y confirmación con validaciones | Todos |
| Panel | Temperatura y humedad en tamaño grande, estado del ventilador, modo, umbral, batería del nodo y chip de conexión. Solo administrador: botón de ventilador, interruptor AUTO/MANUAL, deslizador de umbral y selector de intervalo | Autenticados (controles según rol) |
| Historial | Gráfico de temperatura dibujado con Canvas y lista; filtro de 1 h o 24 h | Autenticados |
| Eventos y seguridad | Registro de comandos, confirmaciones y tramas rechazadas | Solo administrador |
| Ajustes | Rol actual, estado TLS, intervalo, cierre de sesión, versión | Autenticados |

**Navegación.** La aplicación inicia en Login. Desde allí se puede ir a Registro y volver. Tras una autenticación exitosa se accede al Panel, que actúa como destino principal de una barra de navegación inferior con las secciones Panel, Historial, Eventos (visible solo para el administrador) y Ajustes. Al cerrar sesión desde Ajustes se vuelve a Login y se limpia la pila de navegación, de modo que el botón Atrás no permita regresar a pantallas protegidas.

## 6. Implementación

### 6.1 Estructura del proyecto

El repositorio se organiza en carpetas por componente: `android/` (aplicación), `firmware/esp32-ventilador/` (firmware Arduino C++), `firebase/` (reglas de Firestore) y `docs/` (documentación).

### 6.2 Arquitectura MVVM y paquetes

La aplicación (paquete `cl.inacap.ventiladoriot`) sigue la arquitectura recomendada por Android: capa de interfaz (Composables y ViewModel), capa de datos (repositorios y fuentes de datos) y, opcionalmente, una capa de dominio. La estructura de paquetes propuesta es la siguiente (los nombres definitivos deben coincidir con el código entregado):

| Paquete | Responsabilidad |
|---|---|
| `ui` (con subpaquetes `login`, `panel`, `historial`, `eventos`, `ajustes`, `theme`) | Pantallas en Compose y ViewModels con estado expuesto como `StateFlow` |
| `data.mqtt` | Cliente Paho, suscripciones, reconexión y estado de conexión |
| `data.protocol` | Construcción, análisis y firma de tramas (DATA, CMD, ACK, STATUS) y verificación de HMAC y `seq` |
| `data.local` | Base Room: entidades `readings`, `pending_commands` y eventos; DAO |
| `data.remote` | Acceso a Firebase Authentication y Firestore |
| `data.repository` | Repositorios que combinan fuentes y exponen datos a los ViewModels |
| `work` | `SyncWorker` (WorkManager) |
| `security` | Gestión de secretos (BuildConfig), EncryptedSharedPreferences |
| `notifications` | Alertas locales |

El flujo es unidireccional: la interfaz emite eventos al ViewModel, este invoca al repositorio y el estado resultante se observa desde la interfaz. Room actúa como fuente única de verdad para el historial; las lecturas recibidas por MQTT se guardan primero en Room y la interfaz las observa desde allí.

### 6.3 Firmware del ESP32

El firmware, escrito en Arduino C++, ejecuta un ciclo que: (1) lee el DHT22 y el potenciómetro; (2) aplica el control AUTO (fan = 1 si t ≥ th; fan = 0 si t ≤ th − 1,0); (3) mantiene la conexión Wi-Fi y MQTT con backoff exponencial; (4) publica DATA según el intervalo configurado; (5) procesa CMD con validación de lista blanca de operaciones y rangos, y responde con ACK. Los secretos (credenciales Wi-Fi y MQTT, clave HMAC) residen en `secrets.h`, excluido del control de versiones y acompañado de una plantilla `secrets.example.h`.

[CAPTURA: circuito del ESP32 en Wokwi con DHT22, relé, LED y potenciómetro]
[CAPTURA: monitor Serial de Wokwi durante el arranque y la conexión MQTT]

### 6.4 Protocolo de tramas

El formato es `<TIPO>;k1=v1;k2=v2;...|<hmac>`, ASCII en una línea, con `;` como separador de campos y `=` entre clave y valor. Los tipos son:

| Tipo | Sentido | Campos |
|---|---|---|
| DATA | ESP32 → apps | `seq`, `t`, `h`, `fan`, `mode`, `th`, `bat`, `int`, `buf` |
| CMD | app → ESP32 | `cid`, `seq`, `op`, `val` |
| ACK | ESP32 → apps | `cid`, `seq`, `op`, `res`, `msg` |
| STATUS | ESP32 → apps | `state`, `boot`, `fw` |

Operaciones de comando admitidas:

| op | val | Efecto |
|---|---|---|
| `FAN` | `ON` / `OFF` | Enciende o apaga el ventilador (pasa a modo MANUAL) |
| `MODE` | `AUTO` / `MANUAL` | Selecciona el modo de control |
| `TH` | 15,0 a 45,0 | Umbral de encendido automático |
| `INT` | 2 a 60 | Intervalo de telemetría en segundos |
| `PING` | `0` | Solicita un ACK inmediato (prueba de enlace) |

### 6.5 Permisos y su justificación

La aplicación declara únicamente los permisos estrictamente necesarios, en aplicación del principio de mínimo privilegio:

| Permiso | Justificación |
|---|---|
| `INTERNET` | Conexión al bróker MQTT, a Firebase Authentication y a Firestore |
| `ACCESS_NETWORK_STATE` | Detectar disponibilidad de red para el indicador de conexión, la reconexión y la restricción de WorkManager |
| `POST_NOTIFICATIONS` | Mostrar alertas locales de sobretemperatura o dispositivo fuera de línea (solicitado en tiempo de ejecución desde Android 13) |

**Por qué no se utiliza Bluetooth.** El enlace entre la aplicación y el nodo es Wi-Fi/MQTT a través del bróker; la aplicación nunca se comunica directamente con el ESP32. Por ello no se declaran `BLUETOOTH_CONNECT`, `BLUETOOTH_SCAN` ni permisos de ubicación (que en versiones anteriores de Android se asociaban al escaneo Bluetooth). Evitarlos reduce la superficie de ataque, evita solicitar datos sensibles innecesarios y respalda la minimización de datos personales (sección 7.4). Adicionalmente, se establecen `android:allowBackup="false"` y `usesCleartextTraffic="false"` con un archivo `network_security_config`.

[CAPTURA: archivo AndroidManifest.xml mostrando los permisos declarados]

## 7. Seguridad (ISO/IEC 27400)

### 7.1 Marco normativo

ISO/IEC 27400:2022 entrega directrices de seguridad y privacidad para IoT, abordando riesgos y controles a lo largo del ciclo de vida de las soluciones (ISO/IEC, 2022). Se relaciona con las normas ISO/IEC 27001 (requisitos para un sistema de gestión de seguridad de la información) e ISO/IEC 27002 (catálogo de controles de seguridad), de modo que las medidas de este proyecto pueden entenderse como controles técnicos de una gestión de seguridad más amplia. En este informe no se citan números de cláusula específicos; las relaciones se establecen a nivel de principios y controles, y deben contrastarse con el texto de la norma.

### 7.2 Medidas implementadas y controles asociados

| N.º | Medida | Control o principio asociado | Evidencia prevista |
|---|---|---|---|
| 1 | MQTT sobre TLS 1.2 o superior (puerto 8883) con validación del certificado del bróker (ESP32: CA raíz ISRG Root X1 embebida; Android: almacén de confianza del sistema) | Cifrado en tránsito; autenticación del servidor | [CAPTURA: conexión TLS en monitor Serial y chip de estado en la app] |
| 2 | Credenciales de bróker distintas para ESP32 y app; autenticación de usuario con Firebase Auth | Gestión de identidades y autenticación de dispositivos y personas | [CAPTURA: Access Management del bróker] |
| 3 | HMAC-SHA256 por trama y anti-replay por `seq` | Integridad y autenticidad de mensajes; protección contra repetición | [CAPTURA: trama rechazada en eventos] |
| 4 | Control de acceso por rol (`admin`/`viewer`) reforzado por reglas de Firestore | Control de acceso basado en roles; mínimo privilegio | [CAPTURA: interfaz de visor sin controles] |
| 5 | Secretos fuera del código (`secrets.properties` y `secrets.h` en `.gitignore`) | Gestión de secretos; protección del código fuente | [CAPTURA: `.gitignore` y plantilla de secretos] |
| 6 | EncryptedSharedPreferences (Android Keystore); `allowBackup=false`; sin tráfico en claro | Protección de datos en reposo en el dispositivo | [CAPTURA: configuración del manifiesto] |
| 7 | Permisos mínimos (sin Bluetooth ni ubicación) | Minimización de la superficie de ataque | Sección 6.5 |
| 8 | Validación de entradas (formato de correo, contraseña, rangos de comandos con lista blanca en el ESP32) | Validación y saneamiento de datos de entrada | Casos de prueba P-05, P-12 y P-13 |
| 9 | Registro de eventos de seguridad en Room y en Firestore (`events`) | Registro, monitoreo y trazabilidad | [CAPTURA: pantalla Eventos y colección `events`] |
| 10 | Datos personales mínimos (solo correo y rol) | Privacidad por diseño; minimización | Sección 7.4 |
| 11 | Modo seguro ante falla del sensor (ventilador ON y alarma) | Seguridad funcional; falla segura | Caso de prueba P-18 |

### 7.3 Envío seguro, integridad y anti-replay

**Envío seguro (TLS más HMAC).** TLS protege la confidencialidad e integridad del canal entre cada cliente y el bróker, pero el bróker es un intermediario que termina la sesión TLS. Por ello se añade una protección de extremo a extremo en la capa de aplicación: cada trama se firma con HMAC-SHA256 (Krawczyk et al., 1997) utilizando una clave compartida entre el ESP32 y la aplicación, que nunca se almacena en el repositorio. Así, un atacante con acceso al bróker o con credenciales de bróker robadas no puede fabricar ni alterar comandos válidos sin conocer la clave.

**Integridad.** El HMAC se calcula sobre todo el texto anterior al carácter `|` y se codifica en hexadecimal minúscula (64 caracteres). El receptor recalcula el valor y descarta, registrando en el log, toda trama con HMAC inválido o campos faltantes. La comparación debe realizarse en tiempo constante para evitar ataques de temporización.

**Anti-replay.** Cada emisor incluye un número de secuencia `seq` monotónico. La aplicación descarta tramas DATA con `seq` menor o igual al último aceptado; el ESP32 conserva el último `seq` aceptado por cada `cid` (tabla de hasta 8 clientes) y rechaza repetidos. La aplicación persiste su contador en DataStore para no repetir valores tras un reinicio. Si el ESP32 se reinicia, el mensaje STATUS ONLINE con un nuevo valor de `boot` indica a la aplicación que reinicie su contador.

**Ejemplo de trama** (valor HMAC ilustrativo, no corresponde a una clave real):

```
DATA;seq=1042;t=31.5;h=58.2;fan=1;mode=AUTO;th=30.0;bat=87;int=10;buf=0|9f2c4e1ab07d83c5e61f0a2b4d7c9e38a15b6f40c2d9e7183b5a0f64d2c8e1a7
```

Una retransmisión de esta misma trama sería rechazada por tener `seq=1042` menor o igual al último aceptado; una modificación de un solo carácter (por ejemplo `t=31.5` por `t=21.5`) produciría un HMAC distinto y sería descartada. Longitud aproximada: 72 caracteres de contenido más 1 separador y 64 de HMAC, es decir, unos 137 bytes por trama.

Ejemplo de comando y confirmación (HMAC abreviado como `<hmac>`):

```
CMD;cid=app-3fa91c2d-7b1e;seq=17;op=TH;val=32.0|<hmac>
ACK;cid=app-3fa91c2d-7b1e;seq=17;op=TH;res=OK;msg=umbral actualizado|<hmac>
```

### 7.4 Protección de datos personales

El sistema trata solo dos datos personales: el correo electrónico del usuario y su rol. No se recolecta ubicación, contactos, identificadores publicitarios ni otros datos. Se aplican los principios de minimización (recolectar solo lo necesario), de finalidad (el correo se usa únicamente para autenticar) y de seguridad (almacenamiento en Firebase con reglas de acceso, y sesión local cifrada).

En Chile, el tratamiento de datos personales ha estado regulado por la Ley N.º 19.628 sobre protección de la vida privada. La Ley N.º 21.719 la actualiza y la reemplaza en su régimen general, estableciendo derechos para los titulares (acceso, rectificación, supresión, oposición y portabilidad), deberes para los responsables y la creación de una agencia de protección de datos personales. Dado que su entrada en vigencia es diferida, debe verificarse el estado de vigencia a la fecha de entrega. En concordancia, el proyecto contempla: información clara al usuario sobre el dato recolectado, posibilidad de eliminar la cuenta y sus datos asociados (acción administrativa en consola de Firebase) y no uso de los datos para fines distintos de la operación.

### 7.5 Verificación de la conexión contra estándares ISO (lista de verificación)

| N.º | Verificación | Origen del requisito | Estado |
|---|---|---|---|
| 1 | La conexión al bróker utiliza TLS 1.2 o superior y valida el certificado | Cifrado en tránsito (ISO/IEC 27400, 27002) | [PENDIENTE] |
| 2 | No hay credenciales ni claves en el repositorio | Gestión de secretos | [PENDIENTE] |
| 3 | Las credenciales de ESP32 y app son distintas | Identidad y mínimo privilegio | [PENDIENTE] |
| 4 | Las tramas incluyen HMAC verificado y `seq` anti-replay | Integridad y autenticidad | [PENDIENTE] |
| 5 | El rol viewer no puede emitir comandos (app y reglas de Firestore) | Control de acceso | [PENDIENTE] |
| 6 | Los permisos de la app se limitan a los de la sección 6.5 | Minimización | [PENDIENTE] |
| 7 | No existe tráfico en claro (`usesCleartextTraffic=false`) | Cifrado en tránsito | [PENDIENTE] |
| 8 | Sesión y ajustes se guardan cifrados; la copia de seguridad está deshabilitada | Protección en reposo | [PENDIENTE] |
| 9 | Se registran los eventos de seguridad (tramas rechazadas, inicios de sesión) | Registro y monitoreo | [PENDIENTE] |
| 10 | Solo se tratan correo y rol | Privacidad y minimización | [PENDIENTE] |
| 11 | Existe plan de contingencia documentado | Continuidad operativa | Sección 10.1 |
| 12 | La falla del sensor conduce a estado seguro | Seguridad funcional | [PENDIENTE] |

La columna Estado se completará tras ejecutar las verificaciones; no se declara cumplimiento previo a la evidencia.

## 8. Comunicación y almacenamiento

### 8.1 Envío y recepción de instrucciones por comunicación serial

La comunicación entre la aplicación y el ESP32 emplea tramas de texto de estilo serial (una línea ASCII con campos separados), transportadas sobre MQTT. Esto permite tratar al canal MQTT como un "puerto serie virtual" de alto nivel: el mismo formato puede observarse en el monitor Serial del ESP32, lo que facilita la depuración y la demostración.

- **Envío de instrucciones (app → ESP32).** El administrador acciona un control; el ViewModel genera una trama CMD con el `seq` siguiente, la firma y la publica en `cmd` con QoS 1. Si no hay conexión, el comando se encola en `pending_commands` (Room) y se envía al reconectar con un nuevo `seq`; expira a los 5 minutos para evitar acciones desfasadas.
- **Recepción de instrucciones (ESP32).** El firmware verifica HMAC, `seq` por `cid`, lista blanca de `op` y rango de `val`. Si es válida, la ejecuta y publica un ACK con `res=OK`; si no, rechaza la trama y publica ACK con `res=ERR` o la descarta con registro.
- **Envío de datos (ESP32 → app).** Se publican tramas DATA en `telemetry` según el intervalo vigente.
- **Recepción de datos (app).** La aplicación valida HMAC y `seq`, almacena la lectura en Room y actualiza la interfaz.

[CAPTURA: monitor Serial del ESP32 mostrando tramas DATA enviadas y CMD recibidos]
[CAPTURA: pantalla Eventos con el log de comandos y ACK]

### 8.2 Reconexión automática

| Componente | Mecanismo |
|---|---|
| ESP32 | Reconexión de Wi-Fi y de MQTT con retroceso exponencial (1, 2, 4… hasta 30 s), que evita saturar el bróker y la red durante una caída prolongada. LWT configurado para publicar STATUS OFFLINE |
| App | Cliente Paho con `automaticReconnect` y `cleanSession=false` (las suscripciones y mensajes QoS 1 pendientes se conservan). Indicador de estado: Conectado, Reconectando, Sin red o Dispositivo offline (derivado del LWT) |

### 8.3 Almacenamiento temporal en móvil y microcontrolador

**Microcontrolador.** Mientras no hay conexión MQTT, el ESP32 conserva las lecturas en un buffer circular en RAM de 60 posiciones. Estimación de capacidad: si cada registro almacena `seq` (4 bytes), `t` y `h` (4 bytes cada uno como `float`), `bat` (1 byte), `fan`, `mode` y `th` (aprox. 6 bytes con alineación), el tamaño estimado por lectura es de unos 20 bytes, es decir, 60 lecturas ≈ 1.200 bytes (aprox. 1,2 KB). Si en cambio se guardara la trama completa como texto (unos 137 bytes), serían unos 8,2 KB. El ESP32 dispone de 520 KB de SRAM según su hoja de datos (Espressif Systems, s. f.), de modo que el buffer representa menos del 2 % de la memoria incluso en el peor caso. Con un intervalo de 10 s, 60 lecturas cubren unos 10 minutos de desconexión; con 2 s, unos 2 minutos; con 60 s, una hora. Al llenarse, las lecturas más antiguas se sobrescriben (buffer circular). Esta memoria es volátil: un reinicio del nodo pierde el buffer, limitación aceptada y documentada. Al reconectar, las lecturas se publican con `buf=1`.

**Móvil.** Toda lectura recibida se guarda en la tabla `readings` de Room con el campo `synced`. Room (SQLite) es persistente, por lo que sobrevive al cierre de la aplicación y a la falta de red. La capacidad práctica está limitada por el almacenamiento del teléfono; el volumen es reducido (por ejemplo, a razón de una lectura cada 10 s se generan unas 8.640 filas diarias, de unos cientos de bytes cada una, es decir, del orden de pocos MB al día como máximo). Se recomienda una política de depuración de lecturas ya sincronizadas con antigüedad superior a un plazo definido [PENDIENTE: confirmar plazo implementado].

| Aspecto | ESP32 | Móvil (Room) |
|---|---|---|
| Medio | RAM (volátil) | SQLite en almacenamiento interno (persistente) |
| Capacidad | 60 lecturas (≈ 1,2 KB) | Limitada por almacenamiento libre |
| Política | Circular (sobrescribe las más antiguas) | Se conserva hasta sincronizar y depurar |
| Durabilidad | Se pierde en reinicio | Sobrevive a reinicios |
| Evaluación | Adecuado para cortes breves (minutos) | Adecuado para cortes prolongados |

### 8.4 Sincronización: Room → SyncWorker → Firestore

La aplicación no sube cada lectura individualmente a la nube. En su lugar, el flujo es:

1. La lectura recibida por MQTT se guarda en Room con `synced = false`.
2. Un `SyncWorker` (WorkManager) con la restricción `NETWORK_CONNECTED` consulta las lecturas no sincronizadas.
3. Las sube a Firestore en lotes (colección `devices/vent01/readings`), incluyendo `by` (uid del emisor).
4. Al confirmarse el lote, marca las filas como `synced = true`. Si falla, reintenta con la política de reintentos de WorkManager, sin pérdida de datos.

Este diseño tolera la falta de red, reduce el número de operaciones de escritura y el consumo de energía, y entrega una semántica de al menos una vez. Al ser varias apps receptoras de la misma lectura, puede haber escrituras duplicadas del mismo `seq`; se mitiga usando una clave determinística de documento [PENDIENTE: confirmar si la implementación usa autoId, como indica la arquitectura, o una clave por `seq`].

[CAPTURA: colección `devices/vent01/readings` en Firestore con datos sincronizados]

## 9. Energía

### 9.1 Consumos típicos

Los valores siguientes son aproximaciones tomadas de órdenes de magnitud de la hoja de datos del ESP32 (Espressif Systems, s. f.) y de especificaciones comunes de componentes; **son estimaciones y no mediciones propias**. Los consumos reales dependen del módulo, de la tensión, de la potencia de transmisión y de la red.

| Componente / estado | Corriente típica aproximada | Observación |
|---|---|---|
| ESP32 activo, Wi-Fi transmitiendo (TX) | 160 a 260 mA (picos) | Ráfagas breves durante la publicación |
| ESP32 activo, Wi-Fi recibiendo (RX) | ≈ 95 a 100 mA | |
| ESP32 en modem sleep (CPU activa, radio apagada entre balizas) | ≈ 20 a 68 mA según frecuencia de CPU | Se usa un promedio de 35 mA para la conexión mantenida |
| ESP32 en deep sleep | ≈ 10 µA (chip); en placas de desarrollo, mayor por regulador y conversor USB | Sin conexión; no recibe comandos |
| DHT22 midiendo | ≈ 1,5 mA (máx.) | En espera ≈ 50 µA |
| Módulo de relé (bobina activa) | ≈ 70 mA | Valor típico de módulo de 5 V; el ventilador real tiene su propia alimentación |
| LED indicador | ≈ 5 a 10 mA cada uno | Con resistencia limitadora |

### 9.2 Estimación de autonomía con batería

Supuestos (declarados como estimaciones): batería de 2.000 mAh a 100 % de capacidad útil; ESP32 permanentemente conectado a Wi-Fi y MQTT en modem sleep (35 mA promedio); cada publicación TLS añade una ráfaga de unos 150 mA durante unos 50 ms (≈ 0,002 mAh por publicación); consumo del DHT22 y de LED de estado considerado en 0,1 mA promedio; relé apagado. Fórmula: autonomía (h) = capacidad (mAh) / corriente promedio (mA).

| Intervalo de telemetría | Corriente extra por publicaciones | Corriente promedio | Autonomía estimada |
|---|---|---|---|
| 2 s | ≈ 3,75 mA | ≈ 38,9 mA | ≈ 51 h (≈ 2,1 días) |
| 10 s | ≈ 0,75 mA | ≈ 35,9 mA | ≈ 56 h (≈ 2,3 días) |
| 60 s | ≈ 0,13 mA | ≈ 35,2 mA | ≈ 57 h (≈ 2,4 días) |

**Análisis.** Con la conexión mantenida, el consumo base de modem sleep domina: ampliar el intervalo de 2 s a 60 s mejora la autonomía solo en torno a un 10 %. Con el relé activo (+70 mA aprox.), la corriente promedio a 10 s sería cercana a 106 mA y la autonomía bajaría a unas 19 h. Una alternativa de deep sleep con ciclo de 60 s (despertar, reconectar con TLS durante ~3 s a ~120 mA promedio) arrojaría unos 6 mA promedio y una autonomía teórica superior a 13 días; sin embargo, no se adopta porque impediría recibir comandos en tiempo real, mantener el LWT útil y el control AUTO continuo sin reiniciar la conexión. Se documenta como trabajo futuro para un nodo exclusivamente de monitoreo. El potenciómetro simula la batería para demostrar la lógica de reporte (`bat`) y las alertas; no representa una medición real.

### 9.3 Medidas de ahorro implementadas

| Ámbito | Medida |
|---|---|
| ESP32 | Intervalo de telemetría configurable (`INT`, 2 a 60 s); `WiFi.setSleep(true)` (modem sleep); publicación solo ante cambio relevante o vencimiento del intervalo; reporte de nivel de batería |
| App | Una única conexión MQTT compartida; `keepAlive` de 60 s para reducir el tráfico de sondeo; subida a Firestore por lotes con WorkManager y no por lectura; sin servicios en primer plano permanentes; trabajo diferido con restricción de red |

## 10. Contingencia y compatibilidad

### 10.1 Plan de contingencia y continuidad operativa

| Escenario de falla | Detección | Respuesta | Recuperación |
|---|---|---|---|
| Caída de Wi-Fi del ESP32 | Fallo de conexión; LED verde apagado | El control AUTO continúa localmente; lecturas al buffer de 60 posiciones | Reconexión con retroceso exponencial; publicación del buffer con `buf=1` |
| Caída del bróker MQTT | Error de conexión en ESP32 y app; estado "Reconectando" | ESP32 opera en AUTO y almacena en buffer; la app encola comandos | Reconexión automática; envío de comandos pendientes (si no han expirado) |
| Pérdida de energía o reinicio del ESP32 | LWT publica STATUS OFFLINE; la app muestra "Dispositivo offline" y notifica | Recuperación del estado desde valores por defecto; se pierde el buffer volátil | STATUS ONLINE con nuevo `boot`; la app reinicia su contador `seq` |
| Falla del sensor DHT22 | Tres lecturas consecutivas fallidas | Modo seguro: ventilador ON y LED rojo de alarma | Reanudación del modo AUTO al restablecerse la lectura |
| Pérdida de red del móvil | Estado "Sin red" en la app | Lecturas y comandos se almacenan en Room | WorkManager sincroniza con Firestore al volver la red |
| Falla de Firebase (Auth o Firestore) | Errores de operación; reintentos de WorkManager | La app sigue operando con MQTT y Room; no se pierden datos locales | Sincronización diferida al restablecerse el servicio |
| Trama manipulada o repetida | HMAC inválido o `seq` antiguo | Descarte y registro como evento de seguridad | Sin impacto operativo; revisión del log |
| Credencial comprometida | Detección por eventos anómalos o aviso del proveedor | Rotación de usuario/clave del bróker y de la clave HMAC; revocación del usuario | Reemisión de secretos a dispositivos [PENDIENTE: documentar procedimiento de rotación] |
| Comando emitido sin conexión | Estado sin conexión al enviar | Encolado en `pending_commands` con expiración de 5 min | Envío con nuevo `seq` al reconectar; si expira, se descarta con aviso |

### 10.2 Compatibilidad

La aplicación define `minSdk = 24` (Android 7.0) y `targetSdk = 35` (Android 15). Según las estadísticas de distribución de versiones publicadas por Google (disponibles en Android Studio y en Android Developers), un `minSdk` 24 cubre aproximadamente más del 95 % de los dispositivos Android activos; **este porcentaje es aproximado y debe confirmarse con el panel de distribución vigente al momento de la entrega** [PENDIENTE: registrar el valor consultado y la fecha]. La elección de `minSdk` 24 equilibra alcance con acceso a APIs modernas (Compose, Room, WorkManager y la plataforma de seguridad del almacén de claves), y el `targetSdk` 35 asegura el cumplimiento de las políticas vigentes de Google Play, entre ellas las restricciones de permisos y notificaciones.

Dado que el proyecto es Kotlin puro, sin bibliotecas nativas (NDK), el código se compila a bytecode ejecutable en todas las ABIs (armeabi-v7a, arm64-v8a, x86 y x86_64), lo que permite su uso tanto en teléfonos físicos como en emuladores de arquitectura x86. Las dependencias de terceros (Paho, Firebase, Room, WorkManager) deben verificarse respecto de su propio `minSdk`; por ejemplo, la interfaz de notificaciones requiere solicitar el permiso `POST_NOTIFICATIONS` solo en Android 13 o superior, comportamiento que se maneja condicionalmente por versión.

## 11. Pruebas

### 11.1 Plan de pruebas

Las pruebas se ejecutarán sobre el ESP32 simulado en Wokwi y dos instancias de la aplicación (administrador y visor). La columna "Resultado obtenido" permanece como [PENDIENTE] hasta su ejecución; no se declaran resultados no verificados.

| ID | Descripción | Resultado esperado | Resultado obtenido |
|---|---|---|---|
| P-01 | Registro de un usuario nuevo con datos válidos | Cuenta creada con rol `viewer` | [PENDIENTE] |
| P-02 | Inicio de sesión con credenciales correctas | Acceso al Panel | [PENDIENTE] |
| P-03 | Inicio de sesión con contraseña incorrecta | Mensaje de error claro; sin acceso | [PENDIENTE] |
| P-04 | Registro con correo inválido o contraseña débil (< 8 caracteres o sin números) | Rechazo con mensaje de validación | [PENDIENTE] |
| P-05 | Intento de un viewer de modificar su rol en Firestore | Operación denegada por las reglas | [PENDIENTE] |
| P-06 | Conexión al bróker por TLS (puerto 8883) | Chip "Conectado"; certificado validado | [PENDIENTE] |
| P-07 | Recepción de telemetría DATA en ambas apps | Temperatura y humedad actualizadas en tiempo real en admin y viewer | [PENDIENTE] |
| P-08 | Aumento de la temperatura en el DHT22 simulado por sobre el umbral en modo AUTO | Ventilador ON (relé y LED azul) al alcanzar `t ≥ th` | [PENDIENTE] |
| P-09 | Descenso de temperatura hasta `th − 1,0` | Ventilador OFF (histéresis) | [PENDIENTE] |
| P-10 | Admin acciona el ventilador manualmente | CMD FAN; ACK OK; modo pasa a MANUAL; ambas apps reflejan el cambio | [PENDIENTE] |
| P-11 | Admin cambia el umbral y el intervalo | ACK OK; DATA refleja `th` e `int` nuevos | [PENDIENTE] |
| P-12 | Comando con valor fuera de rango (TH = 60) | ACK `res=ERR`; sin cambio de estado | [PENDIENTE] |
| P-13 | Comando con operación no permitida (fuera de lista blanca) | Rechazo; evento registrado | [PENDIENTE] |
| P-14 | Visor intenta enviar un comando | Controles ocultos o deshabilitados; sin publicación | [PENDIENTE] |
| P-15 | Trama con HMAC alterado inyectada en el tópico | Descartada y registrada como evento de seguridad | [PENDIENTE] |
| P-16 | Reenvío (replay) de un CMD ya aceptado | Rechazado por `seq` repetido | [PENDIENTE] |
| P-17 | PING desde la app | ACK inmediato | [PENDIENTE] |
| P-18 | Falla del sensor (3 lecturas fallidas) | Ventilador ON, LED rojo de alarma | [PENDIENTE] |
| P-19 | Corte de Wi-Fi del ESP32 durante varios intervalos y posterior restablecimiento | Control AUTO local activo; reconexión; lecturas reenviadas con `buf=1` | [PENDIENTE] |
| P-20 | Detención del ESP32 (LWT) | Estado "Dispositivo offline" y notificación en la app | [PENDIENTE] |
| P-21 | Reconexión de la app tras pérdida de red (modo avión) | Estado "Reconectando" y luego "Conectado" | [PENDIENTE] |
| P-22 | Comando emitido sin conexión | Se encola, se envía al reconectar o expira a los 5 min | [PENDIENTE] |
| P-23 | Lecturas recibidas sin red | Se guardan en Room con `synced = false` | [PENDIENTE] |
| P-24 | Restablecimiento de red y ejecución de SyncWorker | Lotes en Firestore; filas marcadas `synced = true` | [PENDIENTE] |
| P-25 | Temperatura ≥ umbral + 3 °C | Notificación local de alerta | [PENDIENTE] |
| P-26 | Historial con filtros de 1 h y 24 h | Gráfico y lista coherentes con los datos | [PENDIENTE] |
| P-27 | Cierre de sesión | Retorno a Login; sin acceso por botón Atrás | [PENDIENTE] |
| P-28 | Instalación en emulador con API 24 y con API 35 | Aplicación funcional en ambos | [PENDIENTE] |
| P-29 | Revisión del repositorio en busca de secretos | Sin credenciales ni clave HMAC versionadas | [PENDIENTE] |

[CAPTURA: resultados de cada prueba clave (P-08, P-10, P-15, P-16, P-19, P-24)]

### 11.2 Guion de demostración en clase

Duración sugerida: 8 a 10 minutos. Preparación previa: simulación de Wokwi iniciada, dos emuladores abiertos (uno con sesión admin y otro con viewer), pantalla compartida con la app, el monitor Serial de Wokwi y la consola de Firestore.

| Paso | Acción | Qué se muestra | Criterio asociado |
|---|---|---|---|
| 1 | Presentar la problemática y la arquitectura (1 min) | Diagrama de arquitectura | 2.1.1.1 |
| 2 | Mostrar el circuito y el monitor Serial en Wokwi | Tramas DATA con HMAC | 3.1.2.20/21 |
| 3 | Iniciar sesión como admin y como viewer | Autenticación y roles | 2.1.2.7 |
| 4 | Variar la temperatura del DHT22 sobre el umbral | Ventilador ON automático en ESP32 y en ambas apps | 2.1.1.2 |
| 5 | Desde admin cambiar umbral, modo y encender manualmente | CMD, ACK y reflejo en el viewer | 3.1.3.23/24 |
| 6 | Mostrar que el viewer no puede controlar | Interfaz restringida | 3.1.4.26 |
| 7 | Inyectar una trama con HMAC inválido y repetir un CMD | Rechazo y evento registrado | 3.1.1.17 |
| 8 | Cortar la red del ESP32 y la app; restablecer | Reconexión, buffer `buf=1`, sincronización con Firestore | 3.1.1.18, 3.1.2.22 |
| 9 | Explicar energía y contingencia | Tablas de las secciones 9 y 10 | 3.1.3.25, 3.1.4.28 |
| 10 | Cierre y preguntas | Conclusiones | 2.1.4.12 a 15 |

### 11.3 Justificación de las decisiones de diseño

- **MQTT sobre Wi-Fi y no Bluetooth:** necesidad de múltiples clientes simultáneos, acceso remoto y mecanismos de resiliencia (sección 5.1).
- **Control AUTO en el ESP32 y no en la app:** el lazo de control debe funcionar aunque falle la red o el teléfono; la app es supervisión y configuración.
- **HMAC además de TLS:** TLS cifra cada tramo, pero el bróker es un intermediario; el HMAC protege de extremo a extremo la autenticidad de comandos y datos.
- **Firebase Auth y Firestore:** delegar la gestión de credenciales y la infraestructura reduce riesgos y esfuerzo; las reglas implementan el control de acceso en el servidor.
- **Room y WorkManager:** garantizan funcionamiento offline y subida eficiente, alineadas con la guía de arquitectura de Android.
- **Wokwi:** viabiliza una evaluación en línea con hardware reproducible, mediante prototipado virtual.
- **Histéresis de 1 °C:** evita conmutaciones frecuentes del relé y prolonga su vida útil.

### 11.4 Evidencia de seguridad

La evidencia de seguridad que se adjuntará consiste en: captura de la conexión TLS (puerto 8883), trama con HMAC válido y trama rechazada en el log de eventos, intento de replay rechazado, interfaz de visor sin controles, reglas de Firestore y su denegación, manifiesto con permisos mínimos y `.gitignore` con archivos de secretos.

[CAPTURA: evidencia de seguridad consolidada (TLS, HMAC rechazado, replay rechazado, reglas de Firestore)]

### 11.5 Preguntas frecuentes probables

**1. ¿Por qué no usar Bluetooth, si es más simple?** Porque el requisito es monitoreo y control con varios dispositivos y acceso remoto; Bluetooth exige proximidad, suele admitir un cliente a la vez y carece de QoS, sesión persistente y LWT. Además, evita permisos adicionales (sección 6.5).

**2. Si ya existe TLS, ¿para qué el HMAC?** TLS protege el canal entre cada cliente y el bróker. El HMAC asegura que el contenido de una trama fue generado por quien conoce la clave compartida, aun si el bróker o sus credenciales se vieran comprometidos.

**3. ¿Qué ocurre si un atacante captura una trama válida y la reenvía?** Se rechaza por anti-replay: el receptor mantiene el último `seq` aceptado y descarta valores repetidos o anteriores.

**4. ¿Qué pasa con el ventilador si se cae Internet?** El control AUTO se ejecuta localmente en el ESP32 y continúa funcionando; las lecturas se guardan en un buffer de 60 posiciones y se reenvían al reconectar.

**5. ¿Por qué el ventilador se enciende cuando falla el sensor?** Es una decisión de falla segura: ante la imposibilidad de medir, se prioriza evitar sobrecalentamiento y se alerta con el LED rojo.

**6. ¿Cómo se evita que un usuario cualquiera se haga administrador?** El registro crea siempre el rol `viewer`; las reglas de Firestore impiden modificar el propio rol, y el rol admin se asigna desde la consola.

**7. ¿Dónde se guardan las claves y contraseñas?** Fuera del repositorio: `secrets.properties` (Android) y `secrets.h` (ESP32), ambos en `.gitignore`. Las contraseñas de usuario son gestionadas por Firebase y nunca se almacenan en la app.

**8. ¿Cómo cumple con la normativa de datos personales?** Solo se tratan correo y rol (minimización), con finalidad de autenticación, acceso restringido y posibilidad de eliminación (sección 7.4).

**9. ¿Es válida una evaluación con hardware simulado?** Sí, el prototipado virtual es práctica de la industria; el firmware y el protocolo son los mismos que se cargarían en un ESP32 físico, con diferencias en consumo y ruido eléctrico que se declaran como limitaciones.

**10. ¿Las cifras de energía son medidas?** No. Son estimaciones basadas en valores aproximados de hoja de datos; una medición real requeriría un nodo físico y un instrumento de medición.

**11. ¿Qué limita la compatibilidad?** El `minSdk` 24 excluye versiones anteriores a Android 7.0, con una proporción pequeña de dispositivos (cifra aproximada declarada en la sección 10.2).

## 12. Conclusiones

El proyecto extiende el sistema de ventilación automática de la Unidad 2 hacia una solución IoT completa, en la que el control crítico permanece en el nodo y la aplicación aporta supervisión, configuración y trazabilidad. La elección de MQTT sobre Wi-Fi resultó adecuada para los requisitos de múltiples clientes, acceso remoto y resiliencia, mientras que Firebase Authentication y las reglas de Firestore permitieron implementar autenticación y control de acceso por roles sin operar infraestructura propia.

En materia de seguridad, la combinación de TLS, HMAC-SHA256 y anti-replay proporciona defensa en profundidad, y las medidas se asociaron a controles concretos acordes con las directrices de ISO/IEC 27400 y su relación con ISO/IEC 27001 y 27002. El diseño de contingencia (buffer circular, reconexión con retroceso exponencial, cola de comandos, Room y WorkManager) busca mantener la operación ante fallas de red, bróker, nube o sensor. La estimación energética mostró que, con conexión mantenida, el modem sleep domina el consumo, por lo que el intervalo de telemetría tiene un efecto moderado; ahorros mayores exigirían deep sleep, a costa de la capacidad de recibir comandos en tiempo real.

Entre las limitaciones se cuentan: el uso de hardware simulado, que no permite medir consumo real ni interferencias; el uso de una clave compartida simétrica, que exige un procedimiento de rotación; un único dispositivo (`vent01`); y la pérdida del buffer del ESP32 ante un reinicio. Como trabajo futuro se proponen la gestión de claves por dispositivo, el uso de almacenamiento no volátil para el buffer, la verificación con un ESP32 físico, la medición de consumo con instrumentación y el soporte de múltiples dispositivos.

Los resultados de las pruebas se incorporarán en la sección 11 una vez ejecutado el plan; hasta entonces, las afirmaciones de funcionamiento corresponden a requisitos de diseño y no a resultados verificados.

## 13. Referencias

Android Developers. (s. f.-a). *Guide to app architecture*. Google. https://developer.android.com/topic/architecture

Android Developers. (s. f.-b). *Jetpack Compose*. Google. https://developer.android.com/compose

Android Developers. (s. f.-c). *Save data in a local database using Room*. Google. https://developer.android.com/training/data-storage/room

Android Developers. (s. f.-d). *Schedule tasks with WorkManager*. Google. https://developer.android.com/topic/libraries/architecture/workmanager

Android Developers. (s. f.-e). *Android API levels and version distribution*. Google. https://developer.android.com/studio/api-levels

Eclipse Foundation. (s. f.). *Eclipse Paho: MQTT and MQTT-SN software*. https://eclipse.dev/paho/

Espressif Systems. (s. f.). *ESP32 series datasheet*. https://www.espressif.com/sites/default/files/documentation/esp32_datasheet_en.pdf

Firebase. (s. f.-a). *Firebase Authentication*. Google. https://firebase.google.com/docs/auth

Firebase. (s. f.-b). *Cloud Firestore*. Google. https://firebase.google.com/docs/firestore

Firebase. (s. f.-c). *Firestore Security Rules*. Google. https://firebase.google.com/docs/firestore/security/get-started

Google. (s. f.). *Material Design 3*. https://m3.material.io

International Organization for Standardization & International Electrotechnical Commission. (2022). *ISO/IEC 27400:2022 Cybersecurity — IoT security and privacy — Guidelines*. https://www.iso.org/standard/44373.html

Krawczyk, H., Bellare, M., & Canetti, R. (1997). *HMAC: Keyed-hashing for message authentication* (RFC 2104). Internet Engineering Task Force. https://www.rfc-editor.org/rfc/rfc2104

OASIS. (2014). *MQTT version 3.1.1* (OASIS Standard). http://docs.oasis-open.org/mqtt/mqtt/v3.1.1/os/mqtt-v3.1.1-os.html

Biblioteca del Congreso Nacional de Chile. (s. f.). *Ley N.º 19.628 sobre protección de la vida privada* y *Ley N.º 21.719 que regula la protección y el tratamiento de los datos personales*. Ley Chile. https://www.bcn.cl/leychile

Wokwi. (s. f.). *Wokwi documentation*. https://docs.wokwi.com

[PENDIENTE: verificar que cada enlace siga vigente y ajustar año de consulta o versión antes de la entrega final.]

## Anexos

### Anexo A. Matriz de trazabilidad

| Criterio | Descripción | Sección del informe |
|---|---|---|
| 2.1.1.1 | Problemática, dispositivos y sistemas a conectar | 3.1, 3.2, 3.3 |
| 2.1.1.2 | Funcionalidades clave | 4.2 |
| 2.1.1.3 | Justificación de herramientas, estándares Android e interoperabilidad | 4.3 |
| 2.1.1.4 | Propuesta presentada al docente para retroalimentación | 4.4 |
| 2.1.2.5 | Elección del método inalámbrico | 5.1 |
| 2.1.2.6 | Mockup y navegación | 5.4 |
| 2.1.2.7 | Validación del diseño y autenticación | 5.3 |
| 2.1.3.8 | Implementación con estructura organizada (MVVM, paquetes) | 6.1, 6.2, 6.3 |
| 2.1.3.9 | Permisos y su justificación | 6.5 |
| 2.1.3.10 | Medidas ISO/IEC 27400 | 7.1, 7.2 |
| 2.1.3.11 | Plan y resultados de pruebas | 11.1 |
| 2.1.4.12 | Guion de demostración en clase | 11.2 |
| 2.1.4.13 | Justificación de decisiones | 11.3 |
| 2.1.4.14 | Evidencia de seguridad | 11.4 |
| 2.1.4.15 | Preguntas frecuentes con respuestas | 11.5 |
| 3.1.1.16 | Envío seguro (TLS + HMAC) | 7.3 |
| 3.1.1.17 | Integridad (HMAC, anti-replay, ejemplo de trama) | 7.3 |
| 3.1.1.18 | Reconexión automática | 8.2 |
| 3.1.1.19 | Evaluación de almacenamiento temporal (móvil y microcontrolador) | 8.3 |
| 3.1.2.20 | Envío de instrucciones por comunicación serial | 8.1, 6.4 |
| 3.1.2.21 | Envío de datos por comunicación serial | 8.1, 6.4 |
| 3.1.2.22 | Almacenamiento temporal y sincronización | 8.4 |
| 3.1.3.23 | Recepción de instrucciones por comunicación serial | 8.1 |
| 3.1.3.24 | Recepción de datos por comunicación serial | 8.1 |
| 3.1.3.25 | Evaluación de consumo de energía | 9.1, 9.2, 9.3 |
| 3.1.4.26 | Verificación de la conexión contra estándares ISO | 7.5 |
| 3.1.4.27 | Protección de datos personales | 7.4 |
| 3.1.4.28 | Plan de contingencia y continuidad operativa | 10.1 |
| 3.1.4.29 | Compatibilidad | 10.2 |

Nota: los criterios 2.1.4.12 a 2.1.4.15 y 3.1.2.20 a 3.1.3.24 se listan individualmente para facilitar la revisión.

### Anexo B. Repositorio del proyecto

Enlace al repositorio GitHub: [PENDIENTE: URL del repositorio]

Contenido esperado: `android/`, `firmware/esp32-ventilador/` (con `secrets.example.h`), `firebase/firestore.rules`, `docs/`. Los archivos de secretos no se incluyen en el repositorio.

### Anexo C. Capturas

[CAPTURA: pantallas finales de la aplicación (login, panel admin, panel viewer, historial, eventos, ajustes)]
[CAPTURA: simulación completa en Wokwi]
[CAPTURA: consola de Firebase (usuarios, roles, lecturas)]
