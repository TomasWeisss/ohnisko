package dev.centrumum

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
        assertTrue(filter.judge(mail("new@fresh.example", "Your jackpot bonus", "Free spins casino claim now", "Casino Royal")).spam)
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

    @Test fun oneSpamMailIsNotEnoughToLearnWords() =
        assertFalse(SpamFilter(spam.take(1), good, emptySet()).judge(mail("a@b.example", "Free casino spins jackpot")).spam)

    @Test fun seesThroughDisguisedLetters() = assertEquals(subjectKey("Bonus zdarma"), subjectKey("𝐁𝐨𝐧𝐮𝐬 zd\u00ADarma 123"))

    @Test fun readsCentrumsAnswers() {
        val mail = mail(JSONObject("""{"id":"7","from":[{"name":"Jan","email":"Jan@Centrum.cz"}],"to":null,"subject":"Hi","recv-time":"1700000000","seen":"0","has-attachments":true}"""))
        assertEquals(Person("Jan", "jan@centrum.cz"), mail.from)
        assertEquals(1_700_000_000_000, mail.time)
        assertFalse(mail.seen)
        assertTrue(mail.attachments)
        assertEquals("", mail.preview)
        assertEquals(mail, mail(mail.toJson()))
    }

    @Test fun mailCannotLoadAnythingUntilAsked() {
        val page = mailPage(MailBody(true, "<html><img src='https://x.example/t.gif'></html>", emptyList(), emptyList()), false)
        assertTrue(page.indexOf("img-src data:;") in 0 until page.indexOf("<img src"))
        assertTrue("https:" in mailPage(MailBody(true, "", emptyList(), emptyList()), true))
    }
}
