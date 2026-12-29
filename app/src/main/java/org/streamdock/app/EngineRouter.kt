package org.streamdock.app

import java.net.URI
import java.util.Locale

/** Which extraction engine is allowed to handle a link.
 *
 * Product rule (hard boundary, not a preference):
 *  - YouTube links are handled **only** by NewPipe. If NewPipe cannot extract a
 *    YouTube link, the operation fails with a copyable problem report — it never
 *    silently falls back to yt-dlp.
 *  - Every other platform is handled **only** by the Python library (yt-dlp,
 *    bundled through youtubedl-android). NewPipe is never invoked for them,
 *    even for services NewPipe also supports (SoundCloud, Bandcamp, …).
 */
enum class Engine(val label: String) {
    NEWPIPE("NewPipe"),
    YTDLP("yt-dlp (Python)")
}

object EngineRouter {
    /** Hosts that belong to YouTube. Matched exactly or as a parent domain,
     *  so `www.youtube.com`, `m.youtube.com`, `music.youtube.com`,
     *  `youtu.be`, `www.youtube-nocookie.com`, … all count. */
    private val youtubeHosts = setOf(
        "youtube.com",
        "youtu.be",
        "youtube-nocookie.com",
        "googlevideo.com"
    )

    fun hostOf(raw: String): String =
        runCatching { URI(raw.trim()).host?.lowercase(Locale.US).orEmpty() }.getOrDefault("")

    fun isYouTube(raw: String): Boolean {
        val host = hostOf(raw)
        if (host.isBlank()) return false
        return youtubeHosts.any { host == it || host.endsWith(".$it") }
    }

    /** The one and only routing decision used by analysis and by downloads. */
    fun engineFor(raw: String): Engine = if (isYouTube(raw)) Engine.NEWPIPE else Engine.YTDLP

    /** A bare domain typed/pasted without a scheme, e.g. `youtube.com/watch?v=…`. */
    fun looksLikeBareUrl(raw: String): Boolean {
        val value = raw.trim()
        if (value.isEmpty() || value.any { it.isWhitespace() }) return false
        if (value.startsWith("http://", true) || value.startsWith("https://", true)) return false
        val host = value.substringBefore('/').substringBefore('?').substringBefore('#')
        return host.contains('.') && host.substringAfterLast('.').length >= 2
    }

    /** Normalize user input into either an HTTPS URL or a plain search phrase.
     * Returns the URL when [raw] is (or looks like) a link, otherwise null. */
    fun urlOrNull(raw: String): String? {
        val value = raw.trim()
        return when {
            value.startsWith("https://", true) -> value
            value.startsWith("http://", true) -> "https://" + value.substring(7)
            looksLikeBareUrl(value) -> "https://$value"
            else -> null
        }
    }
}
