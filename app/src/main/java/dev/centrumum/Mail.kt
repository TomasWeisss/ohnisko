package dev.centrumum

import org.json.JSONArray
import org.json.JSONObject

data class Person(val name: String, val email: String) {
    val label get() = name.ifBlank { email }.ifBlank { "Unknown sender" }
}

data class Folder(val id: String, val name: String, val unread: Int, val system: String, val level: Int)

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
) {
    /** Moving gives a mail a new [id], but this stays. */
    val key get() = "$time|${from.email}|$subject"

    fun isSame(other: Mail) = id == other.id || key == other.key

    /** The same shape as Centrum's, so [mail] reads both. */
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("from", people(listOf(from))).put("to", people(to)).put("subject", subject).put("preview", preview)
        .put("recv-time", (time / 1000).toString()).put("seen", seen).put("answered", answered).put("has-attachments", attachments)
}

data class MailBody(val html: Boolean, val text: String, val cc: List<Person>, val attachments: List<String>)

/** Centrum's names for its own folders. */
const val INBOX = "inbox"
const val SENT = "sent"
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
    preview = o.text("preview"),
    time = (o.text("recv-time").toLongOrNull() ?: 0) * 1000,
    seen = o.flag("seen"),
    answered = o.flag("answered"),
    attachments = o.flag("has-attachments"),
)

fun folder(o: JSONObject) = Folder(o.text("id"), o.text("name"), o.text("unread").toIntOrNull() ?: 0, o.text("system").lowercase(), o.text("level").toIntOrNull() ?: 0)

fun mailBody(o: JSONObject) = MailBody(
    html = o.flag("has-html"),
    text = o.text("body"),
    cc = o.persons("cc"),
    attachments = o.optJSONArray("att").objects().map { it.text("filename").ifEmpty { it.text("name") } }.filter { it.isNotEmpty() },
)

fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

private fun people(list: List<Person>) = JSONArray(list.map { JSONObject().put("name", it.name).put("email", it.email) })

private fun JSONObject.persons(key: String) = optJSONArray(key).objects().map { Person(it.text("name"), it.text("email").trim().lowercase()) }

private fun JSONObject.text(key: String) = if (isNull(key)) "" else opt(key).toString()

/** The server isn't consistent about true, 1 and "1". */
private fun JSONObject.flag(key: String) = text(key).lowercase() in setOf("true", "1", "yes")
