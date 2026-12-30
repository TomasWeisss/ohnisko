package tomasweiss.ohnisko

import androidx.annotation.StringRes
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

/** [header] is its name in the mail itself, in any language. */
enum class Kind(val header: String, @param:StringRes val text: Int) { TO("To", R.string.to), CC("Cc", R.string.cc), BCC("Bcc", R.string.bcc) }

data class Recipient(val person: Person, val kind: Kind = Kind.TO)

/** A file to send. */
class Enclosed(val name: String, val type: String, val data: ByteArray)

/** A mail being written. [quote] is the HTML of the mail it answers or forwards. [references] are the ids of the mails before an answer. */
data class Draft(
    val recipients: List<Recipient> = emptyList(),
    val subject: String = "",
    val text: String = "",
    val quote: String = "",
    val files: List<Enclosed> = emptyList(),
    val references: List<String> = emptyList(),
)

/** The last try to store a [version] of a draft at Centrum. */
data class Upload(val version: String, val state: State) {
    /** [STARTED] if nobody knows yet whether it arrived, and [LOST] if Centrum took it but it can't be found there. */
    enum class State { STARTED, STORED, LOST }
}

/** A [draft] on this phone, until Centrum has it. [original] is the mail in Centrum's drafts folder that it replaces. */
class Kept(val id: String, val original: String?, val time: Long, val draft: Draft, val upload: Upload? = null) {
    /** Another one after each change. */
    val version by lazy {
        MessageDigest.getInstance("SHA-256").digest(draft.toJson().toString().toByteArray()).take(8).joinToString("") { "%02x".format(it) }
    }

    fun with(original: String? = this.original, upload: Upload? = this.upload) = Kept(id, original, time, draft, upload)

    /** To show it in the list of mails. */
    val mail get() = Mail(
        id, Person("", ""), draft.recipients.map { it.person }, draft.subject, draft.text.trim().replace('\n', ' ').take(200),
        time, seen = true, answered = false, attachments = draft.files.isNotEmpty(),
    )

    fun toJson(): JSONObject = draft.toJson().put("id", id).put("original", original).put("time", time)
        .put("upload", upload?.let { JSONObject().put("version", it.version).put("state", it.state.name) })
}

private fun Draft.toJson() = JSONObject()
    .put("subject", subject).put("text", text).put("quote", quote).put("references", JSONArray(references))
    .put("recipients", JSONArray(recipients.map { JSONObject().put("name", it.person.name).put("email", it.person.email).put("kind", it.kind.name) }))
    .put("files", JSONArray(files.map { JSONObject().put("name", it.name).put("type", it.type).put("data", Base64.getEncoder().encodeToString(it.data)) }))

fun kept(o: JSONObject) = Kept(
    o.getString("id"), if (o.isNull("original")) null else o.getString("original"), o.getLong("time"),
    Draft(
        o.optJSONArray("recipients").objects().map { Recipient(Person(it.getString("name"), it.getString("email")), Kind.valueOf(it.getString("kind"))) },
        o.getString("subject"), o.getString("text"), o.getString("quote"),
        o.optJSONArray("files").objects().map { Enclosed(it.getString("name"), it.getString("type"), Base64.getDecoder().decode(it.getString("data"))) },
        o.optJSONArray("references").let { a -> (0 until (a?.length() ?: 0)).map { a!!.getString(it) } },
    ),
    o.optJSONObject("upload")?.let { Upload(it.getString("version"), Upload.State.valueOf(it.getString("state"))) },
)

/** The Message-ID of a [version] of the draft with this [id] at Centrum. It is the only way to find it there again. */
internal fun draftId(id: String, version: String) = "<$id.$version@ohnisko.draft>"
private val DRAFT_ID = Regex("<[^<>@\\s]+@ohnisko\\.draft>")

internal fun messageId(head: String) =
    headerLines(head).firstOrNull { it.startsWith("Message-ID:", ignoreCase = true) }?.substringAfter(':')?.trim().orEmpty()

// Only plain characters, so an address can never add headers to the mail.
private const val LOCAL = "[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+"
internal val ADDRESS = Regex("$LOCAL@[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)*\\.[A-Za-z0-9-]{2,}")

fun isAddress(text: String) = ADDRESS.matches(text)

/** The finished addresses in what was [typed] or pasted, and the rest that is still being typed. */
internal fun takeAddresses(typed: String): Pair<List<String>, String> {
    val end = typed.indexOfLast { it in ",; \n\t" } + 1
    val found = ADDRESS.findAll(typed.take(end)).map { it.value.lowercase() }.distinct().toList()
    return if (found.isEmpty()) found to typed else found to typed.drop(end)
}

/** To the sender, or to the recipients again when [me] wrote it. With [all] also to everyone else. */
internal fun replyTo(mail: Mail, body: MailBody, me: String, all: Boolean): Draft {
    val mine = mail.from.email == me
    val to = if (mine) mail.to.ifEmpty { listOf(mail.from) } else listOf(mail.from)
    val others = if (all) (if (mine) body.cc else mail.to + body.cc).filter { it.email != me } else emptyList()
    return Draft(
        recipients = (to.map { Recipient(it) } + others.map { Recipient(it, Kind.CC) }).filter { isAddress(it.person.email) }.distinctBy { it.person.email },
        subject = prefixed("Re", mail.subject, "re|odp"),
        quote = quote(mail, body),
    )
}

internal fun forward(mail: Mail, body: MailBody, files: List<Enclosed>) =
    Draft(subject = prefixed("Fwd", mail.subject, "fwd?"), quote = quote(mail, body, styles = true), files = files)

private fun prefixed(prefix: String, subject: String, same: String) =
    if (Regex("^\\s*($same)\\s*:", RegexOption.IGNORE_CASE).containsMatchIn(subject)) subject else "$prefix: $subject"

/**
 * The earlier mail below the usual lines: in the language of the phone, with addresses instead of names, and
 * a date without the time. It doesn't tell who got a Bcc. With [styles] it keeps the whole look of the mail. They would
 * also apply to what the user writes, so that gets [PLAIN_LOOK], and answers go without them.
 */
internal fun quote(mail: Mail, body: MailBody, language: String = Locale.getDefault().language, styles: Boolean = false): String {
    val html = when {
        !body.html -> textHtml(body.text)
        styles -> styled(body.text)
        else -> withoutHead(body.text).replace(HIDDEN, "").replace(FRAME, "")
    }
    val (title, from, to, date, subject) = when (language) {
        "cs" -> listOf("____________ Původní zpráva: ___________", "Od", "Komu", "Datum", "Předmět")
        "sk" -> listOf("____________ Pôvodná správa: ___________", "Od", "Komu", "Dátum", "Predmet")
        else -> listOf("___________ Original message: ___________", "From", "To", "Date", "Subject")
    }
    val time = Calendar.getInstance().apply { timeInMillis = mail.time }
    // Slovak has no months of its own there either.
    val month = (if (language == "cs") CZECH_MONTHS else ENGLISH_MONTHS)[time.get(Calendar.MONTH)]
    val lines = listOf(
        title, "> $from: ${mail.from.email}", "> $to: ${(mail.to + body.cc).joinToString(", ") { it.email }}",
        "> $date: ${time.get(Calendar.DAY_OF_MONTH)} $month ${time.get(Calendar.YEAR)}", "> $subject: ${mail.subject}", ">", "",
    )
    val header = lines.joinToString("") { escape(it) + "<br>\n" }
    return "<br>\n" + (if (hasStyles(html)) "<div$PLAIN_LOOK>$header</div>\n" else header) + html
}

private val ALL = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
private val HIDDEN = Regex("<(script|style|title)\\b.*?(</\\1\\s*>|\\z)", ALL)
private val FRAME = Regex("<!doctype[^<>]*>|</?(html|head|body)\\b[^<>]*>", ALL)
/** Finds comments too, because the styles in those are only for Outlook. */
private val STYLE_OR_COMMENT = Regex("<!--(-?>|.*?(-->|\\z))|<style\\b[^<>]*>.*?</style\\s*>", ALL)
private val BODY = Regex("<body\\b([^<>]*)>", RegexOption.IGNORE_CASE)
private val LOOK = Regex("(?<![\\w-])(style|class|bgcolor|text)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"']+))", RegexOption.IGNORE_CASE)
private val HEX = Regex("[0-9a-f]{6}", RegexOption.IGNORE_CASE)

private const val PLAIN_LOOK = " style=\"margin:0;padding:8px;color:#000;background:#fff;font:16px sans-serif;text-align:left\""

private fun hasStyles(html: String) = html.contains("<style", ignoreCase = true)

/** The mail as a part of another one, with the styles from its head, and a div in place of its body. */
private fun styled(html: String): String {
    val rest = withoutHead(html)
    // The same start, so what is missing is the head.
    val start = html.commonPrefixWith(rest).length
    val head = html.substring(start, start + html.length - rest.length)
    val styles = STYLE_OR_COMMENT.each(head).map { it.group() }.filter { it.startsWith("<style", ignoreCase = true) }.joinToString("") { "$it\n" }
    val look = BODY.find(rest)?.let { bodyLook(it.groupValues[1]) }.orEmpty()
    // One that never ends would hide everything after it, also in the mail around it.
    val content = rest.replace(HIDDEN) { if (it.groupValues[1].equals("style", ignoreCase = true) && it.groupValues[2].isNotEmpty()) it.value else "" }.replace(FRAME, "")
    return styles + if (look.isEmpty()) content else "<div$look>$content</div>"
}

/** The [attributes] of a body, as those of a div. */
private fun bodyLook(attributes: String): String {
    val found = LOOK.findAll(attributes).associate { it.groupValues[1].lowercase() to (it.groupValues[2] + it.groupValues[3] + it.groupValues[4]).replace("\"", "&quot;") }
    fun color(name: String) = found[name]?.let { if (HEX.matches(it)) "#$it" else it }
    val style = listOfNotNull(color("bgcolor")?.let { "background-color:$it" }, color("text")?.let { "color:$it" }, found["style"]).joinToString(";")
    return (if (style.isEmpty()) "" else " style=\"$style\"") + found["class"]?.let { " class=\"$it\"" }.orEmpty()
}

private fun withoutHead(html: String): String {
    val start = Regex("<head\\b", RegexOption.IGNORE_CASE).find(html)?.range?.first ?: return html
    val end = Regex("</head\\s*>", RegexOption.IGNORE_CASE).find(html, start)?.range?.last ?: return html
    return html.removeRange(start, end + 1)
}

private val CZECH_MONTHS = listOf("ledna", "února", "března", "dubna", "května", "června", "července", "srpna", "září", "října", "listopadu", "prosince")
private val ENGLISH_MONTHS = listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")

internal fun escape(text: String) = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

private fun textHtml(text: String) = escape(text).replace("\r\n", "\n").replace("  ", "&nbsp; ").replace("\n", "<br>\n")

internal fun Draft.html() = "<div${if (hasStyles(quote)) PLAIN_LOOK else ""}>${textHtml(text)}</div>$quote"

private val OWN = Regex("<div( style=[^<>]*)?>")

/** The text and the quote of a draft that this app wrote, exactly as they were. Null if it may be from another app. */
internal fun splitOwn(head: String, html: String): Pair<String, String>? {
    if (!DRAFT_ID.matches(messageId(head))) return null
    val rest = html.trimStart()
    val start = OWN.matchAt(rest, 0)?.value?.length ?: return null
    val end = rest.indexOf("</div>", start)
    if (end < 0) return null
    val text = rest.substring(start, end).replace(Regex("<br ?/?>(\r?\n)?"), "\n")
    return if ('<' in text) null else unescape(text) to rest.drop(end + 6)
}

/** The text and the quote of a draft from another app. */
internal fun splitQuote(html: String): Pair<String, String> {
    val at = html.indexOf("<blockquote", ignoreCase = true)
    return if (at < 0) html to "" else html.take(at) to html.drop(at)
}

/** Whom the draft with this [head] goes to as a Bcc, which Centrum leaves out when it sends the text. */
internal fun bcc(head: String): List<Person> = headerLines(head).filter { it.startsWith("Bcc:", ignoreCase = true) }
    // A name can look like an address too.
    .flatMap { ADDRESS.findAll(it.substringAfter(':').replace(Regex("\"[^\"]*\""), " ")) }.map { Person("", it.value.lowercase()) }.distinct()

/** The whole mail in the format that mail servers use. Leaves out who gets a Bcc, or everyone would see them. Only a draft, which has a [draftId], keeps them. */
internal fun eml(from: Person, draft: Draft, now: Date = Date(), draftId: String? = null): ByteArray {
    val line = "=_${UUID.randomUUID()}"
    fun list(kind: Kind) = draft.recipients.filter { it.kind == kind }.joinToString(",\r\n ") { address(it.person) }
    val out = java.io.ByteArrayOutputStream()
    fun put(text: String) = out.write((text + "\r\n").toByteArray())
    put("From: ${address(from)}")
    for (kind in if (draftId == null) listOf(Kind.TO, Kind.CC) else Kind.entries) list(kind).let { if (it.isNotEmpty()) put("${kind.header}: $it") }
    put("Subject: ${if (PLAIN.matches(draft.subject) && "=?" !in draft.subject) draft.subject else encoded(draft.subject)}")
    put("Date: ${SimpleDateFormat("EEE, d MMM yyyy HH:mm:ss Z", Locale.US).format(now)}")
    put("Message-ID: ${draftId ?: "<${UUID.randomUUID()}@${from.email.substringAfter('@')}>"}")
    // Without them, other mail programs may not show the answer with the rest of the conversation.
    if (draft.references.isNotEmpty()) put("In-Reply-To: ${draft.references.last()}\r\nReferences: ${draft.references.joinToString("\r\n ")}")
    put("MIME-Version: 1.0")
    // Spam filters distrust HTML without the same as plain text, and text in base64.
    val both = "$line-text"
    val html = draft.html()
    val text = "Content-Type: multipart/alternative; boundary=\"$both\"\r\n" + listOf("plain" to htmlText(html), "html" to html).joinToString("") { (type, content) ->
        "\r\n--$both\r\nContent-Type: text/$type; charset=utf-8\r\nContent-Transfer-Encoding: quoted-printable\r\n\r\n${quotedPrintable(content)}"
    } + "\r\n--$both--"
    if (draft.files.isEmpty()) put(text) else put("Content-Type: multipart/mixed; boundary=\"$line\"\r\n\r\n--$line\r\n$text")
    draft.files.forEach {
        val name = URLEncoder.encode(safeName(it.name), "UTF-8").replace("+", "%20").replace("*", "%2A")
        // Mail inside mail may not be encoded, so it goes as an ordinary file.
        val type = it.type.takeIf { t -> TYPE.matches(t) && !t.startsWith("message/") && !t.startsWith("multipart/") } ?: "application/octet-stream"
        put("\r\n--$line\r\nContent-Type: $type\r\nContent-Disposition: attachment; filename*=UTF-8''$name\r\nContent-Transfer-Encoding: base64\r\n")
        out.write(Base64.getMimeEncoder().encode(it.data))
    }
    if (draft.files.isNotEmpty()) put("\r\n--$line--")
    if (out.size() > MAX_MAIL) throw Problem(R.string.files_too_large)
    return out.toByteArray()
}

/** Rough, but only for the few who read mail without HTML. */
private fun htmlText(html: String) = unescape(
    html.replace(HIDDEN, "").replace(Regex("\\s+"), " ").replace(Regex("<br\\b[^<>]*> ?|</(p|div|tr|li|h\\d)\\s*>|<blockquote\\b[^<>]*>", RegexOption.IGNORE_CASE), "\n").replace(Regex("<[^<>]*>"), ""),
).trim()

/** Text in plain letters and lines of at most 76 characters. */
internal fun quotedPrintable(text: String) = text.replace("\r\n", "\n").split('\n').joinToString("\r\n") { line ->
    val bytes = line.toByteArray()
    val out = StringBuilder()
    var length = 0
    bytes.forEachIndexed { i, byte ->
        val plain = byte in 33..126 && byte != '='.code.toByte() || byte == ' '.code.toByte() && i < bytes.lastIndex
        val next = if (plain) byte.toInt().toChar().toString() else "=%02X".format(byte.toInt() and 0xFF)
        if (length + next.length > 75) {
            out.append("=\r\n")
            length = 0
        }
        out.append(next)
        length += next.length
    }
    out
}

private const val MAX_MAIL = 25 * 1024 * 1024
private val PLAIN = Regex("[ -~]{0,200}")
private val TYPE = Regex("[A-Za-z0-9.+-]+/[A-Za-z0-9.+-]+")

private fun address(person: Person): String {
    if (!isAddress(person.email)) throw Problem(R.string.not_an_address, person.email)
    val name = person.name.trim()
    return if (name.isEmpty() || name.equals(person.email, ignoreCase = true)) person.email
    else "${if (Regex("[A-Za-z0-9 ]{1,60}").matches(name)) name else encoded(name)} <${person.email}>"
}

/** Mail headers only take plain letters. One encoded word is at most 75 characters, and must not split a letter. */
private fun encoded(text: String): String {
    val words = mutableListOf(StringBuilder())
    text.codePoints().forEach {
        val letter = String(Character.toChars(it))
        if ((words.last().toString() + letter).toByteArray().size > 45) words += StringBuilder()
        words.last().append(letter)
    }
    return words.joinToString("\r\n ") { "=?UTF-8?B?${Base64.getEncoder().encodeToString(it.toString().toByteArray())}?=" }
}
