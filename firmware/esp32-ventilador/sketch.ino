/*
 * VentiIoT - Firmware ESP32 (simulado en Wokwi)
 * Proyecto TI3V42 U3 - INACAP, Ingenieria en Informatica
 *
 * Implementa el protocolo de docs/arquitectura.md:
 *   - Tramas ASCII "<TIPO>;k=v;...|<hmac>" con HMAC-SHA256 (hex minuscula).
 *   - Topicos inacap/ti3v42/vent01/{telemetry,cmd,ack,status}.
 *   - MQTT 3.1.1 sobre TLS (8883) con validacion de certificado.
 *   - Anti-replay por seq (tabla de 8 clientes), validacion estricta de comandos.
 *   - Buffer circular offline (60 lecturas) reenviado con buf=1.
 *   - Control AUTO con histeresis local (funciona sin conexion) y falla segura del DHT22.
 *   - Ahorro de energia: modem sleep, publicacion por intervalo o por cambio relevante.
 *
 * Nota: PubSubClient solo publica con QoS 0; el LWT y la suscripcion si usan QoS 1.
 */

#include <WiFi.h>
#include <WiFiClientSecure.h>
#include <PubSubClient.h>
#include <Preferences.h>
#include <DHTesp.h>
#include "mbedtls/md.h"
#include "secrets.h"   // MQTT_HOST, MQTT_PORT, MQTT_USER, MQTT_PASS, HMAC_KEY

// ---------------------------------------------------------------------------
// Configuracion de hardware (docs/arquitectura.md, seccion 1)
// ---------------------------------------------------------------------------
#define PIN_DHT       15   // DHT22
#define PIN_RELE      26   // Rele del ventilador
#define PIN_LED_FAN   27   // LED azul (ventilador)
#define PIN_LED_ALARM  2   // LED rojo (alarma)
#define PIN_LED_CONN   4   // LED verde (conectado a MQTT)
#define PIN_BATERIA   34   // Potenciometro: bateria simulada

// ---------------------------------------------------------------------------
// Identificadores, topicos y constantes del protocolo
// ---------------------------------------------------------------------------
#define FW_VERSION      "1.0.0"
#define CLIENT_ID       "esp32-vent01"
#define TOPIC_TELEMETRY "inacap/ti3v42/vent01/telemetry"
#define TOPIC_CMD       "inacap/ti3v42/vent01/cmd"
#define TOPIC_ACK       "inacap/ti3v42/vent01/ack"
#define TOPIC_STATUS    "inacap/ti3v42/vent01/status"

#define WIFI_SSID    "Wokwi-GUEST"
#define WIFI_CANAL   6

#define BUFFER_LECTURAS   60     // Capacidad del buffer circular offline
#define MAX_CLIENTES       8     // Entradas de la tabla de ultimo seq por cid
#define TRAMA_MAX        320     // Largo maximo de una trama (bytes)
#define PERIODO_SENSOR_MS 2000UL // DHT22: minimo ~2 s entre lecturas
#define FALLAS_MAX         3     // Lecturas NaN seguidas para falla segura
#define BACKOFF_MIN_MS  1000UL
#define BACKOFF_MAX_MS 30000UL

#define TH_MIN 15.0f
#define TH_MAX 45.0f
#define INT_MIN 2
#define INT_MAX 60
#define HISTERESIS 1.0f

// ---------------------------------------------------------------------------
// Certificados raiz para validar el broker (ver README)
//   MQTT_CA_SELECCION = 1 -> Amazon Root CA 1  (broker.hivemq.com, verificado)
//   MQTT_CA_SELECCION = 2 -> ISRG Root X1      (HiveMQ Cloud / Let's Encrypt)
// Puede definirse en secrets.h; por defecto se elige segun el host.
// ---------------------------------------------------------------------------
#ifndef MQTT_CA_SELECCION
  #define MQTT_CA_SELECCION 1
#endif

// CA raiz ISRG Root X1 (Let's Encrypt). Corresponde a HiveMQ Cloud.
static const char CA_ISRG_ROOT_X1[] PROGMEM = R"EOF(
-----BEGIN CERTIFICATE-----
MIIFazCCA1OgAwIBAgIRAIIQz7DSQONZRGPgu2OCiwAwDQYJKoZIhvcNAQELBQAw
TzELMAkGA1UEBhMCVVMxKTAnBgNVBAoTIEludGVybmV0IFNlY3VyaXR5IFJlc2Vh
cmNoIEdyb3VwMRUwEwYDVQQDEwxJU1JHIFJvb3QgWDEwHhcNMTUwNjA0MTEwNDM4
WhcNMzUwNjA0MTEwNDM4WjBPMQswCQYDVQQGEwJVUzEpMCcGA1UEChMgSW50ZXJu
ZXQgU2VjdXJpdHkgUmVzZWFyY2ggR3JvdXAxFTATBgNVBAMTDElTUkcgUm9vdCBY
MTCCAiIwDQYJKoZIhvcNAQEBBQADggIPADCCAgoCggIBAK3oJHP0FDfzm54rVygc
h77ct984kIxuPOZXoHj3dcKi/vVqbvYATyjb3miGbESTtrFj/RQSa78f0uoxmyF+
0TM8ukj13Xnfs7j/EvEhmkvBioZxaUpmZmyPfjxwv60pIgbz5MDmgK7iS4+3mX6U
A5/TR5d8mUgjU+g4rk8Kb4Mu0UlXjIB0ttov0DiNewNwIRt18jA8+o+u3dpjq+sW
T8KOEUt+zwvo/7V3LvSye0rgTBIlDHCNAymg4VMk7BPZ7hm/ELNKjD+Jo2FR3qyH
B5T0Y3HsLuJvW5iB4YlcNHlsdu87kGJ55tukmi8mxdAQ4Q7e2RCOFvu396j3x+UC
B5iPNgiV5+I3lg02dZ77DnKxHZu8A/lJBdiB3QW0KtZB6awBdpUKD9jf1b0SHzUv
KBds0pjBqAlkd25HN7rOrFleaJ1/ctaJxQZBKT5ZPt0m9STJEadao0xAH0ahmbWn
OlFuhjuefXKnEgV4We0+UXgVCwOPjdAvBbI+e0ocS3MFEvzG6uBQE3xDk3SzynTn
jh8BCNAw1FtxNrQHusEwMFxIt4I7mKZ9YIqioymCzLq9gwQbooMDQaHWBfEbwrbw
qHyGO0aoSCqI3Haadr8faqU9GY/rOPNk3sgrDQoo//fb4hVC1CLQJ13hef4Y53CI
rU7m2Ys6xt0nUW7/vGT1M0NPAgMBAAGjQjBAMA4GA1UdDwEB/wQEAwIBBjAPBgNV
HRMBAf8EBTADAQH/MB0GA1UdDgQWBBR5tFnme7bl5AFzgAiIyBpY9umbbjANBgkq
hkiG9w0BAQsFAAOCAgEAVR9YqbyyqFDQDLHYGmkgJykIrGF1XIpu+ILlaS/V9lZL
ubhzEFnTIZd+50xx+7LSYK05qAvqFyFWhfFQDlnrzuBZ6brJFe+GnY+EgPbk6ZGQ
3BebYhtF8GaV0nxvwuo77x/Py9auJ/GpsMiu/X1+mvoiBOv/2X/qkSsisRcOj/KK
NFtY2PwByVS5uCbMiogziUwthDyC3+6WVwW6LLv3xLfHTjuCvjHIInNzktHCgKQ5
ORAzI4JMPJ+GslWYHb4phowim57iaztXOoJwTdwJx4nLCgdNbOhdjsnvzqvHu7Ur
TkXWStAmzOVyyghqpZXjFaH3pO3JLF+l+/+sKAIuvtd7u+Nxe5AW0wdeRlN8NwdC
jNPElpzVmbUq4JUagEiuTDkHzsxHpFKVK7q4+63SM1N95R1NbdWhscdCb+ZAJzVc
oyi3B43njTOQ5yOf+1CceWxG1bQVs5ZufpsMljq4Ui0/1lvh+wjChP4kqKOJ2qxq
4RgqsahDYVvTH9w7jXbyLeiNdd8XM2w9U/t7y0Ff/9yi0GE44Za4rF2LN9d11TPA
mRGunUHBcnWEvgJBQl9nJEiU0Zsnvgc/ubhPgXRR4Xq37Z0j4r7g1SgEEzwxA57d
emyPxgcYxn/eR44/KJ4EBs+lVDR3veyJm+kXQ99b21/+jh5Xos1AnX5iItreGCc=
-----END CERTIFICATE-----
)EOF";

// CA raiz Amazon Root CA 1. El broker publico broker.hivemq.com presenta una
// cadena emitida por Amazon (verificado con openssl), por lo que esta es la CA
// que corresponde para ese host.
static const char CA_AMAZON_ROOT_1[] PROGMEM = R"EOF(
-----BEGIN CERTIFICATE-----
MIIDQTCCAimgAwIBAgITBmyfz5m/jAo54vB4ikPmljZbyjANBgkqhkiG9w0BAQsF
ADA5MQswCQYDVQQGEwJVUzEPMA0GA1UEChMGQW1hem9uMRkwFwYDVQQDExBBbWF6
b24gUm9vdCBDQSAxMB4XDTE1MDUyNjAwMDAwMFoXDTM4MDExNzAwMDAwMFowOTEL
MAkGA1UEBhMCVVMxDzANBgNVBAoTBkFtYXpvbjEZMBcGA1UEAxMQQW1hem9uIFJv
b3QgQ0EgMTCCASIwDQYJKoZIhvcNAQEBBQADggEPADCCAQoCggEBALJ4gHHKeNXj
ca9HgFB0fW7Y14h29Jlo91ghYPl0hAEvrAIthtOgQ3pOsqTQNroBvo3bSMgHFzZM
9O6II8c+6zf1tRn4SWiw3te5djgdYZ6k/oI2peVKVuRF4fn9tBb6dNqcmzU5L/qw
IFAGbHrQgLKm+a/sRxmPUDgH3KKHOVj4utWp+UhnMJbulHheb4mjUcAwhmahRWa6
VOujw5H5SNz/0egwLX0tdHA114gk957EWW67c4cX8jJGKLhD+rcdqsq08p8kDi1L
93FcXmn/6pUCyziKrlA4b9v7LWIbxcceVOF34GfID5yHI9Y/QCB/IIDEgEw+OyQm
jgSubJrIqg0CAwEAAaNCMEAwDwYDVR0TAQH/BAUwAwEB/zAOBgNVHQ8BAf8EBAMC
AYYwHQYDVR0OBBYEFIQYzIU07LwMlJQuCFmcx7IQTgoIMA0GCSqGSIb3DQEBCwUA
A4IBAQCY8jdaQZChGsV2USggNiMOruYou6r4lK5IpDB/G/wkjUu0yKGX9rbxenDI
U5PMCCjjmCXPI6T53iHTfIUJrU6adTrCC2qJeHZERxhlbI1Bjjt/msv0tadQ1wUs
N+gDS63pYaACbvXy8MWy7Vu33PqUXHeeE6V/Uq2V8viTO96LXFvKWlJbYK8U90vv
o/ufQJVtMVT8QtPHRh8jrdkPSHCa2XV4cdFyQzR1bldZwgJcJmApzyMZFo6IQ6XU
5MsI+yMRQ+hDKXJioaldXgjUkK642M4UwtBV8ob2xJNDd2ZhwLnoQdeXeGADbkpy
rqXRfboQnoZsG4q5WTP468SQvvG5
-----END CERTIFICATE-----
)EOF";

// ---------------------------------------------------------------------------
// Estructuras de datos
// ---------------------------------------------------------------------------

// Una lectura de telemetria (se usa tambien como elemento del buffer offline)
struct Lectura {
  uint32_t seq;
  float    t;
  float    h;
  uint8_t  fan;
  bool     modoAuto;
  float    th;
  uint8_t  bat;
  uint16_t intervalo;
};

// Comando ya interpretado (campos de una trama CMD)
struct Comando {
  char     cid[41];
  uint32_t seq;
  char     op[8];
  char     val[16];
};

// Entrada de la tabla anti-replay
struct EntradaSeq {
  bool     usada;
  char     cid[41];
  uint32_t ultimoSeq;
  uint32_t marca;   // Para reemplazar la entrada mas antigua
};

// ---------------------------------------------------------------------------
// Estado global
// ---------------------------------------------------------------------------
WiFiClientSecure clienteTls;
PubSubClient     mqtt(clienteTls);
DHTesp           dht;
Preferences      prefs;

// Estado de control
bool     ventiladorOn   = false;
bool     modoAuto       = true;
float    umbral         = 28.0f;   // th
uint16_t intervaloSeg   = 5;       // int

// Sensor
float    ultimaT = NAN, ultimaH = NAN;
uint8_t  fallasSeguidas = 0;
bool     fallaSensor    = false;
uint32_t ultimoMuestreo = 0;

// Telemetria
uint32_t seqDatos       = 0;
uint32_t ultimaTelemetria = 0;
bool     publicarYa     = false;   // Cambio relevante: publicar sin esperar el intervalo

// Buffer circular offline
Lectura  bufferLect[BUFFER_LECTURAS];
uint8_t  bufInicio = 0, bufCuenta = 0;
uint32_t ultimoVaciado = 0;

// Conexion
uint32_t bootCount = 0;
uint32_t wifiProximoIntento = 0, wifiBackoff = BACKOFF_MIN_MS;
uint32_t mqttProximoIntento = 0, mqttBackoff = BACKOFF_MIN_MS;
bool     wifiEstabaConectado = false, mqttEstabaConectado = false, ntpIniciado = false;

// Anti-replay
EntradaSeq tablaSeq[MAX_CLIENTES];
uint32_t   marcaSeq = 0;

// Entrada Serial
char    lineaSerial[TRAMA_MAX];
size_t  lineaLen = 0;

// ---------------------------------------------------------------------------
// Utilidades: HMAC-SHA256 y construccion de tramas
// ---------------------------------------------------------------------------

// Calcula HMAC-SHA256 de 'msg' y lo deja como 64 caracteres hex minuscula + '\0'
void calcularHmacHex(const char* msg, char salida[65]) {
  uint8_t digest[32];
  const mbedtls_md_info_t* info = mbedtls_md_info_from_type(MBEDTLS_MD_SHA256);
  mbedtls_md_context_t ctx;
  mbedtls_md_init(&ctx);
  mbedtls_md_setup(&ctx, info, 1);  // 1 = modo HMAC
  mbedtls_md_hmac_starts(&ctx, (const uint8_t*)HMAC_KEY, strlen(HMAC_KEY));
  mbedtls_md_hmac_update(&ctx, (const uint8_t*)msg, strlen(msg));
  mbedtls_md_hmac_finish(&ctx, digest);
  mbedtls_md_free(&ctx);
  for (int i = 0; i < 32; i++) sprintf(&salida[i * 2], "%02x", digest[i]);
  salida[64] = '\0';
}

// Compara en tiempo constante dos cadenas hex de 64 caracteres
bool hmacIgual(const char* a, const char* b) {
  uint8_t dif = 0;
  for (int i = 0; i < 64; i++) dif |= (uint8_t)(a[i] ^ b[i]);
  return dif == 0;
}

// Arma "<cuerpo>|<hmac>" en 'salida'. Devuelve false si no cabe.
bool construirTrama(const char* cuerpo, char* salida, size_t tam) {
  char mac[65];
  calcularHmacHex(cuerpo, mac);
  int n = snprintf(salida, tam, "%s|%s", cuerpo, mac);
  return n > 0 && (size_t)n < tam;
}

// Registro Serial de tramas (evidencia de comunicacion serial)
void logTrama(const char* etiqueta, const char* trama) {
  Serial.printf("[%s] %s\n", etiqueta, trama);
}

void logRechazo(const char* origen, const char* motivo, const char* trama) {
  Serial.printf("[RECHAZADA][%s] motivo=%s trama=%.120s\n", origen, motivo, trama);
}

// Construye y publica una trama en 'topico'. Devuelve true si se publico.
bool publicarTrama(const char* topico, const char* cuerpo, bool retenido, const char* etiqueta) {
  char trama[TRAMA_MAX];
  if (!construirTrama(cuerpo, trama, sizeof(trama))) return false;
  bool ok = mqtt.connected() && mqtt.publish(topico, trama, retenido);
  Serial.printf("[%s][%s] %s\n", ok ? "TX" : "TX-FALLO", etiqueta, trama);
  return ok;
}

// ---------------------------------------------------------------------------
// Entradas y salidas
// ---------------------------------------------------------------------------

uint8_t leerBateria() {
  int crudo = analogRead(PIN_BATERIA);                 // 0..4095
  return (uint8_t)constrain(map(crudo, 0, 4095, 0, 100), 0, 100);
}

// Refleja el estado del ventilador en rele y LED; la falla segura fuerza ON
void aplicarSalidas() {
  bool fan = ventiladorOn || fallaSensor;
  static bool fanPrevio = false;
  digitalWrite(PIN_RELE, fan ? HIGH : LOW);
  digitalWrite(PIN_LED_FAN, fan ? HIGH : LOW);
  digitalWrite(PIN_LED_ALARM, fallaSensor ? HIGH : LOW);
  digitalWrite(PIN_LED_CONN, mqtt.connected() ? HIGH : LOW);
  if (fan != fanPrevio) {          // Cambio relevante: informar de inmediato
    fanPrevio = fan;
    publicarYa = true;
    Serial.printf("[FAN] ventilador %s\n", fan ? "ON" : "OFF");
  }
}

// Control AUTO con histeresis: ON si t >= th; OFF si t <= th - 1.0
void controlAuto() {
  if (!modoAuto || isnan(ultimaT)) return;
  if (ultimaT >= umbral) ventiladorOn = true;
  else if (ultimaT <= umbral - HISTERESIS) ventiladorOn = false;
}

// Lee el DHT22 cada PERIODO_SENSOR_MS y aplica la falla segura
void muestrearSensor(uint32_t ahora) {
  if (ahora - ultimoMuestreo < PERIODO_SENSOR_MS) return;
  ultimoMuestreo = ahora;
  TempAndHumidity d = dht.getTempAndHumidity();
  if (dht.getStatus() != DHTesp::ERROR_NONE || isnan(d.temperature) || isnan(d.humidity)) {
    if (fallasSeguidas < 255) fallasSeguidas++;
    Serial.printf("[SENSOR] lectura invalida (%u/%d)\n", fallasSeguidas, FALLAS_MAX);
    if (fallasSeguidas >= FALLAS_MAX && !fallaSensor) {
      fallaSensor = true;
      Serial.println("[ALARMA] falla del DHT22: ventilador ON y LED de alarma (falla segura)");
    }
    return;
  }
  if (fallaSensor) Serial.println("[SENSOR] DHT22 recuperado, se reanuda el control normal");
  fallasSeguidas = 0;
  fallaSensor = false;
  ultimaT = d.temperature;
  ultimaH = d.humidity;
  controlAuto();
}

// ---------------------------------------------------------------------------
// Buffer circular offline
// ---------------------------------------------------------------------------

void bufferAgregar(const Lectura& l) {
  if (bufCuenta == BUFFER_LECTURAS) {         // Lleno: descarta la mas antigua
    bufInicio = (bufInicio + 1) % BUFFER_LECTURAS;
    bufCuenta--;
  }
  bufferLect[(bufInicio + bufCuenta) % BUFFER_LECTURAS] = l;
  bufCuenta++;
}

// Construye el cuerpo de una trama DATA
void construirDatos(const Lectura& l, bool buf, char* cuerpo, size_t tam) {
  snprintf(cuerpo, tam,
           "DATA;seq=%lu;t=%.1f;h=%.1f;fan=%u;mode=%s;th=%.1f;bat=%u;int=%u;buf=%u",
           (unsigned long)l.seq, l.t, l.h, l.fan, l.modoAuto ? "AUTO" : "MANUAL",
           l.th, l.bat, l.intervalo, buf ? 1 : 0);
}

// Publica de a una lectura del buffer (en orden) para no bloquear el lazo principal
void vaciarBuffer(uint32_t ahora) {
  if (bufCuenta == 0 || !mqtt.connected()) return;
  if (ahora - ultimoVaciado < 100) return;
  ultimoVaciado = ahora;
  char cuerpo[TRAMA_MAX];
  construirDatos(bufferLect[bufInicio], true, cuerpo, sizeof(cuerpo));
  if (publicarTrama(TOPIC_TELEMETRY, cuerpo, false, "DATA-BUF")) {
    bufInicio = (bufInicio + 1) % BUFFER_LECTURAS;
    bufCuenta--;
  }
}

// Toma la lectura actual y la publica; si no hay MQTT (o hay pendientes) la encola
// para preservar el orden de seq.
void gestionarTelemetria(uint32_t ahora) {
  bool vencido = (ahora - ultimaTelemetria) >= (uint32_t)intervaloSeg * 1000UL;
  if (!vencido && !publicarYa) return;
  if (isnan(ultimaT) || fallaSensor) {           // Sin dato valido: no se publica
    if (vencido) ultimaTelemetria = ahora;
    publicarYa = false;
    return;
  }
  ultimaTelemetria = ahora;
  publicarYa = false;
  Lectura l;
  l.seq = ++seqDatos;
  l.t = ultimaT;  l.h = ultimaH;
  l.fan = (ventiladorOn || fallaSensor) ? 1 : 0;
  l.modoAuto = modoAuto;
  l.th = umbral;
  l.bat = leerBateria();
  l.intervalo = intervaloSeg;
  if (mqtt.connected() && bufCuenta == 0) {
    char cuerpo[TRAMA_MAX];
    construirDatos(l, false, cuerpo, sizeof(cuerpo));
    if (publicarTrama(TOPIC_TELEMETRY, cuerpo, false, "DATA")) return;
  }
  bufferAgregar(l);
  Serial.printf("[BUFFER] lectura seq=%lu guardada offline (%u/%d)\n",
                (unsigned long)l.seq, bufCuenta, BUFFER_LECTURAS);
}

// ---------------------------------------------------------------------------
// Validacion y ejecucion de comandos
// ---------------------------------------------------------------------------

// Busca (o crea) la entrada de un cid; devuelve false si seq es repetido/antiguo
bool verificarYGuardarSeq(const char* cid, uint32_t seq) {
  int idx = -1, libre = -1, antigua = 0;
  for (int i = 0; i < MAX_CLIENTES; i++) {
    if (tablaSeq[i].usada && strcmp(tablaSeq[i].cid, cid) == 0) { idx = i; break; }
    if (!tablaSeq[i].usada && libre < 0) libre = i;
    if (tablaSeq[i].marca < tablaSeq[antigua].marca) antigua = i;
  }
  if (idx >= 0) {
    if (seq <= tablaSeq[idx].ultimoSeq) return false;      // Replay
    tablaSeq[idx].ultimoSeq = seq;
    tablaSeq[idx].marca = ++marcaSeq;
    return true;
  }
  int dst = (libre >= 0) ? libre : antigua;                  // Nuevo cliente
  tablaSeq[dst].usada = true;
  strncpy(tablaSeq[dst].cid, cid, sizeof(tablaSeq[dst].cid) - 1);
  tablaSeq[dst].cid[sizeof(tablaSeq[dst].cid) - 1] = '\0';
  tablaSeq[dst].ultimoSeq = seq;
  tablaSeq[dst].marca = ++marcaSeq;
  return true;
}

bool soloDigitos(const char* s, size_t maxLen) {
  size_t n = strlen(s);
  if (n == 0 || n > maxLen) return false;
  for (size_t i = 0; i < n; i++) if (s[i] < '0' || s[i] > '9') return false;
  return true;
}

// Numero decimal estricto: digitos con punto opcional (sin signo ni exponente)
bool esDecimal(const char* s, float* out) {
  size_t n = strlen(s);
  if (n == 0 || n > 8) return false;
  int puntos = 0, digitos = 0;
  for (size_t i = 0; i < n; i++) {
    if (s[i] == '.') { if (++puntos > 1 || i == 0 || i == n - 1) return false; }
    else if (s[i] >= '0' && s[i] <= '9') digitos++;
    else return false;
  }
  if (digitos == 0) return false;
  *out = strtof(s, nullptr);
  return true;
}

bool cidValido(const char* cid) {
  size_t n = strlen(cid);
  if (n == 0 || n > 40) return false;
  for (size_t i = 0; i < n; i++) {
    char c = cid[i];
    if (!(isalnum((unsigned char)c) || c == '-' || c == '_')) return false;
  }
  return true;
}

// Interpreta el cuerpo "CMD;cid=..;seq=..;op=..;val=.." (modifica una copia)
bool interpretarCmd(const char* cuerpo, Comando& c) {
  char copia[TRAMA_MAX];
  if (strlen(cuerpo) >= sizeof(copia)) return false;
  strcpy(copia, cuerpo);
  bool tieneCid = false, tieneSeq = false, tieneOp = false, tieneVal = false;
  char seqTxt[16] = "";
  char* resto = nullptr;
  char* tok = strtok_r(copia, ";", &resto);
  if (!tok || strcmp(tok, "CMD") != 0) return false;
  while ((tok = strtok_r(nullptr, ";", &resto)) != nullptr) {
    char* eq = strchr(tok, '=');
    if (!eq) return false;
    *eq = '\0';
    const char* k = tok;
    const char* v = eq + 1;
    if (strcmp(k, "cid") == 0) {
      if (tieneCid || strlen(v) > 40) return false;
      strcpy(c.cid, v); tieneCid = true;
    } else if (strcmp(k, "seq") == 0) {
      if (tieneSeq || strlen(v) > 10) return false;
      strcpy(seqTxt, v); tieneSeq = true;
    } else if (strcmp(k, "op") == 0) {
      if (tieneOp || strlen(v) > 7) return false;
      strcpy(c.op, v); tieneOp = true;
    } else if (strcmp(k, "val") == 0) {
      if (tieneVal || strlen(v) > 15) return false;
      strcpy(c.val, v); tieneVal = true;
    }
    // Claves desconocidas: se ignoran (compatibilidad futura)
  }
  if (!(tieneCid && tieneSeq && tieneOp && tieneVal)) return false;
  if (!cidValido(c.cid) || !soloDigitos(seqTxt, 10)) return false;
  unsigned long long s = strtoull(seqTxt, nullptr, 10);
  if (s > 4294967295ULL) return false;
  c.seq = (uint32_t)s;
  return true;
}

// Aplica el comando validado. Devuelve true si fue OK; 'msg' recibe el texto del ACK.
bool ejecutarCmd(const Comando& c, const char** msg) {
  if (strcmp(c.op, "FAN") == 0) {
    if (strcmp(c.val, "ON") == 0)       { ventiladorOn = true;  }
    else if (strcmp(c.val, "OFF") == 0) { ventiladorOn = false; }
    else { *msg = "val invalido"; return false; }
    modoAuto = false;                      // FAN pasa a MANUAL
    *msg = fallaSensor ? "ok-falla-sensor-fan-forzado" : "ok";
  } else if (strcmp(c.op, "MODE") == 0) {
    if (strcmp(c.val, "AUTO") == 0)        { modoAuto = true; controlAuto(); }
    else if (strcmp(c.val, "MANUAL") == 0) { modoAuto = false; }
    else { *msg = "val invalido"; return false; }
    *msg = "ok";
  } else if (strcmp(c.op, "TH") == 0) {
    float v;
    if (!esDecimal(c.val, &v))        { *msg = "val invalido"; return false; }
    if (v < TH_MIN || v > TH_MAX)     { *msg = "fuera de rango"; return false; }
    umbral = v; controlAuto();
    *msg = "ok";
  } else if (strcmp(c.op, "INT") == 0) {
    if (!soloDigitos(c.val, 2))       { *msg = "val invalido"; return false; }
    int v = atoi(c.val);
    if (v < INT_MIN || v > INT_MAX)   { *msg = "fuera de rango"; return false; }
    intervaloSeg = (uint16_t)v;
    *msg = "ok";
  } else if (strcmp(c.op, "PING") == 0) {
    if (strcmp(c.val, "0") != 0)      { *msg = "val invalido"; return false; }
    *msg = "pong";
  } else {
    *msg = "op no permitida"; return false;
  }
  if (strcmp(c.op, "PING") != 0) publicarYa = true;   // Informar el nuevo estado
  return true;
}

// Envia el ACK (por MQTT si el origen es remoto; solo por Serial si es local)
void enviarAck(const Comando& c, bool ok, const char* msg, bool local) {
  // op solo se repite si es alfanumerica (evita inyectar ';' o '|')
  char opSeguro[8];
  bool opOk = strlen(c.op) > 0;
  for (size_t i = 0; i < strlen(c.op); i++) if (!isalnum((unsigned char)c.op[i])) opOk = false;
  strcpy(opSeguro, opOk ? c.op : "UNK");
  char cuerpo[TRAMA_MAX];
  snprintf(cuerpo, sizeof(cuerpo), "ACK;cid=%s;seq=%lu;op=%s;res=%s;msg=%s",
           c.cid, (unsigned long)c.seq, opSeguro, ok ? "OK" : "ERR", msg);
  if (local) {
    Serial.printf("[LOCAL][ACK] %s\n", cuerpo);   // Sin HMAC: solo evidencia en consola
  } else {
    publicarTrama(TOPIC_ACK, cuerpo, false, "ACK");
  }
}

// Procesa una trama CMD completa. local=true: viene del monitor Serial (sin HMAC).
void procesarComando(const char* trama, bool local) {
  const char* origen = local ? "SERIAL" : "MQTT";
  char cuerpo[TRAMA_MAX];
  size_t len = strlen(trama);
  if (len == 0 || len >= TRAMA_MAX) { logRechazo(origen, "largo invalido", trama); return; }
  strcpy(cuerpo, trama);

  char* barra = strrchr(cuerpo, '|');
  if (!local) {
    // 1) Integridad y autenticidad: HMAC-SHA256
    if (!barra || strlen(barra + 1) != 64) { logRechazo(origen, "formato (sin hmac)", trama); return; }
    *barra = '\0';
    char esperado[65];
    calcularHmacHex(cuerpo, esperado);
    if (!hmacIgual(esperado, barra + 1)) { logRechazo(origen, "HMAC invalido", trama); return; }
  } else if (barra) {
    *barra = '\0';                       // En local se ignora cualquier HMAC
  }

  // 2) Campos obligatorios y formato
  Comando c;
  memset(&c, 0, sizeof(c));
  if (!interpretarCmd(cuerpo, c)) { logRechazo(origen, "campos faltantes o invalidos", trama); return; }

  // 3) Anti-replay por cid (no aplica al origen local)
  if (!local && !verificarYGuardarSeq(c.cid, c.seq)) {
    logRechazo(origen, "seq repetido o antiguo (replay)", trama);
    return;
  }

  // 4) Lista blanca y rangos; ejecucion
  Serial.printf("[RX][CMD][%s] cid=%s seq=%lu op=%s val=%s\n",
                origen, c.cid, (unsigned long)c.seq, c.op, c.val);
  const char* msg = "";
  bool ok = ejecutarCmd(c, &msg);
  if (!ok) Serial.printf("[RECHAZADA][%s] motivo=%s op=%s val=%s\n", origen, msg, c.op, c.val);
  enviarAck(c, ok, msg, local);
}

// ---------------------------------------------------------------------------
// MQTT: callback de mensajes entrantes
// ---------------------------------------------------------------------------
void alRecibirMqtt(char* topico, byte* payload, unsigned int largo) {
  char trama[TRAMA_MAX];
  if (largo >= sizeof(trama)) { logRechazo("MQTT", "trama demasiado larga", "(omitida)"); return; }
  memcpy(trama, payload, largo);
  trama[largo] = '\0';
  logTrama("RX", trama);
  if (strcmp(topico, TOPIC_CMD) == 0) procesarComando(trama, false);
}

// ---------------------------------------------------------------------------
// Conexion Wi-Fi / MQTT (no bloqueante, con backoff exponencial)
// ---------------------------------------------------------------------------

bool horaSincronizada() { return time(nullptr) > 1700000000; }

void mantenerWifi(uint32_t ahora) {
  if (WiFi.status() == WL_CONNECTED) {
    if (!wifiEstabaConectado) {
      wifiEstabaConectado = true;
      wifiBackoff = BACKOFF_MIN_MS;
      Serial.printf("[WIFI] conectado, IP=%s\n", WiFi.localIP().toString().c_str());
      if (!ntpIniciado) {                        // La hora es necesaria para validar el certificado TLS
        configTime(0, 0, "pool.ntp.org", "time.google.com");
        ntpIniciado = true;
      }
    }
    return;
  }
  if (wifiEstabaConectado) {
    wifiEstabaConectado = false;
    Serial.println("[WIFI] conexion perdida");
    wifiProximoIntento = ahora + wifiBackoff;
  }
  if ((int32_t)(ahora - wifiProximoIntento) >= 0) {
    Serial.printf("[WIFI] intentando conectar a %s (proximo reintento en %lu ms)\n",
                  WIFI_SSID, (unsigned long)wifiBackoff);
    WiFi.disconnect();
    WiFi.begin(WIFI_SSID, "", WIFI_CANAL);
    wifiProximoIntento = ahora + wifiBackoff;
    wifiBackoff = min(wifiBackoff * 2, BACKOFF_MAX_MS);
  }
}

void mantenerMqtt(uint32_t ahora) {
  if (mqtt.connected()) {
    mqtt.loop();
    return;
  }
  if (mqttEstabaConectado) {
    mqttEstabaConectado = false;
    Serial.println("[MQTT] conexion perdida; las lecturas se guardan en el buffer offline");
    mqttProximoIntento = ahora + mqttBackoff;
  }
  if (WiFi.status() != WL_CONNECTED || !horaSincronizada()) return;
  if ((int32_t)(ahora - mqttProximoIntento) < 0) return;

  // LWT retenido: STATUS OFFLINE firmado con HMAC
  char cuerpoWill[96], tramaWill[TRAMA_MAX];
  snprintf(cuerpoWill, sizeof(cuerpoWill), "STATUS;state=OFFLINE;boot=%lu;fw=%s",
           (unsigned long)bootCount, FW_VERSION);
  construirTrama(cuerpoWill, tramaWill, sizeof(tramaWill));

  Serial.printf("[MQTT] conectando a %s:%d ...\n", MQTT_HOST, MQTT_PORT);
  const char* usuario = (strlen(MQTT_USER) > 0) ? MQTT_USER : nullptr;
  const char* clave   = (strlen(MQTT_USER) > 0) ? MQTT_PASS : nullptr;
  bool ok = mqtt.connect(CLIENT_ID, usuario, clave, TOPIC_STATUS, 1, true, tramaWill, true);
  if (!ok) {
    Serial.printf("[MQTT] fallo (estado=%d); reintento en %lu ms\n", mqtt.state(), (unsigned long)mqttBackoff);
    mqttProximoIntento = ahora + mqttBackoff;
    mqttBackoff = min(mqttBackoff * 2, BACKOFF_MAX_MS);
    return;
  }
  mqttEstabaConectado = true;
  mqttBackoff = BACKOFF_MIN_MS;
  Serial.println("[MQTT] conectado (TLS validado)");
  mqtt.subscribe(TOPIC_CMD, 1);
  char cuerpoOn[96];
  snprintf(cuerpoOn, sizeof(cuerpoOn), "STATUS;state=ONLINE;boot=%lu;fw=%s",
           (unsigned long)bootCount, FW_VERSION);
  publicarTrama(TOPIC_STATUS, cuerpoOn, true, "STATUS");
  publicarYa = true;
}

// ---------------------------------------------------------------------------
// Entrada por monitor Serial (pruebas): misma sintaxis CMD, sin HMAC
// ---------------------------------------------------------------------------
void leerSerial() {
  while (Serial.available()) {
    char ch = (char)Serial.read();
    if (ch == '\r') continue;
    if (ch == '\n') {
      lineaSerial[lineaLen] = '\0';
      if (lineaLen > 0) {
        logTrama("RX-SERIAL", lineaSerial);
        procesarComando(lineaSerial, true);
      }
      lineaLen = 0;
    } else if (lineaLen < sizeof(lineaSerial) - 1) {
      lineaSerial[lineaLen++] = ch;
    } else {
      lineaLen = 0;                              // Linea demasiado larga: se descarta
      logRechazo("SERIAL", "linea demasiado larga", "(omitida)");
    }
  }
}

// ---------------------------------------------------------------------------
// setup / loop
// ---------------------------------------------------------------------------
void setup() {
  Serial.begin(115200);
  delay(200);
  pinMode(PIN_RELE, OUTPUT);
  pinMode(PIN_LED_FAN, OUTPUT);
  pinMode(PIN_LED_ALARM, OUTPUT);
  pinMode(PIN_LED_CONN, OUTPUT);
  analogReadResolution(12);

  // Contador de arranques persistente (NVS)
  prefs.begin("ventiiot", false);
  bootCount = prefs.getUInt("boot", 0) + 1;
  prefs.putUInt("boot", bootCount);
  prefs.end();
  Serial.printf("\n=== VentiIoT ESP32 fw=%s boot=%lu ===\n", FW_VERSION, (unsigned long)bootCount);

  dht.setup(PIN_DHT, DHTesp::DHT22);

  // Wi-Fi con modem sleep (ahorro de energia)
  WiFi.persistent(false);
  WiFi.mode(WIFI_STA);
  WiFi.setAutoReconnect(false);   // El reintento lo gestiona mantenerWifi() con backoff
  WiFi.setSleep(true);
  wifiProximoIntento = 0;

  // TLS con validacion del certificado del broker
  clienteTls.setCACert(MQTT_CA_SELECCION == 2 ? CA_ISRG_ROOT_X1 : CA_AMAZON_ROOT_1);
  clienteTls.setTimeout(5);       // segundos: limita el bloqueo de cada intento
  mqtt.setServer(MQTT_HOST, MQTT_PORT);
  mqtt.setBufferSize(512);
  mqtt.setKeepAlive(60);
  mqtt.setSocketTimeout(5);
  mqtt.setCallback(alRecibirMqtt);
}

void loop() {
  uint32_t ahora = millis();
  leerSerial();
  mantenerWifi(ahora);
  mantenerMqtt(ahora);
  muestrearSensor(ahora);     // El control AUTO corre aunque no haya conexion
  aplicarSalidas();
  gestionarTelemetria(ahora);
  vaciarBuffer(ahora);
  delay(5);                   // Cede CPU (modem sleep); no bloquea el lazo
}
