<div align="center">

<img src="docs/assets/icon.svg" alt="Steam Depot icon" width="92" height="92" />

# Steam Depot

**A fast, native Android Steam depot downloader & Steam Cloud save manager.**

Download owned Steam game files directly into shared Android storage—no PC required—for bring-your-own-files Android game ports and standalone launchers, Winlator, or archival, and inspect, back up, pull, and push Steam Cloud saves. Connects directly to official Steam3 servers with zero third-party backend.

[![Latest Release](https://img.shields.io/github/v/release/Ziqi-Yang/steam-depot-android?style=flat-square&logo=github)](https://github.com/Ziqi-Yang/steam-depot-android/releases/latest)
[![Platform](https://img.shields.io/badge/Android-8.0%2B%20(API%2026)-3DDC84?style=flat-square&logo=android&logoColor=white)](https://developer.android.com/)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.2-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](https://kotlinlang.org/)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?style=flat-square&logo=jetpackcompose&logoColor=white)](https://developer.android.com/compose)
[![JavaSteam](https://img.shields.io/badge/Steam3-JavaSteam%201.8.0-1B2838?style=flat-square&logo=steam&logoColor=white)](https://github.com/Longi94/JavaSteam)

[Download](#download) · [Use Cases](#use-cases) · [Screenshots](#screenshots) · [Features](#features) · [Architecture](#architecture) · [Build from Source](#building-from-source) · [Permissions](#permissions) · [Disclaimer](#disclaimer)

</div>

---

## Use Cases

While all-in-one clients like **GameNative** can already download Steam games on their own, many unofficial Android ports and standalone launchers ship **no game files** and require you to supply files from your own Steam copy. **Steam Depot** lets you fetch them straight onto your device without a PC:

- **Android game ports & launchers** *(unaffiliated examples)*:
  - [**Sts2MobileLauncher**](https://github.com/ModinMobileSTS/Sts2MobileLauncher) — *Slay the Spire 2*
  - [**mewgenics-android**](https://github.com/zwaetschge/mewgenics-android) — *Mewgenics*
  - [**Zomdroid**](https://github.com/udarmolota/zomdroid) — *Project Zomboid*
  - [**HK: Dual Souls**](https://github.com/igawa6/dualsouls) — *Hollow Knight* (AYN Thor)
  - …and other bring-your-own-files ports, recompilations, or on-device patchers.
- **Standalone containers & emulators** such as **Winlator** that read unpacked game folders from shared storage.
- **Cross-device Steam Cloud saves** — bind a port's local save folder via Android's Storage Access Framework (SAF) to diff, back up, pull, and push saves against Steam Cloud.
- **Version pinning & offline archival** — pick Windows/Linux/macOS depots, switch beta branches, pin a specific **Manifest ID** when a port expects a particular build, or transfer/archive game files.

---

## Screenshots

<div align="center">
<table>
  <tr>
    <td align="center" width="25%">
      <img src="docs/screenshots/library.png" alt="Library Poster Grid" width="210" />
      <br />
      <sub><b>Library</b><br />Poster grid, search, #ID jump &amp; filters</sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/screenshots/detail_depots.png" alt="Slay the Spire 2 Details & Depots" width="210" />
      <br />
      <sub><b>Game Details</b><br />Platforms, branches, depots &amp; install state</sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/screenshots/downloads_active.png" alt="Slay the Spire 2 Active Download Speed Chart" width="210" />
      <br />
      <sub><b>Active Downloads</b><br />Live throughput chart, ETA &amp; verification</sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/screenshots/cloud_saves.png" alt="Steam Cloud Saves Sync" width="210" />
      <br />
      <sub><b>Cloud Saves</b><br />SHA-1 diffs, SAF mapping &amp; auto-backups</sub>
    </td>
  </tr>
</table>
</div>

---

## Features

### High-Speed Depot Downloader (`FastDepotDownloader`)
- **Sustained Multi-Connection Throughput**: Adaptive `SteamCdnPool` probes nearby CDN edges with 256 KiB Range-GETs, enforces per-host concurrency limits, rescues stalled frontier chunks via 3-second hedged requests on alternate hosts, and supports selectable **Download Regions** (Auto, Mainland China Shanghai/Beijing HTTP edges, Hong Kong, Tokyo, Global).
- **Hardware-Accelerated Crypto & Compression**: Uses Android's `AndroidOpenSSL` (ARMv8 AES-CE) for chunk decryption and 50k-file manifest decryption, zero-copy native Zstd (`zstd-jni`), LZMA/VZip decompression, and native C `Adler32` verification.
- **Memory-Bounded & FUSE-Friendly**: Enforces a unified global `DownloadByteBudget` (24–36 MiB) to prevent mobile OOM crashes, and writes sequentially via `OrderedDepotWriter` without `setLength()` pre-allocation stalls.
- **Instant Pause, Crash Recovery & In-Place Verification**: Persists contiguous EOF checkpoints (`.DepotDownloader/resume_*_v1.json`) and transfer queues across app restarts and device reboots, and verifies installed games in-place—repairing only missing or damaged files.

### Multi-Platform, Branch & Storage Control
- **Platform & Depot Selection**: Inspect real Steam PICS metadata to pick **Windows**, **Linux**, or **macOS** depots, view exact per-branch uncompressed & compressed download sizes, switch `public` / beta / password-protected branches, or pin specific **Manifest IDs**.
- **Installed Game Management**: Detects installed copies on disk and in Downloads history, surfaces **Verify**, **Update**, **Branch Switch**, **Resume**, and **Delete** controls directly on the Game Details page, and warns on multi-platform folder conflicts with a one-tap sibling folder switch (`<Game>_<os>`).
- **Flexible Shared Storage**: Downloads directly into shared storage (`/storage/emulated/0/Download/SteamDepot/games/`) or any custom folder so external ports, launchers, emulators, and file managers can access game files immediately.

### Steam Cloud Saves & Automatic Snapshots
- **SHA-1 Diff Inspection**: Enumerates Steam Cloud files directly via Steam3 UFS and compares local vs. cloud state (`SYNCED`, `CLOUD`, `LOCAL NEW`, `MODIFIED`, `OUTDATED`).
- **Safe Pull, Push & Local Cleanup**: Reviews overwrite candidates before pushing to Steam Cloud, lets you bind any local folder via Android's **Storage Access Framework (SAF)**, and automatically saves timestamped local `.zip` snapshots before overwriting or deleting local saves.

### Direct Steam Authentication & Material 3 Expressive UI
- **Native Steam3 Login**: Sign in via **QR Code** (Steam Mobile app scan) or username/password with **Steam Guard** device confirmation or 5-character code. Session tokens are encrypted at rest with **Android Keystore (`AES-256-GCM`)** and silently reconnected on app resume.
- **Instant Library**: Loads owned games immediately via `Player.GetOwnedGames` RPC, streams PICS metadata progressively, resolves modern content-hashed Steam artwork, and supports Poster Grid / Compact List views and direct `#ID` lookup.
- **Polished Material 3 Expressive Design**: System / Light / Dark / AMOLED Pure Black themes, Android 12+ Material You Dynamic Color, predictive-back parallax transitions, and a persistent global toggle for the Game Detail hero cover banner (synced with Settings).

---

## Architecture

```mermaid
flowchart TD
    UI["Jetpack Compose UI (Material 3 Expressive)<br/>Library · GameDetail · Downloads · Settings · SignIn"]
    App["AppContainer (Manual DI)"]

    UI --> App

    subgraph Steam["Steam3 Transport & Auth"]
        Auth["SteamAuthManager<br/>QR / Guard / Silent Reconnect"]
        Client["SteamClientManager<br/>JavaSteam + StableWebSocketConnection"]
        Session["SteamSessionStore<br/>Android Keystore AES-256-GCM"]
        Auth --> Client
        Auth --> Session
    end

    subgraph Library["Library & Metadata"]
        Repo["SteamLibraryRepository<br/>GetOwnedGames RPC + PICS Stream"]
        Parser["PicsMetadataParser<br/>Depots · Branches · Hashed Assets"]
        Repo --> Parser
        Repo --> Client
    end

    subgraph Engine["Depot Download Engine"]
        Coord["DownloadCoordinator &<br/>DepotDownloadService (FGS)"]
        Fast["FastDepotDownloader<br/>3-Stage Bounded Pipeline"]
        Cdn["SteamCdnPool &<br/>DownloadByteBudget"]
        Crypto["FastChunkCrypto<br/>ARMv8 AES-CE · Zstd · LZMA · Adler32"]
        Writer["OrderedDepotWriter &<br/>InstalledGameInspector"]
        Coord --> Fast
        Fast --> Cdn
        Fast --> Crypto
        Fast --> Writer
    end

    subgraph Cloud["Steam Cloud & Backups"]
        CloudRepo["SteamCloudRepository &<br/>CloudDiffCalculator"]
        Backup["SaveBackupManager<br/>Timestamped ZIP Snapshots"]
        CloudRepo --> Backup
        CloudRepo --> Client
    end

    Storage["StorageManager<br/>DataStore Preferences · SAF · Shared Storage"]

    App --> Steam
    App --> Library
    App --> Engine
    App --> Cloud
    App --> Storage
```

<details>
<summary><b>How the 3-Stage Depot Download Pipeline Works</b></summary>

1. **Stage 1 — Concurrency-Bounded HTTP Fetchers**: Pull encrypted chunks from the fastest healthy `SteamCdnPool` edges (OkHttp pool raised to 32 requests/host, 64 keep-alive sockets) while holding leases from the unified global `DownloadByteBudget` (24–36 MiB). A watchdog rescues any stalled head-of-line frontier chunk after 3 seconds via a hedged request on an alternate host.
2. **Stage 2 — Hardware Decrypt & Decompress**: Bounded worker pool (4 reusable scratch slots, zero `ThreadLocal` leaks) decrypts chunks using Android's BoringSSL/Conscrypt `AES-CE` provider, decompresses VZstd / VZip / LZMA payloads, and validates Steam's 0-seeded Adler-32 checksum via native C `java.util.zip.Adler32`.
3. **Stage 3 — Sequential Coalescing Writer**: `OrderedDepotWriter` reorders out-of-order chunks within the memory budget, coalesces contiguous chunks into up to 4 MiB sequential EOF writes (avoiding Android FUSE random-write zero-fill stalls), and periodically flushes atomic `.DepotDownloader/resume_<depotId>_v1.json` checkpoints.

</details>

### Package Layout

| Package | Responsibility |
| --- | --- |
| `com.steamdepot.android.steam` | Steam3 CM connection, resilient WebSocket transport, QR & Steam Guard auth, Keystore-encrypted session storage |
| `com.steamdepot.android.library` | Owned game RPC + PICS streaming, depot/branch/asset metadata parsing, local disk cache & merger |
| `com.steamdepot.android.download` | Foreground service, persistent queue coordinator, CDN pool, byte budget, crypto, sequential writer, on-disk install inspector |
| `com.steamdepot.android.cloud` | Steam Cloud UFS enumeration, SHA-1 diff calculation, ZIP payload decoding, pull/push & snapshot backup manager |
| `com.steamdepot.android.storage` | DataStore preferences, shared storage directory resolution, fast local badge scanning, SAF tree read/write/delete |
| `com.steamdepot.android.ui` | Material 3 Expressive Compose screens (`library`, `detail`, `downloads`, `settings`, `signin`, `navigation`, `theme`, `components`) |

---

## Storage Layout

By default, Steam Depot writes into shared storage under `Download/SteamDepot` (customizable in **Settings → Download Directory** or per game):

```text
/storage/emulated/0/Download/SteamDepot/
├── games/
│   ├── Slay_the_Spire_2/
│   │   ├── .DepotDownloader/
│   │   │   ├── 2868841_<manifestId>.manifest
│   │   │   └── resume_2868841_v1.json
│   │   └── ... (unpacked PC game files)
│   └── Hollow_Knight_linux/          # Optional sibling folder for multi-platform installs
├── saves/
│   └── <appId>/                      # Default local Steam Cloud save folder (or SAF-mapped folder)
└── backups/
    └── <appId>/                      # Timestamped local ZIP save snapshots
```

---

## Download

Pre-built signed APKs are published on the [**GitHub Releases**](https://github.com/Ziqi-Yang/steam-depot-android/releases/latest) page (requires **Android 8.0 / API 26+**):

- **`arm64-v8a`** — Recommended for modern 64-bit ARM Android phones and tablets.
- **`armeabi-v7a`** — For older 32-bit ARM Android devices.
- **`universal`** — Works on all supported Android architectures (including x86/x86_64 emulators & Chromebooks).

Verify downloads against the attached `SHA256SUMS.txt` file if desired.

---

## Building from Source

### Prerequisites
- **JDK 17**
- **Android SDK** (Compile/Target SDK 37, Min SDK 26 / Android 8.0)
- Optional: [`just`](https://github.com/casey/just) command runner and [`ktlint`](https://pinterest.github.io/ktlint/)

### Commands

```bash
# Clone the repository
git clone https://github.com/Ziqi-Yang/steam-depot-android.git
cd steam-depot-android

# Build debug APK
./gradlew assembleDebug          # or: just build

# Build signed release APKs (requires keystore.properties or STEAM_DEPOT_KEYSTORE_* env vars)
./gradlew assembleRelease        # or: just release

# Run JVM unit tests
./gradlew testDebugUnitTest      # or: just test

# Check / auto-format Kotlin style
ktlint "app/src/**/*.kt"         # or: just lint / just format

# Install and launch on a connected Android device via ADB
just run
```

The debug APK is generated at `app/build/outputs/apk/debug/app-debug.apk`. Signed release APKs and `SHA256SUMS.txt` are staged in `build/release/v<version>/` when using `just release`.

---

## Permissions

| Permission | Purpose |
| --- | --- |
| `INTERNET` & `ACCESS_NETWORK_STATE` | Connect directly to official Steam3 CM servers and SteamPipe CDN nodes |
| `MANAGE_EXTERNAL_STORAGE` *(All Files Access)* | Write unpacked PC game files and resume checkpoints directly into shared storage (`Download/SteamDepot/`) for use by external ports, launchers, emulators, and file managers |
| `FOREGROUND_SERVICE` & `FOREGROUND_SERVICE_DATA_SYNC` | Keep multi-gigabyte depot transfers running reliably when the app is backgrounded |
| `WAKE_LOCK` | Prevent CPU sleep from stalling active foreground depot downloads |
| `POST_NOTIFICATIONS` | Show live download progress, speed, and Pause/Cancel notification actions on Android 13+ |

> [!NOTE]
> **About `usesCleartextTraffic="true"`**: Several official SteamPipe regional CDN edges (such as Mainland China domestic nodes) advertise `https_support="unavailable"` and serve depot chunks over HTTP port 80. Steam authentication, CM connections, and API calls stay strictly on encrypted WSS/HTTPS, and **every downloaded depot chunk is AES-256 encrypted by Steam and verified against its manifest Adler-32 checksum** before being written to disk.

---

## Tech Stack & Acknowledgements

- **[JavaSteam](https://github.com/Longi94/JavaSteam)** — Pure JVM Steam3 protocol, auth, PICS, UFS Cloud, and CDN implementation
- **[Jetpack Compose](https://developer.android.com/compose) & Material 3** — Declarative UI with dynamic color and predictive-back navigation
- **[OkHttp 5](https://square.github.io/okhttp/) & [Ktor](https://ktor.io/)** — High-concurrency CDN HTTP pooling and resilient Steam3 WebSocket transport
- **[Coil 3](https://coil-kt.github.io/coil/)** — Asynchronous image loading with memory and disk caching
- **[zstd-jni](https://github.com/luben/zstd-jni), [XZ for Java](https://tukaani.org/xz/java.html), [BouncyCastle](https://www.bouncycastle.org/), & [ZXing](https://github.com/zxing/zxing)** — Native Zstd/LZMA decompression, crypto support, and QR code generation
- Inspired in part by **GameNative**'s mobile sequential depot pipeline and **DepotDownloader**'s manifest/checkpoint architecture

---

## Disclaimer

Steam Depot is an **unofficial, independent open-source project** and is **not affiliated with, endorsed by, or associated with Valve Corporation or Steam**.

- You must sign in with a legitimate Steam account that owns the games whose depots or cloud saves you access.
- All connections go directly from your device to official Steam servers; no credentials, tokens, or telemetry are ever sent to third parties.
