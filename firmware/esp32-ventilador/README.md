# Firmware ESP32 - VentiIoT (Wokwi)

Firmware del nodo ventilador del proyecto TI3V42 U3. Implementa el protocolo definido en `docs/arquitectura.md` (tramas ASCII con HMAC-SHA256, anti-replay, MQTT sobre TLS, buffer offline y falla segura).

## Archivos

| Archivo | Descripción |
|---|---|
| `sketch.ino` | Programa principal |
| `diagram.json` | Circuito virtual de Wokwi |
| `libraries.txt` | Librerías: `PubSubClient`, `DHT sensor library for ESPx` (`#include <DHTesp.h>`) |
| `secrets.example.h` | Plantilla de secretos |
| `secrets.h` | Valores de desarrollo (excluido por `.gitignore`) |

## Mapa de pines

| Elemento | GPIO | Observación |
|---|---|---|
| DHT22 (SDA) | 15 | Temperatura y humedad |
| Módulo relé (IN) | 26 | Ventilador |
| LED azul | 27 | Indicador de ventilador encendido |
| LED rojo | 2 | Alarma (falla del sensor) |
| LED verde | 4 | Conectado al broker MQTT |
| Potenciómetro (SIG) | 34 | Batería simulada, 0-4095 mapeado a 0-100 % |

Los LED llevan resistencia de 220 ohm hacia el GPIO. El relé y el potenciómetro se alimentan de VIN y 3V3 respectivamente.

## Cómo abrirlo en wokwi.com

1. Ingresar a https://wokwi.com y crear un proyecto nuevo **ESP32** (Arduino).
2. Reemplazar el contenido de `sketch.ino` por el de este repositorio.
3. Abrir la pestaña `diagram.json` y pegar el contenido del archivo.
4. Abrir `libraries.txt` (pestaña **Library Manager** o archivo `libraries.txt`) y pegar su contenido.
5. Crear una pestaña nueva (menú de flecha junto a las pestañas, "New file") llamada `secrets.h` y pegar el contenido de `secrets.h`.
6. Presionar **Start the simulation**. El monitor Serial (115200) muestra el log.

Alternativa si la pestaña `secrets.h` da problemas: borrar la línea `#include "secrets.h"` de `sketch.ino` y pegar en su lugar los `#define` de `secrets.h` (`MQTT_HOST`, `MQTT_PORT`, `MQTT_USER`, `MQTT_PASS`, `HMAC_KEY`, `MQTT_CA_SELECCION`).

## Certificado del broker (TLS)

El firmware valida el certificado del broker con una CA raíz embebida, elegida con `MQTT_CA_SELECCION` en `secrets.h`:

| Valor | CA raíz | Corresponde a |
|---|---|---|
| `1` (por defecto) | Amazon Root CA 1 | `broker.hivemq.com` (se verificó con openssl que su cadena la emite Amazon) |
| `2` | ISRG Root X1 | HiveMQ Cloud (producción, Let's Encrypt) |

Al pasar a HiveMQ Cloud: cambiar `MQTT_HOST`, `MQTT_USER`, `MQTT_PASS` y `MQTT_CA_SELECCION` a `2`. La validación requiere hora válida, por lo que el firmware sincroniza NTP tras conectar el Wi-Fi.

## Pruebas por monitor Serial

Escribir una línea y presionar Enter. Se usa la misma sintaxis `CMD` sin HMAC; el origen se marca como `SERIAL` y el ACK solo se imprime por consola:

```
CMD;cid=serial;seq=1;op=FAN;val=ON
CMD;cid=serial;seq=2;op=MODE;val=AUTO
CMD;cid=serial;seq=3;op=TH;val=30.0
CMD;cid=serial;seq=4;op=INT;val=10
CMD;cid=serial;seq=5;op=PING;val=0
CMD;cid=serial;seq=6;op=TH;val=99      (rechazado: fuera de rango)
```

Etiquetas del log: `[TX][DATA]`, `[TX][ACK]`, `[TX][STATUS]`, `[RX]`, `[RX-SERIAL]`, `[RX][CMD]`, `[RECHAZADA][...]` (con el motivo), `[BUFFER]`, `[ALARMA]`.

Otras pruebas: cambiar la temperatura del DHT22 en Wokwi para ver la histéresis (ON si t >= th; OFF si t <= th - 1.0); mover el potenciómetro para variar `bat`; detener Internet o usar un host inválido para observar el buffer offline y el reenvío con `buf=1`.

## Vector de prueba HMAC-SHA256

Clave: `cambia-esta-clave-compartida-ti3v42`. El HMAC se calcula sobre el texto anterior al `|` (sin incluir el `|`).

```
CMD;cid=app-a1b2c3d4-0f3a;seq=1;op=FAN;val=ON|79aba720537f61ba0a2121d4f39505784edff13e5ad8e1c29e527ea610990eb6
CMD;cid=app-a1b2c3d4-0f3a;seq=2;op=TH;val=30.5|dd4d426bc9ac6f62f9c16e12dc58ae2e4f16e464be3050a74de54a863b8aa7fc
DATA;seq=1;t=24.0;h=55.0;fan=0;mode=AUTO;th=28.0;bat=50;int=5;buf=0|89ff4a59445f161ed92b863e203f036d63809747d9e438468f0b24bd180c46d8
STATUS;state=ONLINE;boot=1;fw=1.0.0|9a27eadda6de3c01ee5ccd61f16d695ee8e4ff2b23be88315a3f71a93d47a36f
```

## Notas de diseño

- **QoS:** PubSubClient solo publica con QoS 0; el LWT y la suscripción a `cmd` usan QoS 1. La integridad la refuerzan HMAC y `seq`.
- **Falla segura:** tras 3 lecturas inválidas del DHT22 el ventilador se fuerza a ON y se enciende el LED rojo; durante la falla no se publica DATA (no hay lectura válida).
- **Sin conexión:** el control AUTO y las salidas siguen funcionando; las lecturas se guardan en un buffer circular de 60 y se reenvían en orden con `buf=1` al reconectar.
- **Reconexión:** backoff exponencial 1, 2, 4... hasta 30 s, sin `delay` largos. Cada intento TLS puede bloquear hasta ~5 s.
