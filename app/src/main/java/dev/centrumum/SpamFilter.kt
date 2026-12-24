package dev.centrumum

import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.ln

data class Verdict(val spam: Boolean, val reason: String)

/**
 * Judges mail by its sender, subject and preview. It learns from the spam folder and from the rest of the mailbox.
 *
 * The inbox itself contains missed spam, so [other] is not clean. That only makes the filter more careful: what it wrongly
 * learns as good mail it will not call spam. [trusted] are people the user wrote to or senders marked as not spam.
 */
class SpamFilter(spam: List<Mail>, other: List<Mail>, trusted: Set<String>) {
    private val trusted = trusted.map { it.lowercase() }.toSet()
    private val spam = spam.filter { it.from.email !in this.trusted }
    private val read = other.filter { it.seen }
    private val spamSenders = this.spam.groupingBy { it.from.email }.eachCount()
    private val readSenders = read.groupingBy { it.from.email }.eachCount()
    private val spamDomains = this.spam.groupBy { it.from.domain }.mapValues { (_, mails) -> mails.size }
    private val goodDomains = read.map { it.from.domain }.toSet() + this.trusted.map { it.substringAfterLast('@') }
    private val spamSubjects = this.spam.map { subjectKey(it.subject) }.filter { it.size >= MIN_SUBJECT }.toSet()
    private val readSubjects = read.map { subjectKey(it.subject) }.toSet()

    private val spamWords = count(this.spam)
    private val good = other.filter { rule(it) == null }
    private val goodWords = count(good)

    fun judge(mail: Mail): Verdict {
        if (mail.from.email in trusted) return Verdict(false, "You know this sender")
        if (mail.answered) return Verdict(false, "You answered it")
        rule(mail)?.let { return Verdict(true, it) }
        if (spam.size < MIN_MAILS || good.size < MIN_MAILS) return Verdict(false, "Not enough mail to learn from yet")
        // Only the most telling words count, so a long harmless text can't hide them.
        val scores = words(mail).mapNotNull { w -> score(w)?.let { w to it } }.sortedByDescending { abs(it.second) }.take(TOP_WORDS)
        val telling = scores.filter { it.second > 1 }.map { it.first.substringAfter(':') }.distinct()
        return if (scores.sumOf { it.second } > THRESHOLD && telling.size >= MIN_TELLING) {
            Verdict(true, "Typical spam words: " + telling.take(4).joinToString())
        } else Verdict(false, "Nothing suspicious")
    }

    /** Why [mail] is surely spam, or null. */
    private fun rule(mail: Mail): String? {
        val (sender, domain) = mail.from.email to mail.from.domain
        if (mail.from.email in trusted) return null
        if (sender.isNotEmpty() && (spamSenders[sender] ?: 0) > (readSenders[sender] ?: 0)) return "This sender is in your spam folder"
        if ((spamDomains[domain] ?: 0) >= MIN_DOMAIN && domain !in goodDomains && domain !in SHARED_DOMAINS) return "Spam often comes from $domain"
        val subject = subjectKey(mail.subject)
        if (subject in spamSubjects && subject !in readSubjects) return "Same subject as mail in your spam folder"
        return null
    }

    /** How much [word] speaks for spam (above 0) or against it. Null if it's too rare to tell. */
    private fun score(word: String): Double? {
        val (bad, fine) = (spamWords[word] ?: 0) to (goodWords[word] ?: 0)
        if (bad + fine < 3) return null
        return ln((bad + 0.5) / (spam.size + 1)) - ln((fine + 0.5) / (good.size + 1))
    }

    private fun count(mails: List<Mail>) = mails.flatMap { words(it) }.groupingBy { it }.eachCount()

    private companion object {
        const val MIN_MAILS = 20
        const val MIN_DOMAIN = 3
        const val MIN_SUBJECT = 3
        const val MIN_TELLING = 4
        const val TOP_WORDS = 15

        /** ln(999): spam has to be 999 times as likely as not. Lower it to catch more, at the risk of losing real mail. */
        const val THRESHOLD = 6.9

        /** Anyone can have an address here, so they say nothing about the sender. */
        val SHARED_DOMAINS = setOf(
            "", "centrum.cz", "atlas.cz", "volny.cz", "centrum.sk", "seznam.cz", "email.cz", "post.cz", "azet.sk", "gmail.com",
            "googlemail.com", "outlook.com", "hotmail.com", "live.com", "yahoo.com", "icloud.com", "me.com", "proton.me", "protonmail.com",
        )
    }
}

private val Person.domain get() = email.substringAfterLast('@', "")

/** Sender names and subjects get a prefix: "bonus" says more in a subject than in the text. */
internal fun words(mail: Mail): Set<String> = split(mail.from.name).map { "from:$it" }.toSet() +
    split(mail.subject).map { "subject:$it" } + split(mail.preview).map { "text:$it" }

/** Repeated spam often only changes numbers, so they are left out. */
internal fun subjectKey(subject: String) = split(subject).toSet()

/** Lowercase words without accents. NFKD also turns letters like 𝐁 back into B. */
private fun split(text: String) = Normalizer.normalize(text, Normalizer.Form.NFKD).replace(Regex("\\p{M}|\\p{Cf}"), "").lowercase()
    .split(Regex("[^\\p{L}]+")).filter { it.length in 3..30 }
