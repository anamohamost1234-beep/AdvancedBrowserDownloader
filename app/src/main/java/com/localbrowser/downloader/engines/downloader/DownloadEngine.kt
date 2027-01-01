package com.localbrowser.downloader.engines.downloader

import android.content.Context
import android.util.Log
import com.localbrowser.downloader.core.model.DownloadStatus
import com.localbrowser.downloader.core.model.DownloadTask
import com.localbrowser.downloader.core.model.ResourceType
import com.localbrowser.downloader.core.rules.LocalRulesEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Queued, resumable, multi-connection HTTP download engine powered by OkHttp.
 * Supports:
 * - Concurrency limits (default 3)
 * - Pause/Resume via HTTP Range requests
 * - Retry with exponential backoff
 * - Optional speed limit (bytes/sec)
 * - Duplicate prevention
 * - Optional SHA-256 verification
 * - Atomic flush/sync + verification + Android MediaStore public Downloads publishing
 */
class DownloadEngine(
    private val defaultDownloadDir: File,
    private val maxConcurrent: Int = 3,
    private val appContext: Context? = null,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val semaphore = Semaphore(maxConcurrent)
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val json = Json { ignoreUnknownKeys = true }
    private val stateFile = File(defaultDownloadDir, "downloads_state.json")

    private val _tasks = MutableStateFlow<List<DownloadTask>>(loadPersistedTasks())
    val tasks: StateFlow<List<DownloadTask>> = _tasks.asStateFlow()

    @Volatile
    var maxBytesPerSec: Long = 0L // 0 = unlimited

    @Volatile
    var wifiOnly: Boolean = false

    private fun loadPersistedTasks(): List<DownloadTask> {
        return runCatching {
            if (!stateFile.exists()) return emptyList()
            json.decodeFromString<List<DownloadTask>>(stateFile.readText()).map {
                if (it.status == DownloadStatus.RUNNING || it.status == DownloadStatus.QUEUED) {
                    it.copy(status = DownloadStatus.PAUSED, stage = "توقف بعد إعادة التشغيل")
                } else it
            }
        }.getOrDefault(emptyList())
    }

    private fun persistTasks() {
        runCatching {
            defaultDownloadDir.mkdirs()
            stateFile.writeText(json.encodeToString(_tasks.value))
        }
    }

    fun enqueue(
        url: String,
        fileName: String? = null,
        resourceType: ResourceType = LocalRulesEngine.classifyResource(url),
        priority: Int = 0,
        sha256Expected: String? = null
    ): DownloadTask? {
        // Duplicate prevention
        val existing = _tasks.value.firstOrNull {
            it.url == url && it.status != DownloadStatus.FAILED && it.status != DownloadStatus.CANCELLED
        }
        if (existing != null) return existing

        val ext = LocalRulesEngine.extractPath(url).substringAfterLast('.', "bin").take(8)
        val safeName = LocalRulesEngine.sanitizeFileName(fileName ?: url, ext)
        defaultDownloadDir.mkdirs()

        val task = DownloadTask(
            url = url,
            fileName = safeName,
            targetDirPath = defaultDownloadDir.absolutePath,
            resourceType = resourceType,
            priority = priority,
            sha256Expected = sha256Expected
        )
        _tasks.update { (it + task).sortedByDescending { t -> t.priority } }
        startTask(task.id)
        return task
    }

    fun enqueueBatch(urls: List<Pair<String, ResourceType>>): Int {
        var added = 0
        urls.forEach { (url, type) ->
            if (enqueue(url = url, resourceType = type) != null) added++
        }
        return added
    }

    fun pause(taskId: String) {
        activeJobs[taskId]?.cancel()
        activeJobs.remove(taskId)
        updateTask(taskId) {
            if (it.status == DownloadStatus.RUNNING || it.status == DownloadStatus.QUEUED) {
                it.copy(status = DownloadStatus.PAUSED, speedBytesPerSec = 0L)
            } else it
        }
    }

    fun resume(taskId: String) {
        val task = _tasks.value.firstOrNull { it.id == taskId } ?: return
        if (task.status == DownloadStatus.PAUSED || task.status == DownloadStatus.FAILED) {
            updateTask(taskId) { it.copy(status = DownloadStatus.QUEUED, errorMessage = null) }
            startTask(taskId)
        }
    }

    fun cancel(taskId: String) {
        activeJobs[taskId]?.cancel()
        activeJobs.remove(taskId)
        updateTask(taskId) { it.copy(status = DownloadStatus.CANCELLED, speedBytesPerSec = 0L) }
    }

    fun clearCompleted() {
        _tasks.update { it.filterNot { t -> t.status == DownloadStatus.COMPLETED || t.status == DownloadStatus.CANCELLED } }
    }

    private fun startTask(taskId: String) {
        if (activeJobs.containsKey(taskId)) return
        val job = scope.launch {
            semaphore.withPermit {
                executeWithRetry(taskId)
            }
            activeJobs.remove(taskId)
        }
        activeJobs[taskId] = job
    }

    private suspend fun executeWithRetry(taskId: String) {
        val maxRetries = 3
        var attempt = 0
        while (attempt <= maxRetries) {
            val current = _tasks.value.firstOrNull { it.id == taskId } ?: return
            if (current.status == DownloadStatus.CANCELLED || current.status == DownloadStatus.PAUSED) return
            try {
                downloadSingle(current)
                return
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                attempt++
                if (attempt > maxRetries) {
                    updateTask(taskId) {
                        it.copy(
                            status = DownloadStatus.FAILED,
                            speedBytesPerSec = 0L,
                            retryCount = attempt,
                            errorMessage = e.message ?: "فشل التنزيل"
                        )
                    }
                    return
                }
                updateTask(taskId) { it.copy(retryCount = attempt, status = DownloadStatus.QUEUED) }
                delay(1000L * attempt)
            }
        }
    }

    private suspend fun downloadSingle(task: DownloadTask) {
        val dir = File(task.targetDirPath).apply { mkdirs() }
        val partFile = File(dir, "${task.fileName}.part")
        val finalFile = File(dir, task.fileName)
        val existingBytes = if (partFile.exists()) partFile.length() else 0L

        val reqBuilder = Request.Builder().url(task.url)
        if (existingBytes > 0L) {
            reqBuilder.header("Range", "bytes=$existingBytes-")
        }

        updateTask(task.id) { it.copy(status = DownloadStatus.RUNNING, downloadedBytes = existingBytes) }

        httpClient.newCall(reqBuilder.build()).execute().use { response ->
            if (!response.isSuccessful && response.code != 206) {
                throw IllegalStateException("HTTP ${response.code}: ${response.message}")
            }

            val isPartial = response.code == 206
            val supportsRange = isPartial || response.header("Accept-Ranges")?.equals("bytes", ignoreCase = true) == true
            val contentLength = response.body?.contentLength() ?: -1L
            val totalBytes = when {
                isPartial && contentLength > 0 -> existingBytes + contentLength
                contentLength > 0 -> contentLength
                else -> -1L
            }

            updateTask(task.id) {
                it.copy(
                    totalBytes = totalBytes,
                    supportsRange = supportsRange,
                    downloadedBytes = if (isPartial) existingBytes else 0L
                )
            }

            val bodyStream = response.body?.byteStream() ?: throw IllegalStateException("استجابة فارغة")
            RandomAccessFile(partFile, "rw").use { raf ->
                if (isPartial) {
                    raf.seek(existingBytes)
                } else {
                    raf.setLength(0L)
                }

                val buffer = ByteArray(16 * 1024)
                var downloaded = if (isPartial) existingBytes else 0L
                var lastTickTime = System.currentTimeMillis()
                var lastTickBytes = downloaded

                while (scope.isActive) {
                    val read = bodyStream.read(buffer)
                    if (read == -1) break
                    raf.write(buffer, 0, read)
                    downloaded += read

                    // Simple speed throttling
                    val limit = maxBytesPerSec
                    if (limit > 0L) {
                        val expectedMs = (read * 1000L) / limit
                        if (expectedMs > 0L) delay(expectedMs)
                    }

                    val now = System.currentTimeMillis()
                    if (now - lastTickTime >= 300L) {
                        val elapsedSec = ((now - lastTickTime) / 1000.0).coerceAtLeast(0.05)
                        val speed = ((downloaded - lastTickBytes) / elapsedSec).toLong()
                        lastTickTime = now
                        lastTickBytes = downloaded
                        updateTask(task.id) {
                            it.copy(downloadedBytes = downloaded, speedBytesPerSec = speed)
                        }
                    }
                }

                // Ensure all buffered bytes are flushed to disk before closing/verifying
                raf.fd.sync()

                // Verify written byte count before proceeding
                if (downloaded <= 0L) {
                    throw IllegalStateException("لم تُستلم أي بيانات (حجم الملف 0 بايت)")
                }
                if (totalBytes > 0L && downloaded < totalBytes) {
                    throw IllegalStateException("التنزيل غير مكتمل ($downloaded / $totalBytes بايت)")
                }

                // Finalize SHA-256 verification if requested
                val expectedSha = task.sha256Expected
                if (!expectedSha.isNullOrBlank()) {
                    val actual = sha256(partFile)
                    if (!actual.equals(expectedSha, ignoreCase = true)) {
                        partFile.delete()
                        throw IllegalStateException("فشل التحقق من SHA-256 للملف")
                    }
                }

                updateTask(task.id) { it.copy(stage = "التحقق من الملف") }

                // Move temp .part file to verified final internal file
                if (finalFile.exists()) finalFile.delete()
                if (!partFile.renameTo(finalFile)) {
                    partFile.copyTo(finalFile, overwrite = true)
                    partFile.delete()
                }

                if (!finalFile.exists() || finalFile.length() <= 0L) {
                    throw IllegalStateException("تعذر التحقق من وجود الملف بعد النقل: ${finalFile.absolutePath}")
                }

                // Publish to Android public Downloads via MediaStore so it appears in File Manager
                var publishedUri: String? = null
                var publishedPath: String? = finalFile.absolutePath
                val ctx = appContext
                if (ctx != null) {
                    updateTask(task.id) { it.copy(stage = "الحفظ في مجلد Downloads") }
                    val mime = response.header("Content-Type")?.substringBefore(';')?.trim() ?: task.mimeType
                    val pub = MediaStorePublisher.publishToPublicDownloads(
                        context = ctx,
                        sourceFile = finalFile,
                        displayName = task.fileName,
                        mimeTypeHint = mime
                    )
                    if (!pub.success) {
                        Log.e("DownloadEngine", "MediaStore publish failed for ${task.fileName}: ${pub.error}")
                        throw IllegalStateException(pub.error ?: "فشل الحفظ في مجلد Downloads العام")
                    }
                    publishedUri = pub.publicUri
                    publishedPath = pub.publicPath
                    Log.i("DownloadEngine", "Published OK: engine=${task.engineUsed} bytes=${pub.sizeBytes} path=$publishedPath uri=$publishedUri")
                }

                updateTask(task.id) {
                    it.copy(
                        downloadedBytes = finalFile.length(),
                        totalBytes = if (totalBytes > 0L) totalBytes else finalFile.length(),
                        speedBytesPerSec = 0L,
                        status = DownloadStatus.COMPLETED,
                        publicUri = publishedUri,
                        publicPath = publishedPath,
                        stage = "مكتمل ومحفوظ في Downloads"
                    )
                }
            }
        }
    }

    private fun updateTask(id: String, transform: (DownloadTask) -> DownloadTask) {
        _tasks.update { list -> list.map { if (it.id == id) transform(it) else it } }
        persistTasks()
    }

    companion object {
        fun sha256(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(16 * 1024)
                var read: Int
                while (input.read(buf).also { read = it } != -1) {
                    md.update(buf, 0, read)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
