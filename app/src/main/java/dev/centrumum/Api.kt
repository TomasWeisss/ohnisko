package dev.centrumum

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class HttpError(val code: Int) : IOException("Centrum answered with error $code")

/** Centrum doesn't accept the saved password (any more). */
class SignInFailed : IOException("Centrum didn't accept this email and password")

/**
 * The private API of Centrum's own Android app (2.1.338). Nothing about it is documented, so it can change at any time.
 * It also has DELETE emails, which removes them for good. That is left out on purpose: deleting here moves to the trash.
 */
class Api(private val settings: Settings) {
    private val signIn = Mutex()

    suspend fun signIn(email: String, password: String) {
        val answer = try {
            withContext(Dispatchers.IO) { request("POST", "$MOBILE/user/login", JSONObject().put("email", email).put("password", password), null, ::text) }
        } catch (e: HttpError) {
            throw if (e.code in 400..404) SignInFailed() else e
        }
        settings.token = JSONObject(answer).optString("token").ifEmpty { throw SignInFailed() }
    }

    suspend fun folders(): List<Folder> = JSONArray(call("GET", "folder")).objects().map(::folder)

    suspend fun labels(): List<Label> = JSONArray(call("GET", "label")).objects().map(::label)

    suspend fun storage(): Storage? = storage(JSONObject(call("GET", "settings")))

    /** Newest first, [PAGE] at a time. The first [page] is 0. A [label] has mail from all folders, so then [folder] is null. */
    suspend fun mails(folder: String?, page: Int = 0, search: String = "", label: String? = null): List<Mail> {
        val query = buildMap {
            if (folder != null) put("folder", folder)
            if (label != null) put("label", label)
            put("i", "$page")
            put("pp", "$PAGE")
            if (search.isNotBlank()) {
                put("fulltext", search)
                put("fulltext_fields", "to,from,subject,body")
            }
        }
        val answer = JSONObject(call("GET", "emails?" + query.map { (k, v) -> "$k=${encode(v)}" }.joinToString("&")))
        return answer.optJSONArray("emails").objects().map(::mail).filter { it.id.isNotEmpty() }
    }

    suspend fun body(id: String): MailBody {
        val answer = JSONObject(call("GET", "message/${encode(id)}?format=original&fqdn-images=1&require-inline-data=1"))
        return mailBody(answer.optJSONObject("message") ?: throw IOException("Centrum sent no message"))
    }

    /** Hands the file to [save] while it arrives, because it can be large. */
    suspend fun <T> attachment(mail: String, id: String, save: (InputStream) -> T): T =
        call("GET", "message/${encode(mail)}/attachment/${encode(id)}/download", read = save)

    /** Marking alone leaves the mail where it is, so it also has to be moved, just like Centrum's app does. */
    suspend fun spam(ids: List<String>, folders: List<Folder>) {
        patch("markSpam", ids)
        move(ids, folders.id(SPAM))
    }

    suspend fun notSpam(ids: List<String>, folders: List<Folder>) {
        patch("markNoSpam", ids)
        move(ids, folders.id(INBOX))
    }

    private fun List<Folder>.id(system: String) = firstOrNull { it.system == system }?.id ?: throw IOException("Centrum has no $system folder")

    suspend fun markRead(ids: List<String>, read: Boolean) = patch(if (read) "markRead" else "markUnread", ids)
    suspend fun move(ids: List<String>, folder: String) = patch("move", ids, "folderId" to folder)
    suspend fun setLabel(ids: List<String>, label: String, on: Boolean) = patch(if (on) "setLabel" else "removeLabel", ids, "labelId" to label)

    private suspend fun patch(op: String, ids: List<String>, target: Pair<String, String>? = null) {
        // Old spam can be hundreds of mails, and nobody knows how many Centrum takes at once.
        for (some in ids.chunked(PAGE)) {
            val body = JSONObject().put("op", op).put("query", JSONObject().put("ids", JSONArray(some)))
            if (target != null) body.put(target.first, target.second)
            // The real result is in the answer, not in the HTTP status.
            val status = JSONObject(call("PATCH", "emails", body)).optInt("status")
            if (status != 200) throw HttpError(status)
        }
    }

    private suspend fun call(method: String, path: String, body: JSONObject? = null) = call(method, path, body, ::text)

    private suspend fun <T> call(method: String, path: String, body: JSONObject? = null, read: (InputStream) -> T): T = withContext(Dispatchers.IO) {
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
            val password = settings.password ?: throw SignInFailed()
            try {
                signIn(settings.email, password)
            } catch (e: SignInFailed) {
                settings.signOut()
                throw e
            }
            settings.token!!
        }
    }

    private fun text(answer: InputStream) = answer.readBytes().decodeToString()

    private fun <T> request(method: String, url: String, body: JSONObject?, token: String?, read: (InputStream) -> T): T {
        val http = URL(url).openConnection() as HttpURLConnection
        try {
            http.requestMethod = method
            http.connectTimeout = 15_000
            http.readTimeout = 30_000
            http.setRequestProperty("Content-Type", "application/json")
            http.setRequestProperty("X-GMAPI-App", APP_KEY)
            if (token != null) http.setRequestProperty("X-GMAPI-Token", token)
            if (body != null) {
                http.doOutput = true
                http.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            if (http.responseCode !in 200..299) throw HttpError(http.responseCode)
            return http.inputStream.use(read)
        } finally {
            http.disconnect()
        }
    }

    private fun encode(text: String) = URLEncoder.encode(text, "UTF-8").replace("+", "%20")

    companion object {
        const val PAGE = 50
        private const val MAIL = "https://mailapi.centrum.cz"
        private const val MOBILE = "https://mobileapi.centrum.cz"

        /** The same for every copy of Centrum's app. It identifies the app, not the user. */
        private const val APP_KEY = "ABUSbJn3EIXLfJFDcJob"
    }
}
