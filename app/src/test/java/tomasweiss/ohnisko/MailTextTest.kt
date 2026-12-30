package tomasweiss.ohnisko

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
    fun previewWithoutDrawnLines() {
        val stars = "*".repeat(71)
        assertEquals("From epic journeys to cosy crafting", withoutLines("$stars From epic journeys to cosy crafting $stars"))
        assertEquals("a b", withoutLines("===== a - - - - - - b -----"))
        assertEquals("", withoutLines(stars))
        for (text in listOf("Card ************1234", "*** Sale ***", "a - b", "Wait.......")) assertEquals(text, withoutLines(text))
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
        assertTrue("charset=\"utf-8\"><p>viewport</p>" in page)
    }

    @Test
    fun pageNeverConnectsToTheSender() {
        val link = "rel=\"preconnect\" href=\"https://a.example\">"
        for (mail in listOf("<link $link", "<LINK\n$link", "<li<meta name=viewport>nk $link", "<iframe srcdoc='&lt;link $link'></iframe>")) for (pictures in listOf(true, false)) {
            val page = mailPage(MailBody(true, mail, emptyList(), emptyList()), pictures)
            assertFalse(page, Regex("<(link|iframe)", RegexOption.IGNORE_CASE).containsMatchIn(page))
        }
    }

    @Test
    fun pageNeverSendsTheReaderOn() {
        val on = "http-equiv=refresh content='4;url=https://a.example'>"
        for (mail in listOf("<meta $on", "<META\n$on", "<meta/$on", "<meta a='>' $on", "<me<meta name=viewport>ta $on")) {
            val page = mailPage(MailBody(true, mail, emptyList(), emptyList()), pictures = true)
            // Only the first one counts, and the very first tag is the app's own.
            assertTrue(page, Regex("<meta", RegexOption.IGNORE_CASE).findAll(page).drop(2).all { page.startsWith("<meta http-equiv=x", it.range.first) })
            assertTrue(page, "<meta http-equiv=x" in page)
        }
    }

    @Test
    fun passwordsOfOtherProvidersNeedAYes() {
        assertEquals("gmail.com", foreignDomain(" Jan@Gmail.com "))
        for (email in listOf("jan@centrum.cz", "jan@atlas.cz", "jan@volny.cz", "jan@centrum.sk", "jan@company.example", "jan")) assertEquals(null, foreignDomain(email))
    }

    @Test
    fun linksInSpamShowWhereTheyLead() {
        assertEquals(R.string.link_website, linkWarning("https", "evil.example"))
        assertEquals(R.string.link_unknown, linkWarning("https", null))
        assertEquals(R.string.link_tel, linkWarning("tel", null))
        assertEquals(R.string.link_mailto, linkWarning("mailto", null))
        assertTrue(shortLink("https://bank.example@evil.example/" + "a".repeat(5000)).length < 400)
    }

    @Test
    fun onlyBlockedPicturesAreCapped() {
        val body = MailBody(true, "<img src=\"https://a.example/a.png\">", emptyList(), emptyList())
        assertTrue("100vw" in mailPage(body, pictures = false))
        assertFalse("100vw" in mailPage(body, pictures = true))
    }

    @Test
    fun phoneStylesUseTheWholeScreen() {
        assertEquals(
            ".a{width:320px} @media only screen and (max-width: 320px) { .a{min-width:320px;max-width:calc(100vw - 0px);width:calc(100vw - 0px) !important} .b{width:calc(100vw - 20px);width:150px} } .c{width:300px}",
            fullWidth(".a{width:320px} @media only screen and (max-width: 320px) { .a{min-width:320px;max-width:320px;width:320px !important} .b{width: 300px;width:150px} } .c{width:300px}"),
        )
        for (same in listOf("@media (min-width:690px){.a{width:320px}}", "@media (max-width:620px){.a{width:320px}", "<p>@media</p>")) assertEquals(same, fullWidth(same))
    }
}
