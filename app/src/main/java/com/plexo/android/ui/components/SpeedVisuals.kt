package com.plexo.android.ui.components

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.plexo.android.data.model.DualNetworkState
import com.plexo.android.data.model.formatSpeed
import com.plexo.android.ui.theme.CellularViolet
import com.plexo.android.ui.theme.CombinedEmerald
import com.plexo.android.ui.theme.WifiCyan
import kotlin.math.max

/**
 * Bold visual equation + proportional stacked bar showing:
 *   [ Wi-Fi Speed ] + [ Cellular Speed ] = [ Combined Total Speed ]
 *
 * 100% driven by live DualNetworkState byte counters (zero dummy data).
 */
@Composable
fun SpeedEquationBar(
    netState: DualNetworkState,
    compact: Boolean = false,
    modifier: Modifier = Modifier
) {
    val wifiSpeed = if (netState.wifi.isUsable) netState.wifi.currentBytesPerSec else 0L
    val cellSpeed = if (netState.cellular.isUsable) netState.cellular.currentBytesPerSec else 0L
    val combined = wifiSpeed + cellSpeed
    val wifiShare = if (combined > 0L) (wifiSpeed.toFloat() / combined.toFloat()).coerceIn(0f, 1f) else 0f
    val cellShare = if (combined > 0L) (cellSpeed.toFloat() / combined.toFloat()).coerceIn(0f, 1f) else 0f

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 10.dp)
    ) {
        // Equation row: Wi-Fi + Cellular = Combined
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            SpeedEquationChip(
                label = "Wi-Fi",
                speedText = formatSpeed(wifiSpeed),
                percent = if (combined > 0L) (wifiShare * 100).toInt() else 0,
                accent = WifiCyan,
                compact = compact,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "+",
                style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.Bold
            )
            SpeedEquationChip(
                label = "Cellular",
                speedText = formatSpeed(cellSpeed),
                percent = if (combined > 0L) (cellShare * 100).toInt() else 0,
                accent = CellularViolet,
                compact = compact,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "=",
                style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.Bold
            )
            SpeedEquationChip(
                label = "Total",
                speedText = formatSpeed(combined),
                percent = if (combined > 0L) 100 else 0,
                accent = CombinedEmerald,
                compact = compact,
                modifier = Modifier.weight(1f)
            )
        }

        // Stacked proportional speed contribution bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (compact) 8.dp else 12.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant)
        ) {
            if (combined > 0L) {
                if (wifiShare > 0f) {
                    Box(
                        modifier = Modifier
                            .weight(wifiShare.coerceAtLeast(0.01f))
                            .height(if (compact) 8.dp else 12.dp)
                            .background(WifiCyan)
                    )
                }
                if (cellShare > 0f) {
                    Box(
                        modifier = Modifier
                            .weight(cellShare.coerceAtLeast(0.01f))
                            .height(if (compact) 8.dp else 12.dp)
                            .background(CellularViolet)
                    )
                }
            }
        }
    }
}

@Composable
private fun SpeedEquationChip(
    label: String,
    speedText: String,
    percent: Int,
    accent: Color,
    compact: Boolean,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(if (compact) 10.dp else 12.dp))
            .background(accent.copy(alpha = 0.12f))
            .padding(horizontal = if (compact) 8.dp else 10.dp, vertical = if (compact) 6.dp else 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = label.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = accent,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
        Text(
            text = speedText,
            style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
        if (!compact) {
            Text(
                text = "$percent%",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * Dual-line + stacked area Compose Canvas chart displaying live Wi-Fi (Cyan),
 * Cellular (Violet), and Combined (Emerald) speeds over time.
 */
@Composable
fun DualSpeedHistoryChart(
    wifiSamples: List<Long>,
    cellSamples: List<Long>,
    combinedSamples: List<Long>,
    modifier: Modifier = Modifier
) {
    val maxSample = max(
        1L,
        listOfNotNull(
            wifiSamples.maxOrNull(),
            cellSamples.maxOrNull(),
            combinedSamples.maxOrNull()
        ).maxOrNull() ?: 1L
    )

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ChartLegendDot(WifiCyan, "Wi-Fi")
                ChartLegendDot(CellularViolet, "Cellular")
                ChartLegendDot(CombinedEmerald, "Combined")
            }
            Text(
                text = "Peak ${formatSpeed(maxSample)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(92.dp)
        ) {
            val w = size.width
            val h = size.height
            val baseline = h - 4f

            // Subtle horizontal grid lines
            for (frac in listOf(0.25f, 0.5f, 0.75f)) {
                val y = baseline - (frac * (h - 10f))
                drawLine(
                    color = Color.Gray.copy(alpha = 0.16f),
                    start = Offset(0f, y),
                    end = Offset(w, y),
                    strokeWidth = 1f
                )
            }

            if (combinedSamples.size < 2) {
                drawLine(
                    color = CombinedEmerald.copy(alpha = 0.35f),
                    start = Offset(0f, baseline),
                    end = Offset(w, baseline),
                    strokeWidth = 2.5f
                )
                return@Canvas
            }

            val maxVal = maxSample.toFloat()

            fun buildPaths(samples: List<Long>): Pair<Path, Path> {
                val line = Path()
                val fill = Path()
                val count = samples.size
                val stepX = if (count > 1) w / (count - 1).toFloat() else w
                samples.forEachIndexed { idx, value ->
                    val x = idx * stepX
                    val norm = (value.toFloat() / maxVal).coerceIn(0f, 1f)
                    val y = baseline - (norm * (h - 10f))
                    if (idx == 0) {
                        line.moveTo(x, y)
                        fill.moveTo(x, baseline)
                        fill.lineTo(x, y)
                    } else {
                        line.lineTo(x, y)
                        fill.lineTo(x, y)
                    }
                }
                fill.lineTo(w, baseline)
                fill.close()
                return line to fill
            }

            // Stacked soft fill for Combined behind individual curves
            val (combLine, combFill) = buildPaths(combinedSamples)
            drawPath(
                path = combFill,
                brush = Brush.verticalGradient(
                    colors = listOf(CombinedEmerald.copy(alpha = 0.18f), Color.Transparent)
                )
            )

            if (wifiSamples.size >= 2) {
                val (wifiLine, wifiFill) = buildPaths(wifiSamples)
                drawPath(
                    path = wifiFill,
                    brush = Brush.verticalGradient(
                        colors = listOf(WifiCyan.copy(alpha = 0.14f), Color.Transparent)
                    )
                )
                drawPath(
                    path = wifiLine,
                    color = WifiCyan,
                    style = Stroke(width = 2.5f, cap = StrokeCap.Round)
                )
            }

            if (cellSamples.size >= 2) {
                val (cellLine, cellFill) = buildPaths(cellSamples)
                drawPath(
                    path = cellFill,
                    brush = Brush.verticalGradient(
                        colors = listOf(CellularViolet.copy(alpha = 0.14f), Color.Transparent)
                    )
                )
                drawPath(
                    path = cellLine,
                    color = CellularViolet,
                    style = Stroke(width = 2.5f, cap = StrokeCap.Round)
                )
            }

            // Combined line on top for crisp visual total
            drawPath(
                path = combLine,
                color = CombinedEmerald,
                style = Stroke(width = 3.2f, cap = StrokeCap.Round)
            )
        }
    }
}

@Composable
private fun ChartLegendDot(color: Color, label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
