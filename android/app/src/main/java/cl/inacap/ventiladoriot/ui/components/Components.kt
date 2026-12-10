package cl.inacap.ventiladoriot.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cl.inacap.ventiladoriot.data.local.ReadingEntity
import cl.inacap.ventiladoriot.model.LinkState
import cl.inacap.ventiladoriot.ui.theme.InfoBlue
import cl.inacap.ventiladoriot.ui.theme.OkGreen
import cl.inacap.ventiladoriot.ui.theme.WarnAmber
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun fmtTime(ts: Long, pattern: String = "HH:mm:ss"): String =
    SimpleDateFormat(pattern, Locale.getDefault()).format(Date(ts))

/** Tarjeta con titulo, base del diseño de todas las pantallas. */
@Composable
fun SectionCard(title: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        shape = MaterialTheme.shapes.large
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

/** Valor grande con etiqueta (temperatura, humedad...). */
@Composable
fun BigStat(label: String, value: String, unit: String, modifier: Modifier = Modifier, accent: Color = MaterialTheme.colorScheme.primary) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        shape = MaterialTheme.shapes.large
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(verticalAlignment = Alignment.Bottom) {
                Text(value, fontSize = 44.sp, fontWeight = FontWeight.Bold, color = accent)
                Text(unit, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp, bottom = 8.dp))
            }
        }
    }
}

/** Par etiqueta / valor en una fila. */
@Composable
fun InfoRow(label: String, value: String, valueColor: Color = MaterialTheme.colorScheme.onSurface) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        Text(value, color = valueColor, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Chip de estado de conexion (Conectado / Reconectando / Sin red / Dispositivo offline). */
@Composable
fun ConnectionChip(state: LinkState) {
    val (text, color) = when (state) {
        LinkState.CONNECTED -> "Conectado" to OkGreen
        LinkState.RECONNECTING -> "Reconectando" to WarnAmber
        LinkState.NO_NETWORK -> "Sin red" to Color(0xFF6B7280)
        LinkState.DEVICE_OFFLINE -> "Dispositivo offline" to MaterialTheme.colorScheme.error
    }
    Row(
        Modifier.background(color.copy(alpha = 0.14f), RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(9.dp).background(color, CircleShape))
        Spacer(Modifier.width(8.dp))
        Text(text, color = color, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)
    }
}

/** Pastilla de estado simple (ON/OFF, AUTO/MANUAL). */
@Composable
fun StatusPill(text: String, color: Color) {
    Box(Modifier.background(color.copy(alpha = 0.15f), RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 4.dp)) {
        Text(text, color = color, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
    }
}

/** Grafico de temperatura dibujado con Canvas: cuadricula, linea, area y umbral. */
@Composable
fun TemperatureChart(data: List<ReadingEntity>, modifier: Modifier = Modifier) {
    val line = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
    val label = MaterialTheme.colorScheme.onSurfaceVariant
    val measurer = rememberTextMeasurer()
    val style = TextStyle(color = label, fontSize = 10.sp)
    if (data.size < 2) {
        Box(modifier.height(200.dp).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text("Aún no hay suficientes lecturas en el rango.", color = label, style = MaterialTheme.typography.bodyMedium)
        }
        return
    }
    // Reduccion de puntos para mantener el dibujo ligero
    val step = (data.size / 240) + 1
    val pts = data.filterIndexed { i, _ -> i % step == 0 || i == data.lastIndex }
    val th = data.last().th
    val minV = minOf(pts.minOf { it.t }, th) - 1.0
    val maxV = maxOf(pts.maxOf { it.t }, th) + 1.0
    val t0 = pts.first().ts
    val t1 = pts.last().ts.coerceAtLeast(t0 + 1)

    Canvas(modifier.fillMaxWidth().height(220.dp)) {
        val left = 40.dp.toPx(); val bottom = 22.dp.toPx(); val top = 6.dp.toPx(); val right = 8.dp.toPx()
        val w = size.width - left - right
        val h = size.height - top - bottom
        fun x(ts: Long) = left + w * (ts - t0).toFloat() / (t1 - t0).toFloat()
        fun y(v: Double) = top + h * (1f - ((v - minV) / (maxV - minV)).toFloat())

        // Cuadricula horizontal con 4 divisiones
        for (i in 0..4) {
            val v = minV + (maxV - minV) * i / 4
            val yy = y(v)
            drawLine(grid, Offset(left, yy), Offset(size.width - right, yy), strokeWidth = 1f)
            drawText(measurer, "%.0f".format(v), Offset(2.dp.toPx(), yy - 7.dp.toPx()), style)
        }
        drawText(measurer, fmtTime(t0, "HH:mm"), Offset(left, size.height - 16.dp.toPx()), style)
        drawText(measurer, fmtTime(t1, "HH:mm"), Offset(size.width - right - 30.dp.toPx(), size.height - 16.dp.toPx()), style)

        // Umbral (linea punteada azul)
        drawLine(InfoBlue, Offset(left, y(th)), Offset(size.width - right, y(th)), strokeWidth = 2f,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f)))

        // Area y linea de temperatura
        val path = Path()
        pts.forEachIndexed { i, r -> if (i == 0) path.moveTo(x(r.ts), y(r.t)) else path.lineTo(x(r.ts), y(r.t)) }
        val area = Path().apply {
            addPath(path)
            lineTo(x(pts.last().ts), top + h); lineTo(x(pts.first().ts), top + h); close()
        }
        drawPath(area, line.copy(alpha = 0.10f))
        drawPath(path, line, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round))
        val last = pts.last()
        drawCircle(line, 4.dp.toPx(), Offset(x(last.ts), y(last.t)))
    }
}
