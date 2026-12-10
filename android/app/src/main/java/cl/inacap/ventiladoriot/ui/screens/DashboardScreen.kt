package cl.inacap.ventiladoriot.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cl.inacap.ventiladoriot.ui.DeviceViewModel
import cl.inacap.ventiladoriot.ui.components.BigStat
import cl.inacap.ventiladoriot.ui.components.ConnectionChip
import cl.inacap.ventiladoriot.ui.components.InfoRow
import cl.inacap.ventiladoriot.ui.components.SectionCard
import cl.inacap.ventiladoriot.ui.components.StatusPill
import cl.inacap.ventiladoriot.ui.components.fmtTime
import cl.inacap.ventiladoriot.ui.theme.InfoBlue
import cl.inacap.ventiladoriot.ui.theme.OkGreen
import cl.inacap.ventiladoriot.ui.theme.WarnAmber
import java.util.Locale

/** Pantalla 3: Panel. Los controles solo se muestran al rol admin. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun DashboardScreen(vm: DeviceViewModel) {
    val r by vm.latest.collectAsStateWithLifecycle()
    val link by vm.link.collectAsStateWithLifecycle()
    val admin by vm.isAdmin.collectAsStateWithLifecycle()
    val pending by vm.pending.collectAsStateWithLifecycle()

    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Panel", style = MaterialTheme.typography.headlineSmall)
            ConnectionChip(link)
        }
        val hot = r != null && r!!.t >= r!!.th
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            BigStat("Temperatura", r?.let { "%.1f".format(Locale.US, it.t) } ?: "--", "°C", Modifier.weight(1f),
                accent = if (hot) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            BigStat("Humedad", r?.let { "%.1f".format(Locale.US, it.h) } ?: "--", "%", Modifier.weight(1f), accent = InfoBlue)
        }
        SectionCard("Estado del ventilador") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Ventilador", style = MaterialTheme.typography.bodyLarge)
                StatusPill(if (r?.fan == true) "ENCENDIDO" else "APAGADO", if (r?.fan == true) OkGreen else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            InfoRow("Modo", r?.mode ?: "--")
            InfoRow("Umbral de encendido", r?.let { "%.1f °C".format(Locale.US, it.th) } ?: "--")
            Column {
                InfoRow("Batería del nodo", r?.let { "${it.bat} %" } ?: "--")
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(progress = { (r?.bat ?: 0) / 100f }, modifier = Modifier.fillMaxWidth(),
                    color = if ((r?.bat ?: 100) < 20) WarnAmber else OkGreen)
            }
            r?.let {
                InfoRow("Última lectura", fmtTime(it.ts) + if (it.buf) " (desde buffer)" else "")
            }
        }

        if (admin) {
            SectionCard("Control (administrador)") {
                val fanOn = r?.fan == true
                Button(
                    onClick = { vm.command("FAN", if (fanOn) "OFF" else "ON") },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    colors = if (fanOn) ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary)
                    else ButtonDefaults.buttonColors()
                ) {
                    Icon(Icons.Filled.PowerSettingsNew, null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (fanOn) "Apagar ventilador" else "Encender ventilador")
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column {
                        Text("Modo automático", style = MaterialTheme.typography.bodyLarge)
                        Text(if (r?.mode == "AUTO") "AUTO: enciende si t ≥ umbral" else "MANUAL", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = r?.mode == "AUTO", onCheckedChange = { vm.command("MODE", if (it) "AUTO" else "MANUAL") })
                }
                var th by remember { mutableFloatStateOf(28f) }
                LaunchedEffect(r?.th) { r?.th?.let { th = it.toFloat() } }
                Column {
                    InfoRow("Umbral", "%.1f °C".format(Locale.US, th))
                    Slider(
                        value = th, onValueChange = { th = (Math.round(it * 2) / 2f) }, valueRange = 15f..45f, steps = 59,
                        onValueChangeFinished = { vm.command("TH", "%.1f".format(Locale.US, th)) }
                    )
                }
                Column {
                    InfoRow("Intervalo de telemetría", r?.let { "${it.intervalSec} s" } ?: "--")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(2, 5, 10, 30, 60).forEach { s ->
                            FilterChip(selected = false, onClick = { vm.command("INT", s.toString()) }, label = { Text("$s s") })
                        }
                    }
                }
                OutlinedButton(onClick = { vm.command("PING", "0") }, modifier = Modifier.fillMaxWidth()) { Text("Probar enlace (PING)") }
                if (pending > 0) Text("$pending comando(s) en cola, se enviarán al reconectar.", color = WarnAmber,
                    style = MaterialTheme.typography.bodySmall)
            }
        } else {
            Text("Rol visor: solo monitoreo. Los controles están reservados al administrador.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
    }
}
