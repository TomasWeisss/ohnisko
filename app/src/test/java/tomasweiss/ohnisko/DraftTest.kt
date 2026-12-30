package tomasweiss.ohnisko

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.Base64

class DraftTest {
    private val me = Person("Já Sám", "me@centrum.cz")
    private val jana = Person("Jana Nová", "jana@example.com")
    private val petr = Person("", "petr@example.com")
    private val mail = Mail("1", jana, listOf(Person("", me.email), petr), "Oběd", "", 0, seen = true, answered = false, attachments = false)
    private val body = MailBody(true, "<html><head><style>p{color:red}</style></head><body class=x><p>Ahoj</p></body></html>", emptyList(), emptyList())

    private fun text(draft: Draft) = eml(me, draft).decodeToString()

    @Test fun takesFinishedAddresses() {
        assertEquals(emptyList<String>() to "jana@example.com", takeAddresses("jana@example.com"))
        assertEquals(listOf("jana@example.com") to "", takeAddresses("Jana@example.com "))
        assertEquals(listOf("a@b.cz", "c@d.cz") to "e@f", takeAddresses("A <a@b.cz>; c@d.cz, e@f"))
        assertEquals(emptyList<String>() to "Jana No", takeAddresses("Jana No"))
    }

    @Test fun findsItsOwnDraftsAgain() {
        val draft = Draft(listOf(Recipient(jana), Recipient(petr, Kind.BCC)), "Oběd", "a  <b> & &lt;\n\n   c&#65; \n", "<br>\n____ Original<br>\n<div>x</div>", references = listOf("<a@x>"))
        val kept = Kept("1-2", null, 5, draft)
        val out = eml(me, draft, draftId = draftId(kept.id, kept.version)).decodeToString()
        val head = out.substringBefore("\r\n\r\n")
        assertEquals(draftId("1-2", kept.version), messageId(head))
        assertEquals(listOf(petr), bcc(head))
        assertEquals(draft.references, references(head).dropLast(1))
        assertEquals(draft.text to draft.quote, splitOwn(head, draft.html()))
        assertEquals(draft.text to draft.quote, splitOwn(head, draft.html().replace("<br>\n", "<br />\r\n")).let { it?.first to it?.second?.replace("<br />\r\n", "<br>\n") })
        assertEquals(null, splitOwn(head, "<div>a <b>b</b></div>"))
        assertEquals(null, splitOwn("Message-ID: <a@centrum.cz>", draft.html()))
    }

    @Test fun knowsWhetherADraftChanged() {
        val draft = Draft(listOf(Recipient(jana)), "Oběd", "a", files = listOf(Enclosed("a.txt", "text/plain", byteArrayOf(1))))
        val upload = Upload("x", Upload.State.STARTED)
        val before = Kept("1", "7", 5, draft, upload)
        val back = kept(JSONObject(before.toJson().toString()))
        assertEquals(before.version, back.version)
        assertEquals(upload, back.upload)
        assertEquals("7", back.original)
        assertEquals(before.version, Kept("1", null, 6, draft).version)
        assertFalse(before.version == Kept("1", "7", 5, draft.copy(text = "b")).version)
        assertEquals(null, kept(JSONObject(Kept("1", null, 5, draft).toJson().toString())).upload)
    }

    @Test fun findsBcc() {
        val head = "To: jana@example.com\nBcc: \"x@y.cz\" <Petr@example.com>,\n =?UTF-8?B?SmFuYQ==?= <a@b.cz>, a@b.cz\nSubject: Bcc: no@example.com"
        assertEquals(listOf(petr, Person("", "a@b.cz")), bcc(head))
        assertEquals(emptyList<Person>(), bcc("To: jana@example.com"))
    }

    @Test fun findsPeopleWithoutAccents() {
        val tomas = Person("Tomáš Weiss", "tw@example.com")
        for (typed in listOf("Tomas", "tomáš w", "weiss", "TW@")) assertTrue(typed, tomas.matches(typed))
        assertTrue(Person("Tomas Weiss", "").matches("Tomáš"))
        assertFalse(tomas.matches("omas"))
    }

    @Test fun repliesToTheRightPeople() {
        assertEquals(listOf(Recipient(jana)), replyTo(mail, body, me.email, all = false).recipients)
        assertEquals(listOf(Recipient(jana), Recipient(petr, Kind.CC)), replyTo(mail, body, me.email, all = true).recipients)
        assertEquals(listOf(Recipient(petr)), replyTo(mail.copy(from = me, to = listOf(petr)), body, me.email, all = false).recipients)
        assertEquals("Re: Oběd", replyTo(mail, body, me.email, all = false).subject)
        assertEquals("RE: Oběd", replyTo(mail.copy(subject = "RE: Oběd"), body, me.email, all = false).subject)
    }

    @Test fun keepsTextAndQuoteApart() {
        val draft = replyTo(mail, body, me.email, all = false).copy(text = "a <blockquote> & b\nc")
        assertFalse("color:red" in draft.quote || "<body" in draft.quote)
        assertEquals("<div>a &lt;blockquote&gt; &amp; b<br>\nc</div>" + draft.quote, draft.html())
        assertEquals("a" to "<blockquote>b</blockquote>", splitQuote("a<blockquote>b</blockquote>"))
    }

    @Test fun forwardsKeepTheLookOfTheMail() {
        val html = "<!DOCTYPE html><html><head><title>t</title><!--[if mso]><style>p{color:blue}</style><![endif]--><!--[if !mso]><!--><style>i{}</style><!--<![endif]-->" +
            "<style type='text/css'><!-- @media (max-width:480px){p{color:red}} --></style></head>" +
            "<body bgcolor=1B2838 text='white' class=\"x\" style='font-family:\"A\"'><script>s</script><style>b{}</style><p>Ahoj</p><style>u{}</body></html>"
        val draft = forward(mail, body.copy(text = html), emptyList()).copy(text = "Hi\nthere")
        val copy = "<style>i{}</style>\n<style type='text/css'><!-- @media (max-width:480px){p{color:red}} --></style>\n" +
            "<div style=\"background-color:#1B2838;color:white;font-family:&quot;A&quot;\" class=\"x\"><style>b{}</style><p>Ahoj</p></div>"
        assertTrue(draft.quote, draft.quote.endsWith("</div>\n$copy"))
        // Neither the text nor the lines above the mail take on its look.
        assertEquals(2, draft.html().split("color:#000;background:#fff").size - 1)
        val sent = eml(me, draft, draftId = draftId("1", "2")).decodeToString()
        assertEquals("Hi\nthere" to draft.quote, splitOwn(sent.substringBefore("\r\n\r\n"), draft.html()))
        assertFalse("max-width" in sent.substringAfter("text/plain").substringBefore("text/html"))
        val found = forwarded("Fwd: x", MailBody(true, draft.html(), emptyList(), emptyList()))!!
        assertEquals(listOf(Person("", jana.email), "Oběd", copy), listOf(found.from, found.subject, found.text))
        assertTrue(found.comment, found.comment.endsWith("Hi<br>\nthere"))
        // Without styles there is nothing to protect the text from.
        assertEquals("<div>a</div><br>\n", forward(mail, body.copy(text = "<p>x</p>"), emptyList()).copy(text = "a").html().take(17))
    }

    @Test fun quotesLikeCentrum() {
        val sent = mail.copy(subject = "a < b", time = 1_783_000_000_000)
        val copied = body.copy(cc = listOf(jana), bcc = listOf(Person("", "secret@example.com")))
        assertEquals(
            "<br>\n____________ Původní zpráva: ___________<br>\n&gt; Od: jana@example.com<br>\n&gt; Komu: me@centrum.cz, petr@example.com, jana@example.com<br>\n" +
                "&gt; Datum: 2 července 2026<br>\n&gt; Předmět: a &lt; b<br>\n&gt;<br>\n<br>\n<p>Ahoj</p>",
            quote(sent, copied, "cs"),
        )
        // The app has to understand its own mail, as a forward and as an answer.
        for (language in listOf("cs", "sk", "en")) {
            val text = "<div>Hi</div>" + quote(sent, copied, language)
            val found = forwarded("Fwd: x", MailBody(true, text, emptyList(), emptyList()))!!
            assertEquals(listOf("<div>Hi", Person("", jana.email), "a < b", "<p>Ahoj</p>"), listOf(found.comment, found.from, found.subject, found.text))
            assertEquals("<div>Hi", text.take(quoteStart("Re: x", MailBody(true, text, emptyList(), emptyList()), answer = true)!!))
        }
    }

    @Test fun neverShowsBcc() {
        val draft = Draft(listOf(Recipient(jana), Recipient(petr, Kind.BCC)))
        assertTrue("jana" in text(draft))
        assertFalse("petr" in text(draft))
    }

    @Test fun readsPlainMail() = assertEquals("\nAhoj <b> & \nTomáš\n", plainText("<br>\nAhoj &lt;b&gt; &amp; <br />\r\nTomáš<br>"))

    @Test fun readsLinksInPlainMail() {
        val url = "https://x.example/a?b=1&amp;c=2"
        assertEquals("See https://x.example/a?b=1&c=2\n<a>", plainText("See <a href=\"$url\">$url</a><br>&lt;a&gt;"))
        assertEquals("&lt;b&gt; (<a href=\"$url\">$url</a>). Bye", linked("<b> (https://x.example/a?b=1&c=2). Bye"))
        assertEquals("javascript:x", linked("javascript:x"))
    }

    @Test fun quotesText() {
        val text = "Příliš = žluťoučký  \nkůň 🐎 ".repeat(9)
        val quoted = quotedPrintable(text)
        assertTrue(quoted.split("\r\n").all { it.length <= 76 && !it.endsWith(" ") })
        val bytes = java.io.ByteArrayOutputStream()
        val joined = quoted.replace("=\r\n", "").replace("\r\n", "\n")
        var i = 0
        while (i < joined.length) if (joined[i] == '=') { bytes.write(joined.substring(i + 1, i + 3).toInt(16)); i += 3 } else bytes.write(joined[i++].code)
        assertEquals(text, bytes.toByteArray().decodeToString())
    }

    @Test fun hasPlainTextAndFiles() {
        val out = text(Draft(text = "a < b\nc", quote = "<blockquote><p>Old<br>mail</p></blockquote>", files = listOf(Enclosed("a.txt", "text/plain", byteArrayOf(1)))))
        assertTrue("a < b\r\nc\r\n\r\nOld\r\nmail" in out && "filename*=UTF-8''a.txt" in out)
    }

    @Test fun survivesStoring() {
        val draft = Draft(listOf(Recipient(jana), Recipient(petr, Kind.BCC)), "Oběd", "a\nb", "<blockquote>x</blockquote>", listOf(Enclosed("a.txt", "text/plain", byteArrayOf(1, 2))))
        val back = kept(JSONObject(Kept("1", null, 5, draft).toJson().toString()))
        assertEquals(draft.copy(files = emptyList()), back.draft.copy(files = emptyList()))
        assertEquals(listOf<Byte>(1, 2), back.draft.files.single().data.toList())
        assertEquals(null, back.original)
    }

    @Test fun nothingCanAddHeaders() {
        val evil = "x\r\nBcc: evil@example.com"
        val out = text(Draft(listOf(Recipient(Person(evil, jana.email))), evil, files = listOf(Enclosed(evil, evil, ByteArray(3)))))
        assertFalse("\nBcc" in out)
        assertThrows(IOException::class.java) { text(Draft(listOf(Recipient(Person("", "a@b.cz\r\nBcc: c@d.cz"))))) }
    }

    @Test fun encodesLongSubjects() {
        val subject = "Příliš žluťoučký kůň 🐎 ".repeat(8)
        val header = text(Draft(subject = subject)).substringAfter("Subject: ").substringBefore("\r\nDate:")
        assertTrue(header.lines().all { it.length <= 76 })
        assertEquals(subject, Regex("=\\?UTF-8\\?B\\?(.*?)\\?=").findAll(header).joinToString("") { Base64.getDecoder().decode(it.groupValues[1]).decodeToString() })
    }
}
