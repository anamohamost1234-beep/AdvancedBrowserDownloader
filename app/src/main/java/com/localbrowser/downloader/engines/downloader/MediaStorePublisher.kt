package com.localbrowser.downloader.engines.downloader

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import java.io.File

data class PublishResult(
    val success: Boolean,
    val publicUri: String? = null,
    val publicPath: String? = null,
    val sizeBytes: Long = 0L,
    val error: String? = null
)

/**
 * Publishes a verified local temp file into Android's public Downloads folder.
 * - Android 10+ (API 29+): Uses MediaStore.Downloads with IS_PENDING=1 -> copy -> flush -> IS_PENDING=0.
 * - Android 8-9 (API 26-28): Copies directly to public Environment.DIRECTORY_DOWNLOADS/AdvancedBrowser.
 */
object MediaStorePublisher {

    const val SUBFOLDER = "AdvancedBrowser"

    fun publishToPublicDownloads(
        context: Context,
        sourceFile: File,
        displayName: String,
        mimeTypeHint: String = ""
    ): PublishResult {
        if (!sourceFile.exists() || !sourceFile.canRead()) {
            return PublishResult(false, error = "الملف المؤقت غير موجود أو لا يمكن قراءته: ${sourceFile.absolutePath}")
        }
        val expectedSize = sourceFile.length()
        if (expectedSize <= 0L) {
            return PublishResult(false, error = "حجم الملف صفر بايت — تم إلغاء النشر")
        }

        val mimeType = resolveMimeType(displayName, mimeTypeHint)

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            publishViaMediaStore(context, sourceFile, displayName, mimeType, expectedSize)
        } else {
            publishViaLegacyDownloads(sourceFile, displayName, expectedSize)
        }
    }

    private fun publishViaMediaStore(
        context: Context,
        sourceFile: File,
        displayName: String,
        mimeType: String,
        expectedSize: Long
    ): PublishResult {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, displayName)
            put(MediaStore.Downloads.MIME_TYPE, mimeType)
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$SUBFOLDER")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }

        var itemUri: Uri? = null
        return try {
            itemUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return PublishResult(false, error = "فشل إنشاء سجل MediaStore في Downloads")

            var writtenBytes = 0L
            resolver.openOutputStream(itemUri, "w")?.use { out ->
                sourceFile.inputStream().use { input ->
                    val buf = ByteArray(32 * 1024)
                    var read: Int
                    while (input.read(buf).also { read = it } != -1) {
                        out.write(buf, 0, read)
                        writtenBytes += read
                    }
                    out.flush()
                }
            } ?: run {
                resolver.delete(itemUri, null, null)
                return PublishResult(false, error = "تعذر فتح مجرى الكتابة في MediaStore")
            }

            if (writtenBytes <= 0L || writtenBytes != expectedSize) {
                resolver.delete(itemUri, null, null)
                return PublishResult(
                    false,
                    error = "عدم تطابق حجم البيانات المكتوبة ($writtenBytes / $expectedSize)"
                )
            }

            // Clear IS_PENDING so the file becomes visible in File Manager & Downloads app
            val publishValues = ContentValues().apply {
                put(MediaStore.Downloads.IS_PENDING, 0)
            }
            resolver.update(itemUri, publishValues, null, null)

            // Verify readability via openInputStream
            val verifiedReadable = runCatching {
                resolver.openAssetFileDescriptor(itemUri, "r")?.use { it.length >= 0L || writtenBytes > 0L } ?: false
            }.getOrDefault(false)

            if (!verifiedReadable) {
                return PublishResult(false, error = "تمت الكتابة لكن تعذر التحقق من قراءة الملف في MediaStore")
            }

            PublishResult(
                success = true,
                publicUri = itemUri.toString(),
                publicPath = "Downloads/$SUBFOLDER/$displayName",
                sizeBytes = writtenBytes
            )
        } catch (e: Exception) {
            itemUri?.let { runCatching { resolver.delete(it, null, null) } }
            PublishResult(false, error = "خطأ MediaStore: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    @Suppress("DEPRECATION")
    private fun publishViaLegacyDownloads(
        sourceFile: File,
        displayName: String,
        expectedSize: Long
    ): PublishResult {
        return try {
            val publicDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                SUBFOLDER
            ).apply { mkdirs() }

            var target = File(publicDir, displayName)
            var counter = 1
            val baseName = displayName.substringBeforeLast('.')
            val ext = displayName.substringAfterLast('.', "")
            while (target.exists()) {
                val candidate = if (ext.isNotEmpty() && baseName != displayName) "${baseName}_($counter).$ext" else "${displayName}_($counter)"
                target = File(publicDir, candidate)
                counter++
            }

            sourceFile.copyTo(target, overwrite = false)
            if (!target.exists() || target.length() != expectedSize) {
                target.delete()
                return PublishResult(false, error = "فشل التحقق من النسخ إلى مجلد Downloads العام")
            }

            PublishResult(
                success = true,
                publicUri = Uri.fromFile(target).toString(),
                publicPath = target.absolutePath,
                sizeBytes = target.length()
            )
        } catch (e: Exception) {
            PublishResult(false, error = "خطأ الحفظ في Downloads: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    fun resolveMimeType(fileName: String, hint: String = ""): String {
        if (hint.isNotBlank() && hint.contains('/')) return hint.substringBefore(';').trim()
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: when (ext) {
                "mp4", "m4v" -> "video/mp4"
                "mkv" -> "video/x-matroska"
                "webm" -> "video/webm"
                "mp3" -> "audio/mpeg"
                "m4a" -> "audio/mp4"
                "ogg", "opus" -> "audio/ogg"
                "pdf" -> "application/pdf"
                else -> "application/octet-stream"
            }
    }
}
