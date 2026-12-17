# Plexo Android

A clean, non-root Android (Kotlin + Jetpack Compose) port inspired by **[anmolkapil/plexo](https://github.com/anmolkapil/plexo)** that combines **Wi-Fi** and **Mobile Data (Cellular)** simultaneously.

## How to Get the Installable APK in 2 Minutes (No Android Studio Needed)

1. Create a free repository on [GitHub](https://github.com/new) (e.g., `plexo-android`).
2. Extract `plexo-android-with-ci.zip` and upload all files inside `plexo-android/` to the root of your repo (make sure the hidden `.github/workflows/build-apk.yml` folder is included — or push with Git).
3. Go to the **Actions** tab → select **Build Debug APK** → click **Run workflow** (it also runs automatically on every push to `main`/`master`).
4. After ~2–3 minutes, open the finished run and download **`Plexo-Android-Debug-APK`** from the **Artifacts** section.
5. Unzip it to get `app-debug.apk`, transfer it to your Android phone, and install it.

### دریافت سریع فایل APK در ۲ دقیقه (بدون نیاز به Android Studio)

1. یک ریپازیتوری رایگان در [GitHub](https://github.com/new) بسازید (مثلاً `plexo-android`).
2. فایل `plexo-android-with-ci.zip` را استخراج کنید و تمام فایل‌های داخل پوشه `plexo-android/` را در ریشه ریپازیتوری آپلود/پوش کنید (دقت کنید پوشه مخفی `.github/workflows/build-apk.yml` هم حتماً قرار بگیرد).
3. وارد تب **Actions** شوید ← گزینه **Build Debug APK** را انتخاب کنید ← روی **Run workflow** بزنید (روی هر `push` به `main` یا `master` هم خودکار اجرا می‌شود).
4. پس از حدود ۲ تا ۳ دقیقه، وارد اجرای تکمیل‌شده شوید و از بخش **Artifacts** فایل **`Plexo-Android-Debug-APK`** را دانلود کنید.
5. فایل ZIP دانلودشده را باز کنید تا `app-debug.apk` را بگیرید و روی گوشی اندروید نصب کنید.

---

## How This Port Matches Plexo

Desktop **Plexo** (Electron + TypeScript) combines multiple independent network interfaces without requiring a VPN by:
1. Splitting HTTP `Range` downloads into a **shared chunk queue** so faster interfaces naturally pull more chunks.
2. **Tail-racing (hedging)** slow-finishing chunks on idle connections near completion.
3. Gracefully falling back to a single stream when a server rejects `Range` requests.
4. Distributing concurrent connections (peers/news-server sockets in desktop Plexo) across selected interfaces.

**Plexo Android** adapts that exact model to non-root Android APIs:
- **`DualNetworkController`** uses `ConnectivityManager.requestNetwork(...)` with `TRANSPORT_WIFI` and `TRANSPORT_CELLULAR` (+ `NET_CAPABILITY_INTERNET`) to keep both networks active simultaneously and obtain live `Network` handles.
- **`NetworkScheduler`** implements Smooth Weighted Round-Robin (`Weighted`), `Round-Robin`, `Auto-Speed` (live throughput + RTT penalty), `Wi-Fi Only`, and `Cellular Only` with optional auto-failover.
- **`ParallelDownloadEngine`** + **`RangeChunkPlanner`** splits HTTP/HTTPS `Range` files across both Wi-Fi and Cellular using `network.openConnection(url)` (preserving native TLS SNI and certificate verification), positional `FileChannel` writes, pause/resume, alternate-interface retry, and tail-racing.
- **`LocalBondingProxy`** runs an on-device loopback proxy (`127.0.0.1:<port>`) supporting **HTTP `CONNECT`**, plain HTTP forwarding, and **SOCKS5**, dispatching each TCP connection through `network.socketFactory.createSocket()` + `network.bindSocket(socket)`.
- **`PlexoForegroundService`** runs with `foregroundServiceType="dataSync"` and shows live combined throughput in a persistent notification with a Stop action.

## Realistic Android Non-Root Limits

- **Works 100% locally (zero root, zero remote server):**
  - Built-in parallel HTTP/HTTPS file downloader combining Wi-Fi + Cellular for a single large file.
  - Local HTTP/SOCKS5 bonding proxy (`127.0.0.1:10808`) for any proxy-aware browser or app making concurrent connections.
- **Requires a remote bonding server (not possible locally on non-root Android):**
  - Bonding a **single** arbitrary app's single TCP connection (e.g., a game or video call) system-wide requires `VpnService` (TUN capture) plus a remote relay server to reassemble packets under one public IP. See `core/vpn/OptionalBondingVpnNote.kt`.
- **Android OEM behavior:**
  - Some phones throttle or pause idle Wi-Fi/Cellular interfaces under aggressive battery optimization; disable battery optimization for Plexo Android if one link drops during background downloads.
  - True speed gains occur only because Wi-Fi and Cellular use separate upstream gateways.

## Local Build & Run (Optional)

### Option 1: Android Studio
1. Open the `plexo-android/` folder in **Android Studio Ladybug / Meerkat** or newer.
2. Let Gradle sync (downloads AGP 8.7.3, Kotlin 2.1.0, Compose BOM 2024.12.01, and JDK 17 toolchain).
3. Select a physical Android device (API 26+) with **both Wi-Fi and Mobile Data enabled** — emulators usually have only one upstream.
4. Click **Run**.

### Option 2: Command Line
```bash
cd plexo-android
gradle testDebugUnitTest --no-daemon
gradle assembleDebug --no-daemon
```
The debug APK will be written to `app/build/outputs/apk/debug/app-debug.apk`.

## Project Structure
```
plexo-android/
├── .github/workflows/build-apk.yml
├── settings.gradle.kts
├── build.gradle.kts
├── gradle/libs.versions.toml
└── app/
    └── src/
        ├── main/
        │   ├── AndroidManifest.xml
        │   ├── res/
        │   └── java/com/plexo/android/
        │       ├── PlexoApp.kt
        │       ├── MainActivity.kt
        │       ├── data/          # models & DataStore SettingsRepository
        │       ├── core/
        │       │   ├── network/   # DualNetworkController, NetworkScheduler
        │       │   ├── downloader/# RangeChunkPlanner, ParallelDownloadEngine
        │       │   ├── proxy/     # ProxyProtocol, LocalBondingProxy
        │       │   └── vpn/       # OptionalBondingVpnNote (doc stub)
        │       ├── service/       # PlexoForegroundService
        │       └── ui/            # Material 3 theme, ViewModel, Navigation, 3 screens
        └── test/java/com/plexo/android/
            ├── NetworkSchedulerTest.kt
            ├── RangeChunkPlannerTest.kt
            └── ProxyProtocolTest.kt
```
