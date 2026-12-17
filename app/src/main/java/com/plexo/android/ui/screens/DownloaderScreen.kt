package com.plexo.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.plexo.android.data.model.BalancingMode
import com.plexo.android.data.model.ChunkStatus
import com.plexo.android.data.model.DownloadStatus
import com.plexo.android.data.model.NetworkInterfaceType
import com.plexo.android.data.model.formatBytes
import com.plexo.android.data.model.formatSpeed
import com.plexo.android.ui.components.SpeedEquationBar
import com.plexo.android.ui.state.PlexoViewModel
import com.plexo.android.ui.theme.CellularViolet
import com.plexo.android.ui.theme.CombinedEmerald
import com.plexo.android.ui.theme.ErrorRose
import com.plexo.android.ui.theme.HedgeAmber
import com.plexo.android.ui.theme.WifiCyan

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DownloaderScreen(viewModel: PlexoViewModel) {
    val task by viewModel.downloadState.collectAsStateWithLifecycle()
    val netState by viewModel.networkState.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    var urlInput by rememberSaveable { mutableStateOf("") }

    val targetLabel = when (settings.balancingMode) {
        BalancingMode.AUTO_SPEED -> "Auto Max-Speed (Work-Stealing)"
        BalancingMode.WEIGHTED -> "Target: ${settings.wifiWeightPercent}% Wi-Fi / ${settings.cellularWeightPercent}% Data"
        BalancingMode.ROUND_ROBIN -> "Target: 50% Wi-Fi / 50% Data (Round-Robin)"
        BalancingMode.WIFI_ONLY -> "Target: 100% Wi-Fi"
        BalancingMode.CELLULAR_ONLY -> "Target: 100% Data"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Column {
            Text(
                text = "Parallel Downloader",
                style = MaterialTheme.typography.headlineMedium
            )
            Text(
                text = "$targetLabel • ${settings.parallelStreams} streams",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        // Compact live speed equation strip
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(modifier = Modifier.padding(12.dp)) {
                SpeedEquationBar(netState = netState, compact = true)
            }
        }

        // URL Input
        OutlinedTextField(
            value = urlInput,
            onValueChange = { urlInput = it },
            label = { Text("HTTP / HTTPS File URL") },
            placeholder = { Text("https://example.com/large-file.iso") },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        )

        // Controls
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            when (task.status) {
                DownloadStatus.DOWNLOADING, DownloadStatus.PROBING -> {
                    Button(
                        onClick = { viewModel.pauseDownload() },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Outlined.Pause, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Pause")
                    }
                    OutlinedButton(onClick = { viewModel.cancelDownload() }) {
                        Icon(Icons.Outlined.Close, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Cancel")
                    }
                }
                DownloadStatus.PAUSED -> {
                    Button(
                        onClick = { viewModel.startOrResumeDownload(task.url.ifBlank { urlInput }) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Outlined.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Resume")
                    }
                    OutlinedButton(onClick = { viewModel.cancelDownload() }) {
                        Text("Cancel")
                    }
                }
                else -> {
                    Button(
                        onClick = { viewModel.startOrResumeDownload(urlInput) },
                        enabled = urlInput.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Outlined.Download, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Download with Wi-Fi + Cellular")
                    }
                }
            }
        }

        // Progress & Breakdown Card
        if (task.status != DownloadStatus.IDLE) {
            val doneWifi = task.chunks.count { it.completedByInterface == NetworkInterfaceType.WIFI }
            val doneCell = task.chunks.count { it.completedByInterface == NetworkInterfaceType.CELLULAR }
            val actualWifiPct = (task.wifiShareFraction * 100).toInt()
            val actualCellPct = if (task.downloadedBytes > 0L) 100 - actualWifiPct else 0

            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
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
                                text = task.fileName.ifBlank { "Probing server..." },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = buildString {
                                    append(task.status.name)
                                    if (task.supportsRange) append(" • Work-Stealing Queue") else if (task.status != DownloadStatus.PROBING) append(" • Single Stream")
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = formatSpeed(task.combinedSpeedBytesPerSec),
                            style = MaterialTheme.typography.titleMedium,
                            color = CombinedEmerald
                        )
                    }

                    LinearProgressIndicator(
                        progress = { task.progressFraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(CircleShape),
                        color = CombinedEmerald,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        val sizeText = if (task.totalBytes > 0L) {
                            "${formatBytes(task.downloadedBytes)} / ${formatBytes(task.totalBytes)}"
                        } else {
                            formatBytes(task.downloadedBytes)
                        }
                        Text(
                            text = sizeText,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = task.etaSeconds?.let { "ETA ${it}s" } ?: "${(task.progressFraction * 100).toInt()}%",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    // Active worker activity per interface
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Wi-Fi: ${task.wifiActiveWorkers} workers · $doneWifi chunks",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = WifiCyan
                        )
                        Text(
                            text = "Data: ${task.cellularActiveWorkers} workers · $doneCell chunks",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = CellularViolet
                        )
                    }

                    // Target vs Actual ratio readout
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = targetLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "Actual: $actualWifiPct% / $actualCellPct%",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = CombinedEmerald
                        )
                    }

                    // Per-network share breakdown bar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        if (task.wifiShareFraction > 0f) {
                            Box(
                                modifier = Modifier
                                    .weight(task.wifiShareFraction.coerceAtLeast(0.01f))
                                    .height(10.dp)
                                    .background(WifiCyan)
                            )
                        }
                        if (task.cellularShareFraction > 0f) {
                            Box(
                                modifier = Modifier
                                    .weight(task.cellularShareFraction.coerceAtLeast(0.01f))
                                    .height(10.dp)
                                    .background(CellularViolet)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        LegendDot(
                            color = WifiCyan,
                            label = "Wi-Fi ${formatBytes(task.wifiBytes)} ($actualWifiPct%)"
                        )
                        LegendDot(
                            color = CellularViolet,
                            label = "Data ${formatBytes(task.cellularBytes)} ($actualCellPct%)"
                        )
                    }

                    if (!task.errorMessage.isNullOrBlank()) {
                        Text(
                            text = task.errorMessage!!,
                            style = MaterialTheme.typography.bodyMedium,
                            color = ErrorRose
                        )
                    }

                    // Per-chunk visual map
                    if (task.chunks.isNotEmpty()) {
                        Text(
                            text = "Chunk Map (${doneWifi + doneCell}/${task.chunks.size})",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            task.chunks.forEach { chunk ->
                                val chunkColor = when (chunk.status) {
                                    ChunkStatus.PENDING -> MaterialTheme.colorScheme.surfaceVariant
                                    ChunkStatus.FAILED -> ErrorRose
                                    ChunkStatus.HEDGED_WINNER -> HedgeAmber
                                    ChunkStatus.COMPLETED -> when (chunk.completedByInterface) {
                                        NetworkInterfaceType.WIFI -> WifiCyan
                                        NetworkInterfaceType.CELLULAR -> CellularViolet
                                        null -> CombinedEmerald
                                    }
                                    ChunkStatus.DOWNLOADING -> when (chunk.assignedInterface) {
                                        NetworkInterfaceType.WIFI -> WifiCyan.copy(alpha = 0.55f)
                                        NetworkInterfaceType.CELLULAR -> CellularViolet.copy(alpha = 0.55f)
                                        null -> CombinedEmerald.copy(alpha = 0.55f)
                                    }
                                }
                                Box(
                                    modifier = Modifier
                                        .size(14.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(chunkColor)
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            LegendDot(WifiCyan, "Wi-Fi")
                            LegendDot(CellularViolet, "Cellular")
                            LegendDot(HedgeAmber, "Raced")
                        }
                    }

                    if (task.status == DownloadStatus.COMPLETED && !task.outputPath.isNullOrBlank()) {
                        Text(
                            text = "Saved to: ${task.outputPath}",
                            style = MaterialTheme.typography.labelSmall,
                            color = CombinedEmerald
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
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
