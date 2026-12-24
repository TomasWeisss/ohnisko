package dev.centrumum

import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.ln

data class Verdict(val spam: Boolean, val reason: String)

/** Spam that is known without having learned anything: how many mails came from each domain, and [subjectKey]s. */
class KnownSpam(val domains: Map<String, Int>, val subjects: Set<Set<String>>) {
    /** One entry per line, so that changes are easy to check. */
    override fun toString() = (domains.toSortedMap().map { (domain, mails) -> "domain $mails $domain" } +
        subjects.map { "subject " + it.sorted().joinToString(" ") }.sorted()).joinToString("\n", postfix = "\n")

    companion object {
        val NONE = KnownSpam(emptyMap(), emptySet())

        /** Comes with the app, made by tools/update-spam-list.sh. */
        val shipped by lazy { read(KnownSpam::class.java.getResource("/spam.txt")!!.readText()) }

        fun read(text: String): KnownSpam {
            val lines = text.lines().map { it.split(' ') }
            return KnownSpam(
                lines.filter { it[0] == "domain" }.associate { it[2] to it[1].toInt() },
                lines.filter { it[0] == "subject" }.map { it.drop(1).toSet() }.toSet(),
            )
        }
    }
}

/**
 * Judges mail by its sender, subject and preview. It learns from [spam], which the user marked, and from the inbox.
 *
 * The inbox itself contains missed spam, so [other] is not clean. That only makes the filter more careful: what it wrongly
 * learns as good mail it will not call spam. [trusted] are people the user wrote to or senders marked as not spam.
 */
class SpamFilter(spam: List<Mail>, other: List<Mail>, trusted: Set<String>, private val known: KnownSpam = KnownSpam.NONE) {
    private val trusted = trusted.map { it.lowercase() }.toSet()
    // Spam still in the inbox gives itself away by its tricks, so it teaches the filter without being marked first.
    private val spam = (spam + other.filter { trick(it) != null }).distinctBy { it.id }.filter { it.from.email !in this.trusted }
    private val read = other.filter { it.seen && trick(it) == null }
    private val spamSenders = this.spam.groupingBy { it.from.email }.eachCount()
    private val readSenders = read.groupingBy { it.from.email }.eachCount()
    private val spamDomains = this.spam.groupBy { it.from.domain }.mapValues { (_, mails) -> mails.size }
    private val readDomains = read.groupingBy { it.from.domain }.eachCount()
    private val trustedDomains = this.trusted.map { baseDomain(it) }.toSet()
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
        if (sender in trusted) return null
        trick(mail)?.let { return it }
        if (sender.isNotEmpty() && (spamSenders[sender] ?: 0) > (readSenders[sender] ?: 0)) return "This sender sent spam before"
        // A few opened mails don't clear a domain, because opening spam is easily done.
        val bad = (spamDomains[domain] ?: 0) + (known.domains[domain] ?: 0)
        if (bad >= MIN_DOMAIN && bad > 3 * (readDomains[domain] ?: 0) && domain !in trustedDomains && domain !in SHARED_DOMAINS) return "Spam often comes from $domain"
        val subject = subjectKey(mail.subject)
        if ((subject in spamSubjects || subject in known.subjects) && subject !in readSubjects) return "Same subject as earlier spam"
        return null
    }

    /** How much [word] speaks for spam (above 0) or against it. Null if it's too rare to tell. */
    private fun score(word: String): Double? {
        val (bad, fine) = (spamWords[word] ?: 0) to (goodWords[word] ?: 0)
        if (bad + fine < 3) return null
        return ln((bad + 0.5) / (spam.size + 1)) - ln((fine + 0.5) / (good.size + 1))
    }

    private fun count(mails: List<Mail>) = mails.flatMap { words(it) }.groupingBy { it }.eachCount()

    internal companion object {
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

private val Person.domain get() = baseDomain(email)

/** "a@peak.modbit.co" and "b@store.modbit.co" are both modbit.co: spammers make up new subdomains all the time. */
internal fun baseDomain(email: String): String {
    val parts = email.substringAfterLast('@', "").split('.')
    // ponytail: covers co.uk and the like, use the public suffix list if other endings cause trouble
    val ending = if (parts.size > 2 && parts.last().length == 2 && parts[parts.size - 2] in setOf("co", "com", "net", "org", "gov", "ac", "edu")) 3 else 2
    return parts.takeLast(ending).joinToString(".")
}

/** Tricks to get past spam filters, which real senders have no reason to use. They count without having learned anything. */
internal fun trick(mail: Mail): String? {
    val visible = Normalizer.normalize(mail.from.name + " " + mail.subject, Normalizer.Form.NFD).replace(MARKS, "")
    val words = visible.split(Regex("[^\\p{L}\\p{N}]+"))
    words.firstOrNull { PLAIN.containsMatchIn(it) && LOOKALIKE.containsMatchIn(it) }?.let { return "Disguised letters: $it" }
    // CASiN0 or 0nline. Any other digit means it's more likely a code.
    words.firstOrNull { w -> '0' in w && w.count { it.isLetter() } >= 4 && w.none { it in '1'..'9' } }?.let { return "Zero instead of an O: $it" }
    if (GIBBERISH.containsMatchIn(mail.preview)) return "Contains random characters"
    return null
}

private val PLAIN = Regex("[a-zA-Z]")

/** Phonetic letters, other alphabets with similar letters, and mathematical letters. Not Japanese and the like, which real mail mixes with Latin. */
private val LOOKALIKE = Regex("[\\u0250-\\u02AF\\u2C60-\\u2C7F\\x{1D400}-\\x{1D7FF}\\p{IsGreek}\\p{IsCyrillic}\\p{IsArmenian}\\p{IsCherokee}\\p{IsTai_Le}]")
private val MARKS = Regex("\\p{M}|\\p{Cf}")
private val GIBBERISH = Regex("(?<!\\S)[a-zA-Z0-9]{60,}")

/** Sender names and subjects get a prefix: "bonus" says more in a subject than in the text. */
internal fun words(mail: Mail): Set<String> = split(mail.from.name).map { "from:$it" }.toSet() +
    split(mail.subject).map { "subject:$it" } + split(mail.preview).map { "text:$it" }

/** Repeated spam often only changes numbers, so they are left out. */
internal fun subjectKey(subject: String) = split(subject).toSet()

/** Lowercase words without accents. NFKD also turns letters like 𝐁 back into B. */
private fun split(text: String) = Normalizer.normalize(text, Normalizer.Form.NFKD).replace(MARKS, "").lowercase()
    .replace('\u0251', 'a').replace(Regex("(?<=\\p{L})0|0(?=\\p{L})"), "o")
    .split(Regex("[^\\p{L}]+")).filter { it.length in 3..30 }
