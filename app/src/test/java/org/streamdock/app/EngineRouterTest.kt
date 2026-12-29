package org.streamdock.app

import org.junit.Assert.*
import org.junit.Test

/** The hard engine boundary: YouTube -> NewPipe only, everything else -> yt-dlp (Python) only. */
class EngineRouterTest {
    @Test fun youtubeHostsUseNewPipeOnly() {
        val urls = listOf(
            "https://www.youtube.com/watch?v=abc",
            "https://youtube.com/watch?v=abc",
            "https://m.youtube.com/watch?v=abc",
            "https://music.youtube.com/watch?v=abc",
            "https://youtu.be/abc",
            "https://www.youtube-nocookie.com/embed/abc",
            "https://youtube-nocookie.com/embed/abc"
        )
        urls.forEach { assertTrue("$it must be YouTube", EngineRouter.isYouTube(it)) }
        urls.forEach { assertEquals("$it must route to NewPipe", Engine.NEWPIPE, EngineRouter.engineFor(it)) }
    }

    @Test fun otherPlatformsUseYtDlpOnly() {
        val urls = listOf(
            "https://www.facebook.com/watch/?v=1",
            "https://www.instagram.com/reel/abc/",
            "https://www.tiktok.com/@user/video/1",
            "https://x.com/user/status/1",
            "https://soundcloud.com/artist/track",
            "https://vimeo.com/12345",
            "https://www.dailymotion.com/video/x123",
            "https://notyoutube.com/watch?v=abc",
            "https://youtube.com.evil.example/watch?v=abc",
            "https://fakeyoutube.com/watch?v=abc"
        )
        urls.forEach { assertFalse("$it must NOT be YouTube", EngineRouter.isYouTube(it)) }
        urls.forEach { assertEquals("$it must route to yt-dlp", Engine.YTDLP, EngineRouter.engineFor(it)) }
    }

    @Test fun bareUrlsAreNormalized() {
        assertEquals("https://youtube.com/watch?v=abc", EngineRouter.urlOrNull("youtube.com/watch?v=abc"))
        assertEquals("https://example.com/video", EngineRouter.urlOrNull("http://example.com/video"))
        assertEquals("https://example.com/video", EngineRouter.urlOrNull("https://example.com/video"))
        assertNull(EngineRouter.urlOrNull("some search phrase"))
        assertNull(EngineRouter.urlOrNull(""))
        assertTrue(EngineRouter.looksLikeBareUrl("vimeo.com/123"))
        assertFalse(EngineRouter.looksLikeBareUrl("hello world"))
    }

    @Test fun problemReportIsCopyableAndRedacted() {
        val report = ProblemReport.build(
            appVersion = "1.9.0",
            device = "Test Device",
            androidRelease = "14",
            sdkInt = 34,
            abis = listOf("arm64-v8a"),
            stage = "Link analysis failed",
            sourceUrl = "https://www.youtube.com/watch?v=abc",
            engine = "NewPipe",
            error = IllegalStateException("failed at https://media.example/x?token=secret"),
            recentLog = "Authorization: Bearer secret\nCookie=session123\nplain log line"
        )
        assertTrue(report.contains("StreamDock problem report"))
        assertTrue(report.contains("Link analysis failed"))
        assertTrue(report.contains("youtube.com"))
        assertFalse("secrets must be redacted", report.contains("secret"))
        assertFalse("session cookies must be redacted", report.contains("session123"))
        assertFalse("raw media URLs must be redacted", report.contains("media.example"))
    }
}
