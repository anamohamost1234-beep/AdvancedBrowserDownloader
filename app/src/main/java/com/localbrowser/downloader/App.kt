package com.localbrowser.downloader

import android.app.Application
import android.os.Environment
import com.localbrowser.downloader.engines.downloader.DownloadEngine
import com.localbrowser.downloader.engines.extraction.MediaExtractorEngine
import com.localbrowser.downloader.engines.media.MediaProcessingEngine
import com.localbrowser.downloader.updater.EngineUpdateManager
import java.io.File

class App : Application() {

    lateinit var downloadDir: File
        private set
    lateinit var enginesDir: File
        private set
    lateinit var downloadEngine: DownloadEngine
        private set
    lateinit var extractorEngine: MediaExtractorEngine
        private set
    lateinit var mediaProcessor: MediaProcessingEngine
        private set
    lateinit var updateManager: EngineUpdateManager
        private set

    override fun onCreate() {
        super.onCreate()
        downloadDir = File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: filesDir, "Media")
        downloadDir.mkdirs()
        enginesDir = File(filesDir, "engines").apply { mkdirs() }

        downloadEngine = DownloadEngine(defaultDownloadDir = downloadDir, maxConcurrent = 3)
        extractorEngine = MediaExtractorEngine(enginesDir = enginesDir)
        mediaProcessor = MediaProcessingEngine(context = this, enginesDir = enginesDir)

        // Initialize bundled yt-dlp + FFmpeg runtime safely
        runCatching {
            com.yausername.youtubedl_android.YoutubeDL.getInstance().init(this)
            com.yausername.ffmpeg.FFmpeg.getInstance().init(this)
            extractorEngine.markBundledYtDlpInitialized()
        }

        // Load active site-rules if previously installed via updater
        val activeRules = File(enginesDir, "site-rules/active/package.json")
        if (activeRules.exists()) {
            extractorEngine.loadSiteRulesFromFile(activeRules)
        }

        // Public verification key placeholder (replaced when operator generates real Ed25519 keypair)
        updateManager = EngineUpdateManager(
            enginesRootDir = enginesDir,
            appVersionCode = BuildConfig.VERSION_CODE,
            publicKeyHex = DEFAULT_PUBLIC_KEY_HEX
        )
    }

    companion object {
        // 32-byte Ed25519 public key placeholder (hex). Never embed the private key in the app.
        const val DEFAULT_PUBLIC_KEY_HEX = "0000000000000000000000000000000000000000000000000000000000000000"
    }
}
