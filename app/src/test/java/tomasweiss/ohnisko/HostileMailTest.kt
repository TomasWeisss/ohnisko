package tomasweiss.ohnisko

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Anyone can send a mail, so a large one must never keep the app busy for long. */
class HostileMailTest {
    private val parts = listOf(
        "<", "<!--", "<!doctype ", "<style ", "<script>", "<title>", "<head ", "<body ", "<meta ", "<meta viewport ", "<img ", "<img src=data: ", "@media ", "@media max-width ", "@media max-width{",
        "<div ", "<div gmail_quote ", "<div id=appendonsend ", "<blockquote ", "<blockquote>", "<br ", "<br>", "</p ", "<a href=\"x\" ", "Od: ", "Od: a@b.cz<br>", "&gt;", " ", "\n", "-", "a", "a.", "http://a ", "&#49;", "{", "x{:", "@media max-width{width:320px}", "<style></style>",
    )
    private val header = "Od: a@b.cz<br>Datum: 1<br>Komu: x<br>Předmět: x<br><br>"

    // The normal time is a few milliseconds. The timeout is for patterns that would take minutes.
    @Test(timeout = 30_000) fun largeMailIsQuick() {
        for (part in parts) for (text in part.repeat(30_000 / part.length).let { listOf("Od: $it$header", "Hi $header$it") }) {
            quick("linked", part) { linked(text) }
            val body = MailBody(true, text, emptyList(), emptyList())
            val mail = Mail("1", Person("", "a@b.cz"), emptyList(), "Fwd: x", "", 0, seen = true, answered = false, attachments = false)
            quick("mailPage", part) { mailPage(body, false) }
            quick("hasWebPictures", part) { hasWebPictures(text) }
            quick("quoteStart", part) { quoteStart("Re: x", body, true) }
            quick("forwarded", part) { forwarded(mail.subject, body) }
            quick("eml", part) { eml(mail.from, forward(mail, body, emptyList())) }
            quick("plainText", part) { plainText(text) }
            quick("firstWords", part) { firstWords(plainPreview(text).take(10_000)) }
        }
    }

    private fun quick(name: String, part: String, run: () -> Unit) {
        val start = System.nanoTime()
        run()
        val time = (System.nanoTime() - start) / 1_000_000
        assertTrue("$name takes $time ms for many \"$part\"", time < 400)
    }

    @Test fun unclosedTagsHideTheRestLikeInBrowsers() {
        val mail = Mail("1", Person("", "a@b.cz"), emptyList(), "x", "", 0, seen = true, answered = false, attachments = false)
        fun quoted(html: String) = quote(mail, MailBody(true, html, emptyList(), emptyList()), "en").substringAfterLast("&gt;<br>\n<br>\n")
        assertEquals("Hi", quoted("<html><head><title>t</title><meta name=a></head><body>Hi<style>a"))
        // The end of the head may be left out.
        assertEquals("<p>Hi</p>", quoted("<head><title>t</title><p>Hi</p>"))
    }
}
