package com.plexo.android.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.plexo.android.core.vpn.OptionalBondingVpnNote
import com.plexo.android.data.model.BalancingMode
import com.plexo.android.data.model.ThemeMode
import com.plexo.android.ui.state.PlexoViewModel
import com.plexo.android.ui.theme.CellularViolet
import com.plexo.android.ui.theme.WifiCyan
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(viewModel: PlexoViewModel) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    var portDraft by remember(settings.proxyPort) { mutableStateOf(settings.proxyPort.toString()) }
    var sliderWifiWeight by remember { mutableFloatStateOf(settings.wifiWeightPercent.toFloat()) }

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

        // Traffic Weight Slider
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Interface Weight Split (Optional Cap)",
                    style = MaterialTheme.typography.titleMedium
                )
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
                        val snapped = value.roundToInt().coerceIn(0, 100)
                        sliderWifiWeight = snapped.toFloat()
                    },
                    onValueChangeFinished = {
                        viewModel.updateWifiWeight(sliderWifiWeight.roundToInt())
                    },
                    valueRange = 0f..100f,
                    steps = 19
                )
                Text(
                    text = when (settings.balancingMode) {
                        BalancingMode.AUTO_SPEED -> "Default is Auto Max-Speed (Work-Stealing): each network downloads at 100% speed with no throttling. Drag slider only if you want to cap Cellular by ratio."
                        BalancingMode.WEIGHTED -> "Weighted cap active immediately on Proxy & Downloader."
                        else -> "Current mode: ${settings.balancingMode.label}. Moving this slider switches to Weighted mode."
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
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
