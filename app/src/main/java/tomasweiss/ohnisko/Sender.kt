package tomasweiss.ohnisko

import java.net.IDN

/** Whether a mail really comes from the domain it names as its sender. [UNCONFIRMED] if Centrum looked and found neither, [UNKNOWN] if it says nothing. */
internal enum class Sender { PROVEN, FORGED, UNCONFIRMED, UNKNOWN }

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
    val (verdict, domain) = DMARC.find(result)?.destructured ?: return confirmed(result, from)
    val host = from.substringAfterLast('@').let { runCatching { IDN.toASCII(it) }.getOrDefault(it) }.lowercase()
    return when (verdict.lowercase()) {
        // With another domain, the server looked at a different sender than the one shown here.
        "pass" -> if (domain.isNotEmpty() && ".$host".endsWith(".${domain.lowercase()}")) Sender.PROVEN else Sender.FORGED
        "fail" -> Sender.FORGED
        // The domain has no rules, or they couldn't be read.
        else -> confirmed(result, from)
    }
}

/** For a domain without rules of its own: whether the server that sent the mail, or a signature in it, belongs to that domain. */
private fun confirmed(result: String, from: String): Sender {
    val (before, spf, mailer, after) = CHECKS.find(result)?.destructured ?: return Sender.UNCONFIRMED
    val own = baseDomain(from.lowercase())
    if (spf.equals("pass", ignoreCase = true) && baseDomain(mailer.lowercase()) == own) return Sender.PROVEN
    // Centrum reports one signature. With two, the sender may have written one of them.
    val signer = SIGNED.matchEntire(before + after)?.groupValues?.get(1) ?: return Sender.UNCONFIRMED
    return if (baseDomain("@" + signer.lowercase()) == own) Sender.PROVEN else Sender.UNCONFIRMED
}

private val CENTRUM = Regex("^antispam\\d*\\.centrum\\.cz;", RegexOption.IGNORE_CASE)

private const val SIGNATURE = "(?:; dkim=\\w+(?: \\([^()]*\\))?(?: header\\.i=[^\\s;\"]*)?)?"

/** The whole line, or the sender could add checks inside the address they choose. */
private val CHECKS = Regex(
    "^[\\w.]+($SIGNATURE); spf=(\\w+) smtp\\.mailfrom=([^\\s;\"@]*@[\\w.-]+); spf=\\w+ smtp\\.helo=[^\\s;\"]*($SIGNATURE)(?:; dmarc=[^;]*)?\\z", RegexOption.IGNORE_CASE,
)
private val SIGNED = Regex("; dkim=pass \\([^()]*\\) header\\.i=[^\\s;\"@]*@([\\w.-]+)", RegexOption.IGNORE_CASE)

/** Only at the end, because the sender chooses some of the text before it. */
private val DMARC = Regex("; dmarc=(\\w+)(?: \\([^()]*\\))?(?: d=([\\w.-]+))?\\z", RegexOption.IGNORE_CASE)
