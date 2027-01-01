package com.localbrowser.downloader.core.rules

import com.localbrowser.downloader.core.model.ResourceType
import java.net.URI
import java.util.Locale

object LocalRulesEngine {

    private val videoExtensions = setOf("mp4", "mkv", "webm", "avi", "mov", "flv", "wmv", "3gp", "ts", "m4v")
    private val audioExtensions = setOf("mp3", "m4a", "aac", "ogg", "opus", "flac", "wav", "wma")
    private val imageExtensions = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "svg", "avif")
    private val documentExtensions = setOf("doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "csv", "rtf", "epub")
    private val archiveExtensions = setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz")

    private val adTrackerHosts = setOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "google-analytics.com",
        "googletagmanager.com",
        "facebook.net",
        "scorecardresearch.com",
        "adservice.google.com",
        "taboola.com",
        "outbrain.com",
        "popads.net",
        "propellerads.com"
    )

    private val drmIndicators = listOf("widevine", "playready", "fairplay", "drm", "eme", "license.php", "cenc")

    fun classifyResource(url: String, mimeType: String = ""): ResourceType {
        val lowerMime = mimeType.lowercase(Locale.ROOT)
        val cleanPath = extractPath(url).lowercase(Locale.ROOT)
        val ext = cleanPath.substringAfterLast('.', "").substringBefore('?').substringBefore('#')

        return when {
            lowerMime.contains("mpegurl") || ext == "m3u8" || ext == "m3u" -> ResourceType.STREAM_HLS
            lowerMime.contains("dash+xml") || ext == "mpd" -> ResourceType.STREAM_DASH
            lowerMime.startsWith("video/") || ext in videoExtensions -> ResourceType.VIDEO
            lowerMime.startsWith("audio/") || ext in audioExtensions -> ResourceType.AUDIO
            lowerMime.startsWith("image/") || ext in imageExtensions -> ResourceType.IMAGE
            lowerMime == "application/pdf" || ext == "pdf" -> ResourceType.PDF
            ext in documentExtensions || lowerMime.startsWith("text/") -> ResourceType.DOCUMENT
            ext in archiveExtensions || lowerMime.contains("zip") || lowerMime.contains("compressed") -> ResourceType.ARCHIVE
            else -> ResourceType.OTHER
        }
    }

    fun isLikelyProtectedOrDrm(url: String, extraText: String = ""): Boolean {
        val combined = "$url $extraText".lowercase(Locale.ROOT)
        return drmIndicators.any { combined.contains(it) }
    }

    fun isAdOrTracker(url: String): Boolean {
        val host = try {
            URI(url).host?.lowercase(Locale.ROOT) ?: return false
        } catch (_: Exception) {
            return false
        }
        return adTrackerHosts.any { host == it || host.endsWith(".$it") }
    }

    fun isPopupSuspicious(url: String): Boolean {
        val lower = url.lowercase(Locale.ROOT)
        return lower.startsWith("intent:") || lower.contains("popunder") || isAdOrTracker(url)
    }

    fun sanitizeFileName(rawName: String, fallbackExt: String = "bin"): String {
        val decoded = rawName.substringAfterLast('/').substringBefore('?').substringBefore('#')
        val cleaned = decoded
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(120)
        return when {
            cleaned.isBlank() -> "file_${System.currentTimeMillis()}.$fallbackExt"
            cleaned.contains('.') -> cleaned
            else -> "$cleaned.$fallbackExt"
        }
    }

    fun extractPath(url: String): String {
        return try {
            URI(url).path ?: url
        } catch (_: Exception) {
            url.substringBefore('?').substringBefore('#')
        }
    }

    fun formatBytes(bytes: Long?): String {
        if (bytes == null || bytes < 0L) return "غير معروف"
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes >= gb -> String.format(Locale.US, "%.2f GB", bytes / gb)
            bytes >= mb -> String.format(Locale.US, "%.2f MB", bytes / mb)
            bytes >= kb -> String.format(Locale.US, "%.1f KB", bytes / kb)
            else -> "$bytes B"
        }
    }
}
