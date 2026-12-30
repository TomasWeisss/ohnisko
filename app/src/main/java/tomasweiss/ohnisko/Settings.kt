package tomasweiss.ohnisko

import android.content.Context
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlinx.coroutines.CancellationException

/** Mail in the inbox that the filter calls spam. */
data class Caught(val mail: Mail, val reason: Reason)

/** Everything the app keeps. The mail itself stays on the server, except for what the filter learns from and the start of the inbox. */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val secrets = SecretStore(context)
    private val caughtFile = File(context.filesDir, "caught.json")
    private val markedFile = File(context.filesDir, "marked.json")
    private val lessonsFile = File(context.filesDir, "lessons.json")
    private val inboxFile = File(context.filesDir, "inbox.json")
    private val draftsFolder = File(context.filesDir, "drafts")

    val email get() = prefs.getString("email", "").orEmpty()
    val password get() = secrets.get("password")
    val signedIn get() = secrets.has("password")

    /** Decrypting takes 10 to 20 ms, and every request needs it. */
    private var knownToken: String? = null
    private val tokenLock = Any()
    var token: String?
        get() = synchronized(tokenLock) { knownToken ?: secrets.get("token").also { knownToken = it } }
        set(value) = synchronized(tokenLock) {
            knownToken = null
            if (value == null) secrets.remove("token") else if (!secrets.set("token", value)) throw Problem(R.string.cannot_store)
            knownToken = value
        }

    /** Another one after each [forget]. */
    @Volatile
    var session = 0
        private set

    /**
     * Does [work] unless the account was forgotten since [session]. A request that is on its way can't be stopped, so without this
     * its answer could bring back what was deleted, or mix two accounts.
     */
    @Synchronized
    fun <T> during(session: Int, work: () -> T): T = if (session == this.session) work() else throw CancellationException("Signed out")

    fun saveAccount(email: String, password: String) {
        if (!secrets.set("password", password)) throw Problem(R.string.cannot_store)
        prefs.edit { putString("email", email) }
    }

    /** Keeps what the filter knows, for signing in again after changing the password. */
    fun signOut() {
        secrets.remove("password")
        token = null
    }

    /** For another account. */
    @Synchronized
    fun forget() {
        session++
        signOut()
        prefs.edit { clear() }
        caughtFile.delete()
        lessonsFile.delete()
        markedFile.delete()
        inboxFile.delete()
        draftsFolder.deleteRecursively()
    }

    /** Whether the [Setup] of a new account isn't finished yet. */
    var settingUp: Boolean
        get() = prefs.getBoolean("setting_up", false)
        set(value) = prefs.edit { putBoolean("setting_up", value) }

    /** Off at first: the filter then only notes what it would do. */
    var moveSpam: Boolean
        get() = prefs.getBoolean("move_spam", false)
        set(value) = prefs.edit { putBoolean("move_spam", value) }

    /** Loads pictures in all mail except spam, instead of only from [pictureSenders]. */
    var allPictures: Boolean
        get() = prefs.getBoolean("all_pictures", false)
        set(value) = prefs.edit { putBoolean("all_pictures", value) }

    /** Shows [Logos]. Off at first, because DuckDuckGo then sees who writes to the user. */
    var logos: Boolean
        get() = prefs.getBoolean("logos", false)
        set(value) = prefs.edit { putBoolean("logos", value) }

    /** Shows mails with their answers, and hides the copies of earlier mails. Off at first, because Centrum doesn't tell what belongs together. */
    var conversations: Boolean
        get() = prefs.getBoolean("conversations", false)
        set(value) = prefs.edit { putBoolean("conversations", value) }

    var pictureSenders: Set<String>
        get() = prefs.getStringSet("picture_senders", emptySet()).orEmpty().toSet()
        set(value) = prefs.edit { putStringSet("picture_senders", value) }

    /** Senders the user marked as not spam. */
    var trusted: Set<String>
        get() = prefs.getStringSet("trusted", emptySet()).orEmpty().toSet()
        set(value) = prefs.edit { putStringSet("trusted", value) }

    /** The [Mail.key]s of mails the user marked as not spam. Trusting the sender isn't enough if it's unknown or the user's own address. */
    var cleared: Set<String>
        get() = prefs.getStringSet("cleared", emptySet()).orEmpty().toSet()
        set(value) = prefs.edit { putStringSet("cleared", value) }

    /** The [Mail.key]s of mails that name a sender the user relies on, but may be from someone else. */
    var doubted: Set<String>
        get() = prefs.getStringSet("doubted", emptySet()).orEmpty().toSet()
        set(value) = prefs.edit { putStringSet("doubted", value) }

    /** The [Mail.key]s of mails that name a sender the user relies on, but nothing confirms it. Often the domain is only set up badly. */
    var unconfirmed: Set<String>
        get() = prefs.getStringSet("unconfirmed", emptySet()).orEmpty().toSet()
        set(value) = prefs.edit { putStringSet("unconfirmed", value) }

    /** The mails already checked, or null before the first check. */
    var checked: List<String>?
        get() = prefs.getString("checked", null)?.split('\n')
        set(value) = prefs.edit { putString("checked", value?.takeLast(1000)?.joinToString("\n")) }

    var lastCheck: Long
        get() = prefs.getLong("last_check", 0)
        set(value) = prefs.edit { putLong("last_check", value) }

    /** The newest release at the time of [lastVersionCheck]. */
    var newestVersion: String
        get() = prefs.getString("newest_version", "").orEmpty()
        set(value) = prefs.edit { putString("newest_version", value) }

    /** The new version that the user doesn't want to hear about any more. */
    var declinedVersion: String
        get() = prefs.getString("declined_version", "").orEmpty()
        set(value) = prefs.edit { putString("declined_version", value) }

    var lastVersionCheck: Long
        get() = prefs.getLong("last_version_check", 0)
        set(value) = prefs.edit { putLong("last_version_check", value) }

    /** Newest first. */
    @get:Synchronized
    val caught: List<Caught>
        get() = read(caughtFile)?.optJSONArray("caught").objects().mapNotNull { o ->
            o.optJSONObject("mail")?.let { Caught(mail(it), reason(o)) }
        }

    @Synchronized
    fun updateCaught(change: (List<Caught>) -> List<Caught>) {
        val list = change(caught).distinctBy { it.mail.id }.take(2000)
        write(caughtFile, JSONObject().put("caught", JSONArray(list.map {
            JSONObject().put("mail", it.mail.toJson()).put("why", it.reason.why.name).put("details", JSONArray(it.reason.details))
        })))
    }

    /** Spam the user marked, and spam the filter moved because of its tricks. Kept because it's gone from the inbox. */
    @get:Synchronized
    val marked: List<Mail> get() = read(markedFile)?.optJSONArray("marked").objects().map(::mail)

    /** [marked] without spam that pretends to come from the user, or their notes to themselves would count as spam too. */
    val lessonSpam get() = marked.filter { it.from.email != email }

    /** What the filter learned from the mailbox, or null if that is missing, or older than a day unless [old] is fine too. */
    @Synchronized
    fun lessons(old: Boolean = false): Lessons? = read(lessonsFile)?.takeIf { old || System.currentTimeMillis() - it.optLong("time") < 24 * 3_600_000L }?.let { o ->
        Lessons(o.optJSONArray("inbox").objects().map(::mail), o.optJSONArray("known").let { a -> (0 until (a?.length() ?: 0)).map { a!!.getString(it) }.toSet() })
    }

    @Synchronized
    fun saveLessons(lessons: Lessons) = write(
        lessonsFile,
        JSONObject().put("time", System.currentTimeMillis()).put("inbox", JSONArray(lessons.inbox.map { it.toJson() })).put("known", JSONArray(lessons.known.toList())),
    )

    /** The saved inbox is no longer right after moving mail, so the next check loads it again. */
    @Synchronized
    fun dropLessons() { lessonsFile.delete() }

    /** The folders and the start of the inbox as they were last shown. The next start shows them until Centrum answers. */
    @Synchronized
    fun saveInbox(folders: List<Folder>, mails: List<Mail>) = write(inboxFile, JSONObject().put("folders", JSONArray(folders.map { it.toJson() })).put("mails", JSONArray(mails.map { it.toJson() })))

    val hasInbox get() = inboxFile.exists()

    @Synchronized
    fun inbox(): Pair<List<Folder>, List<Mail>>? = read(inboxFile)?.let { o -> o.optJSONArray("folders").objects().map(::folder) to o.optJSONArray("mails").objects().map(::mail) }

    /** Remembers what the user said about [mails]. Old spam must not push out recent spam. */
    @Synchronized
    fun learn(mails: List<Mail>, spam: Boolean) {
        val others = marked.filter { old -> mails.none(old::isSame) }
        write(markedFile, JSONObject().put("marked", JSONArray((if (spam) mails + others else others).sortedByDescending { it.time }.take(1000).map { it.toJson() })))
        dropLessons()
    }

    /** Mail that isn't sent yet and that Centrum may not have, newest first. */
    @get:Synchronized
    val drafts: List<Kept>
        get() = draftsFolder.listFiles().orEmpty().filter { it.extension == "json" }
            .mapNotNull { file -> read(file)?.let { runCatching { kept(it) }.getOrNull() } }.sortedByDescending { it.time }

    @Synchronized
    fun saveDraft(kept: Kept) {
        draftsFolder.mkdirs()
        write(File(draftsFolder, "${kept.id}.json"), kept.toJson())
    }

    @Synchronized
    fun draft(id: String): Kept? = read(File(draftsFolder, "$id.json"))?.let { runCatching { kept(it) }.getOrNull() }

    /** Stores what [change] makes of the draft, or deletes it if that is null. Returns what there was before, and does nothing without it. */
    @Synchronized
    fun changeDraft(id: String, change: (Kept) -> Kept?): Kept? = draft(id)?.also { old ->
        val new = change(old)
        if (new == null) File(draftsFolder, "$id.json").delete() else if (new !== old) saveDraft(new)
    }

    private fun read(file: File) = runCatching { JSONObject(file.readText()) }.getOrNull()

    private fun write(file: File, json: JSONObject) {
        val new = File(file.path + ".new")
        new.writeText(json.toString())
        new.renameTo(file)
    }
}

/** Older versions stored the text instead. */
private fun reason(o: JSONObject) = Reason(
    Why.entries.firstOrNull { it.name == o.optString("why") } ?: Why.OLD,
    o.optJSONArray("details").let { a -> (0 until (a?.length() ?: 0)).map { a!!.getString(it) } },
)

/** [known] are the people the user wrote to. */
class Lessons(val inbox: List<Mail>, val known: Set<String>)
