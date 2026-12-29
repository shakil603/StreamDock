package org.streamdock.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Turns the engine's *estimated* stream sizes into *measured* ones.
 *
 * NewPipe reports size as `bitrate × duration`, and yt-dlp frequently leaves
 * `filesize` empty for non-YouTube hosts — so the quality sheet can show a
 * guessed number or nothing at all for a video or audio file. Before the user
 * picks a quality we ask each real media URL for its true length with a tiny
 * ranged request (`Range: bytes=0-0`). The server answers
 * `Content-Range: bytes 0-0/<TOTAL>`, which is the exact file size without
 * downloading the body. A HEAD request is used as a fallback when the server
 * does not honour ranges.
 *
 * Anything that cannot be measured keeps its existing (estimated) value, so the
 * sheet never shows a worse number than before. A probe failure is never fatal.
 */
object MediaSizeProber {
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(false)
        .build()

    private val RANGE = Regex("""bytes\s+\d+-\d+/(\d+)""", RegexOption.IGNORE_CASE)

    /**
     * Resolve real byte sizes for every preview stream. Adaptive streams that
     * carry separate video + audio URLs get the sum of both parts. All probes
     * run concurrently; the call waits for every stream before returning.
     */
    suspend fun resolve(details: MediaDetails): MediaDetails = coroutineScope {
        val updated = details.previews.map { preview ->
            async(Dispatchers.IO) { resolvePreview(preview) }
        }.awaitAll()
        details.copy(previews = updated)
    }

    private fun resolvePreview(preview: PreviewStream): PreviewStream {
        val parts = buildList {
            if (preview.url.isNotBlank()) add(preview.url to preview.headers)
            val a = preview.audioUrl
            if (!a.isNullOrBlank() && a != preview.url) add(a to preview.audioHeaders)
        }
        if (parts.isEmpty()) return preview
        val total = parts.sumOf { (url, headers) -> probeOne(url, headers) }
        return if (total > 0) preview.copy(fileSize = total) else preview
    }

    private fun probeOne(url: String, headers: Map<String, String>): Long {
        if (url.isBlank()) return 0L
        // A playlist/manifest is not the media file: its byte length would be
        // reported as the "file size", which is nonsense. Keep the estimate.
        val ext = DirectMedia.extensionOf(url)
        if (ext == "m3u8" || ext == "mpd") return 0L
        return rangeSize(url, headers) ?: headSize(url, headers) ?: 0L
    }

    /** A `Range: bytes=0-0` request is the most reliable way to learn the true
     *  total: a 206 (or even 416) answer carries it in `Content-Range`. */
    private fun rangeSize(url: String, headers: Map<String, String>): Long? = runCatching {
        val req = Request.Builder().url(url)
            .header("Range", "bytes=0-0")
            .header("Accept-Encoding", "identity")
        headers.forEach { (k, v) ->
            if (!k.equals("Range", true) && !k.equals("Accept-Encoding", true)) req.header(k, v)
        }
        client.newCall(req.build()).execute().use { resp ->
            when {
                resp.code == 416 -> resp.header("Content-Range")?.let { parseTotal(it) }
                resp.code in 200..299 ->
                    resp.header("Content-Range")?.let { parseTotal(it) }
                        ?: resp.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0 }
                else -> null
            }
        }
    }.getOrNull()

    /** Some servers ignore Range but still report the size on HEAD. */
    private fun headSize(url: String, headers: Map<String, String>): Long? = runCatching {
        val req = Request.Builder().url(url).head()
        headers.forEach { (k, v) -> req.header(k, v) }
        client.newCall(req.build()).execute().use { resp ->
            resp.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0 }
        }
    }.getOrNull()

    private fun parseTotal(contentRange: String): Long? =
        RANGE.find(contentRange)?.groupValues?.get(1)?.toLongOrNull()?.takeIf { it > 0 }
}
