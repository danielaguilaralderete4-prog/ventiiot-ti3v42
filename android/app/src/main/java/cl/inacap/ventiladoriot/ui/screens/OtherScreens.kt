package cl.inacap.ventiladoriot.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cl.inacap.ventiladoriot.BuildConfig
import cl.inacap.ventiladoriot.model.EventType
import cl.inacap.ventiladoriot.model.LinkState
import cl.inacap.ventiladoriot.ui.AuthViewModel
import cl.inacap.ventiladoriot.ui.DeviceViewModel
import cl.inacap.ventiladoriot.ui.components.InfoRow
import cl.inacap.ventiladoriot.ui.components.SectionCard
import cl.inacap.ventiladoriot.ui.components.StatusPill
import cl.inacap.ventiladoriot.ui.components.TemperatureChart
import cl.inacap.ventiladoriot.ui.components.fmtTime
import cl.inacap.ventiladoriot.ui.theme.InfoBlue
import cl.inacap.ventiladoriot.ui.theme.OkGreen
import cl.inacap.ventiladoriot.ui.theme.WarnAmber
import java.util.Locale

/** Pantalla 4: Historial (grafico Canvas + lista, filtro 1 h / 24 h). */
@Composable
fun HistoryScreen(vm: DeviceViewModel) {
    val data by vm.readings.collectAsStateWithLifecycle()
    val range by vm.rangeHours.collectAsStateWithLifecycle()
    LazyColumn(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Text("Historial", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 16.dp))
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = range == 1, onClick = { vm.setRange(1) }, label = { Text("Última hora") })
                FilterChip(selected = range == 24, onClick = { vm.setRange(24) }, label = { Text("Últimas 24 h") })
            }
        }
        item {
            SectionCard("Temperatura (°C)  ·  línea azul: umbral") { TemperatureChart(data) }
        }
        item { Text("Lecturas (${data.size})", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(data.asReversed().take(300), key = { it.id }) { r ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(fmtTime(r.ts, "dd/MM HH:mm:ss"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("%.1f °C · %.1f %% · %s".format(Locale.US, r.t, r.h, if (r.fan) "ON" else "OFF"), fontWeight = androidx.compose.ui.text.font.FontWeight.Medium)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
        }
        item { androidx.compose.foundation.layout.Spacer(Modifier.padding(8.dp)) }
    }
}

/** Pantalla 5: Eventos y seguridad. */
@Composable
fun EventsScreen(vm: DeviceViewModel) {
    val events by vm.events.collectAsStateWithLifecycle()
    val rejected by vm.rejected.collectAsStateWithLifecycle()
    LazyColumn(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Text("Eventos y seguridad", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 16.dp)) }
        item {
            SectionCard("Resumen") {
                InfoRow("Tramas rechazadas (HMAC, replay, formato)", rejected.toString(),
                    if (rejected > 0) MaterialTheme.colorScheme.error else OkGreen)
                InfoRow("Eventos registrados", events.size.toString())
            }
        }
        if (events.isEmpty()) item { Text("Sin eventos todavía.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(events, key = { it.id }) { e ->
            val color = when (e.type) {
                EventType.FRAME_REJECTED, EventType.LOGIN_FAIL, EventType.DEVICE_OFFLINE -> MaterialTheme.colorScheme.error
                EventType.ALERT, EventType.CMD_QUEUED, EventType.CMD_EXPIRED -> WarnAmber
                EventType.ACK, EventType.DEVICE_ONLINE, EventType.LOGIN_OK -> OkGreen
                else -> InfoBlue
            }
            Column(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    StatusPill(e.type, color)
                    Text(fmtTime(e.ts, "dd/MM HH:mm:ss"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(e.detail, modifier = Modifier.padding(top = 4.dp, bottom = 6.dp), style = MaterialTheme.typography.bodyMedium)
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
            }
        }
        item { androidx.compose.foundation.layout.Spacer(Modifier.padding(8.dp)) }
    }
}

/** Pantalla 6: Ajustes. */
@Composable
fun SettingsScreen(device: DeviceViewModel, auth: AuthViewModel) {
    val role by device.isAdmin.collectAsStateWithLifecycle()
    val email by device.email.collectAsStateWithLifecycle()
    val link by device.link.collectAsStateWithLifecycle()
    val latest by device.latest.collectAsStateWithLifecycle()
    val fw by device.firmware.collectAsStateWithLifecycle()
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Ajustes", style = MaterialTheme.typography.headlineSmall)
        SectionCard("Cuenta") {
            InfoRow("Correo", email)
            InfoRow("Rol actual", if (role) "Administrador" else "Visor")
        }
        SectionCard("Seguridad del enlace") {
            val tls = link != LinkState.RECONNECTING && link != LinkState.NO_NETWORK
            InfoRow("Transporte", "MQTT sobre TLS (puerto ${BuildConfig.MQTT_PORT})")
            InfoRow("Estado TLS", if (tls) "Activo, certificado validado" else "Sin sesión TLS activa", if (tls) OkGreen else WarnAmber)
            InfoRow("Integridad de tramas", "HMAC-SHA256 + anti-replay")
        }
        SectionCard("Dispositivo vent01") {
            InfoRow("Intervalo de telemetría", latest?.let { "${it.intervalSec} s" } ?: "--")
            InfoRow("Firmware", fw.ifEmpty { "--" })
        }
        SectionCard("Aplicación") { InfoRow("Versión", BuildConfig.VERSION_NAME) }
        Button(onClick = { auth.logout() }, modifier = Modifier.fillMaxWidth()) { Text("Cerrar sesión") }
    }
}
