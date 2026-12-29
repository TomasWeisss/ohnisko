package tomasweiss.ohnisko

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpamFilterTest {
    private var ids = 0
    private fun mail(from: String, subject: String, preview: String = "", name: String = "", seen: Boolean = true, answered: Boolean = false) =
        Mail("${ids++}", Person(name, from), emptyList(), subject, preview, 0, seen, answered, false)

    private val spam = List(30) { mail("x$it@s$it.top", "Exclusive casino bonus $it waiting today", "Claim free spins jackpot now", "Lucky Casino") } +
        List(3) { mail("promo$it@bulkmail.example", "Offer number $it") }
    private val good = List(30) { mail("friend$it@work$it.example", "Meeting notes week $it", "Here is the agenda for our project call") }
    private val filter = SpamFilter(spam, good, setOf("Anna@Example.com"))

    @Test fun catchesRepeatedSpam() {
        assertTrue(filter.judge(mail("x1@s1.top", "Anything else")).spam)
        assertTrue(filter.judge(mail("new@other.example", "EXCLUSIVE casino bonus 9999 waiting today!!!")).spam)
        assertTrue(filter.judge(mail("another@bulkmail.example", "Hello there")).spam)
    }

    @Test fun keepsRealMail() {
        assertFalse(filter.judge(mail("boss@company.example", "Meeting on Monday", "The agenda for our project")).spam)
        assertFalse(filter.judge(mail("shop@store.example", "Your order has shipped", "Track the parcel")).spam)
        // People the user knows, whatever they write.
        assertFalse(filter.judge(mail("anna@example.com", "Exclusive casino bonus waiting today", "Claim free spins jackpot now")).spam)
        assertFalse(filter.judge(mail("x2@s2.top", "Exclusive casino bonus waiting today", answered = true)).spam)
    }

    @Test fun sharedDomainsAreNotBlocked() {
        val filter = SpamFilter(List(10) { mail("bad$it@gmail.com", "Buy pills cheap $it") }, good, emptySet())
        assertFalse(filter.judge(mail("nice@gmail.com", "Dinner tomorrow")).spam)
    }

    @Test fun missedSpamInTheInboxDoesNotTeachTheOpposite() {
        val filter = SpamFilter(spam, good + List(20) { mail("y$it@t$it.top", "Exclusive casino bonus $it waiting today", seen = false) }, emptySet())
        assertTrue(filter.judge(mail("new@other.example", "Exclusive casino bonus waiting today")).spam)
    }

    @Test fun wordsAloneAreNotSpam() {
        val filter = SpamFilter(spam + List(30) { mail("p$it@q$it.top", "Vaše zásilka $it čeká, potvrďte platbu", "Vážený zákazníku, váš balík") }, good, emptySet())
        assertFalse(filter.judge(mail("info@shop.example", "Vaše zásilka je na cestě", "Vážený zákazníku, balík čeká na výdejně")).spam)
    }

    @Test fun oneAbusedSubdomainDoesNotBlockTheCompany() {
        val filter = SpamFilter(List(20) { mail("news$it@noreply.railway.example", "Offer $it") }, good, emptySet())
        assertTrue(filter.judge(mail("other@noreply.railway.example", "Hello")).spam)
        assertFalse(filter.judge(mail("tickets@railway.example", "Your ticket")).spam)
    }

    @Test fun seesWhoItPretendsToBe() {
        fun by(name: String, email: String) = pretends(mail(email, "Hello", name = name)) != null
        assertTrue(by("Air Bank a.s.", "support@regardtisse.example"))
        assertTrue(by("GOOGLE", "x@evil.example"))
        assertTrue(by("info@airbank.cz", "webmaster@evil.example"))
        assertTrue(by("Microsoft", "x@microsoft.com.evil.example"))
        assertFalse(by("Microsoft", "account-security-noreply@accountprotection.microsoft.com"))
        assertFalse(by("Microsoft SwiftKey", "notifications@email.bing.com"))
        assertFalse(by("jan@prace.cz via Dropbox", "no-reply@dropbox.com"))
        assertFalse(by("Google Play", "googleplay-noreply@google.com"))
        assertFalse(by("jan@prace.cz", "jan@gmail.com"))
        assertFalse(by("Pavel Alzák", "pavel@firma.example"))
    }

    @Test fun seesThroughDisguisedLetters() = assertEquals(subjectKey("Bonus zdarma"), subjectKey("𝐁𝐨𝐧𝐮𝐬 zd\u00ADarma 123"))

    @Test fun knowsTheTricksWithoutLearning() {
        val filter = SpamFilter(emptyList(), emptyList(), emptySet())
        fun spam(subject: String, name: String = "", preview: String = "") = filter.judge(mail("a@b.example", subject, preview, name)).spam
        assertTrue(spam("Unɑvene nohy? Vyzkousejte gel"))
        assertTrue(spam("Bolest krku? Nɑ vině je vɑ́š polštář"))
        assertTrue(spam("Vánoční nabídka", name = "Games 0nline"))
        assertTrue(spam("Váš VIP bonus - 375000 Kč+500 ZAT0CENI"))
        assertTrue(spam("Zhubnout", preview = "brnvyevvoihtofvajdjdrmvkfibisyxeixeysijzciujabejqtcxalkvuxeftkfatxwyrhwmdltngchb"))
        assertFalse(spam("Vaše objednávka č. AB0123 za 1 000 Kč", preview = "Žluťoučký kůň https://shop.example/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"))
        assertTrue(spam("Micɾosoft: Poslední připomenutí"))
        assertTrue(spam("Obnovení předplatného", name = "Tým GσσgIᥱ One"))
        assertTrue(spam("𝖯ř𝖾𝗋𝗎š𝖾𝗇í"))
        assertTrue(spam("Účet končí", preview = "Potvrďte prosím!  5YBOYBYmjqn3QvXN2wQQtKGC0MojOeMlTxcTGFAO9uPyfGGkGh7csUDO9YmApYKRPbYu5p5c"))
        assertTrue(spam("Uvítací B0NUS"))
        assertTrue(spam("Hra v kasinu CASIN0-INFINITY"))
        assertFalse(spam("IDOS.cz - e-ticket: NKJGU0"))
        assertFalse(spam("Angular with Auth0"))
        assertFalse(spam("Kód XK0RTD"))
        assertFalse(spam("Nintendo Switch版 𝗦𝗔𝗟𝗘 µTorrent"))
        assertFalse(spam("Привет от Ивана, Windows 10 a 100% sleva VANOCE200"))
    }

    @Test fun learnsDomainsAcrossSubdomainsEvenIfOneWasOpened() {
        val inbox = List(5) { mail("noreply@peak$it.modbit.example", "Slevɑ $it", seen = it == 0) } + good
        val filter = SpamFilter(emptyList(), inbox, emptySet())
        assertTrue(filter.judge(mail("lukas@store.modbit.example", "Máte nepřečtené zprávy")).spam)
        assertEquals("shop.co.uk", baseDomain("a@news.shop.co.uk"))
        assertEquals("modbit.co", baseDomain("a@peak.modbit.co"))
    }

    @Test fun shippedListWorksForNewUsers() {
        val spam = mail("new@peak.modbit.co", "Dobrý den")
        assertTrue(SpamFilter(emptyList(), emptyList(), emptySet(), KnownSpam.shipped).judge(spam).spam)
        assertFalse(SpamFilter(emptyList(), emptyList(), setOf(spam.from.email), KnownSpam.shipped).judge(spam).spam)
        val known = KnownSpam(mapOf("a.example" to 4), setOf(setOf("free", "spins", "now")))
        assertEquals(known.toString(), KnownSpam.read(known.toString()).toString())
        assertTrue(SpamFilter(emptyList(), emptyList(), emptySet(), known).judge(mail("a@b.example", "Free spins 100 now!")).spam)
    }

    @Test fun sharesNothingPrivate() {
        fun marked(from: String, subject: String) = mail(from, subject).copy(time = System.currentTimeMillis(), to = listOf(Person("Jana Nováková", "me@centrum.cz")))
        val offer = "Exclusive casino bonus waiting today only"
        val spam = List(3) { marked("x@s$it.spammer.example", "$offer $it") } + List(3) { marked("x@s$it.shop.example", "Hi") } +
            marked("a@b.example", "Jana exclusive casino bonus waiting today") + marked("a@c.example", offer).copy(time = 0) + marked("a@d.example", "Free spins")
        val learned = KnownSpam.learned(spam, listOf(mail("real@shop.example", "Your order")), "me@centrum.cz")
        assertEquals("domain 3 spammer.example\nsubject bonus casino exclusive only today waiting\n", learned.toString())
    }

    @Test fun bringsTheSavedInboxUpToDate() {
        fun at(time: Long) = mail("a@b.example", "Mail $time").copy(time = time)
        val page = List(Api.PAGE) { at(1000L - it) }
        val older = at(5)
        assertEquals(page + older, inboxNow(page, listOf(at(990), page[3], older)))
        assertEquals(page.take(3), inboxNow(page.take(3), listOf(older)))
    }

    @Test fun keepsOlderSuspectsUntilCleared() {
        fun at(time: Long) = Caught(mail("a$time@b.example", "Mail $time").copy(time = time), Reason(Why.SENDER))
        val (recent, old, cleared, trusted) = listOf(at(100), at(1), at(2), at(3))
        assertEquals(listOf(old), olderSuspects(listOf(recent, old, cleared, trusted), 50, setOf(cleared.mail.key), setOf(trusted.mail.from.email)))
        assertEquals(emptyList<Caught>(), olderSuspects(listOf(old), 0, emptySet(), emptySet()))
    }

    @Test fun readsCentrumsAnswers() {
        val mail = mail(JSONObject("""{"id":"7","from":[{"name":"Jan","email":"Jan@Centrum.cz"}],"to":null,"subject":"Hi","recv-time":"1700000000","seen":"0","has-attachments":true,"labels":"3,12","folder-id":"5"}"""))
        assertEquals(setOf("3", "12"), mail.labels)
        assertEquals(Person("Jan", "jan@centrum.cz"), mail.from)
        assertEquals(1_700_000_000_000, mail.time)
        assertFalse(mail.seen)
        assertTrue(mail.attachments)
        assertEquals("", mail.preview)
        assertEquals(mail, mail(mail.toJson()))
    }

    @Test fun readsAttachments() {
        val body = mailBody(JSONObject("""{"body":"","att":[{"id":"2","filename":"gibby\\&#039;s &amp; co.pdf","size":"2048"},{"name":"b.txt"},{}]}"""))
        assertEquals(listOf(Attachment("2", "gibby's & co.pdf", 2048), Attachment("", "b.txt", 0)), body.attachments)
        assertEquals("2 kB", fileSize(2048))
    }

    @Test fun fileNamesAreSafe() {
        assertEquals("_.._etc_passwd", safeName("/../etc/passwd"))
        // Would show as "invoiceexe.pdf".
        assertEquals("invoice_fdp.exe", safeName("invoice\u202Efdp.exe"))
        assertEquals("attachment", safeName(".."))
        assertEquals("účet č. 5.pdf", safeName("účet č. 5.pdf"))
    }

    @Test fun readsStorage() {
        val storage = storage(JSONObject("""{"status":200,"settings":{"quota":{"used-size":"499227034","max-size":"15676630630"}}}"""))!!
        assertEquals(listOf("%.1f MB".format(476.1), "%.1f GB".format(14.6)), listOf(fileSize(storage.used), fileSize(storage.max)))
        assertEquals(null, storage(JSONObject("{}")))
    }

    /** A label mixes folders, so each mail has to be looked up in its own. */
    @Test fun knowsTheFolderInsideALabel() {
        val spam = Folder("9", "Spam", 0, SPAM, 0)
        val (bad, good) = listOf(mail("a@b.example", "Bad").copy(folder = "9"), mail("a@b.example", "Good").copy(folder = "1"))
        val state = MailState(true, "me@b.example", folders = listOf(spam), label = Label("3", "Work", 0), mails = listOf(bad, good))
        assertTrue(state.isSpam(bad))
        assertFalse(state.isSpam(good))
        assertTrue(state.copy(label = null, folder = spam).isSpam(good))
    }

    @Test fun mailCannotLoadAnythingUntilAsked() {
        val page = mailPage(MailBody(true, "<html><img src='https://x.example/t.gif'></html>", emptyList(), emptyList()), false)
        assertTrue(page.indexOf("img-src data: https://mailapi.centrum.cz/download/;") in 0 until page.indexOf("<img src"))
        assertTrue("https:" in mailPage(MailBody(true, "", emptyList(), emptyList()), true))
    }
}
