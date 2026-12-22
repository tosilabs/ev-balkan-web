package al.udhembare.auto.ui

import al.udhembare.auto.ev.EnergyModel
import al.udhembare.auto.ev.PlannedJourney
import al.udhembare.auto.ev.VehicleProfile
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.util.Locale

/** ABRP-style battery SoC% graph across route distance with charging-stop jumps. */
@Composable
fun SocJourneyChart(
    journey: PlannedJourney,
    minReservePercent: Double,
    modifier: Modifier = Modifier,
) {
    val curve = journey.socCurve()
    val maxKm = journey.totalDistanceKm.coerceAtLeast(1.0)
    val lineColor = MaterialTheme.colorScheme.primary
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Profili i baterisë (SoC %)",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "Rezerva: ${minReservePercent.toInt()}%",
                style = MaterialTheme.typography.labelSmall,
                color = EvRed,
            )
        }

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(124.dp),
        ) {
            val w = size.width
            val h = size.height
            val padTop = 8.dp.toPx()
            val padBottom = 8.dp.toPx()
            val chartH = (h - padTop - padBottom).coerceAtLeast(1f)

            fun xOf(km: Double): Float = ((km / maxKm).coerceIn(0.0, 1.0) * w).toFloat()
            fun yOf(soc: Double): Float = padTop + ((100.0 - soc.coerceIn(0.0, 100.0)) / 100.0 * chartH).toFloat()

            // Horizontal guide lines (0%, 50%, 100%)
            for (pct in listOf(0.0, 50.0, 100.0)) {
                val y = yOf(pct)
                drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = 1.dp.toPx())
            }

            // Reserve dashed threshold
            val reserveY = yOf(minReservePercent)
            drawLine(
                color = EvRed.copy(alpha = 0.65f),
                start = Offset(0f, reserveY),
                end = Offset(w, reserveY),
                strokeWidth = 1.5.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)),
            )

            if (curve.size >= 2) {
                val linePath = Path()
                val fillPath = Path()
                val first = curve.first()
                linePath.moveTo(xOf(first.km), yOf(first.socPercent))
                fillPath.moveTo(xOf(first.km), yOf(0.0))
                fillPath.lineTo(xOf(first.km), yOf(first.socPercent))

                for (i in 1 until curve.size) {
                    val p = curve[i]
                    val x = xOf(p.km)
                    val y = yOf(p.socPercent)
                    linePath.lineTo(x, y)
                    fillPath.lineTo(x, y)
                }
                val last = curve.last()
                fillPath.lineTo(xOf(last.km), yOf(0.0))
                fillPath.close()

                drawPath(
                    path = fillPath,
                    brush = Brush.verticalGradient(
                        colors = listOf(lineColor.copy(alpha = 0.32f), lineColor.copy(alpha = 0.03f)),
                        startY = padTop,
                        endY = h,
                    ),
                )
                drawPath(
                    path = linePath,
                    color = lineColor,
                    style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round),
                )

                // Dots for start, stops, destination
                drawCircle(EvGreen, radius = 5.dp.toPx(), center = Offset(xOf(first.km), yOf(first.socPercent)))
                for (p in curve) {
                    if (p.isChargingStop) {
                        drawCircle(EvGreen, radius = 4.5.dp.toPx(), center = Offset(xOf(p.km), yOf(p.socPercent)))
                        drawCircle(Color.White, radius = 2.dp.toPx(), center = Offset(xOf(p.km), yOf(p.socPercent)))
                    }
                }
                val endColor = socColor(last.socPercent, minReservePercent)
                drawCircle(endColor, radius = 5.5.dp.toPx(), center = Offset(xOf(last.km), yOf(last.socPercent)))
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("0 km · ${journey.startSoc.toInt()}%", style = MaterialTheme.typography.labelSmall, color = labelColor)
            Text(
                String.format(Locale.ROOT, "%.0f km", maxKm / 2.0),
                style = MaterialTheme.typography.labelSmall,
                color = labelColor,
            )
            Text(
                String.format(Locale.ROOT, "%.0f km · %d%%", maxKm, journey.arrivalSoc.toInt()),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = socColor(journey.arrivalSoc, minReservePercent),
            )
        }
    }
}

/** ABRP-style DC charging curve preview (kW vs SoC%) using EnergyModel's 4-tier curve. */
@Composable
fun ChargingCurveChart(
    profile: VehicleProfile,
    modifier: Modifier = Modifier,
) {
    val lineColor = BrandBlue
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val maxKw = profile.maxDcKw.coerceAtLeast(10.0)

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Kurba e karikimit DC",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "Maks: ${profile.maxDcKw.toInt()} kW",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
            )
        }

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(110.dp),
        ) {
            val w = size.width
            val h = size.height
            val padTop = 8.dp.toPx()
            val padBottom = 6.dp.toPx()
            val chartH = (h - padTop - padBottom).coerceAtLeast(1f)

            fun xOf(soc: Double) = ((soc / 100.0).coerceIn(0.0, 1.0) * w).toFloat()
            fun yOf(kw: Double) = padTop + ((1.0 - (kw / maxKw).coerceIn(0.0, 1.0)) * chartH).toFloat()

            for (frac in listOf(0.0, 0.5, 1.0)) {
                val y = padTop + ((1.0 - frac) * chartH).toFloat()
                drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = 1.dp.toPx())
            }

            val path = Path()
            val fill = Path()
            fill.moveTo(0f, yOf(0.0))
            for (soc in 0..100 step 2) {
                val kw = EnergyModel.instantPowerKw(maxKw, true, soc.toDouble())
                val x = xOf(soc.toDouble())
                val y = yOf(kw)
                if (soc == 0) path.moveTo(x, y) else path.lineTo(x, y)
                fill.lineTo(x, y)
            }
            fill.lineTo(w, yOf(0.0))
            fill.close()

            drawPath(
                path = fill,
                brush = Brush.verticalGradient(
                    colors = listOf(lineColor.copy(alpha = 0.28f), lineColor.copy(alpha = 0.03f)),
                    startY = padTop,
                    endY = h,
                ),
            )
            drawPath(path = path, color = lineColor, style = Stroke(width = 2.5.dp.toPx()))

            // Current SoC vertical marker
            val cx = xOf(profile.socPercent)
            drawLine(
                color = EvGreen,
                start = Offset(cx, padTop),
                end = Offset(cx, h - padBottom),
                strokeWidth = 2.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)),
            )
            val currentKw = EnergyModel.instantPowerKw(maxKw, true, profile.socPercent)
            drawCircle(EvGreen, radius = 5.dp.toPx(), center = Offset(cx, yOf(currentKw)))
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("0%", style = MaterialTheme.typography.labelSmall, color = labelColor)
            Text("50%", style = MaterialTheme.typography.labelSmall, color = labelColor)
            Text("80% (ngadalësohet)", style = MaterialTheme.typography.labelSmall, color = labelColor)
            Text("100%", style = MaterialTheme.typography.labelSmall, color = labelColor)
        }
    }
}
