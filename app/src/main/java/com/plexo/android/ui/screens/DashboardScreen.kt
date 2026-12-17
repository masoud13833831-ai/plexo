package com.plexo.android.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SignalCellularAlt
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.plexo.android.data.model.BalancingMode
import com.plexo.android.data.model.NetworkInterfaceSnapshot
import com.plexo.android.data.model.NetworkInterfaceType
import com.plexo.android.data.model.formatBytes
import com.plexo.android.data.model.formatSpeed
import com.plexo.android.ui.state.PlexoViewModel
import com.plexo.android.ui.theme.CellularViolet
import com.plexo.android.ui.theme.CombinedEmerald
import com.plexo.android.ui.theme.ErrorRose
import com.plexo.android.ui.theme.WifiCyan
import kotlin.math.max

@Composable
fun DashboardScreen(viewModel: PlexoViewModel) {
    val netState by viewModel.networkState.collectAsStateWithLifecycle()
    val proxyStatus by viewModel.proxyStatus.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(
                    text = "Plexo Android",
                    style = MaterialTheme.typography.headlineMedium
                )
                Text(
                    text = "${netState.activeInterfaceCount}/2 interfaces active • Non-root",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = { viewModel.resetTrafficCounters() }) {
                Icon(
                    imageVector = Icons.Outlined.Refresh,
                    contentDescription = "Reset counters"
                )
            }
        }

        // Combined Speed KPI Card + Sparkline
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "COMBINED THROUGHPUT",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    StatusPill(
                        label = if (proxyStatus.isRunning) "PROXY LIVE" else "IDLE",
                        color = if (proxyStatus.isRunning) CombinedEmerald else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Spacer(Modifier.height(6.dp))
                Text(
                    text = formatSpeed(netState.combinedBytesPerSec),
                    style = MaterialTheme.typography.displaySmall,
                    color = CombinedEmerald
                )

                val totalBytes = netState.wifi.totalBytesTransferred + netState.cellular.totalBytesTransferred
                Text(
                    text = "Session total: ${formatBytes(totalBytes)}  •  Mode: ${settings.balancingMode.shortLabel}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(Modifier.height(14.dp))
                ThroughputSparkline(
                    samples = netState.speedHistoryBytesPerSec,
                    accent = CombinedEmerald,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(58.dp)
                )
            }
        }

        // Side-by-side Wi-Fi and Cellular interface cards
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            InterfaceCard(
                snapshot = netState.wifi,
                icon = Icons.Outlined.Wifi,
                accent = WifiCyan,
                onToggle = { enabled ->
                    viewModel.setInterfaceEnabled(NetworkInterfaceType.WIFI, enabled)
                },
                modifier = Modifier.weight(1f)
            )
            InterfaceCard(
                snapshot = netState.cellular,
                icon = Icons.Outlined.SignalCellularAlt,
                accent = CellularViolet,
                onToggle = { enabled ->
                    viewModel.setInterfaceEnabled(NetworkInterfaceType.CELLULAR, enabled)
                },
                modifier = Modifier.weight(1f)
            )
        }

        // Balancing mode selector
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Balancing Strategy",
                style = MaterialTheme.typography.titleMedium
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                BalancingMode.entries.forEach { mode ->
                    FilterChip(
                        selected = settings.balancingMode == mode,
                        onClick = { viewModel.updateBalancingMode(mode) },
                        label = { Text(mode.shortLabel) }
                    )
                }
            }
        }

        // Local Bonding Proxy Card
        OutlinedCard(
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Local Bonding Proxy",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = "HTTP CONNECT & SOCKS5 • Dispatches concurrent connections across Wi-Fi & Cellular",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                val proxyAddress = "127.0.0.1:${settings.proxyPort}"
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = proxyAddress,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Connections handled: ${proxyStatus.totalConnectionsHandled}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(
                        onClick = {
                            val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cb.setPrimaryClip(ClipData.newPlainText("Plexo Proxy", proxyAddress))
                            Toast.makeText(context, "Copied $proxyAddress", Toast.LENGTH_SHORT).show()
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ContentCopy,
                            contentDescription = "Copy proxy address"
                        )
                    }
                }

                if (!proxyStatus.lastError.isNullOrBlank()) {
                    Text(
                        text = proxyStatus.lastError!!,
                        style = MaterialTheme.typography.labelMedium,
                        color = ErrorRose
                    )
                }

                Button(
                    onClick = { viewModel.toggleProxyService() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = if (proxyStatus.isRunning) {
                        ButtonDefaults.buttonColors(containerColor = ErrorRose)
                    } else {
                        ButtonDefaults.buttonColors(containerColor = WifiCyan)
                    }
                ) {
                    Icon(
                        imageVector = if (proxyStatus.isRunning) Icons.Outlined.Stop else Icons.Outlined.PlayArrow,
                        contentDescription = null
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (proxyStatus.isRunning) "Stop Bonding Proxy" else "Start Bonding Proxy",
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
private fun InterfaceCard(
    snapshot: NetworkInterfaceSnapshot,
    icon: ImageVector,
    accent: Color,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(18.dp),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (snapshot.isUsable) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = snapshot.type.label,
                        style = MaterialTheme.typography.titleMedium
                    )
                }
                Switch(
                    checked = snapshot.isEnabledByUser,
                    onCheckedChange = onToggle
                )
            }

            Text(
                text = formatSpeed(snapshot.currentBytesPerSec),
                style = MaterialTheme.typography.headlineMedium,
                color = if (snapshot.isUsable) accent else MaterialTheme.colorScheme.onSurfaceVariant
            )

            Text(
                text = when {
                    !snapshot.isAvailable -> "Disconnected"
                    !snapshot.isEnabledByUser -> "Paused by user"
                    snapshot.ipAddress != null -> snapshot.ipAddress
                    else -> "Connected"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = formatBytes(snapshot.totalBytesTransferred),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = if (snapshot.latencyMs > 0) "${snapshot.latencyMs}ms" else "${snapshot.activeConnections} conn",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun StatusPill(label: String, color: Color) {
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(color.copy(alpha = 0.16f))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(color)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun ThroughputSparkline(
    samples: List<Long>,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (samples.size < 2) {
            drawLine(
                color = accent.copy(alpha = 0.35f),
                start = Offset(0f, h - 4f),
                end = Offset(w, h - 4f),
                strokeWidth = 3f
            )
            return@Canvas
        }

        val maxVal = max(1L, samples.maxOrNull() ?: 1L).toFloat()
        val stepX = w / (samples.size - 1).toFloat()

        val linePath = Path()
        val fillPath = Path()

        samples.forEachIndexed { i, value ->
            val x = i * stepX
            val normalized = (value.toFloat() / maxVal).coerceIn(0f, 1f)
            val y = h - (normalized * (h - 8f)) - 4f
            if (i == 0) {
                linePath.moveTo(x, y)
                fillPath.moveTo(x, h)
                fillPath.lineTo(x, y)
            } else {
                linePath.lineTo(x, y)
                fillPath.lineTo(x, y)
            }
        }
        fillPath.lineTo(w, h)
        fillPath.close()

        drawPath(
            path = fillPath,
            brush = Brush.verticalGradient(
                colors = listOf(accent.copy(alpha = 0.30f), Color.Transparent)
            )
        )
        drawPath(
            path = linePath,
            color = accent,
            style = Stroke(width = 3.5f, cap = StrokeCap.Round)
        )
    }
}
