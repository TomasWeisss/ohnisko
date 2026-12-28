package dev.centrumum

import java.net.IDN

/** Whether a mail really comes from the domain it names as its sender. */
internal enum class Sender { PROVEN, FORGED, UNKNOWN }

/**
 * What Centrum's server found out when the mail with this [head] arrived, which claims to come [from] this address.
 * Anyone can write such a line into their own mail. Each server adds its lines on top, so only those above the second
 * "Received" are Centrum's: the first is from handing the mail on inside Centrum, the second from getting it.
 */
internal fun sender(head: String, from: String): Sender {
    var received = 0
    val result = headerLines(head).takeWhile { !it.startsWith("Received:", ignoreCase = true) || ++received < 2 }
        .firstOrNull { it.startsWith("Authentication-Results:", ignoreCase = true) }?.substringAfter(':')?.trim() ?: return Sender.UNKNOWN
    if (!CENTRUM.containsMatchIn(result)) return Sender.UNKNOWN
    val (verdict, domain) = DMARC.find(result)?.destructured ?: return Sender.UNKNOWN
    val host = from.substringAfterLast('@').let { runCatching { IDN.toASCII(it) }.getOrDefault(it) }.lowercase()
    return when (verdict.lowercase()) {
        // With another domain, the server looked at a different sender than the one shown here.
        "pass" -> if (domain.isNotEmpty() && ".$host".endsWith(".${domain.lowercase()}")) Sender.PROVEN else Sender.FORGED
        "fail" -> Sender.FORGED
        // The domain has no rules, or they couldn't be read.
        else -> Sender.UNKNOWN
    }
}

private val CENTRUM = Regex("^antispam\\d*\\.centrum\\.cz;", RegexOption.IGNORE_CASE)

/** Only at the end, because the sender chooses some of the text before it. */
private val DMARC = Regex("; dmarc=(\\w+)(?: \\([^()]*\\))?(?: d=([\\w.-]+))?\\z", RegexOption.IGNORE_CASE)
