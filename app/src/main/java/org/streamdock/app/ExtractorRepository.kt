package org.streamdock.app

import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem

/**
 * Link analysis with a hard engine boundary (see [EngineRouter]):
 *  - YouTube  -> NewPipe **only**. A NewPipe failure is reported, never masked
 *    by silently switching to yt-dlp.
 *  - Anything else -> yt-dlp (the bundled Python library) **only**. NewPipe is
 *    never invoked for non-YouTube platforms.
 *
 * [directYtDlp] is kept for source compatibility with older callers but can no
 * longer cross the boundary: for a YouTube link NewPipe is still used, and for
 * other links yt-dlp was already the only engine.
 */
class ExtractorRepository(private val app: DockApp) {

    fun extract(raw: String, directYtDlp: Boolean = false): MediaDetails {
        val url = InputPolicy.validate(raw)
        // A URL that *is* a media file (.mp4/.mp3/.m3u8/…) needs no extractor at
        // all: play it and download it byte-for-byte (see DirectMedia). YouTube
        // links never take this shortcut — the engine boundary below stays hard.
        if (!EngineRouter.isYouTube(url) && DirectMedia.isPlayableDirect(url)) {
            Diagnostics.stage("Analysis: direct media file (no extraction needed)")
            return MediaDetails(
                source = url,
                title = DirectMedia.displayTitle(url),
                author = EngineRouter.hostOf(url).ifBlank { "Direct file" },
                duration = 0L, thumbnail = null, engine = "Direct file",
                previews = listOf(PreviewStream(DirectMedia.label(url), url)),
                notice = "Direct media file — played and downloaded exactly as linked."
            )
        }
        return when (EngineRouter.engineFor(url)) {
            Engine.NEWPIPE -> extractYouTube(url)
            Engine.YTDLP -> extractWithYtDlp(url, "Analyzed with yt-dlp (Python) — the engine for non-YouTube platforms.")
        }
    }

    /** Plain-text search. Search is a YouTube feature in this app, so it goes
     * through NewPipe search and then analyzes the top video result. */
    fun searchYouTube(query: String): MediaDetails {
        val phrase = query.trim()
        require(phrase.isNotEmpty()) { "Enter a link or a search phrase." }
        Diagnostics.stage("Search: NewPipe YouTube search")
        val firstUrl = EngineBoundary.call("NewPipe") {
            app.initPipe()
            val service = NewPipe.getService("YouTube")
            val search = SearchInfo.getInfo(service, service.getSearchQHFactory().fromQuery(phrase))
            search.relatedItems.filterIsInstance<StreamInfoItem>().firstOrNull()?.url
        }
        val url = firstUrl?.takeIf { it.startsWith("https://") }
            ?: throw IllegalStateException("No YouTube video was found for \"$phrase\". Try a different search or paste the video link.")
        return extractYouTube(InputPolicy.validate(url))
    }

    private fun extractYouTube(url: String): MediaDetails {
        val details = try {
            Diagnostics.stage("Analysis: YouTube link -> NewPipe (only engine for YouTube)")
            EngineBoundary.call("NewPipe") { extractWithNewPipe(url) }
        } catch (e: CancellationException) { throw e
        } catch (e: InterruptedException) { throw e
        } catch (e: Exception) {
            // No yt-dlp fallback for YouTube — report the real NewPipe failure.
            Diagnostics.error("NewPipe failed for a YouTube link (no fallback by design)", e)
            throw ExtractionFailedException(
                "NewPipe could not read this YouTube link: ${e.message.orEmpty().take(300).ifBlank { e.javaClass.simpleName }}",
                e
            )
        }
        if (details.previews.isEmpty()) {
            val e = IllegalStateException("NewPipe returned no downloadable streams for this YouTube link (it may be live, private, or age-restricted).")
            Diagnostics.error("NewPipe returned no streams for a YouTube link", e)
            throw ExtractionFailedException(e.message.orEmpty(), e)
        }
        Diagnostics.stage("Analysis: NewPipe success")
        return details
    }

    private fun extractWithNewPipe(url: String): MediaDetails {
        app.initPipe()
        val service = NewPipe.getServiceByUrl(url)
        val info = StreamInfo.getInfo(service, url)
        val audio = info.audioStreams.filter { it.isUrl }
        val durationSec = info.duration.coerceAtLeast(0L).toDouble()
        fun approxSize(kbps: Int): Long {
            if (kbps <= 0 || durationSec <= 0.0) return 0L
            // Keep the calculation explicitly Double until the final conversion. Mixing
            // Long and Int literals here makes Kotlin infer Number & Comparable<*> and
            // the APK build fails instead of producing the estimated byte count.
            return ((kbps.toDouble() * 1000.0 * durationSec) / 8.0)
                .toLong()
                .coerceAtLeast(0L)
        }

        val previews = info.videoStreams.filter { it.isUrl }.map {
            val size = approxSize(it.bitrate)
            PreviewStream("${it.resolution} · ${it.format?.name ?: "Video"}", it.content,
                fileSize = size, bitrate = it.bitrate)
        } + info.videoOnlyStreams.filter { it.isUrl && audio.isNotEmpty() }.map {
            val size = approxSize(it.bitrate) + approxSize(audio.first().averageBitrate)
            PreviewStream("${it.resolution} · adaptive", it.content, audio.first().content,
                fileSize = size, bitrate = it.bitrate + audio.first().averageBitrate)
        } + audio.map {
            val size = approxSize(it.averageBitrate)
            PreviewStream("Audio · ${it.averageBitrate} kbps", it.content,
                fileSize = size, bitrate = it.averageBitrate)
        }
        return MediaDetails(url, info.name, info.uploaderName, info.duration,
            info.thumbnails.firstOrNull()?.url, "NewPipe", previews)
    }

    private fun extractWithYtDlp(url: String, notice: String): MediaDetails = EngineBoundary.call("yt-dlp") {
        Diagnostics.stage("Analysis: non-YouTube link -> yt-dlp (Python) (only engine for other platforms)")
        app.initNative()
        Diagnostics.stage("Analysis: yt-dlp extracting")
        val request = YoutubeDLRequest(url)
        request.addOption("--no-playlist")
        request.addOption("--skip-download")
        request.addOption("--dump-single-json")
        request.addOption("--socket-timeout", "25")
        request.addOption("--retries", "5")
        // No YouTube-specific extractor arguments here: this path never handles YouTube.
        request.addOption("-f", "best/bestvideo+bestaudio")
        val result = YoutubeDL.getInstance().execute(request)
        val json = JSONObject(result.out)
        fun headers(obj: JSONObject): Map<String, String> {
            val h = obj.optJSONObject("http_headers") ?: json.optJSONObject("http_headers") ?: return emptyMap()
            return h.keys().asSequence().associateWith { h.getString(it) }
        }
        val previews = mutableListOf<PreviewStream>()
        val direct = json.optString("url")
        if (direct.startsWith("https://")) previews += PreviewStream("Best available", direct, headers = headers(json))
        val requested = json.optJSONArray("requested_formats")
        if (previews.isEmpty() && requested != null) {
            val parts = (0 until requested.length()).map { requested.getJSONObject(it) }
            val video = parts.firstOrNull { it.optString("vcodec", "none") != "none" }
            val audio = parts.firstOrNull { it.optString("vcodec", "none") == "none" }
            if (video != null) previews += PreviewStream("Best adaptive", video.getString("url"),
                audio?.optString("url"), headers(video), audio?.let { headers(it) } ?: emptyMap())
        }
        val formats = json.optJSONArray("formats")
        if (formats != null) for (i in 0 until formats.length()) {
            val f = formats.getJSONObject(i)
            if (f.optBoolean("has_drm") || !f.optString("url").startsWith("https://")) continue
            val hasVideo = f.optString("vcodec", "none") != "none"
            val hasAudio = f.optString("acodec", "none") != "none"
            val fileSize = f.optLong("filesize").coerceAtLeast(0L).let {
                if (it <= 0) f.optLong("filesize_approx").coerceAtLeast(0L) else it
            }
            val bitrate = f.optInt("abr").let { if (it > 0) it else f.optInt("tbr") }
            if (hasAudio) previews += PreviewStream(
                if (hasVideo) "${f.optInt("height")}p · ${f.optString("ext")}" else "Audio · ${f.optString("ext")}",
                f.getString("url"), headers = headers(f), fileSize = fileSize, bitrate = bitrate)
        }
        if (previews.isEmpty()) {
            throw ExtractionFailedException(
                "yt-dlp (Python) found no downloadable stream for this link. The site may require login, or the link may be expired/private.",
                null
            )
        }
        Diagnostics.stage("Analysis: yt-dlp success")
        MediaDetails(url, json.optString("title", "Untitled"), json.optString("uploader", "Unknown"),
            json.optDouble("duration", 0.0).toLong(), json.optString("thumbnail"), "yt-dlp", previews.distinctBy { it.url }, notice)
    }
}

/** An extraction failure whose report is shown (and copyable) inside the app. */
class ExtractionFailedException(message: String, cause: Throwable?) : Exception(message, cause)
