package com.plexo.android.ui.screens

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.plexo.android.core.downloader.DownloadDestinationHelper
import com.plexo.android.data.model.BalancingMode
import com.plexo.android.data.model.ChunkStatus
import com.plexo.android.data.model.DownloadQueueItem
import com.plexo.android.data.model.DownloadStatus
import com.plexo.android.data.model.NetworkInterfaceType
import com.plexo.android.data.model.QueueItemStatus
import com.plexo.android.data.model.formatBytes
import com.plexo.android.data.model.formatEta
import com.plexo.android.data.model.formatSpeed
import com.plexo.android.ui.components.SpeedEquationBar
import com.plexo.android.ui.state.PlexoViewModel
import com.plexo.android.ui.theme.CellularViolet
import com.plexo.android.ui.theme.CombinedEmerald
import com.plexo.android.ui.theme.ErrorRose
import com.plexo.android.ui.theme.HedgeAmber
import com.plexo.android.ui.theme.WifiCyan
import java.io.File

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DownloaderScreen(viewModel: PlexoViewModel) {
    val task by viewModel.downloadState.collectAsStateWithLifecycle()
    val queue by viewModel.queue.collectAsStateWithLifecycle()
    val netState by viewModel.networkState.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var urlInput by rememberSaveable { mutableStateOf("") }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
            val label = DownloadDestinationHelper.deriveFolderLabelFromUri(uri.toString())
            viewModel.updateDownloadFolder(uri.toString(), label)
            Toast.makeText(context, "Save folder: $label", Toast.LENGTH_SHORT).show()
        }
    }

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
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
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
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .clickable { viewModel.toggleSpeedUnit() }
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            ) {
                Text(
                    text = settings.speedUnit.label,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = WifiCyan
                )
            }
        }

        // Compact live Max-Speed / Manual % toggle
        val isAutoMaxSpeed = settings.balancingMode == BalancingMode.AUTO_SPEED
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f))
                .clickable { viewModel.setAutoMaxSpeedEnabled(!isAutoMaxSpeed) }
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                Text(
                    text = if (isAutoMaxSpeed) "Max-Speed (Work-Stealing)" else "Manual % Ratio",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = if (isAutoMaxSpeed) CombinedEmerald else WifiCyan
                )
                Text(
                    text = if (isAutoMaxSpeed) {
                        "ON • Each network downloads at 100% speed"
                    } else {
                        "OFF • Splitting ${settings.wifiWeightPercent}% Wi-Fi / ${settings.cellularWeightPercent}% Data"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Switch(
                checked = isAutoMaxSpeed,
                onCheckedChange = { enabled ->
                    viewModel.setAutoMaxSpeedEnabled(enabled)
                }
            )
        }

        // Compact clickable save folder chip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f))
                .clickable { folderPickerLauncher.launch(null) }
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Outlined.FolderOpen,
                    contentDescription = null,
                    tint = WifiCyan,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "Save to: ${settings.downloadFolderLabel}",
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = "Change",
                style = MaterialTheme.typography.labelSmall,
                color = WifiCyan,
                fontWeight = FontWeight.Bold
            )
        }

        // Compact live speed equation strip
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(modifier = Modifier.padding(12.dp)) {
                SpeedEquationBar(
                    netState = netState,
                    speedUnit = settings.speedUnit,
                    compact = true
                )
            }
        }

        // Batch URL input + Clipboard paste
        OutlinedTextField(
            value = urlInput,
            onValueChange = { urlInput = it },
            label = { Text("Paste URL(s) — one per line for batch queue") },
            placeholder = { Text("https://example.com/file1.iso\nhttps://example.com/file2.zip") },
            minLines = 2,
            maxLines = 4,
            shape = RoundedCornerShape(14.dp),
            trailingIcon = {
                IconButton(
                    onClick = {
                        val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        val pasted = cb.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                        if (pasted.isNotBlank()) {
                            urlInput = if (urlInput.isBlank()) pasted else "$urlInput\n$pasted"
                        }
                    }
                ) {
                    Icon(Icons.Outlined.ContentPaste, contentDescription = "Paste from clipboard")
                }
            },
            modifier = Modifier.fillMaxWidth()
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Button(
                onClick = {
                    val added = viewModel.addUrlsToQueue(urlInput)
                    if (added > 0) {
                        urlInput = ""
                        Toast.makeText(context, "Added $added item(s) to queue", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(context, "Enter valid http/https URL(s)", Toast.LENGTH_SHORT).show()
                    }
                },
                enabled = urlInput.isNotBlank(),
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Outlined.Add, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Add to Queue")
            }

            when (task.status) {
                DownloadStatus.DOWNLOADING, DownloadStatus.PROBING -> {
                    OutlinedButton(onClick = { viewModel.pauseDownload() }) {
                        Icon(Icons.Outlined.Pause, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Pause")
                    }
                }
                DownloadStatus.PAUSED -> {
                    OutlinedButton(onClick = { viewModel.startOrResumeDownload(task.url) }) {
                        Icon(Icons.Outlined.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Resume")
                    }
                }
                else -> {}
            }
        }

        // Active Download Progress & Chunk Map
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
                    verticalArrangement = Arrangement.spacedBy(10.dp)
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
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "ETA: ${formatEta(task.etaSeconds)}  •  Avg: ${formatSpeed(task.averageSpeedBytesPerSec, settings.speedUnit)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = formatSpeed(task.combinedSpeedBytesPerSec, settings.speedUnit),
                                style = MaterialTheme.typography.titleMedium,
                                color = CombinedEmerald
                            )
                            if (task.status == DownloadStatus.DOWNLOADING) {
                                IconButton(onClick = { viewModel.cancelDownload() }) {
                                    Icon(Icons.Outlined.Close, contentDescription = "Cancel", tint = ErrorRose)
                                }
                            }
                        }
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
                            text = "${(task.progressFraction * 100).toInt()}%",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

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

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Wi-Fi ${formatBytes(task.wifiBytes)} ($actualWifiPct%)",
                            style = MaterialTheme.typography.labelSmall,
                            color = WifiCyan
                        )
                        Text(
                            text = "Data ${formatBytes(task.cellularBytes)} ($actualCellPct%)",
                            style = MaterialTheme.typography.labelSmall,
                            color = CellularViolet
                        )
                    }

                    if (!task.errorMessage.isNullOrBlank()) {
                        Text(
                            text = task.errorMessage!!,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (task.status == DownloadStatus.COMPLETED) HedgeAmber else ErrorRose
                        )
                    }

                    if (task.chunks.isNotEmpty()) {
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
                                        .size(12.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(chunkColor)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Persistent Download Queue List
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Download Queue (${queue.size})",
                style = MaterialTheme.typography.titleMedium
            )
            if (queue.any { it.status == QueueItemStatus.COMPLETED }) {
                TextButton(onClick = { viewModel.clearCompletedQueueItems() }) {
                    Icon(Icons.Outlined.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Clear Completed")
                }
            }
        }

        if (queue.isEmpty()) {
            OutlinedCard(
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Queue is empty. Paste one or more URLs above and tap Add to Queue.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp)
                )
            }
        } else {
            queue.forEachIndexed { index, item ->
                QueueItemCard(
                    item = item,
                    canMoveUp = index > 0,
                    canMoveDown = index < queue.lastIndex,
                    onStartOrResume = { viewModel.startQueueItem(item.id) },
                    onPause = { viewModel.pauseDownload() },
                    onRetry = { viewModel.retryQueueItem(item.id) },
                    onMoveUp = { viewModel.moveQueueItemUp(item.id) },
                    onMoveDown = { viewModel.moveQueueItemDown(item.id) },
                    onRemove = { viewModel.removeQueueItem(item.id) },
                    onOpen = { openDownloadedFile(context, item.outputPath, item.fileName) },
                    onShare = { shareDownloadedFile(context, item.outputPath, item.fileName) }
                )
            }
        }
    }
}

@Composable
private fun QueueItemCard(
    item: DownloadQueueItem,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onStartOrResume: () -> Unit,
    onPause: () -> Unit,
    onRetry: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRemove: () -> Unit,
    onOpen: () -> Unit,
    onShare: () -> Unit
) {
    val badgeColor = when (item.status) {
        QueueItemStatus.QUEUED -> MaterialTheme.colorScheme.onSurfaceVariant
        QueueItemStatus.DOWNLOADING -> WifiCyan
        QueueItemStatus.PAUSED -> HedgeAmber
        QueueItemStatus.COMPLETED -> CombinedEmerald
        QueueItemStatus.FAILED -> ErrorRose
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = item.fileName.ifBlank { item.url },
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = buildString {
                    append(item.status.name)
                    if (item.totalBytes > 0L) append(" • ${formatBytes(item.downloadedBytes)} / ${formatBytes(item.totalBytes)}")
                    append(" • ${(item.progressFraction * 100).toInt()}%")
                },
                style = MaterialTheme.typography.labelSmall,
                color = badgeColor
            )

            if (item.status == QueueItemStatus.DOWNLOADING || item.progressFraction > 0f) {
                LinearProgressIndicator(
                    progress = { item.progressFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(CircleShape),
                    color = badgeColor,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
            }

            if (!item.errorMessage.isNullOrBlank() && item.status == QueueItemStatus.FAILED) {
                Text(
                    text = item.errorMessage,
                    style = MaterialTheme.typography.labelSmall,
                    color = ErrorRose,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    when (item.status) {
                        QueueItemStatus.DOWNLOADING -> {
                            IconButton(onClick = onPause) {
                                Icon(Icons.Outlined.Pause, contentDescription = "Pause")
                            }
                        }
                        QueueItemStatus.QUEUED, QueueItemStatus.PAUSED -> {
                            IconButton(onClick = onStartOrResume) {
                                Icon(Icons.Outlined.PlayArrow, contentDescription = "Start/Resume")
                            }
                        }
                        QueueItemStatus.FAILED -> {
                            IconButton(onClick = onRetry) {
                                Icon(Icons.Outlined.Refresh, contentDescription = "Retry", tint = HedgeAmber)
                            }
                        }
                        QueueItemStatus.COMPLETED -> {
                            IconButton(onClick = onOpen) {
                                Icon(Icons.Outlined.OpenInNew, contentDescription = "Open", tint = CombinedEmerald)
                            }
                            IconButton(onClick = onShare) {
                                Icon(Icons.Outlined.Share, contentDescription = "Share", tint = WifiCyan)
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    IconButton(onClick = onMoveUp, enabled = canMoveUp) {
                        Icon(Icons.Outlined.ArrowUpward, contentDescription = "Move up")
                    }
                    IconButton(onClick = onMoveDown, enabled = canMoveDown) {
                        Icon(Icons.Outlined.ArrowDownward, contentDescription = "Move down")
                    }
                    IconButton(onClick = onRemove) {
                        Icon(Icons.Outlined.Delete, contentDescription = "Remove", tint = ErrorRose)
                    }
                }
            }
        }
    }
}

private fun resolveShareableUri(context: Context, location: String): Uri? {
    if (location.startsWith("content://")) {
        return Uri.parse(location)
    }
    val file = File(location)
    if (!file.exists()) return null
    return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
}

private fun openDownloadedFile(context: Context, location: String?, fileName: String) {
    if (location.isNullOrBlank()) return
    runCatching {
        val uri = resolveShareableUri(context, location) ?: error("File not found")
        val mime = DownloadDestinationHelper.guessMimeType(fileName.ifBlank { location })
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Open with"))
    }.onFailure {
        Toast.makeText(context, "Could not open file", Toast.LENGTH_SHORT).show()
    }
}

private fun shareDownloadedFile(context: Context, location: String?, fileName: String) {
    if (location.isNullOrBlank()) return
    runCatching {
        val uri = resolveShareableUri(context, location) ?: error("File not found")
        val mime = DownloadDestinationHelper.guessMimeType(fileName.ifBlank { location })
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Share file"))
    }.onFailure {
        Toast.makeText(context, "Could not share file", Toast.LENGTH_SHORT).show()
    }
}
