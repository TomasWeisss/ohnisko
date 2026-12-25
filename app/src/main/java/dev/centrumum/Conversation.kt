package dev.centrumum

private val PREFIXES = Regex("^\\s*((re|odp|fwd?|aw|wg|sv)(\\[\\d+])?\\s*:\\s*)+", RegexOption.IGNORE_CASE)
private val FORWARDED = Regex("^\\s*(fwd?|wg)\\s*:", RegexOption.IGNORE_CASE)

/** Without what answering and forwarding put before it. */
internal fun bareSubject(subject: String) = subject.replace(PREFIXES, "").trim()

/**
 * The mails of [found] that belong to [mail], and itself, oldest first. Centrum doesn't tell what answers what, so this goes by the
 * subject and the people. A mail without "Re:" starts a new conversation, or all monthly invoices would be one.
 */
// ponytail: someone who removes the "Re:" splits a conversation. The headers from Api.head would know better, but need a request for each mail
internal fun conversation(mail: Mail, found: List<Mail>, me: String): List<Mail> {
    fun others(m: Mail) = (m.to + m.from).map { it.email }.toSet() - me
    val subject = plain(bareSubject(mail.subject))
    if (subject.isEmpty()) return listOf(mail)
    val people = others(mail)
    val same = (listOf(mail) + found).distinctBy { it.id }.distinctBy { it.key }
        .filter { m -> plain(bareSubject(m.subject)) == subject && others(m).let { it == people || it.any(people::contains) } }
        .sortedBy { it.time }
    val at = same.indexOf(mail)
    fun starts(m: Mail) = !PREFIXES.containsMatchIn(m.subject)
    val from = (at downTo 0).firstOrNull { starts(same[it]) } ?: 0
    val to = (at + 1..same.lastIndex).firstOrNull { starts(same[it]) } ?: same.size
    return same.subList(from, to)
}

private val FROM = Regex("\\b(Od|From|Von)\\s*:", RegexOption.IGNORE_CASE)
// The accents may be written as entities.
private val DATE = Regex("\\b(Datum|D\\S{1,8}tum|Date|Sent|Gesendet|Odesl\\S{1,8}no)\\s*:", RegexOption.IGNORE_CASE)
private val SUBJECT = Regex("\\b(P\\S{1,8}edm\\S{1,8}t|Predmet|Subject|Betreff)\\s*:", RegexOption.IGNORE_CASE)
private val TAG = Regex("<[^<>]*>")
/** Empty space and lines such as "--- Original message ---" right before the quote, but no pictures. Never tries twice, or long lines would take forever. */
private val BEFORE = Regex("(?:<(?!img\\b)[^<>]*>|\\s|&nbsp;|&#160;|&gt;|(?<![^\\s>])>|[-_]{4,}+(?:[^<>\\n]{0,40}?[-_]{4,}+)?+)++$")
private val MARKED = Regex("<(div|blockquote)\\b[^>]*(gmail_quote|moz-cite-prefix|yahoo_quoted|type=[\"']?cite|margin:\\s?16px 0)[^>]*>", RegexOption.IGNORE_CASE)
private val OUTLOOK = Regex("<div\\b[^>]*\\bid=[\"']?(divRplyFwdMsg|appendonsend)\\b[^>]*>", RegexOption.IGNORE_CASE)
private val BLOCK = Regex("<(/?)blockquote\\b[^>]*>", RegexOption.IGNORE_CASE)

/**
 * Where the copy of the earlier mails starts in the text of [body], or null if there is none. Also null when in doubt: for forwarded
 * mail that isn't an [answer], when there is nothing before the copy, or when someone wrote below or between the lines of a marked one.
 */
internal fun quoteStart(subject: String, body: MailBody, answer: Boolean): Int? {
    // Some people also answer with "Fwd:".
    if (!answer && FORWARDED.containsMatchIn(subject)) return null
    val text = body.text
    val found = listOfNotNull(
        headerStart(text),
        if (body.html) MARKED.find(text)?.range?.first?.takeIf { endsQuoted(text, it) } else arrowStart(text),
        if (body.html) OUTLOOK.find(text)?.range?.first else null,
    )
    return found.minOrNull()?.takeIf { !isBlank(text.take(it)) }
}

/** Most mail programs repeat who wrote the earlier mail, when, and about what. */
private fun headerStart(text: String): Int? {
    val at = FROM.findAll(text).firstOrNull {
        val next = text.substring(it.range.first, minOf(text.length, it.range.first + 6000)).replace(TAG, " ").let(::unescape).take(800)
        DATE.containsMatchIn(next) && SUBJECT.containsMatchIn(next)
    }?.range?.first ?: return null
    val start = maxOf(0, at - 1500)
    return start + (BEFORE.find(text.substring(start, at))?.range?.first ?: (at - start))
}

/** Whether everything after [start] is in blockquotes, apart from the line that says who wrote it. */
private fun endsQuoted(text: String, start: Int): Boolean {
    var depth = 0
    var end = -1
    for (tag in BLOCK.findAll(text, start)) {
        if (depth == 0 && end >= 0 && !isBlank(text.substring(end, tag.range.first))) return false
        depth = if (tag.groupValues[1].isEmpty()) depth + 1 else maxOf(0, depth - 1)
        end = tag.range.last + 1
    }
    return end >= 0 && (depth > 0 || isBlank(text.substring(end)))
}

/** Plain text that ends with lines starting with ">". */
private fun arrowStart(text: String): Int? {
    val lines = text.split('\n')
    var first = lines.size
    while (first > 0 && (lines[first - 1].isBlank() || lines[first - 1].trimStart().startsWith('>'))) first--
    if (lines.drop(first).none { it.trimStart().startsWith('>') }) return null
    // "On Monday Jana wrote:"
    if (first > 0 && lines[first - 1].trimEnd().endsWith(':')) first--
    return lines.take(first).sumOf { it.length + 1 }.coerceAtMost(text.length)
}

private val INVISIBLE = Regex("<(style|head|title)\\b.*?</\\1\\s*>|<!--.*?-->|<(?!img\\b)[^<>]*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

private fun isBlank(html: String) = unescape(html.replace(INVISIBLE, "")).replace("&#160;", "").replace('\u00a0', ' ').isBlank()

private val ID = Regex("<[!-;=?-~]{1,250}>")

/** The ids an answer has to name, from the [head] of the mail it answers: that of the mail itself is the last. */
internal fun references(head: String): List<String> {
    val lines = head.replace("\r\n", "\n").replace(Regex("\n[ \t]+"), " ").split('\n')
    fun ids(name: String) = lines.filter { it.startsWith("$name:", ignoreCase = true) }.flatMap { line -> ID.findAll(line).map { it.value } }
    val own = ids("Message-ID").firstOrNull() ?: return emptyList()
    val before = (ids("References").ifEmpty { ids("In-Reply-To") } - own).distinct()
    // The first and the newest are enough to find the conversation.
    return (if (before.size > 20) before.take(1) + before.takeLast(19) else before) + own
}
