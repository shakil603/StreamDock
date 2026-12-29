package org.streamdock.app

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class MediaSizeProberTest {
    private lateinit var server: MockWebServer

    @Before fun setup() {
        server = MockWebServer()
        server.start()
    }

    @After fun close() {
        server.shutdown()
    }

    private fun details(vararg previews: PreviewStream) = MediaDetails(
        source = "https://example.com/watch", title = "Title", author = "Author",
        duration = 60L, thumbnail = null, engine = "test", previews = previews.toList()
    )

    private fun ranged(total: Long) = MockResponse().setResponseCode(206)
        .setHeader("Content-Type", "video/mp4")
        .setHeader("Content-Range", "bytes 0-0/$total")
        .setBody("x")

    @Test fun rangedRequestMeasuresRealSize() {
        server.enqueue(ranged(12345L))
        val url = server.url("/media").toString()
        val resolved = runBlocking {
            MediaSizeProber.resolve(details(PreviewStream("720p", url, fileSize = 999L)))
        }
        assertEquals(12345L, resolved.previews.single().fileSize)
        assertEquals("bytes=0-0", server.takeRequest().getHeader("Range"))
    }

    @Test fun adaptivePreviewSumsVideoAndAudioSizes() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.path == "/audio") ranged(222L) else ranged(111L)
        }
        val video = server.url("/video").toString()
        val audio = server.url("/audio").toString()
        val resolved = runBlocking {
            MediaSizeProber.resolve(
                details(PreviewStream("720p adaptive", video, audioUrl = audio, fileSize = 1L))
            )
        }
        assertEquals(333L, resolved.previews.single().fileSize)
    }

    @Test fun headFallbackWhenRangeIsRefused() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.method == "HEAD") {
                    MockResponse().setResponseCode(200).setHeader("Content-Length", "777")
                } else {
                    MockResponse().setResponseCode(403)
                }
        }
        val url = server.url("/media").toString()
        val resolved = runBlocking {
            MediaSizeProber.resolve(details(PreviewStream("720p", url, fileSize = 999L)))
        }
        assertEquals(777L, resolved.previews.single().fileSize)
    }

    @Test fun playlistsAreNotProbed() {
        val url = server.url("/live/master.m3u8").toString()
        val resolved = runBlocking {
            MediaSizeProber.resolve(details(PreviewStream("HLS stream", url, fileSize = 999L)))
        }
        assertEquals(999L, resolved.previews.single().fileSize)
        assertEquals(0, server.requestCount)
    }

    @Test fun unmeasurableStreamKeepsEstimatedSize() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setResponseCode(500)
        }
        val url = server.url("/media").toString()
        val resolved = runBlocking {
            MediaSizeProber.resolve(details(PreviewStream("720p", url, fileSize = 999L)))
        }
        assertEquals(999L, resolved.previews.single().fileSize)
    }
}
