# Architecture — Advanced Local Browser & Media Downloader

- **Package**: `com.localbrowser.downloader`
- **UI**: Jetpack Compose (Material 3, RTL Arabic-first, dark theme)
- **Browser**: Android `WebView` with multi-tab support, desktop mode, ad/tracker blocking (`LocalRulesEngine`), popup blocking, and JS DOM resource scanner (`ResourceDetector`).
- **Extraction Engine** (`engines/extraction/MediaExtractorEngine.kt`):
  1. Isolated `yt-dlp` runtime binary bridge (`files/engines/yt-dlp/active/yt-dlp`) when installed.
  2. Built-in HLS (`.m3u8`) master/media playlist parser.
  3. Built-in DASH (`.mpd`) manifest parser.
  4. Independently updatable JSON `site-rules` bundle.
  5. HTML / OpenGraph / direct media extractor with DRM guard.
- **Download Engine** (`engines/downloader/DownloadEngine.kt`): OkHttp 4.12.0, Coroutines `Semaphore` queue (max 3 concurrent), HTTP `Range` resume, exponential retry, optional speed throttle, duplicate guard, and SHA-256 verification.
- **Media Processing & Player**:
  - AndroidX Media3 `ExoPlayer` (video/audio/HLS/DASH playback)
  - AndroidX Media3 `Transformer` (compression, mute, trim)
  - Android `MediaExtractor` + `MediaMuxer` (fast audio extraction to `.m4a`)
  - `FFmpeg` runtime bridge check (`files/engines/ffmpeg/active/ffmpeg`)
- **Independent Engine Updater** (`updater/EngineUpdateManager.kt`):
  - Manifest-driven (`manifest/stable.json` & `manifest/beta.json`)
  - SHA-256 + Ed25519 signature verification via BouncyCastle (`bcprov-jdk18on:1.78.1`)
  - Atomic install with backup directory and automatic rollback on failure
  - Only public verification key is embedded in the app (`App.DEFAULT_PUBLIC_KEY_HEX`)
- **Privacy**: 100% local processing & storage. No app backend server, no accounts, no telemetry.
