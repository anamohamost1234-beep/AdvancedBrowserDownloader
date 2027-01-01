package com.localbrowser.downloader.core.model

import kotlinx.serialization.Serializable
import java.util.UUID

enum class ResourceType(val labelAr: String) {
    VIDEO("فيديو"),
    AUDIO("صوت"),
    IMAGE("صورة"),
    PDF("PDF"),
    DOCUMENT("مستند"),
    ARCHIVE("أرشيف"),
    STREAM_HLS("بث HLS"),
    STREAM_DASH("بث DASH"),
    OTHER("ملف آخر")
}

@Serializable
data class DetectedResource(
    val id: String = UUID.randomUUID().toString(),
    val url: String,
    val title: String,
    val mimeType: String = "",
    val type: ResourceType = ResourceType.OTHER,
    val sizeBytes: Long? = null,
    val quality: String? = null,
    val sourcePageUrl: String = "",
    val isProtectedOrDrm: Boolean = false,
    val protectionNote: String? = null,
    val discoveredAt: Long = System.currentTimeMillis()
)

@Serializable
data class MediaFormatOption(
    val formatId: String,
    val url: String,
    val label: String,
    val extension: String,
    val mimeType: String = "",
    val width: Int? = null,
    val height: Int? = null,
    val bandwidth: Long? = null,
    val sizeBytes: Long? = null,
    val hasVideo: Boolean = true,
    val hasAudio: Boolean = true,
    val isStream: Boolean = false,
    val isProtected: Boolean = false
)

@Serializable
data class ExtractionResult(
    val sourceUrl: String,
    val title: String,
    val engineUsed: String,
    val formats: List<MediaFormatOption>,
    val thumbnailUrl: String? = null,
    val durationSeconds: Long? = null,
    val error: String? = null,
    val isProtected: Boolean = false
)

enum class DownloadStatus(val labelAr: String) {
    QUEUED("في الانتظار"),
    RUNNING("جاري التنزيل"),
    PAUSED("متوقف مؤقتاً"),
    COMPLETED("مكتمل"),
    FAILED("فشل"),
    CANCELLED("ملغى")
}

@Serializable
data class DownloadTask(
    val id: String = UUID.randomUUID().toString(),
    val url: String,
    val fileName: String,
    val targetDirPath: String,
    val resourceType: ResourceType = ResourceType.OTHER,
    val totalBytes: Long = -1L,
    val downloadedBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val errorMessage: String? = null,
    val priority: Int = 0,
    val supportsRange: Boolean = false,
    val segmentsCount: Int = 1,
    val retryCount: Int = 0,
    val sha256Expected: String? = null,
    val mimeType: String = "",
    val publicUri: String? = null,
    val publicPath: String? = null,
    val engineUsed: String = "okhttp",
    val stage: String = "في الانتظار",
    val createdAt: Long = System.currentTimeMillis()
) {
    val progress: Float
        get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

data class BrowserTab(
    val id: String = UUID.randomUUID().toString(),
    val url: String = "https://example.com",
    val title: String = "تبويب جديد",
    val isIncognito: Boolean = false,
    val isDesktopMode: Boolean = false,
    val isLoading: Boolean = false,
    val progress: Int = 0
)

@Serializable
data class BookmarkItem(
    val title: String,
    val url: String,
    val addedAt: Long = System.currentTimeMillis()
)

@Serializable
data class HistoryItem(
    val title: String,
    val url: String,
    val visitedAt: Long = System.currentTimeMillis()
)

data class LocalFileItem(
    val name: String,
    val path: String,
    val sizeBytes: Long,
    val lastModified: Long,
    val type: ResourceType,
    val isDuplicate: Boolean = false
)
