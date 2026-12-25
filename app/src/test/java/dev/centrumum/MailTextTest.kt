package dev.centrumum

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MailTextTest {
    @Test
    fun previewWithoutMarkup() {
        assertEquals("Hello marwei The gift", plainPreview("<!-- Welcome --> Hello marwei <!-- End -->  <!-- Intro --> The gift <!-- En"))
        assertEquals("", plainPreview("<!doctype html> <html xmlns=\"x\"> <head>     <title>Guide</title>     <meta http-equiv=\"Con"))
        assertEquals("Hi there", plainPreview("<html><head><title>x</title></head><body><p>Hi<br/>there</p><a href=\"htt"))
    }

    @Test
    fun previewKeepsOrdinaryText() {
        for (text in listOf("a < b, I <3 it", "Jan <jan@a.example> wrote", "See <https://a.example/x> now", "two  spaces")) assertEquals(text, plainPreview(text))
    }

    @Test
    fun spacesInPlainText() = assertEquals("   a\n&nbsp;", plainText(" &nbsp; a<br />\n&amp;nbsp;"))

    @Test
    fun pageIgnoresTheMailsOwnViewport() {
        val page = mailPage(MailBody(true, "<META content='width=device-width, initial-scale=1.0' name='viewport'><meta charset=\"utf-8\"><p>viewport</p>", emptyList(), emptyList()), pictures = true)
        assertFalse("initial-scale" in page)
        assertTrue("<meta charset=\"utf-8\"><p>viewport</p>" in page)
    }

    @Test
    fun onlyBlockedPicturesAreCapped() {
        val body = MailBody(true, "<img src=\"https://a.example/a.png\">", emptyList(), emptyList())
        assertTrue("100vw" in mailPage(body, pictures = false))
        assertFalse("100vw" in mailPage(body, pictures = true))
    }
}
