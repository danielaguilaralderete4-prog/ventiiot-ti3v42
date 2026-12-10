// Plantilla de secretos. Copiar a secrets.h y completar. secrets.h NO se versiona.
#pragma once
#define MQTT_HOST "broker.hivemq.com"   // Produccion: <cluster>.s1.eu.hivemq.cloud
#define MQTT_PORT 8883
#define MQTT_USER ""                    // Vacio en el broker publico
#define MQTT_PASS ""
// Clave compartida HMAC-SHA256 (debe ser identica a la de la app Android)
#define HMAC_KEY  "cambia-esta-clave-compartida-ti3v42"
// CA para validar el broker: 1 = Amazon Root CA 1 (broker.hivemq.com)
//                            2 = ISRG Root X1 (HiveMQ Cloud / Let's Encrypt)
#define MQTT_CA_SELECCION 1
