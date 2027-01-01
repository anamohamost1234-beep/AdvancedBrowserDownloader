# DOWNLOAD_FIX_REPORT

## Root Cause Identified
1. **Private Storage Only**: `App.downloadDir` saved completed files inside `getExternalFilesDir(DIRECTORY_DOWNLOADS)/Media` (`/Android/data/com.localbrowser.downloader/...`), which is hidden from the system Downloads folder and Android 10+ file managers.
2. **Incomplete Write Verification**: `DownloadEngine` did not call `raf.fd.sync()`, did not verify `downloaded > 0` and `downloaded >= totalBytes` when `Content-Length` is known, and did not publish via `MediaStore.Downloads` (`IS_PENDING = 1` → copy → `flush` → `IS_PENDING = 0` → readability check).
3. **No Task Persistence / URI Playback**: Download tasks were memory-only (lost on restart), and `MediaPlayerOverlay` wrapped every path in `File(...)`, breaking `content://` URIs from `MediaStore`.

## Fixes Applied
- Added [`MediaStorePublisher.kt`](file:///home/antigravity/AdvancedBrowserDownloader/app/src/main/java/com/localbrowser/downloader/engines/downloader/MediaStorePublisher.kt):
  - Android 10+ (`API 29+`): writes to `MediaStore.Downloads` under `Downloads/AdvancedBrowser/` with `IS_PENDING`, exact byte count verification, MIME resolution, and readability verification.
  - Android 8–9 (`API 26–28`): copies to public `Downloads/AdvancedBrowser/` with duplicate-name collision handling.
- Updated [`Models.kt`](file:///home/antigravity/AdvancedBrowserDownloader/app/src/main/java/com/localbrowser/downloader/core/model/Models.kt) (`DownloadTask`): added `mimeType`, `publicUri`, `publicPath`, `engineUsed`, `stage`.
- Updated [`DownloadEngine.kt`](file:///home/antigravity/AdvancedBrowserDownloader/app/src/main/java/com/localbrowser/downloader/engines/downloader/DownloadEngine.kt):
  - `raf.fd.sync()` before verification.
  - Rejects 0-byte or truncated files (`downloaded < totalBytes`).
  - Publishes to public `Downloads` before setting `DownloadStatus.COMPLETED`.
  - Persists tasks to `downloads_state.json` across restarts.
  - Structured `Log.i/Log.e` diagnostics (no secrets/cookies).
- Updated [`App.kt`](file:///home/antigravity/AdvancedBrowserDownloader/app/src/main/java/com/localbrowser/downloader/App.kt) to pass `appContext = this` to `DownloadEngine`.
- Updated [`MainActivity.kt`](file:///home/antigravity/AdvancedBrowserDownloader/app/src/main/java/com/localbrowser/downloader/MainActivity.kt): shows stage and real public path on download cards; `MediaPlayerOverlay` plays `content://` URIs directly.

## Engine Evaluation
- **yt-dlp (`youtubedl-android:0.17.2`)**: Integrated and initialized in `App.onCreate()`.
- **FFmpeg (`youtubedl-android:ffmpeg:0.17.2`)**: Integrated and initialized alongside Media3 `Transformer` and `MediaMuxer`.
- **NewPipe Extractor**: Evaluated — **not added** right now to avoid adding JitPack/extra transitive deps and duplicate YouTube parsing while `yt-dlp` already covers YouTube + 1000+ sites with active updates. Can be added later as a fallback if needed.
- **Download Engine**: Independent OkHttp 4.12.0 engine with Range resume, retries, SHA-256 verification, and public `MediaStore.Downloads` publishing.

## Verification Status
- **CI Build & Unit Tests**: Executed via GitHub Actions (`gradle --no-daemon testDebugUnitTest assembleDebug`).
- **On-device testing**: Not run here (no physical Android device/emulator in this cloud sandbox). Test on device after installing the new APK: download a direct `.mp4`, verify it appears under `Downloads/AdvancedBrowser/` in the system File Manager, verify real size/path in the Downloads tab, and play it inside the app.
