package dev.centrumum

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationTest {
    private val me = Person("", "me@centrum.cz")
    private val jana = Person("Jana", "jana@example.com")
    private val petr = Person("", "petr@example.com")

    private fun mail(id: Int, subject: String, from: Person = jana, to: Person = me) =
        Mail("$id", from, listOf(to), subject, "", id * 1000L, seen = true, answered = false, attachments = false)

    private fun ids(open: Mail, vararg found: Mail) = conversation(open, found.toList(), me.email).map { it.id }

    private fun shown(text: String, html: Boolean = true, subject: String = "Re: x", answer: Boolean = false) =
        quoteStart(subject, MailBody(html, text, emptyList(), emptyList()), answer)?.let { text.take(it) }

    @Test fun findsAnswersInBothDirections() {
        val first = mail(1, "Oběd")
        val second = mail(2, "Re: Oběd", me, jana)
        val third = mail(3, "RE: Odp: obed")
        assertEquals(listOf("1", "2", "3"), ids(second, third, first, second, mail(4, "Re: Oběd", petr), mail(5, "Re: Oběd zítra")))
    }

    @Test fun keepsRepeatedSubjectsApart() {
        val all = arrayOf(mail(1, "Invoice"), mail(2, "Re: Invoice", me, jana), mail(3, "Invoice"), mail(4, "Re: Invoice", me, jana))
        assertEquals(listOf("1", "2"), ids(all[1], *all))
        assertEquals(listOf("3", "4"), ids(all[2], *all))
    }

    @Test fun titlesLeaveOutPrefixes() {
        assertEquals(listOf("Logo", "Logo", "Fwd: Re: Logo", "Logo"), listOf(title("Re: Fwd: Re: Logo", false), title("Fwd: Re: Logo", true), title("Fwd: Re: Logo", false), title("Logo", false)))
    }

    @Test fun emptySubjectsStayAlone() = assertEquals(listOf("1"), ids(mail(1, "Re: "), mail(2, "Re: ")))

    @Test fun notesToMyselfBelongTogether() = assertEquals(listOf("1", "2"), ids(mail(1, "a", me, me), mail(2, "Re: a", me, me), mail(3, "Re: a")))

    private val header = "&gt; Od: \"Jana\" &lt;jana@example.com&gt;<br />\n&gt; Komu: me<br />\n&gt; Datum: 1.1.2020 10:00<br />\n&gt; Předmět: x<br />\n&gt;</p><p>old</p>"

    @Test fun hidesCentrumsQuote() {
        assertEquals("<p>Hi", shown("<p>Hi</p>\n\n<p>&nbsp;</p><p>______________________________<br />\n$header"))
        assertEquals("<p>Hi", shown("<p>Hi</p><p>________ Původn&iacute; zpr&aacute;va: ________<br />\n$header"))
        assertEquals("Hi", shown("Hi\n\n____________\n> Od: \"J\" <j@example.com>\n> Datum: 1.1.2020\n> Předmět: x\n>\nold", html = false))
        assertEquals("Hi", shown("Hi\n\n-----Original Message-----\nFrom: J\nSent: Monday\nTo: me\nSubject: x\n\nold", html = false))
        assertEquals("<p>Hi", shown("<p>Hi</p><div>-------- p --------</div><div>Od: J</div><div>Datum: 1</div><div>P&#345;edm&#283;t: x</div>old"))
        // A logo in the signature stays.
        assertEquals("Hi<img src=\"a\">", shown("Hi<img src=\"a\"><br><p>$header"))
    }

    @Test fun hidesOtherQuotes() {
        assertEquals("<div>Hi</div>", shown("<div>Hi</div><div class=\"gmail_quote\"><div class=\"gmail_attr\">On Monday J wrote:</div><blockquote>a<blockquote>b</blockquote></blockquote></div>\n"))
        assertEquals("Hi", shown("Hi<blockquote type=\"cite\">a</blockquote>"))
        assertEquals("Hi\n\n", shown("Hi\n\nOn Monday J wrote:\n> a\n>> b\n", html = false))
        val own = replyTo(mail(1, "x"), MailBody(false, "old", emptyList(), emptyList()), me.email, all = false).copy(text = "Hi").html()
        assertEquals("<div>Hi", shown(own))
    }

    @Test fun showsEverythingWhenInDoubt() {
        assertEquals(null, shown("Hi<blockquote type=\"cite\">a</blockquote>answer<blockquote type=\"cite\">b</blockquote>"))
        assertEquals(null, shown("> a\nanswer\n> b\nanswer", html = false))
        assertEquals(null, shown("<p>&nbsp;</p>$header"))
        assertEquals(null, shown("<p>FYI</p>$header", subject = "Fwd: x"))
        assertEquals("<p>FYI", shown("<p>FYI</p><p>$header", subject = "Fwd: x", answer = true))
        assertEquals(null, shown("<p>From: Prague. To: Brno.</p><blockquote>A poem</blockquote>"))
    }

    private fun forward(text: String, html: Boolean = true, subject: String = "Fwd: x") = forwarded(subject, MailBody(html, text, emptyList(), emptyList()))

    @Test fun findsForwardedMail() {
        val table = "<table bgcolor=\"blue\"><tr><td>old</td></tr></table>"
        val centrum = "<p>______ Původn&iacute; zpr&aacute;va: ______<br />\n&gt; Od: \"Jana Nov&aacute;kov&aacute;\" &lt;Jana@example.com&gt;<br />\n&gt; Komu: me<br />\n" +
            "&gt; Datum: 02.07.2026 14:20<br />\n&gt; P&#345;edm&#283;t: Kon&#269;&iacute;: x<br />\n&gt;</p>$table"
        val jana = Person("Jana Nováková", "jana@example.com")
        assertEquals(Forwarded("", jana, "me", "", "02.07.2026 14:20", "Končí: x", table), forward("<p>&nbsp;</p>$centrum"))
        assertEquals("<p>FYI", forward("<p>FYI</p>$centrum")!!.comment)

        val gmail = forward("<div dir=\"ltr\">Hi<br><br><div class=\"gmail_quote\"><div class=\"gmail_attr\">---------- Forwarded message ---------<br>From: <strong>Jana Nováková</strong> <span>&lt;<a href=\"mailto:j\">jana@example.com</a>&gt;</span><br>" +
            "Date: Mon, 2 Jul 2026 at 14:20<br>Subject: x<br>To:  &lt;<a>me@x.cz</a>&gt;<br></div><br><br>$table</div></div>")!!
        assertEquals(listOf(jana, "<div dir=\"ltr\">Hi", "$table</div></div>"), listOf(gmail.from, gmail.comment, gmail.text))
        val thunderbird = forward("<style>a{}</style><p>-------- Přeposlaná zpráva --------</p><table><tbody><tr><th>Předmět: </th><td>x</td></tr><tr><th>Datum: </th><td>1</td></tr><tr><th>Od: </th><td>Jana Nováková &lt;jana@example.com&gt;</td></tr></tbody></table><br>$table")!!
        assertEquals(listOf(jana, "", "<style>a{}</style>$table"), listOf(thunderbird.from, thunderbird.comment, thunderbird.text))
        val outlook = forward("<div><b>From:</b> Jana Nováková<br><b>Sent:</b> Monday<br><b>To:</b> a; b<br><b>Subject:</b> x</div><div>old</div>")!!
        assertEquals(listOf(Person("Jana Nováková", ""), "a; b", "<div>old</div>"), listOf(outlook.from, outlook.to, outlook.text))
        val apple = forward("Hi\n\nBegin forwarded message:\n\nFrom: Jana Nováková <jana@example.com>\nSubject: a long\nsubject\nDate: 1\nTo: me\n\nold\nFrom: b", html = false)!!
        assertEquals(listOf("Hi", jana, "a long subject", "old\nFrom: b"), listOf(apple.comment, apple.from, apple.subject, apple.text))
    }

    @Test fun previewsSkipTheLinesAboveForwardedMail() {
        fun short(preview: String, subject: String = "Fwd: x") = shortPreview(mail(1, subject).copy(preview = preview))
        val centrum = "______________________ Původní zpráva: ________________________ > Od: \"PlayStation\" <e@x.com> > Komu: me@centrum.cz > Datum: 02.07.2026 14:20 > Předmět: Obchod P"
        assertEquals(Short("From PlayStation", false), short(centrum))
        assertEquals(Short("Hi Tom", true), short("Hi Tom $centrum"))
        assertEquals(Short("Hi Tom", true), short("Hi Tom ____________________________ > Od: \"J\" <j@x.com> > Ko", "Re: x"))
        assertEquals(Short("From j@x.com", false), short("____________ Původní zpráva: ___________ > Od: j@x.com > Komu: a@b.cz"))
        assertEquals(Short("From Jana", false), short("---------- Forwarded message --------- From: Jana <j@x.com> Date: Mon"))
        assertEquals(Short("From Jana", false), short("From: Jana <j@x.com> Sent: Monday To: me"))
        assertEquals(Short("", false), short("-------- Přeposlaná zpráva -------- Předmět: x Datum: 1"))
        for (text in listOf("From: Prague To: Brno", "Hello ---- world", "")) assertEquals(Short(text, true), short(text, "Trip"))
    }

    @Test fun previewsStartWithWords() {
        assertEquals("Mail Hello {name} a > b", firstWords("> Mail\n>> body {\n> font: Arial;\n> }\n> td { color: red }\n>\n> Hello\u200b\u00a0{name}\na > b"))
        assertEquals("Mail", firstWords("Mail body { font: Ari"))
    }

    @Test fun leavesOtherMailAlone() {
        assertEquals(null, forward("<p>From: Prague</p><p>To: Brno</p><p>Date: Monday</p>"))
        // An answer with a copy below it.
        assertEquals(null, forward("<p>Hi</p><p>$header", subject = "Re: x"))
        val start = System.nanoTime()
        forward("From: a<br>".repeat(20_000) + "<".repeat(5000))
        assertTrue((System.nanoTime() - start) / 1_000_000 < 3000)
    }

    @Test fun longLinesAreQuick() {
        val start = System.nanoTime()
        shown("Hi " + "_".repeat(1400) + "x" + "<br>".repeat(20) + header + "From: ".repeat(2000))
        assertTrue((System.nanoTime() - start) / 1_000_000 < 2000)
    }

    @Test fun answersNameTheEarlierMails() {
        val head = "Subject: x\r\nMessage-Id:\r\n <c@x>\r\nReferences: <a@x>\r\n\t<b@x>\r\nIn-Reply-To: <b@x>"
        assertEquals(listOf("<a@x>", "<b@x>", "<c@x>"), references(head))
        assertEquals(emptyList<String>(), references("Subject: <a@x>"))
        val draft = Draft(listOf(Recipient(jana)), references = references(head))
        val out = eml(me, draft).decodeToString()
        assertTrue("\r\nIn-Reply-To: <c@x>\r\nReferences: <a@x>\r\n <b@x>\r\n <c@x>\r\n" in out)
        assertFalse("In-Reply-To" in eml(me, Draft(listOf(Recipient(jana)))).decodeToString())
        assertEquals(draft.references, kept(JSONObject(Kept("1", null, 5, draft).toJson().toString())).draft.references)
        // Drafts from before this was there.
        assertEquals(emptyList<String>(), kept(JSONObject(Kept("1", null, 5, draft).toJson().toString()).apply { remove("references") }).draft.references)
    }
}
