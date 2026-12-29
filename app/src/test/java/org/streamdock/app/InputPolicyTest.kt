package org.streamdock.app
import org.junit.Assert.*
import org.junit.Test
class InputPolicyTest {
    @Test fun acceptsHttps() { assertEquals("https://youtu.be/test", InputPolicy.validate(" https://youtu.be/test ")) }
    @Test(expected = IllegalArgumentException::class) fun rejectsLocalFiles() { InputPolicy.validate("file:///etc/passwd") }
    @Test(expected = IllegalArgumentException::class) fun rejectsCredentials() { InputPolicy.validate("https://user:pass@example.org/video") }
    @Test(expected = IllegalArgumentException::class) fun rejectsPlainHttp() { InputPolicy.validate("http://example.org/video") }
    @Test fun mp4KeepsContainerAndCap() {
        assertEquals("bestvideo[ext=mp4][height<=720]+bestaudio[ext=m4a]/bestvideo[ext=mp4][height<=720]+bestaudio/best[ext=mp4][height<=720]/bestvideo[height<=720]+bestaudio/best[height<=720]/best", InputPolicy.formatSelector(OutputKind.MP4, 720))
    }
    @Test fun selectorsFallBackBeyondExactContainer() {
        // Sites that only offer WebM/Matroska (or no capped progressive file) must still download.
        val mp4 = InputPolicy.formatSelector(OutputKind.MP4, 720)
        assertTrue(mp4.contains("/bestvideo[height<=720]+bestaudio"))
        assertTrue(mp4.endsWith("/best"))
        val webm = InputPolicy.formatSelector(OutputKind.WEBM, 480)
        assertTrue(webm.startsWith("bestvideo[ext=webm][height<=480]+bestaudio[ext=webm]"))
        assertTrue(webm.endsWith("/best"))
    }
    @Test fun audioHasNoHeightLimit() { assertEquals("bestaudio/best", InputPolicy.formatSelector(OutputKind.MP3, 480)) }
    @Test fun bestHasNoHeightLimit() { assertFalse(InputPolicy.formatSelector(OutputKind.WEBM, 0).contains("height")) }
}
