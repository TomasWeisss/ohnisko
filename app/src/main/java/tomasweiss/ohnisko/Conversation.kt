package tomasweiss.ohnisko

import java.text.Normalizer

private val PREFIXES = Regex("^\\s*((re|odp|fwd?|aw|wg|sv)(\\[\\d+])?\\s*:\\s*)+", RegexOption.IGNORE_CASE)
internal val FORWARDED = Regex("^\\s*(fwd?|wg)\\s*:", RegexOption.IGNORE_CASE)

/** Without what answering and forwarding put before it. */
internal fun bareSubject(subject: String) = subject.replace(PREFIXES, "").trim()

/** What a conversation is about. The first mail keeps its "Fwd:" while it is alone, because then it does say something. */
internal fun title(subject: String, several: Boolean) =
    if (several || PREFIXES.containsMatchIn(subject) && !FORWARDED.containsMatchIn(subject)) bareSubject(subject) else subject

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
private val MARKED = Regex("<(div|blockquote)\\b(?>[^<>]*?(gmail_quote|moz-cite-prefix|yahoo_quoted|type=[\"']?cite|margin:\\s?16px 0))[^<>]*>", RegexOption.IGNORE_CASE)
private val OUTLOOK = Regex("<div\\b(?>[^<>]*?\\bid=[\"']?(divRplyFwdMsg|appendonsend)\\b)[^<>]*>", RegexOption.IGNORE_CASE)
private val BLOCK = Regex("<(/?)blockquote\\b[^<>]*>", RegexOption.IGNORE_CASE)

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
    // Each needs a closer look, so not for a mail that is full of them.
    val at = FROM.findAll(text).take(100).firstOrNull {
        val next = text.substring(it.range.first, minOf(text.length, it.range.first + 6000)).replace(TAG, " ").let(::unescape).take(800)
        DATE.containsMatchIn(next) && SUBJECT.containsMatchIn(next)
    }?.range?.first ?: return null
    val start = maxOf(0, at - 1500)
    return start + (BEFORE.find(text.substring(start, at))?.range?.first ?: (at - start))
}

/** A mail inside another one, with the [comment] of who forwarded it. They could have written anything here, so it proves nothing about [from]. */
data class Forwarded(val comment: String, val from: Person, val to: String, val cc: String, val date: String, val subject: String, val text: String)

/** No standard says how to forward, but nearly all mail programs put these lines above the mail, in the language of who forwards. */
private val LABELS = mapOf(
    "from" to setOf("od", "from", "von"), "to" to setOf("komu", "to", "an"), "cc" to setOf("kopie", "kopia", "cc", "kopie (cc)"),
    "date" to setOf("datum", "date", "sent", "odeslano", "odoslane", "gesendet"), "subject" to setOf("predmet", "subject", "betreff"),
    "reply" to setOf("odpoved na", "reply-to", "antwort an"),
).flatMap { (field, labels) -> labels.map { it to field } }.toMap()
private val BREAK = Regex("<br\\b[^<>]*>|</?(p|div|table|tr|li|blockquote|h\\d)\\b[^<>]*>", RegexOption.IGNORE_CASE)
private val NEWLINE = Regex("\n")
/** Empty space after the lines. Leaves tags that open something, because they belong to the mail. */
private val AFTER = Regex("(?:\\s|&nbsp;|&#160;|&gt;|>|<br\\b[^<>]*>|</[a-z]+\\s*>)*+", RegexOption.IGNORE_CASE)
/** Apple Mail and Mailmate have no line around it. */
private val INTRO = Regex("(Begin forwarded message|Forwarded message|Začátek přeposílané zprávy)\\s?:(<[^<>]*>|\\s|&nbsp;)*+$", RegexOption.IGNORE_CASE)
private val STYLES = Regex("<style\\b.*?(</style\\s*>|\\z)", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val SPACES = Regex("[\\s\u00a0]+")
private val ACCENT = Regex("&([a-zA-Z])(acute|caron|uml|ring);")
private val ACCENTS = mapOf("acute" to "\u0301", "caron" to "\u030C", "uml" to "\u0308", "ring" to "\u030A")

/** The mail that [body] forwards, or null if there is none. With a comment before it, the [subject] has to say that it was forwarded. */
internal fun forwarded(subject: String, body: MailBody): Forwarded? {
    val text = body.text
    val breaks = (if (body.html) BREAK else NEWLINE).each(text).map { it.start() until it.end() }.toList()
    val lines = (listOf(0) + breaks.map { it.last + 1 }).zip(breaks.map { it.first } + text.length) { from, to -> from to to }
    fun read(i: Int) = lines[i].let { (from, to) -> line(text.substring(from, to), body.html) }
    for (first in lines.indices) {
        if (field(read(first)) == null) continue
        val fields = mutableMapOf<String, String>()
        var last = ""
        var end = 0
        fun complete() = fields.keys.containsAll(listOf("from", "date", "subject"))
        for (i in first until minOf(lines.size, first + 30)) {
            val line = read(i)
            val found = field(line)
            if (found != null) {
                if (found.first in fields) break
                last = found.first
                fields[last] = found.second
            } else if (line.isEmpty()) {
                if (complete()) break else continue
            } else {
                // The rest of a long line.
                if (complete() && (i == lines.lastIndex || field(read(i + 1)) == null)) break
                fields[last] = "${fields[last]} $line".trim()
            }
            end = lines[i].second
        }
        if (!complete()) continue
        val from = fields.getValue("from")
        val email = ADDRESS.find(from.take(1000))?.value.orEmpty()
        val name = from.replace(Regex("[<\\[(].*"), "").trim(' ', '"', '\'').takeIf { !it.equals(email, ignoreCase = true) }.orEmpty()
        if (name.isEmpty() && email.isEmpty()) return null
        val above = text.take(lines[first].first)
        // Both parts need them.
        val styles = if (body.html) STYLES.each(above).joinToString("") { it.group() } else ""
        var before = if (body.html) above.replace(STYLES, "") else above
        repeat(2) { before = before.dropEmptyEnd().replace(INTRO, "") }
        val comment = if (isBlank(before)) "" else styles + before
        if (comment.isNotEmpty() && !FORWARDED.containsMatchIn(subject)) return null
        val rest = AFTER.matchAt(text, end)?.range?.last?.plus(1) ?: end
        return Forwarded(
            comment, Person(name, email.lowercase()), fields["to"].orEmpty(), fields["cc"].orEmpty(), fields.getValue("date"), fields.getValue("subject"),
            styles + text.substring(rest),
        )
    }
    return null
}

private fun String.dropEmptyEnd(): String {
    val start = maxOf(0, length - 1500)
    return BEFORE.find(substring(start))?.let { take(start + it.range.first) } ?: this
}

/** What is visible of a line, without the ">" of quotes. */
private fun line(raw: String, html: Boolean): String {
    val text = if (html) unescape(raw.replace(TAG, " ").replace(ACCENT) { it.groupValues[1] + ACCENTS[it.groupValues[2]] }) else raw
    return Normalizer.normalize(text, Normalizer.Form.NFC).replace(SPACES, " ").trimStart('>', ' ').trimEnd()
}

private fun field(line: String): Pair<String, String>? {
    val colon = line.indexOf(':')
    if (colon !in 2..15) return null
    return LABELS[plain(line.take(colon)).trim(' ', '*')]?.let { it to line.drop(colon + 1).trim(' ', '*') }
}

/** Whether everything after [start] is in blockquotes, apart from the line that says who wrote it. */
private fun endsQuoted(text: String, start: Int): Boolean {
    var depth = 0
    var end = -1
    for (tag in BLOCK.each(text)) {
        if (tag.start() < start) continue
        if (depth == 0 && end >= 0 && !isBlank(text.substring(end, tag.start()))) return false
        depth = if (tag.group(1).isNullOrEmpty()) depth + 1 else maxOf(0, depth - 1)
        end = tag.end()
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

private val INVISIBLE = Regex("<(style|script|title)\\b.*?(</\\1\\s*>|\\z)|<!--(-?>|.*?(-->|\\z))|<(?!img\\b)[^<>]*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

private fun isBlank(html: String) = unescape(html.replace(INVISIBLE, "")).replace("&#160;", "").replace('\u00a0', ' ').isBlank()

private val ID = Regex("<[!-;=?-~]{1,250}>")

/** One line for each header of a [head], also for those that were split. */
internal fun headerLines(head: String) = head.replace("\r\n", "\n").replace(Regex("\n[ \t]+"), " ").split('\n')

/** The ids an answer has to name, from the [head] of the mail it answers: that of the mail itself is the last. */
internal fun references(head: String): List<String> {
    val lines = headerLines(head)
    fun ids(name: String) = lines.filter { it.startsWith("$name:", ignoreCase = true) }.flatMap { line -> ID.each(line).map { it.group() } }
    val own = ids("Message-ID").firstOrNull() ?: return emptyList()
    val before = (ids("References").ifEmpty { ids("In-Reply-To") } - own).distinct()
    // The first and the newest are enough to find the conversation.
    return (if (before.size > 20) before.take(1) + before.takeLast(19) else before) + own
}
