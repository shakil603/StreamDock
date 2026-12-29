package org.streamdock.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectMediaTest {
    @Test fun videoFilesMapToKinds() {
        assertEquals(OutputKind.MP4, DirectMedia.kindOf("https://cdn.example.com/movie.mp4"))
        assertEquals(OutputKind.MP4, DirectMedia.kindOf("https://cdn.example.com/movie.MP4?token=abc"))
        assertEquals(OutputKind.MP4, DirectMedia.kindOf("https://cdn.example.com/clip.mov"))
        assertEquals(OutputKind.MP4, DirectMedia.kindOf("https://cdn.example.com/clip.mkv"))
        assertEquals(OutputKind.WEBM, DirectMedia.kindOf("https://cdn.example.com/clip.webm?dl=1"))
        assertTrue(DirectMedia.isDirectFile("https://cdn.example.com/movie.mp4"))
        assertFalse(DirectMedia.isAudio("https://cdn.example.com/movie.mp4"))
    }

    @Test fun audioFilesMapToKinds() {
        assertEquals(OutputKind.MP3, DirectMedia.kindOf("https://cdn.example.com/song.mp3"))
        assertEquals(OutputKind.M4A, DirectMedia.kindOf("https://cdn.example.com/song.m4a"))
        assertEquals(OutputKind.M4A, DirectMedia.kindOf("https://cdn.example.com/song.aac"))
        assertEquals(OutputKind.MP3, DirectMedia.kindOf("https://cdn.example.com/song.flac"))
        assertTrue(DirectMedia.isAudio("https://cdn.example.com/song.ogg"))
        assertTrue(DirectMedia.isAudio("https://cdn.example.com/song.opus"))
    }

    @Test fun hlsIsPlayableButNotDirectDownloadable() {
        val url = "https://cdn.example.com/live/master.m3u8?session=1"
        assertNull(DirectMedia.kindOf(url))
        assertFalse(DirectMedia.isDirectFile(url))
        assertTrue(DirectMedia.isHls(url))
        assertTrue(DirectMedia.isPlayableDirect(url))
        assertEquals("HLS stream", DirectMedia.label(url))
    }

    @Test fun pagesAndQueryFilenamesAreNotDirectFiles() {
        assertNull(DirectMedia.kindOf("https://www.youtube.com/watch?v=plot.mp4"))
        assertNull(DirectMedia.kindOf("https://example.com/watch?v=movie.mp4"))
        assertFalse(DirectMedia.isPlayableDirect("https://example.com/watch?v=movie.mp4"))
        assertEquals("", DirectMedia.extensionOf("https://example.com/noextension"))
    }

    @Test fun labelsAndTitles() {
        assertEquals("Audio · MP3", DirectMedia.label("https://cdn.example.com/song.mp3"))
        assertEquals("Direct file · MP4", DirectMedia.label("https://cdn.example.com/movie.mp4"))
        assertEquals("My Song", DirectMedia.displayTitle("https://cdn.example.com/My%20Song.mp3?x=1"))
        assertEquals("movie", DirectMedia.displayTitle("https://cdn.example.com/movie.mp4"))
        assertEquals("Media file", DirectMedia.displayTitle("https://cdn.example.com/"))
    }
}
