package com.localbrowser.downloader.engines.media

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import kotlin.coroutines.resume

data class MediaProcessResult(
    val success: Boolean,
    val outputFile: File? = null,
    val engineUsed: String,
    val message: String
)

/**
 * Real local media processing engine backed by AndroidX Media3 Transformer and Android MediaExtractor/MediaMuxer.
 * Also provides an FFmpegBridge check so an independently installed/updated FFmpeg binary can be used when available.
 */
class MediaProcessingEngine(
    private val context: Context,
    private val enginesDir: File
) {
    fun isExternalFfmpegAvailable(): Boolean {
        val bin = File(enginesDir, "ffmpeg/active/ffmpeg")
        return bin.exists() && bin.canExecute()
    }

    @OptIn(UnstableApi::class)
    suspend fun compressVideo(
        inputFile: File,
        outputFile: File,
        removeAudio: Boolean = false,
        trimStartMs: Long? = null,
        trimEndMs: Long? = null
    ): MediaProcessResult = suspendCancellableCoroutine { cont ->
        if (!inputFile.exists()) {
            cont.resume(MediaProcessResult(false, null, "media3-transformer", "الملف المصدر غير موجود"))
            return@suspendCancellableCoroutine
        }
        outputFile.parentFile?.mkdirs()
        if (outputFile.exists()) outputFile.delete()

        val mediaItemBuilder = MediaItem.Builder().setUri(inputFile.toURI().toString())
        if (trimStartMs != null || trimEndMs != null) {
            mediaItemBuilder.setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(trimStartMs ?: 0L)
                    .setEndPositionMs(trimEndMs ?: Long.MAX_VALUE)
                    .build()
            )
        }

        val editedItem = EditedMediaItem.Builder(mediaItemBuilder.build())
            .setRemoveAudio(removeAudio)
            .build()

        val transformer = Transformer.Builder(context)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    if (cont.isActive) {
                        cont.resume(
                            MediaProcessResult(
                                success = true,
                                outputFile = outputFile,
                                engineUsed = "media3-transformer",
                                message = "تمت معالجة الفيديو بنجاح"
                            )
                        )
                    }
                }

                override fun onError(
                    composition: Composition,
                    exportResult: ExportResult,
                    exportException: ExportException
                ) {
                    if (cont.isActive) {
                        cont.resume(
                            MediaProcessResult(
                                success = false,
                                outputFile = null,
                                engineUsed = "media3-transformer",
                                message = exportException.message ?: "فشلت معالجة الفيديو"
                            )
                        )
                    }
                }
            })
            .build()

        transformer.start(editedItem, outputFile.absolutePath)
        cont.invokeOnCancellation { transformer.cancel() }
    }

    /**
     * Extracts the audio track from a video file using Android MediaExtractor + MediaMuxer (zero external deps).
     */
    fun extractAudioTrack(inputVideo: File, outputAudioM4a: File): MediaProcessResult {
        if (!inputVideo.exists()) {
            return MediaProcessResult(false, null, "media-muxer", "ملف الفيديو غير موجود")
        }
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        return try {
            extractor.setDataSource(inputVideo.absolutePath)
            var audioTrackIndex = -1
            var audioFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    audioFormat = format
                    break
                }
            }
            if (audioTrackIndex < 0 || audioFormat == null) {
                return MediaProcessResult(false, null, "media-muxer", "لا يوجد مسار صوتي في الملف")
            }

            outputAudioM4a.parentFile?.mkdirs()
            if (outputAudioM4a.exists()) outputAudioM4a.delete()

            extractor.selectTrack(audioTrackIndex)
            muxer = MediaMuxer(outputAudioM4a.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val muxTrack = muxer.addTrack(audioFormat)
            muxer.start()

            val buffer = java.nio.ByteBuffer.allocate(256 * 1024)
            val info = android.media.MediaCodec.BufferInfo()
            while (true) {
                info.offset = 0
                info.size = extractor.readSampleData(buffer, 0)
                if (info.size < 0) break
                info.presentationTimeUs = extractor.sampleTime
                info.flags = extractor.sampleFlags
                muxer.writeSampleData(muxTrack, buffer, info)
                extractor.advance()
            }
            MediaProcessResult(true, outputAudioM4a, "media-muxer", "تم استخراج الصوت بنجاح")
        } catch (e: Exception) {
            MediaProcessResult(false, null, "media-muxer", e.message ?: "فشل استخراج الصوت")
        } finally {
            runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
        }
    }
}
