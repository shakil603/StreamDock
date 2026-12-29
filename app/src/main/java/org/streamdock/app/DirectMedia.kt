package org.streamdock.app

import java.net.URI
import java.net.URLDecoder
import java.util.Locale

/**
 * URLs that *are* the media file, with no page/extractor in between — e.g.
 * `https://cdn.example.com/movie.mp4`, `https://host/song.mp3?dl=1`, an `.m3u8`
 * playlist link. Those used to be sent to yt-dlp like any other page, which
 * often failed (or picked a different format than the file the user pasted).
 *
 * A direct file needs no extraction: it can be played as-is and downloaded
 * byte-for-byte. HLS playlists are playable directly too, but downloading one
 * still goes through yt-dlp, which knows how to fetch and mux the segments.
 */
object DirectMedia {
    private val videoKinds = mapOf(
        "mp4" to OutputKind.MP4, "m4v" to OutputKind.MP4, "mov" to OutputKind.MP4,
        // No MKV kind exists; the container sniff in TransferWorker renames the
        // saved document to its true extension after the download.
        "mkv" to OutputKind.MP4, "webm" to OutputKind.WEBM
    )
    private val audioKinds = mapOf(
        "mp3" to OutputKind.MP3, "m4a" to OutputKind.M4A, "aac" to OutputKind.M4A,
        "ogg" to OutputKind.M4A, "opus" to OutputKind.M4A,
        "flac" to OutputKind.MP3, "wav" to OutputKind.MP3
    )

    private fun pathOf(url: String): String =
        runCatching { URI(url).path }.getOrNull().orEmpty()

    /** Lowercase file extension of the URL path (query/fragment excluded), or "". */
    fun extensionOf(url: String): String {
        val name = pathOf(url).substringAfterLast('/').lowercase(Locale.US)
        return if (name.contains('.')) name.substringAfterLast('.') else ""
    }

    /** The output kind a direct progressive file should be saved as, or null
     *  when the URL is not a direct audio/video file (pages, HLS, …). */
    fun kindOf(url: String): OutputKind? =
        videoKinds[extensionOf(url)] ?: audioKinds[extensionOf(url)]

    fun isDirectFile(url: String): Boolean = kindOf(url) != null

    fun isAudio(url: String): Boolean = extensionOf(url) in audioKinds

    fun isHls(url: String): Boolean =
        extensionOf(url) == "m3u8" || pathOf(url).lowercase(Locale.US).contains(".m3u8")

    /** True for anything that can be played/downloaded without an extractor. */
    fun isPlayableDirect(url: String): Boolean = isDirectFile(url) || isHls(url)

    /** Human-readable title from the file name in the URL path. */
    fun displayTitle(url: String): String {
        val decoded = runCatching {
            URLDecoder.decode(pathOf(url).substringAfterLast('/'), "UTF-8")
        }.getOrNull().orEmpty()
        return decoded.substringBeforeLast('.', decoded).trim().ifBlank { "Media file" }
    }

    /** Sheet row label. Audio files start with "Audio" so the sheet puts them
     *  in the Music section, exactly like engine audio streams. */
    fun label(url: String): String {
        val ext = extensionOf(url).uppercase(Locale.US)
        return when {
            isHls(url) -> "HLS stream"
            isAudio(url) -> "Audio · $ext"
            else -> "Direct file · $ext"
        }
    }
}
