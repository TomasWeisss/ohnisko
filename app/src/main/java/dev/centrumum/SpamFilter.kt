package dev.centrumum

import java.text.Normalizer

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

        /** What the [marked] spam of the user with this [email] can teach others. Leaves out anything that also fits their [inbox] or has their name. */
        fun learned(marked: List<Mail>, inbox: List<Mail>, email: String): KnownSpam {
            // Spam from years ago says little about what comes next.
            val spam = marked.filter { System.currentTimeMillis() - it.time < 365 * 24 * 3_600_000L }
            val good = inbox.filter { trick(it) == null }
            // Spam likes to address people by name.
            val names = (spam + good).flatMap { it.to }.filter { it.email == email }.map { it.name }
            val personal = (names + email.substringBefore('@')).flatMap { subjectKey(it) }.toSet()
            val goodDomains = good.map { it.from.domain }.toSet()
            // Only spammers' own domains have several subdomains sending spam. Others are often real sites that were hacked or forged.
            val domains = spam.groupBy { it.from.domain }
                .filterValues { mails -> mails.map { it.from.host }.distinct().size > 1 }.mapValues { it.value.size }
                .filter { (domain, count) -> count >= SpamFilter.MIN_DOMAIN && domain !in goodDomains && domain !in SpamFilter.SHARED_DOMAINS }
            // Short subjects like "Information about your subscription" are used by real senders too.
            val subjects = spam.map { subjectKey(it.subject) }.filter { key -> key.size >= 6 && key.none { it in personal } }.toSet() -
                good.map { subjectKey(it.subject) }.toSet()
            return KnownSpam(domains, subjects)
        }
    }
}

/**
 * Judges mail by its sender, subject and preview. It learns from [spam], which the user marked, and from the inbox.
 * It doesn't score words: that mostly hit real Czech mail about parcels and accounts, because spam copies exactly those.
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
    // Spammers send from many subdomains of their own domain. If it was only ever one, like noreply.cd.cz, that may be a
    // real company whose address was abused, so the rest of its domain stays clear.
    private val spamDomains = this.spam.groupBy { it.from.domain }.map { (domain, mails) ->
        (mails.map { it.from.host }.distinct().singleOrNull() ?: domain) to mails.size
    }.toMap()
    private val readDomains = read.groupingBy { it.from.domain }.eachCount()
    private val trustedDomains = this.trusted.map { baseDomain(it) }.toSet()
    private val spamSubjects = this.spam.map { subjectKey(it.subject) }.filter { it.size >= MIN_SUBJECT }.toSet()
    private val readSubjects = read.map { subjectKey(it.subject) }.toSet()

    fun judge(mail: Mail): Verdict {
        if (mail.from.email in trusted) return Verdict(false, "You know this sender")
        if (mail.answered) return Verdict(false, "You answered it")
        rule(mail)?.let { return Verdict(true, it) }
        return Verdict(false, "Nothing suspicious")
    }

    /** Why [mail] is surely spam, or null. */
    private fun rule(mail: Mail): String? {
        val (sender, domain) = mail.from.email to mail.from.domain
        if (sender in trusted) return null
        trick(mail)?.let { return it }
        if (sender.isNotEmpty() && (spamSenders[sender] ?: 0) > (readSenders[sender] ?: 0)) return "This sender sent spam before"
        // A few opened mails don't clear a domain, because opening spam is easily done.
        val bad = maxOf(spamDomains[domain] ?: 0, spamDomains[mail.from.host] ?: 0) + (known.domains[domain] ?: 0)
        if (bad >= MIN_DOMAIN && bad > 3 * (readDomains[domain] ?: 0) && domain !in trustedDomains && domain !in SHARED_DOMAINS) return "Spam often comes from $domain"
        pretends(mail)?.let { return it }
        val subject = subjectKey(mail.subject)
        if ((subject in spamSubjects || subject in known.subjects) && subject !in readSubjects) return "Same subject as earlier spam"
        return null
    }

    internal companion object {
        const val MIN_DOMAIN = 3
        const val MIN_SUBJECT = 3

        /** Anyone can have an address here, so they say nothing about the sender. */
        val SHARED_DOMAINS = setOf(
            "", "centrum.cz", "atlas.cz", "volny.cz", "centrum.sk", "seznam.cz", "email.cz", "post.cz", "azet.sk", "gmail.com",
            "googlemail.com", "outlook.com", "hotmail.com", "live.com", "yahoo.com", "icloud.com", "me.com", "proton.me", "protonmail.com",
        )
    }
}

private val Person.domain get() = baseDomain(email)
private val Person.host get() = email.substringAfterLast('@', "")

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
    words.firstOrNull { zeroAsO(it) }?.let { return "Zero instead of an O: $it" }
    if (GIBBERISH.containsMatchIn(mail.preview)) return "Contains random characters"
    return null
}

/** CASiN0 or 0nline, but not Auth0 or codes like NKJGU0, AB0123 and XK0RTD. */
private fun zeroAsO(word: String): Boolean {
    if (word.count { it.isLetter() } < 4 || word.any { it in '1'..'9' }) return false
    val plain = word.lowercase().replace('0', 'o')
    return (Regex("0\\p{L}").containsMatchIn(word) || Regex("[ck]asin0", RegexOption.IGNORE_CASE).containsMatchIn(word)) &&
        !Regex("[bcdfghjklmnpqrstvwxz]{3}").containsMatchIn(plain)
}

/**
 * Says whom [mail] pretends to be from: its name has a well-known company, or is an address, that its real address doesn't match.
 * The real address can be forged too, but Google, Microsoft and most others tell mail servers to refuse that.
 */
internal fun pretends(mail: Mail): String? {
    val domain = mail.from.domain
    if (domain.isEmpty()) return null
    val shown = Regex("[\\w.+-]+@([\\w-]+\\.)+\\w+").matchEntire(mail.from.name.trim())?.value?.lowercase()
    // People do put another address of theirs there.
    if (shown != null && baseDomain(shown) != domain && domain !in SpamFilter.SHARED_DOMAINS) return "Claims to be $shown"
    val name = " " + split(mail.from.name).joinToString(" ") + " "
    val brand = BRANDS.entries.firstOrNull { (brand, own) -> " $brand " in name && own.none { it in domain } }
    return brand?.let { "Claims to be ${it.key}, but comes from $domain" }
}

/** Companies that spam likes to pretend to be, and what their real domains contain. Not Albert or Centrum, which are also a name and a word. */
private val BRANDS = mapOf(
    "google" to listOf("google", "youtube"), "microsoft" to listOf("microsoft", "office", "live.com", "bing", "skype"), "onedrive" to listOf("onedrive", "microsoft"),
    "icloud" to listOf("icloud", "apple"), "mcafee" to listOf("mcafee"), "air bank" to listOf("airbank"), "airbank" to listOf("airbank"),
    "unicredit" to listOf("unicredit"), "generali" to listOf("generali"), "aliexpress" to listOf("aliexpress", "alibaba"), "alza" to listOf("alza"),
    "ppl" to listOf("ppl"), "ceska posta" to listOf("cpost", "ceskaposta", "postaonline"), "kaufland" to listOf("kaufland"), "lidl" to listOf("lidl"),
    "tesco" to listOf("tesco"), "decathlon" to listOf("decathlon"), "hornbach" to listOf("hornbach"),
)

private val PLAIN = Regex("[a-zA-Z]")

/** Phonetic letters, other alphabets with similar letters, and mathematical letters. Not Japanese and the like, which real mail mixes with Latin. */
private val LOOKALIKE = Regex("[\\u0250-\\u02AF\\u2C60-\\u2C7F\\x{1D400}-\\x{1D7FF}\\p{IsGreek}\\p{IsCyrillic}\\p{IsArmenian}\\p{IsCherokee}\\p{IsTai_Le}]")
private val MARKS = Regex("\\p{M}|\\p{Cf}")
private val GIBBERISH = Regex("(?<!\\S)[a-zA-Z0-9]{60,}")

/** Repeated spam often only changes numbers, so they are left out. */
internal fun subjectKey(subject: String) = split(subject).toSet()

/** Lowercase without accents. NFKD also turns letters like 𝐁 back into B. */
internal fun plain(text: String) = Normalizer.normalize(text, Normalizer.Form.NFKD).replace(MARKS, "").lowercase()

private fun split(text: String) = plain(text)
    .replace('\u0251', 'a').replace(Regex("(?<=\\p{L})0|0(?=\\p{L})"), "o")
    .split(Regex("[^\\p{L}]+")).filter { it.length in 3..30 }
