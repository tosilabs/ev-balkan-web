package al.udhembare.auto.ui

import al.udhembare.auto.ev.EnergyModel
import al.udhembare.auto.ev.PlannedJourney
import al.udhembare.auto.ev.TerrainProfile
import al.udhembare.auto.ev.VehicleProfile
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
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

private fun parseHex(hex: String): Color = Color(android.graphics.Color.parseColor(hex))

/** Combined ABRP Elevation Profile (with grade colors) + Battery SoC% Curve. */
@Composable
fun ElevationAndSocChart(
    journey: PlannedJourney,
    terrain: TerrainProfile?,
    minReservePercent: Double,
    modifier: Modifier = Modifier,
) {
    val curve = journey.socCurve()
    val maxKm = journey.totalDistanceKm.coerceAtLeast(1.0)
    val lineColor = MaterialTheme.colorScheme.primary
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant

    Column(modifier = modifier.fillMaxWidth()) {
        // Elevation header
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Profili i rrugës · Lartësia & SoC%",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
            if (terrain != null) {
                Text(
                    text = "↑+${terrain.ascentM.toInt()}m · ↓-${terrain.descentM.toInt()}m",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = parseHex("#C34839"),
                )
            }
        }

        // Elevation color-coded grade chart (just like the web app!)
        if (terrain != null && terrain.points.size >= 2) {
            val minE = (terrain.minM ?: 0.0)
            val maxE = (terrain.maxM ?: 100.0).coerceAtLeast(minE + 20.0)
            val rangeE = (maxE - minE).coerceAtLeast(10.0)

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(78.dp),
            ) {
                val w = size.width
                val h = size.height
                val pad = 6.dp.toPx()
                val ch = (h - pad * 2).coerceAtLeast(1f)
                val tMaxKm = terrain.totalKm.coerceAtLeast(1.0)

                fun xOf(km: Double) = ((km / tMaxKm).coerceIn(0.0, 1.0) * w).toFloat()
                fun yOf(elev: Double) = pad + ((1.0 - (elev - minE) / rangeE) * ch).toFloat()

                // Filled elevation area
                val fillPath = Path()
                var started = false
                for (pt in terrain.points) {
                    val e = pt.elevationM ?: continue
                    val x = xOf(pt.km)
                    val y = yOf(e)
                    if (!started) {
                        fillPath.moveTo(x, h)
                        fillPath.lineTo(x, y)
                        started = true
                    } else {
                        fillPath.lineTo(x, y)
                    }
                }
                if (started) {
                    val lastPt = terrain.points.last { it.elevationM != null }
                    fillPath.lineTo(xOf(lastPt.km), h)
                    fillPath.close()
                    drawPath(
                        fillPath,
                        brush = Brush.verticalGradient(
                            colors = listOf(Color(0xFF64748B).copy(alpha = 0.28f), Color.Transparent),
                            startY = pad,
                            endY = h,
                        ),
                    )
                }

                // Grade-colored elevation stroke per segment
                for (i in 1 until terrain.points.size) {
                    val a = terrain.points[i - 1]
                    val b = terrain.points[i]
                    val ea = a.elevationM ?: continue
                    val eb = b.elevationM ?: continue
                    val segColor = parseHex(terrain.segments.getOrNull(i - 1)?.grade?.colorHex ?: "#7F8790")
                    drawLine(
                        color = segColor,
                        start = Offset(xOf(a.km), yOf(ea)),
                        end = Offset(xOf(b.km), yOf(eb)),
                        strokeWidth = 3.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("${minE.toInt()} m min", style = MaterialTheme.typography.labelSmall, color = labelColor)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    GradeDot("#C34839", "Ngjitje")
                    GradeDot("#298264", "Rrafsh")
                    GradeDot("#347DB0", "Zbritje")
                }
                Text("${maxE.toInt()} m maks", style = MaterialTheme.typography.labelSmall, color = labelColor)
            }
        }

        // SoC % curve
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(92.dp),
        ) {
            val w = size.width
            val h = size.height
            val padTop = 6.dp.toPx()
            val padBottom = 6.dp.toPx()
            val chartH = (h - padTop - padBottom).coerceAtLeast(1f)

            fun xOf(km: Double): Float = ((km / maxKm).coerceIn(0.0, 1.0) * w).toFloat()
            fun yOf(soc: Double): Float = padTop + ((100.0 - soc.coerceIn(0.0, 100.0)) / 100.0 * chartH).toFloat()

            for (pct in listOf(0.0, 50.0, 100.0)) {
                val y = yOf(pct)
                drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = 1.dp.toPx())
            }

            val reserveY = yOf(minReservePercent)
            drawLine(
                color = EvRed.copy(alpha = 0.6f),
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
                    linePath.lineTo(xOf(p.km), yOf(p.socPercent))
                    fillPath.lineTo(xOf(p.km), yOf(p.socPercent))
                }
                val last = curve.last()
                fillPath.lineTo(xOf(last.km), yOf(0.0))
                fillPath.close()

                drawPath(
                    fillPath,
                    brush = Brush.verticalGradient(
                        colors = listOf(lineColor.copy(alpha = 0.28f), lineColor.copy(alpha = 0.02f)),
                        startY = padTop,
                        endY = h,
                    ),
                )
                drawPath(linePath, color = lineColor, style = Stroke(width = 2.8.dp.toPx(), cap = StrokeCap.Round))
                drawCircle(EvGreen, radius = 4.5.dp.toPx(), center = Offset(xOf(first.km), yOf(first.socPercent)))
                for (p in curve) {
                    if (p.isChargingStop) {
                        drawCircle(EvGreen, radius = 4.dp.toPx(), center = Offset(xOf(p.km), yOf(p.socPercent)))
                    }
                }
                drawCircle(
                    socColor(last.socPercent, minReservePercent),
                    radius = 5.dp.toPx(),
                    center = Offset(xOf(last.km), yOf(last.socPercent)),
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("0 km · ${journey.startSoc.toInt()}%", style = MaterialTheme.typography.labelSmall, color = labelColor)
            Text(String.format(Locale.ROOT, "%.0f km", maxKm / 2.0), style = MaterialTheme.typography.labelSmall, color = labelColor)
            Text(
                String.format(Locale.ROOT, "%.0f km · %d%%", maxKm, journey.arrivalSoc.toInt()),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = socColor(journey.arrivalSoc, minReservePercent),
            )
        }
    }
}

@Composable
private fun GradeDot(hex: String, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(modifier = Modifier.size(7.dp).background(parseHex(hex), CircleShape))
        Spacer(Modifier.width(3.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** ABRP-style DC charging curve preview (kW vs SoC%). */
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
            Text("Kurba e karikimit DC", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Text("Maks: ${profile.maxDcKw.toInt()} kW", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
        }
        Canvas(modifier = Modifier.fillMaxWidth().height(110.dp)) {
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
                fill,
                brush = Brush.verticalGradient(
                    colors = listOf(lineColor.copy(alpha = 0.28f), lineColor.copy(alpha = 0.03f)),
                    startY = padTop,
                    endY = h,
                ),
            )
            drawPath(path, color = lineColor, style = Stroke(width = 2.5.dp.toPx()))
            val cx = xOf(profile.socPercent)
            drawLine(EvGreen, Offset(cx, padTop), Offset(cx, h - padBottom), strokeWidth = 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)))
            drawCircle(EvGreen, radius = 5.dp.toPx(), center = Offset(cx, yOf(EnergyModel.instantPowerKw(maxKw, true, profile.socPercent))))
        }
        Row(modifier = Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("0%", style = MaterialTheme.typography.labelSmall, color = labelColor)
            Text("50%", style = MaterialTheme.typography.labelSmall, color = labelColor)
            Text("80% (ngadalësohet)", style = MaterialTheme.typography.labelSmall, color = labelColor)
            Text("100%", style = MaterialTheme.typography.labelSmall, color = labelColor)
        }
    }
}

/** Exact port of dist/terrain-ui.mjs interactive elevation chart + live scrubber moving the map marker. */
@Composable
fun InteractiveTerrainChart(
    terrain: TerrainProfile,
    selectedIndex: Int,
    onSelectIndex: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val pts = terrain.points
    if (pts.size < 2) return
    val clampedIdx = selectedIndex.coerceIn(0, pts.lastIndex)
    val selected = pts[clampedIdx]
    val seg = terrain.segments.getOrNull(clampedIdx.coerceAtMost(terrain.segments.lastIndex))
    val minE = terrain.minM ?: 0.0
    val maxE = (terrain.maxM ?: 100.0).coerceAtLeast(minE + 20.0)
    val rangeE = (maxE - minE).coerceAtLeast(10.0)
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant

    Column(modifier = modifier.fillMaxWidth()) {
        Canvas(modifier = Modifier.fillMaxWidth().height(126.dp)) {
            val w = size.width
            val h = size.height
            val pad = 8.dp.toPx()
            val ch = (h - pad * 2).coerceAtLeast(1f)
            val totalKm = terrain.totalKm.coerceAtLeast(1.0)
            fun xOf(km: Double) = ((km / totalKm).coerceIn(0.0, 1.0) * w).toFloat()
            fun yOf(elev: Double) = pad + ((1.0 - (elev - minE) / rangeE) * ch).toFloat()

            for (f in listOf(0f, 0.5f, 1f)) {
                val y = pad + f * ch
                drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
            }
            for (i in 1 until pts.size) {
                val a = pts[i - 1]
                val b = pts[i]
                val ea = a.elevationM ?: continue
                val eb = b.elevationM ?: continue
                val c = parseHex(terrain.segments.getOrNull(i - 1)?.grade?.colorHex ?: "#7F8790")
                drawLine(c, Offset(xOf(a.km), yOf(ea)), Offset(xOf(b.km), yOf(eb)), strokeWidth = 3.5.dp.toPx(), cap = StrokeCap.Round)
            }
            // Live cursor line + dot
            val cx = xOf(selected.km)
            drawLine(EvAmber, Offset(cx, 0f), Offset(cx, h), strokeWidth = 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 4f)))
            selected.elevationM?.let { e ->
                drawCircle(EvAmber, radius = 6.dp.toPx(), center = Offset(cx, yOf(e)))
                drawCircle(Color.White, radius = 2.5.dp.toPx(), center = Offset(cx, yOf(e)))
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("0 km · ${minE.toInt()}m min", style = MaterialTheme.typography.labelSmall, color = labelColor)
            Text(String.format(Locale.ROOT, "%.0f km · %dm maks", terrain.totalKm, maxE.toInt()), style = MaterialTheme.typography.labelSmall, color = labelColor)
        }
        androidx.compose.material3.Slider(
            value = clampedIdx.toFloat(),
            onValueChange = { onSelectIndex(it.toInt()) },
            valueRange = 0f..pts.lastIndex.toFloat(),
        )
        Text(
            text = String.format(
                Locale.ROOT,
                "%.1f km · %s · %s · %s",
                selected.km,
                selected.elevationM?.let { "${it.toInt()} m" } ?: "pa lartësi",
                seg?.gradePercent?.let { String.format(Locale.ROOT, "%.1f%%", it) } ?: "—%",
                seg?.grade?.label ?: "",
            ),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

