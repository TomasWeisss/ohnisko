package tomasweiss.ohnisko

import androidx.annotation.StringRes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.util.UUID

/** Something to tell the user, in their language. */
open class Problem(@param:StringRes val text: Int, vararg val args: Any) : IOException(args.joinToString())

class HttpError(val code: Int) : Problem(R.string.error_code, code)

/** Centrum doesn't accept the saved password (any more). */
class SignInFailed : Problem(R.string.sign_in_failed)

/**
 * Centrum's own API for mail on phones, as of its version 2.1.338. Nothing about it is documented, so it can change at any time.
 */
class Api(private val settings: Settings) {
    private val signIn = Mutex()

    suspend fun signIn(email: String, password: String) {
        settings.token = newToken(email, password)
    }

    private suspend fun newToken(email: String, password: String): String {
        val answer = try {
            withContext(Dispatchers.IO) { request("POST", "$MOBILE/user/login", Payload(JSONObject().put("email", email).put("password", password)), null, ::text) }
        } catch (e: HttpError) {
            // Centrum answers 403 to a wrong password, and 401 if it wants a second factor. Anything else is a problem of the server, which must not delete the saved one.
            throw if (e.code == 401 || e.code == 403) SignInFailed() else e
        }
        return JSONObject(answer).optString("token").ifEmpty { throw SignInFailed() }
    }

    suspend fun folders(): List<Folder> = JSONArray(call("GET", "folder")).objects().map(::folder)

    suspend fun labels(): List<Label> = JSONArray(call("GET", "label")).objects().map(::label)

    /** Centrum puts it at the end. */
    suspend fun addLabel(name: String, color: Int): Label =
        Label(labelled("POST", "label", JSONObject().put("name", name).put("color", "$color")).optString("id").ifEmpty { throw Problem(R.string.something_wrong) }, name, color)

    /** Stores the name and colour of [label], and moves it one place [up] or [down]. Centrum can't move it further at once. */
    suspend fun changeLabel(label: Label, up: Boolean = false, down: Boolean = false) {
        labelled("PATCH", "label/${encode(label.id)}", JSONObject().put("name", label.name).put("color", "${label.color}").put("move_up", up).put("move_down", down))
    }

    /** The mails that have it stay. */
    suspend fun deleteLabel(id: String) {
        labelled("DELETE", "label/${encode(id)}")
    }

    /** Labels answer with a word, not a number like mails. */
    private suspend fun labelled(method: String, path: String, body: JSONObject? = null): JSONObject {
        val answer = try {
            JSONObject(call(method, path, body))
        } catch (e: HttpError) {
            throw if (e.code == 409) Problem(R.string.label_exists) else e
        }
        if (answer.optString("status") != "ok") throw Problem(R.string.label_problem)
        return answer
    }

    suspend fun storage(): Storage? = storage(JSONObject(call("GET", "settings")))

    /** Newest first, [PAGE] at a time. The first [page] is 0. A [label] has mail from all folders, so then [folder] is null. */
    suspend fun mails(folder: String?, page: Int = 0, search: String = "", label: String? = null, fields: String = "to,from,subject,body"): List<Mail> {
        val query = buildMap {
            if (folder != null) put("folder", folder)
            if (label != null) put("label", label)
            put("i", "$page")
            put("pp", "$PAGE")
            if (search.isNotBlank()) {
                put("fulltext", search)
                put("fulltext_fields", fields)
            }
        }
        val answer = JSONObject(call("GET", "emails?" + query.map { (k, v) -> "$k=${encode(v)}" }.joinToString("&")))
        return answer.optJSONArray("emails").objects().map(::mail).filter { it.id.isNotEmpty() }
    }

    suspend fun body(id: String): MailBody {
        val answer = JSONObject(call("GET", "message/${encode(id)}?format=original&fqdn-images=1&require-inline-data=1"))
        return mailBody(answer.optJSONObject("message") ?: throw Problem(R.string.no_message))
    }

    /** The headers of the original mail. Stops reading after them, because the files come in the same answer. */
    suspend fun head(id: String): String = call("GET", "message/${encode(id)}/eml") { answer ->
        answer.bufferedReader().lineSequence().dropWhile { it.isBlank() }.takeWhile { it.isNotEmpty() }.take(2000).joinToString("\n")
    }

    /** Hands the file to [save] while it arrives, because it can be large. */
    suspend fun <T> attachment(mail: String, id: String, save: (InputStream) -> T): T =
        call("GET", "message/${encode(mail)}/attachment/${encode(id)}/download", read = save)

    /** Marking alone leaves the mail where it is, so it also has to be moved. */
    suspend fun spam(ids: List<String>, folders: List<Folder>) {
        patch("markSpam", ids)
        move(ids, folders.id(SPAM))
    }

    suspend fun notSpam(ids: List<String>, folders: List<Folder>) {
        patch("markNoSpam", ids)
        move(ids, folders.id(INBOX))
    }

    private fun List<Folder>.id(system: String) = firstOrNull { it.system == system }?.id ?: throw Problem(R.string.no_folder, system)

    suspend fun markRead(ids: List<String>, read: Boolean) = patch(if (read) "markRead" else "markUnread", ids)
    suspend fun move(ids: List<String>, folder: String) = patch("move", ids, "folderId" to folder)
    /** Deletes everything in the trash for good, also what isn't loaded here. */
    suspend fun emptyTrash(folders: List<Folder>) {
        // Nobody knows what Centrum would delete without a folder.
        val trash = folders.id(TRASH).ifBlank { throw Problem(R.string.no_folder, TRASH) }
        checked("DELETE", JSONObject().put("query", JSONObject().put("folder", trash)))
    }

    suspend fun setLabel(ids: List<String>, label: String, on: Boolean) = patch(if (on) "setLabel" else "removeLabel", ids, "labelId" to label)

    private suspend fun patch(op: String, ids: List<String>, target: Pair<String, String>? = null) {
        // Old spam can be hundreds of mails, and nobody knows how many Centrum takes at once.
        for (some in ids.chunked(PAGE)) {
            val body = JSONObject().put("op", op).put("query", JSONObject().put("ids", JSONArray(some)))
            if (target != null) body.put(target.first, target.second)
            checked("PATCH", body)
        }
    }

    /** The real result is in the answer, not in the HTTP status. */
    private suspend fun checked(method: String, body: JSONObject) {
        val status = JSONObject(call(method, "emails", body)).optInt("status")
        if (status != 200) throw HttpError(status)
    }

    suspend fun send(from: Person, draft: Draft) {
        // For drafts Centrum reports errors that aren't true, so an error here doesn't prove that nothing was sent.
        val answer = try {
            JSONObject(post("sendmail", from, draft))
        } catch (_: SocketTimeoutException) {
            throw Problem(R.string.send_unanswered)
        }
        if (answer.optString("status") != "ok") throw Problem(R.string.send_problem)
    }

    /**
     * Puts a copy into the drafts folder, with [id] as its Message-ID. Centrum always answers with an error and never tells the id of
     * the mail, and it ignores the draft_id that should replace an earlier copy (tested in December 2026).
     */
    suspend fun saveDraft(from: Person, draft: Draft, id: String) {
        post("sendmail/emldraft", from, draft, id)
    }

    private suspend fun post(path: String, from: Person, draft: Draft, id: String? = null): String {
        val account = JSONObject(call("GET", "sendmail"))
        // Centrum wants a captcha here, which can't be shown in this app.
        if (account.optBoolean("locked") || account.optBoolean("spammer")) {
            throw Problem(R.string.send_robot)
        }
        val fields = mapOf("from" to from.email, "to" to draft.recipients.joinToString(",") { it.person.email }, "recaptcha_token" to "")
        val body = withContext(Dispatchers.Default) { form(fields, eml(from, draft, draftId = id)) }
        return try {
            call("POST", path, body, ::text)
        } catch (e: HttpError) {
            throw if (e.code == 413) Problem(R.string.mail_too_large) else e
        }
    }

    private fun form(fields: Map<String, String>, eml: ByteArray): Payload {
        val line = "form-${UUID.randomUUID()}"
        val start = fields.map { (name, value) -> "--$line\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n" }.joinToString("") +
            "--$line\r\nContent-Disposition: form-data; name=\"eml\"; filename=\"tmp.eml\"\r\nContent-Type: multipart/form-data\r\n\r\n"
        return Payload("multipart/form-data; boundary=$line", start.toByteArray() + eml + "\r\n--$line--\r\n".toByteArray())
    }

    private class Payload(val type: String, val data: ByteArray) {
        constructor(json: JSONObject) : this("application/json", json.toString().toByteArray())
    }

    private suspend fun call(method: String, path: String, body: JSONObject? = null) = call(method, path, body?.let(::Payload), ::text)

    private suspend fun <T> call(method: String, path: String, body: Payload? = null, read: (InputStream) -> T): T = withContext(Dispatchers.IO) {
        val token = settings.token ?: renew(null)
        try {
            request(method, "$MAIL/$path", body, token, read)
        } catch (e: HttpError) {
            if (e.code != 401 && e.code != 403) throw e
            request(method, "$MAIL/$path", body, renew(token), read)
        }
    }

    /** Signs in again, unless another call already did. */
    private suspend fun renew(old: String?): String = signIn.withLock {
        settings.token?.takeIf { it != old } ?: run {
            // Repeated tries with a wrong password could lock the account, so the user has to sign in again.
            val session = settings.session
            val password = settings.password ?: throw SignInFailed()
            try {
                newToken(settings.email, password).also { settings.during(session) { settings.token = it } }
            } catch (e: SignInFailed) {
                settings.during(session) { settings.signOut() }
                throw e
            }
        }
    }

    private fun text(answer: InputStream) = answer.readBytes().decodeToString()

    private fun <T> request(method: String, url: String, body: Payload?, token: String?, read: (InputStream) -> T): T {
        val first = URL(url)
        var address = first
        var redirects = 0
        while (true) {
            val http = address.openConnection() as HttpURLConnection
            try {
                // Followed here, because Android would send the token along to any server.
                http.instanceFollowRedirects = false
                http.requestMethod = method
                http.connectTimeout = 15_000
                http.readTimeout = 30_000
                http.setRequestProperty("Content-Type", body?.type ?: "application/json")
                if (sameServer(first, address)) {
                    http.setRequestProperty("X-GMAPI-App", APP_KEY)
                    if (token != null) http.setRequestProperty("X-GMAPI-Token", token)
                }
                if (body != null) {
                    http.doOutput = true
                    // Also keeps Android from quietly sending again when the connection drops, which could send a mail twice.
                    http.setFixedLengthStreamingMode(body.data.size)
                    http.outputStream.use { it.write(body.data) }
                }
                val code = http.responseCode
                val next = if (method == "GET" && code in REDIRECTS && redirects++ < 5) http.getHeaderField("Location") else null
                if (next == null) {
                    if (code !in 200..299) throw HttpError(code)
                    return http.inputStream.use(read)
                }
                address = URL(address, next)
            } finally {
                http.disconnect()
            }
        }
    }

    private fun encode(text: String) = URLEncoder.encode(text, "UTF-8").replace("+", "%20")

    companion object {
        const val PAGE = 50
        private const val MAIL = "https://mailapi.centrum.cz"
        private const val MOBILE = "https://mobileapi.centrum.cz"
        private val REDIRECTS = setOf(301, 302, 303, 307, 308)

        /** The same for everyone. It doesn't identify the user. */
        private const val APP_KEY = "ABUSbJn3EIXLfJFDcJob"
    }
}

/** Whether [next] may get what was meant for [first]. */
internal fun sameServer(first: URL, next: URL) =
    next.protocol == first.protocol && next.host.equals(first.host, ignoreCase = true) &&
        (next.port == -1 || next.port == next.defaultPort) && next.userInfo == null
