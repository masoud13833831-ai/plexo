package com.plexo.android.ui.screens

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.plexo.android.core.downloader.DownloadDestinationHelper
import com.plexo.android.core.vpn.OptionalBondingVpnNote
import com.plexo.android.data.model.BalancingMode
import com.plexo.android.data.model.SpeedUnit
import com.plexo.android.data.model.ThemeMode
import com.plexo.android.data.model.formatBytes
import com.plexo.android.ui.state.PlexoViewModel
import com.plexo.android.ui.theme.CellularViolet
import com.plexo.android.ui.theme.HedgeAmber
import com.plexo.android.ui.theme.WifiCyan
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(viewModel: PlexoViewModel) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val netState by viewModel.networkState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var portDraft by remember(settings.proxyPort) { mutableStateOf(settings.proxyPort.toString()) }
    var sliderWifiWeight by remember { mutableFloatStateOf(settings.wifiWeightPercent.toFloat()) }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
            val label = DownloadDestinationHelper.deriveFolderLabelFromUri(uri.toString())
            viewModel.updateDownloadFolder(uri.toString(), label)
            Toast.makeText(context, "Save folder set to $label", Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(settings.wifiWeightPercent) {
        sliderWifiWeight = settings.wifiWeightPercent.toFloat()
    }

    val previewWifi = sliderWifiWeight.roundToInt().coerceIn(0, 100)
    val previewCell = 100 - previewWifi

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "Settings",
            style = MaterialTheme.typography.headlineMedium
        )

        // Custom Download Folder Picker (SAF OpenDocumentTree)
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Download Save Folder",
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    text = settings.downloadFolderLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    color = WifiCyan,
                    fontWeight = FontWeight.SemiBold
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = { folderPickerLauncher.launch(null) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Choose Folder")
                    }
                    OutlinedButton(
                        onClick = {
                            viewModel.resetDownloadFolder()
                            Toast.makeText(context, "Reset to Downloads/Plexo", Toast.LENGTH_SHORT).show()
                        },
                        enabled = settings.downloadFolderUri.isNotBlank()
                    ) {
                        Text("Reset")
                    }
                }
                Text(
                    text = "Active downloads stage in app cache for fast parallel Wi-Fi + Cellular writes, then save cleanly here upon completion.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Speed Unit Toggle (MB/s vs Mbps)
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Speed Display Unit",
                    style = MaterialTheme.typography.titleMedium
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SpeedUnit.entries.forEach { unit ->
                        FilterChip(
                            selected = settings.speedUnit == unit,
                            onClick = { viewModel.updateSpeedUnit(unit) },
                            label = { Text(unit.label) }
                        )
                    }
                }
            }
        }

        // Cellular Data Cap
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Cellular Data Cap (Session)",
                    style = MaterialTheme.typography.titleMedium
                )
                val capPresets = listOf(
                    0L to "Off",
                    500L to "500 MB",
                    1024L to "1 GB",
                    2048L to "2 GB",
                    5120L to "5 GB"
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    capPresets.forEach { (capMb, label) ->
                        FilterChip(
                            selected = settings.cellularDataCapMb == capMb,
                            onClick = { viewModel.updateCellularDataCapMb(capMb) },
                            label = { Text(label) }
                        )
                    }
                }
                if (settings.cellularDataCapMb > 0L) {
                    val used = netState.cellular.totalBytesTransferred
                    val capBytes = settings.cellularDataCapBytes.coerceAtLeast(1L)
                    val frac = (used.toFloat() / capBytes.toFloat()).coerceIn(0f, 1f)
                    LinearProgressIndicator(
                        progress = { frac },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(7.dp)
                            .clip(CircleShape),
                        color = if (netState.cellularCapReached) HedgeAmber else CellularViolet,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                    Text(
                        text = "${formatBytes(used)} / ${settings.cellularDataCapMb} MB used this session",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (netState.cellularCapReached) HedgeAmber else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Auto Max-Speed (Work-Stealing) Toggle + Manual Ratio Slider
        val isAutoMaxSpeed = settings.balancingMode == BalancingMode.AUTO_SPEED
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "Auto Max-Speed (Work-Stealing)",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = "ON: each network pulls chunks at 100% independent speed. OFF: split chunks manually by the % ratio below.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = isAutoMaxSpeed,
                        onCheckedChange = { enabled ->
                            viewModel.setAutoMaxSpeedEnabled(enabled)
                        }
                    )
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .alpha(if (isAutoMaxSpeed) 0.45f else 1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Wi-Fi $previewWifi%",
                            color = WifiCyan,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Cellular $previewCell%",
                            color = CellularViolet,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Slider(
                        value = sliderWifiWeight,
                        onValueChange = { value ->
                            sliderWifiWeight = value.roundToInt().coerceIn(0, 100).toFloat()
                        },
                        onValueChangeFinished = {
                            if (!isAutoMaxSpeed) {
                                viewModel.updateWifiWeight(sliderWifiWeight.roundToInt())
                            }
                        },
                        enabled = !isAutoMaxSpeed,
                        valueRange = 0f..100f,
                        steps = 19
                    )
                }
                Text(
                    text = when (settings.balancingMode) {
                        BalancingMode.AUTO_SPEED -> "Disabled while Max-Speed is ON."
                        BalancingMode.WEIGHTED -> "Manual % ratio active immediately on Proxy & Downloader."
                        else -> "Current mode: ${settings.balancingMode.label}. Moving this slider switches to Weighted mode."
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isAutoMaxSpeed) HedgeAmber else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Downloader Tuning
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Parallel Downloader",
                    style = MaterialTheme.typography.titleMedium
                )

                Text(
                    text = "Total parallel streams: ${settings.parallelStreams}",
                    style = MaterialTheme.typography.bodyMedium
                )
                Slider(
                    value = settings.parallelStreams.toFloat(),
                    onValueChange = { viewModel.updateParallelStreams(it.roundToInt()) },
                    valueRange = 1f..16f,
                    steps = 14
                )

                Text(
                    text = "Preferred chunk size: ${settings.chunkSizeKb} KB",
                    style = MaterialTheme.typography.bodyMedium
                )
                Slider(
                    value = settings.chunkSizeKb.toFloat(),
                    onValueChange = {
                        val snapped = ((it / 256f).roundToInt() * 256).coerceIn(256, 8192)
                        viewModel.updateChunkSizeKb(snapped)
                    },
                    valueRange = 256f..8192f
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Tail-racing (hedge slow chunks)", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Race lagging chunks on idle connections near finish",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = settings.enableTailRacing,
                        onCheckedChange = { viewModel.updateTailRacing(it) }
                    )
                }
            }
        }

        // Proxy & Failover
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Local Proxy & Resilience",
                    style = MaterialTheme.typography.titleMedium
                )
                OutlinedTextField(
                    value = portDraft,
                    onValueChange = { value ->
                        portDraft = value.filter { it.isDigit() }.take(5)
                        val parsed = portDraft.toIntOrNull()
                        if (parsed != null && parsed in 1024..65535) {
                            viewModel.updateProxyPort(parsed)
                        }
                    },
                    label = { Text("Localhost proxy port (1024–65535)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Auto-failover", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Retry failed chunks/sockets on the other interface",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = settings.autoFailover,
                        onCheckedChange = { viewModel.updateAutoFailover(it) }
                    )
                }
            }
        }

        // Session Stats Export / Reset
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Session Stats",
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    text = "Wi-Fi: ${formatBytes(netState.wifi.totalBytesTransferred)}  •  Cellular: ${formatBytes(netState.cellular.totalBytesTransferred)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = {
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, viewModel.getSessionStatsExport())
                            }
                            context.startActivity(Intent.createChooser(shareIntent, "Export Session Stats"))
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Export Stats")
                    }
                    OutlinedButton(
                        onClick = { viewModel.resetTrafficCounters() },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Reset Session")
                    }
                }
            }
        }

        // Appearance
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Appearance",
                    style = MaterialTheme.typography.titleMedium
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.themeMode == mode,
                            onClick = { viewModel.updateThemeMode(mode) },
                            label = { Text(mode.label) }
                        )
                    }
                }
            }
        }

        // Non-root architecture transparency note
        OutlinedCard(
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "About Non-Root Android Bonding",
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = OptionalBondingVpnNote.LOCAL_NON_ROOT_SUMMARY,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
