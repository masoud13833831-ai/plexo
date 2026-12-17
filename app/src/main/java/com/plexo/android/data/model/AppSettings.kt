package com.plexo.android.data.model

enum class ThemeMode(val label: String) {
    SYSTEM("System"),
    DARK("Dark"),
    LIGHT("Light")
}

data class AppSettings(
    val balancingMode: BalancingMode = BalancingMode.AUTO_SPEED,
    val wifiWeightPercent: Int = 50,
    val proxyPort: Int = 10808,
    val parallelStreams: Int = 6,
    val chunkSizeKb: Int = 1024,
    val autoFailover: Boolean = true,
    val enableTailRacing: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.DARK
) {
    val cellularWeightPercent: Int
        get() = (100 - wifiWeightPercent).coerceIn(0, 100)
}
