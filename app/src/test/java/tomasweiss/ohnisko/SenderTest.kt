package tomasweiss.ohnisko

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SenderTest {
    private fun results(end: String, server: String = "antispam31.centrum.cz") =
        "Authentication-Results: $server; spf=Pass smtp.mailfrom=a@mail.friend.example; spf=None\r\n smtp.helo=postmaster@out.friend.example; dkim=pass (signature verified)\r\n\theader.i=@friend.example$end"

    private fun head(vararg own: String, below: String = "") = (listOf("Return-Path: <a@mail.friend.example>", "Received: from antispam31.centrum.cz by mail.centrum.cz") + own +
        listOf("Received: from out.friend.example by antispam31.centrum.cz", below, "From: Anna <anna@friend.example>", "Subject: Hi")).filter { it.isNotEmpty() }.joinToString("\r\n")

    private fun check(end: String, from: String = "anna@friend.example") = sender(head(results(end)), from)

    @Test fun readsWhatCentrumFound() {
        assertEquals(Sender.PROVEN, check("; dmarc=pass (p=reject dis=none) d=friend.example"))
        assertEquals(Sender.PROVEN, check("; dmarc=pass (p=none dis=none) d=friend.example", "Anna@News.Friend.example"))
        assertEquals(Sender.PROVEN, check("; dmarc=pass (p=none dis=none) d=xn--pklad-zsa96e.example", "anna@příklad.example"))
        assertEquals(Sender.FORGED, check("; dmarc=fail (p=none dis=none) d=friend.example"))
        assertEquals(Sender.FORGED, check("; dmarc=fail"))
        // Rules for another sender than the one shown.
        assertEquals(Sender.FORGED, check("; dmarc=pass (p=none dis=none) d=evil.example"))
        assertEquals(Sender.FORGED, check("; dmarc=pass (p=none dis=none) d=friend.example", "anna@notfriend.example"))
        assertEquals(Sender.UNKNOWN, sender(head(), "anna@friend.example"))
        assertEquals(Sender.UNKNOWN, sender("", ""))
    }

    /** As Centrum wrote them for domains without rules. */
    @Test fun looksForOtherProofWithoutRules() {
        fun check(line: String) = sender(head("Authentication-Results: antispam31.centrum.cz; $line"), "anna@friend.example")
        val unsigned = "dkim=none (message not signed) header.i=none"
        val helo = "spf=Pass smtp.helo=postmaster@out.example"
        for (end in listOf("", "; dmarc=none", "; dmarc=permerror (p=none dis=none) d=friend.example")) {
            assertEquals(Sender.PROVEN, check("$unsigned; spf=Pass smtp.mailfrom=a@mail.friend.example; $helo$end"))
            assertEquals(Sender.PROVEN, check("spf=Pass smtp.mailfrom=a@mailer.example; $helo; dkim=pass (signature verified) header.i=@friend.example$end"))
            assertEquals(Sender.UNCONFIRMED, check("$unsigned; spf=Pass smtp.mailfrom=a@evil.example; $helo$end"))
            assertEquals(Sender.UNCONFIRMED, check("$unsigned; spf=None smtp.mailfrom=a@friend.example; $helo$end"))
            assertEquals(Sender.UNCONFIRMED, check("spf=Pass smtp.mailfrom=a@evil.example; $helo; dkim=pass (signature verified) header.i=@evil.example$end"))
            assertEquals(Sender.UNCONFIRMED, check("spf=None smtp.mailfrom=a@friend.example; $helo; dkim=hardfail (body hash) header.i=@friend.example$end"))
        }
        // Checks that the sender wrote into their own address.
        val fake = "dkim=pass (signature verified) header.i=@friend.example"
        for (address in listOf("a; $fake", "a; $fake; x", "a; $fake; $helo; x", "a; $fake; dkim=none (x) header.i=x", "\"; $fake; \"", "a; spf=Pass smtp.mailfrom=b@friend.example; x"))
            for (line in listOf("$unsigned; spf=Pass smtp.mailfrom=$address@evil.example; $helo", "spf=Pass smtp.mailfrom=$address@evil.example; $helo; $unsigned"))
                assertEquals(line, Sender.UNCONFIRMED, check(line))
        assertEquals(Sender.UNCONFIRMED, check("$unsigned; spf=Pass smtp.mailfrom=a@evil.example; $helo; $fake"))
    }

    @Test fun believesOnlyCentrum() {
        val pass = "; dmarc=pass (p=none dis=none) d=friend.example"
        // Written by the sender, so it comes below.
        assertEquals(Sender.UNKNOWN, sender(head(below = results(pass)), "anna@friend.example"))
        assertEquals(Sender.FORGED, sender(head(results("; dmarc=fail (p=none dis=none) d=friend.example"), below = results(pass)), "anna@friend.example"))
        for (server in listOf("mx.evil.example", "antispam31.centrum.cz.evil.example", "evil-antispam31.centrum.cz", "x antispam31.centrum.cz"))
            assertEquals(server, Sender.UNKNOWN, sender(head(results(pass, server)), "anna@friend.example"))
        // The sender chooses the address in the middle.
        val inside = "Authentication-Results: antispam31.centrum.cz; spf=Pass smtp.mailfrom=\"a; dmarc=pass d=friend.example\"@evil.example"
        assertEquals(Sender.UNCONFIRMED, sender(head(inside), "anna@friend.example"))
        assertEquals(Sender.FORGED, sender(head("$inside; dmarc=fail (p=none dis=none) d=friend.example"), "anna@friend.example"))
    }

    @Test fun doubtedMailIsJudgedLikeAnyOther() {
        fun mail(subject: String, answered: Boolean = false) = Mail(subject, Person("Anna", "anna@friend.example"), emptyList(), subject, "", 0, false, answered, false)
        val filter = SpamFilter(emptyList(), emptyList(), setOf("anna@friend.example"))
        assertFalse(filter.judge(mail("Best CASiN0 bonus")).spam)
        assertTrue(filter.judge(mail("Best CASiN0 bonus"), doubted = true).spam)
        assertFalse(filter.judge(mail("Dinner tomorrow"), doubted = true).spam)
    }

    @Test fun doubtedMailGetsNoPicturesOrLogo() {
        val mail = Mail("1", Person("Anna", "anna@friend.example"), emptyList(), "Hi", "", 0, false, false, false)
        // What Checker.suspects says about doubted mail.
        val state = MailState(true, "me@b.example", doubted = setOf(mail.key), verdicts = mapOf("1" to true), allPictures = true, logos = true, pictureSenders = setOf(mail.from.email))
        assertTrue(state.isDoubted(mail) && state.isSuspect(mail))
        assertFalse(state.showsPictures(mail) || state.showsLogo(mail) || state.canRemember(mail))
    }

    @Test fun unconfirmedMailOnlyLosesAllowedPictures() {
        val mail = Mail("1", Person("Anna", "anna@friend.example"), emptyList(), "Hi", "", 0, false, false, false)
        val state = MailState(true, "me@b.example", verdicts = mapOf("1" to false), pictureSenders = setOf(mail.from.email))
        assertTrue(state.showsPictures(mail) && state.canRemember(mail))
        val unconfirmed = state.copy(unconfirmed = setOf(mail.key))
        assertFalse(unconfirmed.showsPictures(mail) || unconfirmed.canRemember(mail) || unconfirmed.isDoubted(mail) || unconfirmed.isSuspect(mail))
        // Then they load for strangers too.
        assertTrue(unconfirmed.copy(allPictures = true).showsPictures(mail))
    }

    @Test fun olderDoubtedSuspectsStay() {
        val caught = Caught(Mail("1", Person("", "anna@friend.example"), emptyList(), "CASiN0", "", 1, false, false, false), Reason(Why.SENDER))
        assertEquals(emptyList<Caught>(), olderSuspects(listOf(caught), 50, emptySet(), setOf("anna@friend.example")))
        assertEquals(listOf(caught), olderSuspects(listOf(caught), 50, emptySet(), setOf("anna@friend.example"), setOf(caught.mail.key)))
    }
}
