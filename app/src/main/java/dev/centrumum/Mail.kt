package dev.centrumum

import org.json.JSONArray
import org.json.JSONObject
import java.util.regex.Matcher

data class Person(val name: String, val email: String) {
    /** Empty if nothing is known. */
    val label get() = name.ifBlank { email }

    /** Whether the address or a word of the name starts with [typed]. Accents don't matter, so Tomas finds Tomáš. */
    fun matches(typed: String) = plain(typed.trim()).let { plain(email).startsWith(it) || " $it" in " ${plain(name)}" }
}

/** [count] is all its mail, also what was read. */
data class Folder(val id: String, val name: String, val unread: Int, val system: String, val level: Int, val count: Int = 0) {
    /** The same shape as Centrum's, so [folder] reads both. */
    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("unread", unread).put("system", system).put("level", level).put("count", count)
}

/** [color] is Centrum's number for it, not a colour value. */
data class Label(val id: String, val name: String, val color: Int)

/** The longest name that Centrum's app allows. */
const val LABEL_LENGTH = 12

/** What is wrong with [name] for [label], or for a new one if that is null. Null if nothing is. */
fun nameProblem(name: String, label: Label?, labels: List<Label>): Int? = when {
    // Those made elsewhere can be longer, and must still be able to get another colour.
    name == label?.name -> null
    name.length > LABEL_LENGTH -> R.string.label_too_long
    labels.any { it.id != label?.id && it.name.equals(name, ignoreCase = true) } -> R.string.label_exists
    else -> null
}

/** Takes the item at [from] out and puts it back in at [to]. */
fun <T> List<T>.moved(from: Int, to: Int) = toMutableList().apply { add(to, removeAt(from)) }.toList()

/** In bytes. */
data class Storage(val used: Long, val max: Long)

data class Mail(
    val id: String,
    val from: Person,
    val to: List<Person>,
    val subject: String,
    val preview: String,
    /** Milliseconds. */
    val time: Long,
    val seen: Boolean,
    val answered: Boolean,
    val attachments: Boolean,
    /** The [Label.id]s. */
    val labels: Set<String> = emptySet(),
    /** The [Folder.id] it came from. */
    val folder: String = "",
) {
    /** Moving gives a mail a new [id], but this stays. */
    val key get() = "$time|${from.email}|$subject"

    fun isSame(other: Mail) = id == other.id || key == other.key

    /** The same shape as Centrum's, so [mail] reads both. */
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("from", people(listOf(from))).put("to", people(to)).put("subject", subject).put("preview", preview)
        .put("recv-time", (time / 1000).toString()).put("seen", seen).put("answered", answered).put("has-attachments", attachments)
        .put("labels", labels.joinToString(",")).put("folder-id", folder)
}

/** [quote] is where the copy of earlier mails starts in the [text], and [forwarded] the mail inside it, if that was looked for and found. */
data class MailBody(val html: Boolean, val text: String, val cc: List<Person>, val attachments: List<Attachment>, val bcc: List<Person> = emptyList(), val quote: Int? = null, val forwarded: Forwarded? = null)

/** [size] is in bytes, or 0 if unknown. */
data class Attachment(val id: String, val name: String, val size: Long, val calendar: Boolean = false)

/** Centrum's names for its own folders. */
const val INBOX = "inbox"
const val SENT = "sent"
const val DRAFTS = "drafts"
const val TRASH = "trash"
const val SPAM = "spam"

/** Newsletters that Centrum sorts out by itself. Not spam. */
const val BULK = "bulk"

fun mail(o: JSONObject) = Mail(
    // Centrum's app reads "id"; some answers may only have "msg-id".
    id = o.text("id").ifEmpty { o.text("msg-id") },
    from = o.persons("from").firstOrNull() ?: Person("", ""),
    to = o.persons("to"),
    subject = o.text("subject"),
    preview = plainPreview(o.text("preview")),
    time = (o.text("recv-time").toLongOrNull() ?: 0) * 1000,
    seen = o.flag("seen"),
    answered = o.flag("answered"),
    attachments = o.flag("has-attachments"),
    labels = o.text("labels").split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet(),
    folder = o.text("folder-id"),
)

fun folder(o: JSONObject) = Folder(
    o.text("id"), o.text("name"), o.text("unread").toIntOrNull() ?: 0, o.text("system").lowercase(), o.text("level").toIntOrNull() ?: 0,
    count = o.text("count").toIntOrNull() ?: 0,
)

fun label(o: JSONObject) = Label(o.text("id"), o.text("name"), o.text("color").toIntOrNull() ?: 0)

/** Null if Centrum doesn't say how much there is. */
fun storage(o: JSONObject): Storage? {
    val quota = o.optJSONObject("settings")?.optJSONObject("quota") ?: return null
    return Storage(quota.text("used-size").toLongOrNull() ?: return null, quota.text("max-size").toLongOrNull() ?: return null)
}

/** Counts in 1024s like Centrum's app. Android's own formatter counts in 1000s, so it would show other numbers. */
fun fileSize(bytes: Long) = when {
    bytes >= 1 shl 30 -> "%.1f GB".format(bytes / (1 shl 30).toDouble())
    bytes >= 1 shl 20 -> "%.1f MB".format(bytes / (1 shl 20).toDouble())
    else -> "${(bytes + 1023) / 1024} kB"
}

fun mailBody(o: JSONObject) = MailBody(
    html = o.flag("has-html"),
    text = if (o.flag("has-html")) o.text("body") else plainText(o.text("body")),
    cc = o.persons("cc"),
    bcc = o.persons("bcc"),
    attachments = o.optJSONArray("att").objects()
        .map {
            val calendar = it.text("type").startsWith("text/calendar", ignoreCase = true)
            // Invitations often come without a name.
            val given = plainName(it.text("filename").ifEmpty { it.text("name") }).ifEmpty { if (calendar) "invite.ics" else "" }
            val name = if (given.isEmpty()) "" else safeName(given)
            Attachment(it.text("id"), name, it.text("size").toLongOrNull() ?: 0, calendar || name.endsWith(".ics", ignoreCase = true))
        }.filter { it.name.isNotEmpty() },
)

/** Centrum sends file names escaped for a web page, such as "gibby\&#039;s guide.pdf". */
internal fun plainName(name: String) = unescape(name).replace("\\'", "'").replace("\\\"", "\"")

/** Mail without HTML comes ready for a web page too, with a tag at every line end and around every web address. */
internal fun plainText(text: String) = unescape(text.replace(Regex("<a href=\"([^\"]*)\"[^<>]*>\\1</a>"), "$1").replace(Regex("<br ?/?>(\\r?\\n)?"), "\n"))

// Patterns for mail stop at the next tag, never try twice within one, and let what is never closed go on to the end, as browsers do.
// Otherwise a single large mail could keep the app busy for minutes, see HostileMailTest.
private val MARKUP = Regex(
    "<!--.*?(-->|\\z)|<(head|style|script)\\b.*?(</\\2\\s*>|\\z)|<![^>]*(>|\\z)|</?[a-z][a-z0-9:]*(\\s[^>]*|/)?(>|\\z)",
    setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
)

/** Some senders put HTML into the plain text. Centrum cuts the preview off anywhere, also within a tag. */
internal fun plainPreview(text: String) = if ('<' in text) text.replace(MARKUP, " ").replace(Regex("\\s+"), " ").trim() else text

/** Where Centrum puts the pictures that came with a mail. They need the token, so the app has to load them. */
internal const val ENCLOSED = "https://mailapi.centrum.cz/download/"
private val ENCLOSED_PICTURE = Regex("${Regex.escape(ENCLOSED)}([0-9a-fA-F]+)/([0-9.]+)")

/** The ids of the mail and of the attachment, or null if [url] is something else. */
internal fun enclosedPicture(url: String) = ENCLOSED_PICTURE.matchEntire(url)?.destructured?.let { (mail, id) -> mail to id }

/** The ids of the attachments that [html] may show as pictures. */
internal fun enclosedPictures(html: String) = ENCLOSED_PICTURE.each(html).map { it.group(2)!! }.toSet()

private val OWN_IMAGE = Regex("<img\\b(?>[^<>]*?\\ssrc\\s*=\\s*[\"']?(data:|${Regex.escape(ENCLOSED)}))[^<>]*>", RegexOption.IGNORE_CASE)
private val PICTURE = Regex("<img|background", RegexOption.IGNORE_CASE)

/** Whether [html] may have pictures from the internet, not only ones that came with it. */
internal fun hasWebPictures(html: String) = PICTURE.containsMatchIn(html.replace(OWN_IMAGE, ""))

// Without the punctuation after it, which belongs to the sentence.
private val WEB = Regex("https?://[^\\s<>\"]*[^\\s<>\".,;:!?')\\]]", RegexOption.IGNORE_CASE)

/** Plain [text] for a web page, with links that work. */
internal fun linked(text: String): String {
    var end = 0
    return WEB.each(text).joinToString("") {
        val before = text.substring(end, it.start())
        end = it.end()
        "${escape(before)}<a href=\"${escape(it.group())}\">${escape(it.group())}</a>"
    } + escape(text.substring(end))
}

private val NUMBERED = Regex("&#(\\d{1,5});")

internal fun unescape(text: String) = NUMBERED.replaceEach(text) { it.group(1)!!.toInt().toChar().toString() }
    .replace("&nbsp;", " ").replace("&quot;", "\"").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

/**
 * All matches in [text], each only until the next. On Android, findAll and replace with a function copy the whole text again for every
 * match, which takes seconds for a large mail.
 */
internal fun Regex.each(text: String): Sequence<Matcher> = sequence {
    val matcher = toPattern().matcher(text)
    while (matcher.find()) yield(matcher)
}

internal fun Regex.replaceEach(text: String, replacement: (Matcher) -> String): String {
    val out = StringBuilder()
    var done = 0
    for (match in each(text)) {
        out.append(text, done, match.start()).append(replacement(match))
        done = match.end()
    }
    return out.append(text, done, text.length).toString()
}

fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

private fun people(list: List<Person>) = JSONArray(list.map { JSONObject().put("name", it.name).put("email", it.email) })

private fun JSONObject.persons(key: String) = optJSONArray(key).objects().map { Person(it.text("name"), it.text("email").trim().lowercase()) }

private fun JSONObject.text(key: String) = if (isNull(key)) "" else opt(key).toString()

/** The server isn't consistent about true, 1 and "1". */
private fun JSONObject.flag(key: String) = text(key).lowercase() in setOf("true", "1", "yes")
