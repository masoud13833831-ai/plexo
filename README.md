# Plexo Android

A clean, non-root Android (Kotlin + Jetpack Compose) port inspired by **[anmolkapil/plexo](https://github.com/anmolkapil/plexo)** that combines **Wi-Fi** and **Mobile Data (Cellular)** simultaneously.

## How to Get the Installable APK in 2 Minutes (No Android Studio Needed)

1. Create a free repository on [GitHub](https://github.com/new) (e.g., `plexo-android`).
2. Extract `plexo-android-v3.zip` and upload all files inside `plexo-android/` to the root of your repo (make sure the hidden `.github/workflows/build-apk.yml` folder is included — or push with Git).
3. Go to the **Actions** tab → select **Build Debug APK** → click **Run workflow** (it also runs automatically on every push to `main`/`master`).
4. After ~2–3 minutes, open the finished run and download **`Plexo-Android-Debug-APK`** from the **Artifacts** section.
5. Unzip it to get `app-debug.apk`, transfer it to your Android phone, and install it.

### دریافت سریع فایل APK در ۲ دقیقه (بدون نیاز به Android Studio)

1. یک ریپازیتوری رایگان در [GitHub](https://github.com/new) بسازید (مثلاً `plexo-android`).
2. فایل `plexo-android-v3.zip` را استخراج کنید و تمام فایل‌های داخل پوشه `plexo-android/` را در ریشه ریپازیتوری آپلود/پوش کنید (دقت کنید پوشه مخفی `.github/workflows/build-apk.yml` هم حتماً قرار بگیرد).
3. وارد تب **Actions** شوید ← گزینه **Build Debug APK** را انتخاب کنید ← روی **Run workflow** بزنید (روی هر `push` به `main` یا `master` هم خودکار اجرا می‌شود).
4. پس از حدود ۲ تا ۳ دقیقه، وارد اجرای تکمیل‌شده شوید و از بخش **Artifacts** فایل **`Plexo-Android-Debug-APK`** را دانلود کنید.
5. فایل ZIP دانلودشده را باز کنید تا `app-debug.apk` را بگیرید و روی گوشی اندروید نصب کنید.

---

## Key Algorithm: Auto Max-Speed (Work-Stealing) — Default

- **Dedicated independent worker pools** run separately for **Wi-Fi** and **Cellular** (splitting `parallelStreams` evenly when both networks are active).
- Every worker independently pulls the next `PENDING` chunk from a **`Mutex`-protected shared queue**, downloads it at **100% of its interface's max speed** without waiting for the other network, and immediately grabs the next free chunk.
- **Zero throttling**: a faster network (e.g., 50 Mbps Wi-Fi) automatically finishes ~5× more chunks than a slower network (e.g., 10 Mbps Cellular), maximizing true combined bandwidth.
- **Automatic failover**: if a chunk fails on one interface, it is returned to `PENDING` so the surviving interface's workers immediately steal and finish it.
- **Tail-racing (hedging)**: once no `PENDING` chunks remain, idle workers on the faster interface race slow remaining chunks — first to finish wins cleanly.
- **Optional `WEIGHTED` mode**: still available whenever you explicitly want to cap Cellular data usage by ratio.

## How This Port Matches Plexo

- **`DualNetworkController`**: Uses `ConnectivityManager.requestNetwork(...)` for `TRANSPORT_WIFI` and `TRANSPORT_CELLULAR` (+ `NET_CAPABILITY_INTERNET`) to keep both networks live simultaneously and records per-interface + combined speed history.
- **`NetworkScheduler`**: Smooth Weighted Round-Robin (`Weighted`), `Round-Robin`, `Auto Max-Speed (Work-Stealing)`, `Wi-Fi Only`, and `Cellular Only` with auto-failover.
- **`ParallelDownloadEngine`** + **`RangeChunkPlanner`**: Parallel HTTP/HTTPS `Range` downloads via `network.openConnection(url)` with positional `FileChannel` writes, live `Mutex` work-stealing queue, pause/resume, requeue on failure, and tail-racing.
- **`LocalBondingProxy`**: On-device loopback proxy (`127.0.0.1:<port>`) supporting **HTTP `CONNECT`**, plain HTTP forwarding, and **SOCKS5**, binding each socket via `network.socketFactory.createSocket()` + `network.bindSocket(socket)`.
- **`PlexoForegroundService`**: Runs with `foregroundServiceType="dataSync"` showing live combined speed and a Stop action.

## Realistic Android Non-Root Limits

- **Works 100% locally (zero root, zero server)**: Built-in parallel HTTP/HTTPS downloader + local HTTP/SOCKS5 bonding proxy (`127.0.0.1:10808`) for concurrent connections.
- **Requires a remote bonding server**: Bonding a single arbitrary app's single TCP stream system-wide requires `VpnService` + a remote relay server (documented in `core/vpn/OptionalBondingVpnNote.kt`).

## Project Structure
```
plexo-android/
├── .github/workflows/build-apk.yml   # Cloud APK build (JDK 17 + Gradle 8.10.2)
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
        │       └── ui/            # Theme, ViewModel, Navigation, SpeedVisuals, 3 screens
        └── test/java/com/plexo/android/
            ├── NetworkSchedulerTest.kt
            ├── RangeChunkPlannerTest.kt
            ├── ProxyProtocolTest.kt
            └── WorkStealingQueueTest.kt
```
