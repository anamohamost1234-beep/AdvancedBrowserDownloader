package com.localbrowser.downloader.engines.detection

import com.localbrowser.downloader.core.model.DetectedResource
import com.localbrowser.downloader.core.rules.LocalRulesEngine
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
private data class RawJsResource(
    val url: String,
    val title: String = "",
    val mimeType: String = "",
    val tag: String = ""
)

object ResourceDetector {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Lightweight DOM scanner JavaScript injected into WebView.
     * Detects <video>, <audio>, <source>, <img> (including lazy data-src), and downloadable <a> links.
     */
    const val DOM_SCAN_JS: String = """
        (function() {
            var results = [];
            var seen = {};
            function add(url, title, mime, tag) {
                if (!url || typeof url !== 'string') return;
                if (url.startsWith('data:') || url.startsWith('blob:') || url.startsWith('javascript:')) return;
                try { url = new URL(url, window.location.href).href; } catch (e) { return; }
                if (seen[url]) return;
                seen[url] = true;
                results.push({ url: url, title: (title || '').trim(), mimeType: mime || '', tag: tag || '' });
            }
            document.querySelectorAll('video, audio').forEach(function(el) {
                add(el.currentSrc || el.src || el.getAttribute('data-src'), el.title || el.getAttribute('aria-label') || document.title, el.getAttribute('type') || '', el.tagName);
                el.querySelectorAll('source').forEach(function(s) {
                    add(s.src || s.getAttribute('data-src'), el.title || document.title, s.type || '', 'SOURCE');
                });
            });
            document.querySelectorAll('img').forEach(function(img) {
                var u = img.currentSrc || img.src || img.getAttribute('data-src') || img.getAttribute('data-lazy-src');
                if (u) add(u, img.alt || img.title || 'image', 'image/*', 'IMG');
            });
            document.querySelectorAll('a[href]').forEach(function(a) {
                var h = a.href || '';
                if (/\.(mp4|mkv|webm|m3u8|mpd|mp3|m4a|ogg|wav|pdf|doc|docx|xls|xlsx|ppt|pptx|zip|rar|7z|tar|gz)(\?|$|#)/i.test(h)) {
                    add(h, a.textContent || a.title || h.split('/').pop(), '', 'A');
                }
            });
            return JSON.stringify(results.slice(0, 300));
        })();
    """

    fun parseJsScanResult(rawJson: String?, sourcePageUrl: String): List<DetectedResource> {
        if (rawJson.isNullOrBlank() || rawJson == "null") return emptyList()
        val unescaped = if (rawJson.startsWith("\"") && rawJson.endsWith("\"")) {
            runCatching { json.decodeFromString<String>(rawJson) }.getOrDefault(rawJson)
        } else {
            rawJson
        }
        val items = runCatching {
            json.decodeFromString<List<RawJsResource>>(unescaped)
        }.getOrDefault(emptyList())

        return items.mapNotNull { raw ->
            if (raw.url.isBlank()) return@mapNotNull null
            val type = LocalRulesEngine.classifyResource(raw.url, raw.mimeType)
            val isDrm = LocalRulesEngine.isLikelyProtectedOrDrm(raw.url, raw.mimeType)
            DetectedResource(
                url = raw.url,
                title = raw.title.ifBlank { LocalRulesEngine.sanitizeFileName(raw.url) },
                mimeType = raw.mimeType,
                type = type,
                sourcePageUrl = sourcePageUrl,
                isProtectedOrDrm = isDrm,
                protectionNote = if (isDrm) "مورد محمي (DRM/قيود وصول)" else null
            )
        }
    }

    fun fromInterceptedRequest(url: String, mimeType: String, pageUrl: String): DetectedResource? {
        val type = LocalRulesEngine.classifyResource(url, mimeType)
        if (type == com.localbrowser.downloader.core.model.ResourceType.OTHER) return null
        val isDrm = LocalRulesEngine.isLikelyProtectedOrDrm(url, mimeType)
        return DetectedResource(
            url = url,
            title = LocalRulesEngine.sanitizeFileName(url),
            mimeType = mimeType,
            type = type,
            sourcePageUrl = pageUrl,
            isProtectedOrDrm = isDrm,
            protectionNote = if (isDrm) "مورد محمي (DRM/قيود وصول)" else null
        )
    }
}
