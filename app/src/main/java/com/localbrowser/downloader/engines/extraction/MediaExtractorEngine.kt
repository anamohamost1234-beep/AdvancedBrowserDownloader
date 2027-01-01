package com.localbrowser.downloader.engines.extraction

import com.localbrowser.downloader.core.model.ExtractionResult
import com.localbrowser.downloader.core.model.MediaFormatOption
import com.localbrowser.downloader.core.model.ResourceType
import com.localbrowser.downloader.core.rules.LocalRulesEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.URI
import java.util.concurrent.TimeUnit

@Serializable
data class SiteRule(
    val id: String,
    val hostPattern: String,
    val mediaRegex: String,
    val titleRegex: String? = null,
    val notes: String = ""
)

@Serializable
data class SiteRulesBundle(
    val version: String = "1.0.0",
    val rules: List<SiteRule> = emptyList()
)

/**
 * Multi-strategy media extraction engine:
 * 1. Checks if an isolated yt-dlp runtime executable is installed (via EngineUpdateManager).
 * 2. Parses HLS (.m3u8) master/media playlists for quality options.
 * 3. Parses DASH (.mpd) manifests for video/audio AdaptationSets.
 * 4. Applies independently updatable JSON site-rules.
 * 5. Falls back to HTML/OpenGraph/direct media URL extraction.
 * Never attempts to bypass DRM or access controls.
 */
class MediaExtractorEngine(
    private val httpClient: OkHttpClient = defaultClient(),
    private val enginesDir: File? = null
) {
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var loadedSiteRules: SiteRulesBundle = SiteRulesBundle()

    fun loadSiteRulesFromFile(file: File): Boolean {
        return try {
            if (!file.exists()) return false
            loadedSiteRules = json.decodeFromString<SiteRulesBundle>(file.readText())
            true
        } catch (_: Exception) {
            false
        }
    }

    fun currentSiteRulesVersion(): String = loadedSiteRules.version

    @Volatile
    private var bundledYtDlpReady: Boolean = false

    fun markBundledYtDlpInitialized() {
        bundledYtDlpReady = true
    }

    fun isYtDlpRuntimeAvailable(): Boolean {
        if (bundledYtDlpReady) return true
        val dir = enginesDir ?: return false
        val bin = File(dir, "yt-dlp/active/yt-dlp")
        return bin.exists() && bin.canExecute()
    }

    suspend fun extract(url: String, htmlHint: String? = null): ExtractionResult = withContext(Dispatchers.IO) {
        if (LocalRulesEngine.isLikelyProtectedOrDrm(url)) {
            return@withContext ExtractionResult(
                sourceUrl = url,
                title = LocalRulesEngine.sanitizeFileName(url),
                engineUsed = "drm-guard",
                formats = emptyList(),
                isProtected = true,
                error = "المورد محمي بنظام DRM أو قيود وصول. لا يدعم التطبيق تجاوز الحماية."
            )
        }

        // Strategy 1: Try yt-dlp runtime if installed in isolated engine directory
        if (isYtDlpRuntimeAvailable()) {
            val ytResult = tryExtractWithYtDlp(url)
            if (ytResult != null && (ytResult.formats.isNotEmpty() || ytResult.isProtected)) {
                return@withContext ytResult
            }
        }

        val type = LocalRulesEngine.classifyResource(url)

        // Strategy 2: HLS (.m3u8) playlist parsing
        if (type == ResourceType.STREAM_HLS) {
            return@withContext parseHlsPlaylist(url)
        }

        // Strategy 3: DASH (.mpd) manifest parsing
        if (type == ResourceType.STREAM_DASH) {
            return@withContext parseDashManifest(url)
        }

        // Strategy 4: Direct media URL
        if (type == ResourceType.VIDEO || type == ResourceType.AUDIO || type == ResourceType.PDF || type == ResourceType.IMAGE) {
            val headInfo = fetchHeadMetadata(url)
            val ext = LocalRulesEngine.extractPath(url).substringAfterLast('.', "mp4").take(6)
            return@withContext ExtractionResult(
                sourceUrl = url,
                title = LocalRulesEngine.sanitizeFileName(url, ext),
                engineUsed = "direct-http",
                formats = listOf(
                    MediaFormatOption(
                        formatId = "direct",
                        url = url,
                        label = "مباشر (${ext.uppercase()})",
                        extension = ext,
                        mimeType = headInfo.first,
                        sizeBytes = headInfo.second,
                        hasVideo = type == ResourceType.VIDEO,
                        hasAudio = type == ResourceType.AUDIO || type == ResourceType.VIDEO
                    )
                )
            )
        }

        // Strategy 5: Site-rules + HTML/OpenGraph extraction
        val html = htmlHint ?: fetchBody(url)
        if (html.isNullOrBlank()) {
            return@withContext ExtractionResult(
                sourceUrl = url,
                title = LocalRulesEngine.sanitizeFileName(url),
                engineUsed = "html-extractor",
                formats = emptyList(),
                error = "تعذر قراءة الصفحة أو لا توجد صيغ وسائط متاحة."
            )
        }

        return@withContext extractFromHtml(url, html)
    }

    internal fun parseHlsText(playlistUrl: String, text: String): ExtractionResult {
        if (LocalRulesEngine.isLikelyProtectedOrDrm(playlistUrl, text) && text.contains("SAMPLE-AES", ignoreCase = true)) {
            return ExtractionResult(
                sourceUrl = playlistUrl,
                title = LocalRulesEngine.sanitizeFileName(playlistUrl, "m3u8"),
                engineUsed = "hls-parser",
                formats = emptyList(),
                isProtected = true,
                error = "تدفق HLS مشفر (DRM/SAMPLE-AES) ولا يمكن تنزيله."
            )
        }

        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val formats = mutableListOf<MediaFormatOption>()
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (line.startsWith("#EXT-X-STREAM-INF:")) {
                val attrs = line.removePrefix("#EXT-X-STREAM-INF:")
                val bandwidth = Regex("BANDWIDTH=(\\d+)").find(attrs)?.groupValues?.get(1)?.toLongOrNull()
                val res = Regex("RESOLUTION=(\\d+)x(\\d+)").find(attrs)
                val w = res?.groupValues?.get(1)?.toIntOrNull()
                val h = res?.groupValues?.get(2)?.toIntOrNull()
                val nextUrl = lines.getOrNull(i + 1)
                if (nextUrl != null && !nextUrl.startsWith("#")) {
                    val resolved = resolveUrl(playlistUrl, nextUrl)
                    val label = when {
                        h != null -> "${h}p HLS"
                        bandwidth != null -> "${bandwidth / 1000} kbps HLS"
                        else -> "HLS Stream"
                    }
                    formats.add(
                        MediaFormatOption(
                            formatId = "hls_${w ?: 0}x${h ?: 0}_${bandwidth ?: i}",
                            url = resolved,
                            label = label,
                            extension = "m3u8",
                            mimeType = "application/vnd.apple.mpegurl",
                            width = w,
                            height = h,
                            bandwidth = bandwidth,
                            isStream = true
                        )
                    )
                    i++
                }
            }
            i++
        }

        if (formats.isEmpty() && text.contains("#EXTINF", ignoreCase = true)) {
            formats.add(
                MediaFormatOption(
                    formatId = "hls_media",
                    url = playlistUrl,
                    label = "HLS مباشر (جودة أصلية)",
                    extension = "m3u8",
                    mimeType = "application/vnd.apple.mpegurl",
                    isStream = true
                )
            )
        }

        return ExtractionResult(
            sourceUrl = playlistUrl,
            title = LocalRulesEngine.sanitizeFileName(playlistUrl, "m3u8"),
            engineUsed = "hls-parser",
            formats = formats.sortedByDescending { it.height ?: it.bandwidth?.toInt() ?: 0 }
        )
    }

    internal fun parseDashText(mpdUrl: String, xml: String): ExtractionResult {
        if (xml.contains("ContentProtection", ignoreCase = true) &&
            LocalRulesEngine.isLikelyProtectedOrDrm(mpdUrl, xml)
        ) {
            return ExtractionResult(
                sourceUrl = mpdUrl,
                title = LocalRulesEngine.sanitizeFileName(mpdUrl, "mpd"),
                engineUsed = "dash-parser",
                formats = emptyList(),
                isProtected = true,
                error = "تدفق DASH محمي بـ ContentProtection/DRM."
            )
        }

        val formats = mutableListOf<MediaFormatOption>()
        val repRegex = Regex("<Representation\\s+([^>]+)>", RegexOption.IGNORE_CASE)
        repRegex.findAll(xml).forEachIndexed { idx, match ->
            val attrs = match.groupValues[1]
            val id = Regex("id=\"([^\"]+)\"").find(attrs)?.groupValues?.get(1) ?: "rep_$idx"
            val bandwidth = Regex("bandwidth=\"(\\d+)\"").find(attrs)?.groupValues?.get(1)?.toLongOrNull()
            val width = Regex("width=\"(\\d+)\"").find(attrs)?.groupValues?.get(1)?.toIntOrNull()
            val height = Regex("height=\"(\\d+)\"").find(attrs)?.groupValues?.get(1)?.toIntOrNull()
            val mime = Regex("mimeType=\"([^\"]+)\"").find(attrs)?.groupValues?.get(1) ?: ""
            val isAudio = mime.startsWith("audio/") || (width == null && height == null && mime.isNotEmpty())
            val label = when {
                height != null -> "${height}p DASH"
                isAudio && bandwidth != null -> "صوت ${bandwidth / 1000} kbps"
                bandwidth != null -> "DASH ${bandwidth / 1000} kbps"
                else -> "DASH $id"
            }
            formats.add(
                MediaFormatOption(
                    formatId = id,
                    url = mpdUrl,
                    label = label,
                    extension = "mpd",
                    mimeType = mime.ifBlank { "application/dash+xml" },
                    width = width,
                    height = height,
                    bandwidth = bandwidth,
                    hasVideo = !isAudio,
                    hasAudio = isAudio,
                    isStream = true
                )
            )
        }

        return ExtractionResult(
            sourceUrl = mpdUrl,
            title = LocalRulesEngine.sanitizeFileName(mpdUrl, "mpd"),
            engineUsed = "dash-parser",
            formats = formats.sortedByDescending { it.height ?: it.bandwidth?.toInt() ?: 0 }
        )
    }

    internal fun extractFromHtml(pageUrl: String, html: String): ExtractionResult {
        val formats = mutableListOf<MediaFormatOption>()
        val seen = mutableSetOf<String>()

        val title = Regex("<title[^>]*>([^<]+)</title>", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1)?.trim()
            ?: LocalRulesEngine.sanitizeFileName(pageUrl)

        // Apply updatable site-rules first
        val host = try { URI(pageUrl).host ?: "" } catch (_: Exception) { "" }
        loadedSiteRules.rules
            .filter { runCatching { Regex(it.hostPattern, RegexOption.IGNORE_CASE).containsMatchIn(host) }.getOrDefault(false) }
            .forEach { rule ->
                runCatching {
                    Regex(rule.mediaRegex, RegexOption.IGNORE_CASE).findAll(html).forEach { m ->
                        val raw = m.groupValues.getOrNull(1) ?: m.value
                        val resolved = resolveUrl(pageUrl, raw)
                        if (seen.add(resolved)) {
                            val t = LocalRulesEngine.classifyResource(resolved)
                            formats.add(
                                MediaFormatOption(
                                    formatId = "rule_${rule.id}_${formats.size}",
                                    url = resolved,
                                    label = "قاعدة ${rule.id} (${t.labelAr})",
                                    extension = LocalRulesEngine.extractPath(resolved).substringAfterLast('.', "mp4").take(6),
                                    hasVideo = t == ResourceType.VIDEO || t == ResourceType.STREAM_HLS || t == ResourceType.STREAM_DASH,
                                    hasAudio = t == ResourceType.AUDIO || t == ResourceType.VIDEO,
                                    isStream = t == ResourceType.STREAM_HLS || t == ResourceType.STREAM_DASH
                                )
                            )
                        }
                    }
                }
            }

        // Generic media URL extraction from HTML tags & OpenGraph
        val mediaUrlRegex = Regex(
            "(?:src|href|content)=[\"']([^\"']+\\.(?:mp4|webm|mkv|m3u8|mpd|mp3|m4a|ogg|pdf)(?:\\?[^\"']*)?)[\"']",
            RegexOption.IGNORE_CASE
        )
        mediaUrlRegex.findAll(html).forEach { match ->
            val resolved = resolveUrl(pageUrl, match.groupValues[1])
            if (seen.add(resolved)) {
                val t = LocalRulesEngine.classifyResource(resolved)
                val ext = LocalRulesEngine.extractPath(resolved).substringAfterLast('.', "bin").take(6)
                formats.add(
                    MediaFormatOption(
                        formatId = "html_${formats.size}",
                        url = resolved,
                        label = "${t.labelAr} (${ext.uppercase()})",
                        extension = ext,
                        hasVideo = t == ResourceType.VIDEO || t == ResourceType.STREAM_HLS || t == ResourceType.STREAM_DASH,
                        hasAudio = t == ResourceType.AUDIO || t == ResourceType.VIDEO,
                        isStream = t == ResourceType.STREAM_HLS || t == ResourceType.STREAM_DASH
                    )
                )
            }
        }

        return ExtractionResult(
            sourceUrl = pageUrl,
            title = title,
            engineUsed = if (loadedSiteRules.rules.isNotEmpty()) "site-rules+html" else "html-extractor",
            formats = formats
        )
    }

    private fun parseHlsPlaylist(url: String): ExtractionResult {
        val body = fetchBody(url) ?: return ExtractionResult(
            sourceUrl = url,
            title = LocalRulesEngine.sanitizeFileName(url, "m3u8"),
            engineUsed = "hls-parser",
            formats = emptyList(),
            error = "تعذر تحميل قائمة HLS."
        )
        return parseHlsText(url, body)
    }

    private fun parseDashManifest(url: String): ExtractionResult {
        val body = fetchBody(url) ?: return ExtractionResult(
            sourceUrl = url,
            title = LocalRulesEngine.sanitizeFileName(url, "mpd"),
            engineUsed = "dash-parser",
            formats = emptyList(),
            error = "تعذر تحميل ملف DASH MPD."
        )
        return parseDashText(url, body)
    }

    private fun tryExtractWithYtDlp(url: String): ExtractionResult? {
        if (bundledYtDlpReady) {
            try {
                val info = com.yausername.youtubedl_android.YoutubeDL.getInstance().getInfo(url)
                val formats = info.formats?.mapNotNull { fmt ->
                    val fUrl = fmt.url ?: return@mapNotNull null
                    val ext = fmt.ext ?: "mp4"
                    MediaFormatOption(
                        formatId = fmt.formatId ?: ext,
                        url = fUrl,
                        label = fmt.format ?: "${fmt.height ?: "?"}p ${ext.uppercase()}",
                        extension = ext,
                        width = fmt.width.takeIf { it > 0 },
                        height = fmt.height.takeIf { it > 0 },
                        sizeBytes = fmt.fileSize.takeIf { it > 0L },
                        hasVideo = fmt.vcodec != null && fmt.vcodec != "none",
                        hasAudio = fmt.acodec != null && fmt.acodec != "none"
                    )
                } ?: emptyList()
                return ExtractionResult(
                    sourceUrl = url,
                    title = info.title ?: url,
                    engineUsed = "yt-dlp (bundled)",
                    formats = formats,
                    thumbnailUrl = info.thumbnail,
                    durationSeconds = info.duration.toLong().takeIf { it > 0L }
                )
            } catch (_: Exception) {
                // Fall through to isolated binary or HLS/DASH/HTML extractors
            }
        }
        val bin = File(enginesDir ?: return null, "yt-dlp/active/yt-dlp")
        if (!bin.exists() || !bin.canExecute()) return null
        return try {
            val process = ProcessBuilder(bin.absolutePath, "--dump-json", "--no-playlist", url)
                .redirectErrorStream(false)
                .start()
            val output = process.inputStream.bufferedReader().readText()
            val code = process.waitFor()
            if (code != 0 || output.isBlank()) return null
            // Minimal safe JSON parse from yt-dlp --dump-json
            val title = Regex("\"title\"\\s*:\\s*\"([^\"]+)\"").find(output)?.groupValues?.get(1) ?: url
            val directUrl = Regex("\"url\"\\s*:\\s*\"(https?://[^\"]+)\"").find(output)?.groupValues?.get(1)
            val ext = Regex("\"ext\"\\s*:\\s*\"([^\"]+)\"").find(output)?.groupValues?.get(1) ?: "mp4"
            val formats = if (directUrl != null) {
                listOf(
                    MediaFormatOption(
                        formatId = "ytdlp_best",
                        url = directUrl,
                        label = "yt-dlp (${ext.uppercase()})",
                        extension = ext
                    )
                )
            } else emptyList()
            ExtractionResult(
                sourceUrl = url,
                title = title,
                engineUsed = "yt-dlp",
                formats = formats
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchHeadMetadata(url: String): Pair<String, Long?> {
        return try {
            val req = Request.Builder().url(url).head().build()
            httpClient.newCall(req).execute().use { resp ->
                val mime = resp.header("Content-Type")?.substringBefore(';')?.trim() ?: ""
                val len = resp.header("Content-Length")?.toLongOrNull()
                mime to len
            }
        } catch (_: Exception) {
            "" to null
        }
    }

    private fun fetchBody(url: String): String? {
        return try {
            val req = Request.Builder().url(url).get().build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                resp.body?.string()
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun resolveUrl(base: String, relative: String): String {
        return try {
            URI(base).resolve(relative).toString()
        } catch (_: Exception) {
            relative
        }
    }

    companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }
}
