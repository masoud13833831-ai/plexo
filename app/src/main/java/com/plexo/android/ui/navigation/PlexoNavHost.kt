package com.plexo.android.ui.navigation

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.plexo.android.ui.screens.DashboardScreen
import com.plexo.android.ui.screens.DownloaderScreen
import com.plexo.android.ui.screens.SettingsScreen
import com.plexo.android.ui.state.PlexoViewModel

private sealed class PlexoTab(
    val route: String,
    val label: String,
    val icon: ImageVector
) {
    data object Dashboard : PlexoTab("dashboard", "Bonding", Icons.Outlined.Speed)
    data object Downloader : PlexoTab("downloader", "Downloader", Icons.Outlined.Download)
    data object Settings : PlexoTab("settings", "Settings", Icons.Outlined.Settings)
}

@Composable
fun PlexoNavHost(viewModel: PlexoViewModel) {
    val navController = rememberNavController()
    val tabs = listOf(PlexoTab.Dashboard, PlexoTab.Downloader, PlexoTab.Settings)
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination

    Scaffold(
        bottomBar = {
            NavigationBar {
                tabs.forEach { tab ->
                    val selected = currentDestination?.hierarchy?.any { it.route == tab.route } == true
                    NavigationBarItem(
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label) },
                        selected = selected,
                        onClick = {
                            navController.navigate(tab.route) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        }
                    )
                }
            }
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = PlexoTab.Dashboard.route,
            modifier = Modifier.padding(innerPadding)
        ) {
            composable(PlexoTab.Dashboard.route) {
                DashboardScreen(viewModel = viewModel)
            }
            composable(PlexoTab.Downloader.route) {
                DownloaderScreen(viewModel = viewModel)
            }
            composable(PlexoTab.Settings.route) {
                SettingsScreen(viewModel = viewModel)
            }
        }
    }
}
