package dev.centrumum

import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Not a test: tools/update-spam-list.sh runs it. It's here to split and count exactly like the filter does. */
class UpdateSpamList {
    @Test fun update() {
        val folder = System.getenv("SPAM_DATA")
        assumeTrue(folder != null)
        fun mails(file: String, key: String) = JSONObject(File(folder, file).readText()).getJSONArray(key).objects().map(::mail)
        // Spam from years ago says little about what comes next.
        val spam = mails("marked.json", "marked").filter { System.currentTimeMillis() - it.time < 365 * 24 * 3_600_000L }
        val inbox = mails("lessons.json", "inbox").filter { trick(it) == null }
        val email = Regex("name=\"email\">([^<]+)<").find(File(folder, "settings.xml").readText())!!.groupValues[1]
        // Spam likes to address people by name.
        val names = (spam + inbox).flatMap { it.to }.filter { it.email == email }.map { it.name }
        val personal = (names + email.substringBefore('@')).flatMap { subjectKey(it) }.toSet()

        val old = KnownSpam.shipped
        val inboxDomains = inbox.map { baseDomain(it.from.email) }.toSet()
        // Only spammers' own domains have several subdomains sending spam. Others are often real sites that were hacked or forged.
        val domains = spam.groupBy { baseDomain(it.from.email) }
            .filterValues { mails -> mails.map { it.from.email.substringAfterLast('@') }.distinct().size > 1 }.mapValues { it.value.size }
            .filter { (domain, count) -> count >= SpamFilter.MIN_DOMAIN && domain !in inboxDomains && domain !in SpamFilter.SHARED_DOMAINS }
        // Short subjects like "Information about your subscription" are used by real senders too.
        val subjects = spam.map { subjectKey(it.subject) }.filter { key -> key.size >= 6 && key.none { it in personal } }.toSet() -
            inbox.map { subjectKey(it.subject) }.toSet()
        File("src/main/resources/spam.txt").writeText(KnownSpam(old.domains + domains, old.subjects + subjects).toString())
    }
}
