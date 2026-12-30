package tomasweiss.ohnisko

import android.app.Application
import android.content.Intent
import android.icu.util.TimeZone
import android.net.Uri
import android.text.Html
import android.util.Log
import android.util.LruCache
import android.view.accessibility.AccessibilityManager
import android.webkit.CookieManager
import android.webkit.WebView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Serializable
import java.util.UUID
import kotlin.math.abs

/** What the list shows: a folder or a label, and what was searched in it. */
data class View(val folder: String?, val label: String?, val search: String) : Serializable

/** The newest mails of a [View], and whether there are more. */
class Listed(val mails: List<Mail>, val more: Boolean)

data class MailState(
    val signedIn: Boolean,
    val email: String,
    /** Whether the [Setup] shows instead of the mail. */
    val settingUp: Boolean = false,
    val folders: List<Folder> = emptyList(),
    /** Null while [label] is shown. */
    val folder: Folder? = null,
    val labels: List<Label> = emptyList(),
    val label: Label? = null,
    val storage: Storage? = null,
    val mails: List<Mail> = emptyList(),
    val more: Boolean = false,
    val loading: Boolean = false,
    /** Whether [mails] can already be read while [loading], so no spinner has to cover them. */
    val updating: Boolean = false,
    /** What the folders and labels had when they were last shown. They start with it while they load. */
    val kept: Map<View, Listed> = emptyMap(),
    /** Whether [mails] are from the last time the app was open. */
    val restored: Boolean = false,
    /** How often [mails] was refreshed. */
    val refreshes: Int = 0,
    val search: String = "",
    /** The newest mail in the [BULK] folder, shown above the inbox. */
    val bulk: Mail? = null,
    /** The mail being read, and its text once it's there. */
    val open: Mail? = null,
    val body: MailBody? = null,
    val bodyError: String? = null,
    /** Whether mails show with their answers. */
    val conversations: Boolean = false,
    /** The conversation that [open] is part of, oldest first. */
    val thread: List<Mail> = emptyList(),
    /** The text of the newest mail in [thread], which is the one to answer, once it's there. Null if that is [open]. */
    val newest: MailBody? = null,
    /** The texts of the other mails in [thread] that are unfolded, and the [Mail.id]s of those on their way. */
    val bodies: Map<String, MailBody> = emptyMap(),
    val unfolding: Set<String> = emptySet(),
    /** What [open] invites to. */
    val event: Event? = null,
    val message: String? = null,
    /** The [fileKey]s on their way, to open them or to Downloads. */
    val opening: Set<String> = emptySet(),
    val downloading: Set<String> = emptySet(),
    /** The last file that got to Downloads. */
    val saved: Saved? = null,
    /** The file that is shown, the one that goes to another app next, and the one to decide about. */
    val viewing: Opened? = null,
    val launch: Saved? = null,
    val doubt: Doubt? = null,
    /** The exported filter, until the share menu opens. */
    val export: Saved? = null,
    val exporting: Boolean = false,
    val caught: List<Caught> = emptyList(),
    /** Whether mail looks like spam, by [Mail.id]. [caught] only has what the last check found in the inbox. */
    val verdicts: Map<String, Boolean> = emptyMap(),
    /** The [Mail.key]s of mails that may have a forged sender. */
    val doubted: Set<String> = emptySet(),
    /** The [Mail.key]s of mails whose sender nothing confirms. */
    val unconfirmed: Set<String> = emptySet(),
    /** The [Mail.id]s of opened mails whose sender is still being checked. */
    val checking: Set<String> = emptySet(),
    val moveSpam: Boolean = false,
    val allPictures: Boolean = false,
    val logos: Boolean = false,
    val pictureSenders: Set<String> = emptySet(),
    val lastCheck: Long = 0,
    /** How many mails the check of older mail has loaded, or null when it isn't running. */
    val older: Int? = null,
    /** A version of the app that is newer than this one. */
    val update: String? = null,
    /** Whether the user closed the bar for the [update]. The settings still offer it. */
    val updateDeclined: Boolean = false,
    /** Whether the [update] is being downloaded. */
    val fetchingUpdate: Boolean = false,
    /** The window of Android that asks whether to install it, until it opens. */
    val installer: Intent? = null,
) {
    val view get() = View(folder?.id, label?.id, search)

    /** Shows something else, right away if it was shown before. */
    fun showing(folder: Folder?, label: Label?, search: String = ""): MailState {
        // Only the first page, which the next refresh replaces. Older mail could be outdated and would stay.
        val kept = if (this.search.isEmpty() && !restored) kept + (view to Listed(mails.take(Api.PAGE), more || mails.size > Api.PAGE)) else kept
        val known = kept[View(folder?.id, label?.id, search)]
        return copy(folder = folder, label = label, search = search, kept = kept, mails = known?.mails.orEmpty(), more = known?.more == true, restored = false)
    }

    /** Without what only the pages above the list show, so that the list can stay as it is when just that changes. */
    fun forList() = copy(
        open = null, body = null, bodyError = null, thread = emptyList(), newest = null, bodies = emptyMap(), unfolding = emptySet(), event = null, message = null,
        opening = emptySet(), downloading = emptySet(), saved = null, viewing = null, launch = null, doubt = null, export = null, exporting = false, older = null, checking = emptySet(), installer = null,
    )

    /** Applies [edit] to all lists, also those that aren't shown. */
    fun edited(edit: (List<Mail>) -> List<Mail>) = copy(mails = edit(mails), kept = kept.mapValues { (_, it) -> Listed(edit(it.mails), it.more) })

    /** After [label] was deleted. Centrum may give its id to a new one, so no mail keeps it. */
    fun without(label: Label): MailState {
        val bare = { mail: Mail -> mail.copy(labels = mail.labels - label.id) }
        return edited { it.map(bare) }.let { s -> s.copy(labels = labels.filter { it.id != label.id }, kept = s.kept.filterKeys { it.label != label.id }, thread = thread.map(bare), open = open?.let(bare)) }
    }

    /** A label shows mail from all folders. */
    fun folderOf(mail: Mail) = if (label == null) folder else folders.firstOrNull { it.id == mail.folder }

    fun labelsOf(mail: Mail) = labels.filter { it.id in mail.labels }

    /** The folder of any mail, also one that isn't in the list. */
    fun homeOf(mail: Mail) = mails.firstOrNull { it.id == mail.id }?.let(::folderOf) ?: folders.firstOrNull { it.id == mail.folder }

    /** Whether [mail] is in this [system] folder. Suspects and notifications can be opened while it is shown, but are in the inbox. */
    fun isIn(mail: Mail, system: String) = mails.firstOrNull { it.id == mail.id }?.let(::folderOf)?.system == system

    fun isSpam(mail: Mail) = isIn(mail, SPAM)

    /** Names a sender the user relies on, but may be from someone else. */
    fun isDoubted(mail: Mail) = mail.key in doubted

    /** In the spam folder, or somewhere else but the filter thinks it's spam or the sender may be forged. */
    fun isSuspect(mail: Mail) = isSpam(mail) || verdicts[mail.id] == true || caught.any { it.mail.isSame(mail) }

    /** How many suspects the user still has to decide about. None are announced when the filter moves spam by itself. */
    val toReview get() = if (!moveSpam && folder?.system == INBOX && label == null && search.isEmpty()) caught.size else 0

    /** The new version to offer above the inbox. */
    val offered get() = update.takeIf { !updateDeclined && folder?.system == INBOX && label == null && search.isEmpty() }

    /** Judged and fine. Mail that isn't judged yet gets nothing from the internet. */
    private fun isClear(mail: Mail) = mail.id in verdicts && !isSuspect(mail)

    /** They wait for the check of the sender, however long it takes. */
    fun showsPictures(mail: Mail) = isClear(mail) && mail.id !in checking && (allPictures || mail.from.email in pictureSenders && mail.key !in unconfirmed)

    /** They come from Centrum, but no file of a mail that may be spam is touched. */
    fun showsPreviews(mail: Mail) = isClear(mail)

    /** A logo would make spam look real. */
    fun showsLogo(mail: Mail) = logos && isClear(mail)

    /** Spam often pretends to come from the user, so their own address is never remembered. For an unconfirmed sender it would change nothing. */
    fun canRemember(mail: Mail) = !isSuspect(mail) && mail.key !in unconfirmed && mail.from.email !in setOf("", email)
}

/** A file that needs a yes first. [why] is a text, and [save] whether it can only be saved. */
data class Doubt(val mail: Mail, val attachment: Attachment, val why: Int, val save: Boolean)

/** The ids of attachments are only unique within their mail. */
fun fileKey(mail: Mail, attachment: Attachment) = "${mail.id}/${attachment.id}"

/** The mail being written. Compose state instead of a flow, or fast typing would jump. Only changed on the main thread. */
class Writing(val id: String, val original: String?) {
    var draft by mutableStateOf(Draft())
    /** An address that isn't finished yet. */
    var typed by mutableStateOf("")
    var ready by mutableStateOf(false)
    /** What is stored, or what there was at the start. */
    var saved = draft
}

/** What was loaded for a mail that was opened. The [body] is as Centrum sent it. */
private class Read(val body: MailBody, @Volatile var thread: List<Mail>) {
    var newest: MailBody? = null
    var event: Event? = null
}

/** A sent mail that waits a moment, so that it can still be taken back. */
class Outgoing(val writing: Writing) {
    /** Ends the wait. */
    val go = CompletableDeferred<Unit>()
    var job: Job? = null
}

class MailViewModel(private val app: Application) : AndroidViewModel(app) {
    private val settings = (app as App).settings
    private val api = (app as App).api
    private val checker = (app as App).checker
    val logos = (app as App).logos
    val previews = (app as App).previews
    val files = (app as App).files
    private val _state = MutableStateFlow(MailState(settings.signedIn, settings.email, settings.settingUp))
    val state = _state.asStateFlow()
    private var listing: Job? = null
    private var reading: Job? = null
    /** The last mails that were opened, by [Mail.id]. Only in memory, and at most 8 million letters. */
    private val opened = object : LruCache<String, Read>(8_000_000) {
        override fun sizeOf(key: String, value: Read) = value.body.text.length + 1
    }
    private var older: Job? = null
    private var extras: Job? = null
    private var installing: Job? = null
    /** Changes of labels wait for each other, because moving one takes several steps. */
    private val labelling = Mutex()
    /** When [start] loaded everything. */
    private var started = 0L
    var writing by mutableStateOf<Writing?>(null)
        private set
    var outgoing by mutableStateOf<Outgoing?>(null)
        private set
    /** The [Kept.id]s on their way out. They stay stored until Centrum has them, but aren't shown as drafts. */
    private val sending = mutableSetOf<String>()
    /** The [Kept.id]s that are being stored on this phone. */
    private val keeping = mutableSetOf<String>()
    /** Drafts go to Centrum one after another, or two versions could stay there. */
    private val syncing = Mutex()
    /** The Message-IDs of the mails in Centrum's drafts folder, by [Mail.id]. */
    private val draftIds = mutableMapOf<String, String>()
    /** Not tied to the screen, so closing the app doesn't stop them. */
    private val deliveries = (app as App).scope.let { it + SupervisorJob(it.coroutineContext.job) }
    /** The drafts on this phone, which Centrum doesn't have yet. */
    var drafts by mutableStateOf(emptyList<Kept>())
        private set
    /** The draft that was just discarded, until it's too late to undo. */
    var discarded by mutableStateOf<Kept?>(null)
        private set
    /** Whom a new mail can go to, the likely ones first. */
    var people by mutableStateOf(emptyList<Person>())
        private set
    private var preparing: Job? = null
    /** The user's own name. */
    private var name = ""

    init {
        if (settings.signedIn) start()
    }

    private fun start() {
        // Before any mail opens, because pictures depend on it.
        showFilter()
        attempt { showDrafts() }
        syncDrafts()
        CheckService.schedule(app)
        started = System.currentTimeMillis()
        restore()
        refresh()
        // Or the spinner would flash until they are read.
        if (settings.hasInbox) _state.update { it.copy(updating = true) }
        check()
    }

    /** Catches up on what arrived since the last look. */
    fun catchUp() {
        val last = _state.value.lastCheck
        if (last == 0L || System.currentTimeMillis() - maxOf(last, started) < 60_000) return
        refresh()
        syncDrafts()
        check()
    }

    /** Asks GitHub for a new version, at most once a day. Without an answer, the next start of the app tries again. */
    fun checkVersion() {
        fun show() {
            val version = settings.newestVersion.takeIf { isNewer(it, BuildConfig.VERSION_CODE) }
            _state.update { it.copy(update = version, updateDeclined = version == settings.declinedVersion) }
        }
        show()
        // The clock may have been wrong.
        if (System.currentTimeMillis() - settings.lastVersionCheck in 0..<24 * 3_600_000L) return
        val session = settings.session
        viewModelScope.launch {
            quietly {
                val newest = newestVersion()
                settings.during(session) {
                    settings.newestVersion = newest
                    settings.lastVersionCheck = System.currentTimeMillis()
                }
                show()
            }
        }
    }

    fun declineUpdate() {
        settings.declinedVersion = _state.value.update ?: return
        _state.update { it.copy(updateDeclined = true) }
    }

    /** Downloads the new version, and then Android asks the user whether to install it. */
    fun installUpdate() {
        val version = _state.value.update ?: return
        if (_state.value.fetchingUpdate) return
        // It may still wait for an answer that never came.
        installing?.cancel()
        // Installing ends the app.
        sendNow()
        _state.update { it.copy(fetchingUpdate = true) }
        installing = attempt {
            try {
                installUpdate(app, version) { window -> _state.update { it.copy(fetchingUpdate = false, installer = window) } }
            } finally {
                // A stopped one was replaced by one that still loads.
                if (currentCoroutineContext().isActive) _state.update { it.copy(fetchingUpdate = false) }
            }
        }
    }

    fun installerShown() = _state.update { it.copy(installer = null) }

    /** Shows the inbox as it was the last time, until Centrum answers. */
    private fun restore() = viewModelScope.launch(Dispatchers.Default) {
        val (folders, mails) = settings.inbox() ?: return@launch
        val inbox = folders.firstOrNull { it.system == INBOX } ?: return@launch
        val verdicts = judge(mails, inbox)
        _state.update {
            if (!it.signedIn || it.refreshes > 0 || it.mails.isNotEmpty() || it.view !in setOf(View(null, null, ""), View(inbox.id, null, ""))) it
            else it.copy(folders = it.folders.ifEmpty { folders }, folder = it.folder ?: inbox, mails = mails, verdicts = verdicts + it.verdicts, more = mails.size >= Api.PAGE, updating = true, restored = true)
        }
    }

    /** For [restore]. */
    fun keepInbox() {
        val now = _state.value
        val view = View(now.folders.firstOrNull { it.system == INBOX }?.id ?: return, null, "")
        // What was restored is still stored.
        if (now.restored || now.view == view && now.loading && now.mails.isEmpty()) return
        val mails = (if (now.view == view) now.mails else now.kept[view]?.mails ?: return).take(Api.PAGE)
        val session = settings.session
        deliveries.launch(Dispatchers.IO) { settings.during(session) { settings.saveInbox(now.folders, mails) } }
    }

    fun signIn(email: String, password: String) = run {
        _state.update { it.copy(loading = true) }
        val address = email.trim().lowercase()
        api.signIn(address, password)
        val new = address != settings.email
        if (new) {
            val token = settings.token
            withContext(Dispatchers.Main) { forget() }
            settings.token = token
        }
        settings.saveAccount(address, password)
        if (new) settings.settingUp = true
        _state.value = MailState(signedIn = true, email = address, settingUp = settings.settingUp)
        start()
    }

    fun finishSetup() {
        settings.settingUp = false
        _state.update { it.copy(settingUp = false) }
    }

    fun signOut() {
        CheckService.cancel(app)
        viewModelScope.coroutineContext.cancelChildren()
        forget()
        _state.value = MailState(signedIn = false, email = "")
    }

    /** Deletes everything about the account from this phone. */
    private fun forget() {
        listing?.cancel()
        reading?.cancel()
        older?.cancel()
        extras?.cancel()
        opened.evictAll()
        settings.forget()
        // After the settings, because from then on no check can add one.
        checker.dismissAll()
        forgetWriting()
        logos.clear()
        previews.clear()
        files.clear()
        // The pictures of all mails share one cache, which only a WebView can clear.
        WebView(app).apply { clearCache(true) }.destroy()
        CookieManager.getInstance().removeAllCookies(null)
    }

    fun openFolder(folder: Folder) {
        _state.update { it.showing(folder, null) }
        refresh()
    }

    fun openLabel(label: Label) {
        _state.update { it.showing(null, label) }
        refresh()
    }

    fun search(text: String) {
        _state.update { it.showing(it.folder, it.label, text) }
        refresh()
    }

    /** Keeps the older mails that were loaded, so the list stays where it is. A [fresh] start forgets them. */
    fun refresh(fresh: Boolean = false) {
        loadExtras()
        listing?.cancel()
        // Right away, or an empty list would say for a moment that there is nothing.
        _state.update { it.copy(loading = true, updating = !fresh && it.mails.isNotEmpty()) }
        listing = run {
            val folders = api.folders()
            val now = _state.updateAndGet { s ->
                s.copy(folders = folders, folder = if (s.label != null) null else folders.firstOrNull { it.id == s.folder?.id } ?: folders.firstOrNull { it.system == INBOX } ?: folders.firstOrNull())
            }
            val folder = now.folder
            if (folder == null && now.label == null) return@run
            val mails = api.mails(folder?.id, search = now.search, label = now.label?.id)
            // ponytail: older mail that was changed elsewhere stays as it was until a fresh start, reload all pages if that matters
            val verdicts = judge(mails, folder)
            _state.update { if (it.view != now.view) it else it.copy(verdicts = it.verdicts + verdicts, mails = if (fresh || it.restored) mails else inboxNow(mails, it.mails), more = mails.size >= Api.PAGE, loading = false, restored = false, refreshes = it.refreshes + 1) }
            if (folder?.system == INBOX) quietly {
                val bulk = folders.firstOrNull { it.system == BULK }?.let { api.mails(it.id).firstOrNull() }
                _state.update { it.copy(bulk = bulk) }
            }
        }
    }

    /** Labels and storage. Mail works without them, so errors stay quiet. */
    private fun loadExtras() {
        extras?.cancel()
        extras = viewModelScope.launch {
            // The one that is shown may have another name now.
            quietly { api.labels().let { labels -> _state.update { it.copy(labels = labels, label = labels.firstOrNull { label -> label.id == it.label?.id } ?: it.label) } } }
            quietly { api.storage().let { storage -> _state.update { it.copy(storage = storage) } } }
        }
    }

    fun loadMore() {
        val now = _state.value
        if (now.loading || !now.more || (now.folder == null && now.label == null)) return
        listing = run {
            _state.update { it.copy(loading = true, updating = true) }
            // Rounded down: after deleting some, the last page is loaded again to not skip what moved up.
            val page = api.mails(now.folder?.id, now.mails.size / Api.PAGE, now.search, now.label?.id)
            // New mail shifts the pages, so some can come twice.
            val verdicts = judge(page, now.folder)
            _state.update { s -> if (s.view != now.view) s else s.copy(verdicts = s.verdicts + verdicts, mails = (s.mails + page).distinctBy { it.id }, more = page.size >= Api.PAGE) }
        }
    }

    /** Filters new mail right away, and shows the results. */
    fun check() = run {
        try {
            checker.check()
        } finally {
            showFilter()
            judgeAgain()
        }
        if (settings.moveSpam && _state.value.folder?.system == INBOX && _state.value.search.isEmpty()) refresh()
    }

    /** Looks for spam in the whole inbox, not only in its newest part. */
    fun checkOlder() {
        if (older?.isActive == true) return
        older = run {
            _state.update { it.copy(older = 0) }
            try {
                val (all, spam) = checker.checkOlder { count -> _state.update { it.copy(older = count) } }
                _state.update { it.copy(message = text(R.string.checked_older, all, spam)) }
            } finally {
                _state.update { it.copy(older = null) }
                showFilter()
            }
        }
    }

    /** Whether [mails] look like spam. Without a [folder] each is looked up in its own. */
    private fun judge(mails: List<Mail>, folder: Folder? = null): Map<String, Boolean> {
        val state = _state.value
        // The user's own mail may look like anything.
        val own = mails.filter { (folder ?: state.homeOf(it))?.system in setOf(SENT, DRAFTS) }.map { it.id }.toSet()
        val suspects = checker.suspects(mails.filter { it.id !in own })
        return mails.associate { it.id to (it.id in suspects) }
    }

    /** After the filter learned something. */
    private suspend fun judgeAgain() = withContext(Dispatchers.Default) {
        val verdicts = _state.value.let { judge((it.mails + it.thread + listOfNotNull(it.open)).distinctBy { mail -> mail.id }) }
        _state.update { it.copy(verdicts = it.verdicts + verdicts) }
    }

    private fun showFilter() = _state.update { it.copy(caught = settings.caught, doubted = settings.doubted, unconfirmed = settings.unconfirmed, moveSpam = settings.moveSpam, lastCheck = settings.lastCheck, allPictures = settings.allPictures, conversations = settings.conversations, logos = settings.logos, pictureSenders = settings.pictureSenders) }

    fun open(mail: Mail) {
        if (_state.value.isIn(mail, DRAFTS)) return editDraft(mail)
        checker.dismiss(mail)
        reading?.cancel()
        _state.update { it.copy(open = mail, viewing = null, doubt = null, body = null, bodyError = null, event = null, thread = emptyList(), newest = null, bodies = emptyMap(), unfolding = emptySet()) }
        reading = viewModelScope.launch {
            try {
                val verdict = withContext(Dispatchers.Default) { judge(listOf(mail)) }
                _state.update { it.copy(verdicts = it.verdicts + verdict) }
                val known = opened[mail.id]
                val others = if (settings.conversations && known == null) async { soon { conversation(mail) } } else null
                val sender = async { checkSender(mail) }
                val loaded = known?.body ?: api.body(mail.id)
                // Together, or the text would jump when the others come.
                val thread = known?.thread ?: others?.await().orEmpty()
                val read = known ?: Read(loaded, thread).also { opened.put(mail.id, it) }
                // Before the text, because that brings the pictures.
                sender.await()
                val body = withQuote(mail, loaded, thread)
                val verdicts = withContext(Dispatchers.Default) { judge(thread) }
                _state.update { it.copy(body = body, thread = thread, newest = read.newest, event = read.event, verdicts = it.verdicts + verdicts) }
                if (!mail.seen) {
                    api.markRead(listOf(mail.id), true)
                    change(mail.copy(seen = true))
                }
                // There may be new answers since.
                val now = if (known != null && settings.conversations) soon { conversation(mail) } ?: thread else thread
                if (now != thread) {
                    val more = withContext(Dispatchers.Default) { judge(now) }
                    read.thread = now
                    if (now.lastOrNull()?.id != thread.lastOrNull()?.id) read.newest = null
                    _state.update { it.copy(thread = now, newest = read.newest, verdicts = it.verdicts + more) }
                }
                // Without it, answering loads it.
                if (read.newest == null) now.lastOrNull()?.takeIf { it.id != mail.id }?.let { last ->
                    quietly {
                        read.newest = api.body(last.id)
                        _state.update { it.copy(newest = read.newest) }
                    }
                }
                // Without it the file is still among the attachments.
                if (read.event == null) quietly {
                    read.event = event(mail, body)
                    _state.update { it.copy(event = read.event) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed(e)
                _state.update { it.copy(bodyError = explain(e)) }
            }
        }
    }

    private suspend fun checkSender(mail: Mail) {
        _state.update { it.copy(checking = it.checking + mail.id) }
        soon {
            try {
                checker.checkSenders(listOf(mail))
                val verdict = withContext(Dispatchers.Default) { judge(listOf(mail)) }
                _state.update { it.copy(verdicts = it.verdicts + verdict, doubted = settings.doubted, unconfirmed = settings.unconfirmed) }
            } finally {
                _state.update { it.copy(checking = it.checking - mail.id) }
            }
        }
    }

    private suspend fun withQuote(mail: Mail, body: MailBody, thread: List<Mail>) = withContext(Dispatchers.Default) {
        val quote = if (settings.conversations) quoteStart(mail.subject, body, answer = thread.indexOfFirst { it.id == mail.id } > 0) else null
        // Spam could use it to look like it comes from someone else.
        body.copy(quote = quote, forwarded = if (quote != null || _state.value.isSuspect(mail)) null else forwarded(mail.subject, body))
    }

    private suspend fun conversation(mail: Mail): List<Mail> {
        // Centrum finds nothing for some long subjects.
        val words = bareSubject(mail.subject).split(Regex("\\s+")).take(6).joinToString(" ")
        if (words.isEmpty() || _state.value.isSuspect(mail)) return listOf(mail)
        // A notification can open mail before they are loaded.
        val folders = _state.value.folders.ifEmpty { api.folders() }
        val hidden = folders.filter { it.system in setOf(SPAM, TRASH, DRAFTS) }.map { it.id }
        // ponytail: only the newest 50 with these words, load more pages if long conversations miss their start
        val found = api.mails(null, search = words, fields = "subject").filter { it.folder !in hidden }
        return withContext(Dispatchers.Default) { conversation(mail, found, settings.email) }
    }

    /** Shows or hides the text of another mail in the conversation. */
    fun unfold(mail: Mail) {
        val now = _state.value
        if (mail.id in now.unfolding) return
        if (mail.id in now.bodies) return _state.update { it.copy(bodies = it.bodies - mail.id) }
        val open = now.open?.id
        _state.update { it.copy(unfolding = it.unfolding + mail.id) }
        attempt {
            try {
                val loaded = coroutineScope {
                    launch { checkSender(mail) }
                    api.body(mail.id)
                }
                val body = withQuote(mail, loaded, now.thread)
                _state.update { if (it.open?.id == open) it.copy(bodies = it.bodies + (mail.id to body)) else it }
                if (!mail.seen) {
                    api.markRead(listOf(mail.id), true)
                    checker.dismiss(mail)
                    change(mail.copy(seen = true))
                }
            } finally {
                _state.update { it.copy(unfolding = it.unfolding - mail.id) }
            }
        }
    }

    /** Null if it fails or takes long, for what mail also works without. */
    private suspend fun <T> soon(work: suspend () -> T): T? {
        // Not a child, because a request can't be stopped and would be waited for.
        val result = viewModelScope.async {
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("Ohnisko", "Something in the background failed", e)
                null
            }
        }
        return withTimeoutOrNull(3000) { result.await() }
    }

    private suspend fun event(mail: Mail, body: MailBody): Event? {
        val file = body.attachments.firstOrNull { it.calendar && it.size < 1_000_000 } ?: return null
        val ics = api.attachment(mail.id, file.id) { it.readBytes().decodeToString() }
        return withContext(Dispatchers.Default) { event(ics) { TimeZone.getIDForWindowsID(it, null) } }
    }

    fun write() = compose { Draft() }

    /** Loads the [body] if it isn't there yet. */
    fun reply(mail: Mail, body: MailBody?, all: Boolean) = compose {
        val references = if (settings.conversations) soon { references(api.head(mail.id)) } else null
        replyTo(mail, body ?: api.body(mail.id), settings.email, all).copy(references = references.orEmpty())
    }

    fun forward(mail: Mail, body: MailBody?) = compose { (body ?: api.body(mail.id)).let { forward(mail, it, files(mail, it)) } }

    fun continueDraft(kept: Kept) = compose(kept.id, kept.original) { kept.draft }

    /** One from Centrum's own drafts folder. */
    private fun editDraft(mail: Mail) = compose(original = mail.id) {
        val (body, head) = coroutineScope {
            val head = async { api.head(mail.id) }
            api.body(mail.id) to head.await()
        }
        val own = if (body.html) splitOwn(head, body.text) else null
        val (text, quote) = own ?: if (body.html) splitQuote(body.text) else body.text to ""
        Draft(
            recipients = mail.to.map { Recipient(it) } + body.cc.map { Recipient(it, Kind.CC) } + (body.bcc + bcc(head)).distinctBy { it.email }.map { Recipient(it, Kind.BCC) },
            subject = mail.subject,
            // ponytail: drafts from other apps lose bold and the like, keep the HTML if this app ever gets formatting
            text = if (body.html && own == null) Html.fromHtml(text, Html.FROM_HTML_MODE_COMPACT).toString().replace('\u00a0', ' ').trimEnd() else text,
            quote = quote,
            files = files(mail, body),
            // The last one is the draft's own.
            references = references(head).dropLast(1),
        )
    }

    private suspend fun files(mail: Mail, body: MailBody) = body.attachments.map { file ->
        val name = safeName(file.name)
        Enclosed(name, fileType(name), api.attachment(mail.id, file.id) { it.readBytes() })
    }

    /** Opens the editor right away, and fills it once [make] has loaded everything. */
    private fun compose(id: String = UUID.randomUUID().toString(), original: String? = null, make: suspend () -> Draft) {
        if (writing != null) return
        val now = Writing(id, original)
        writing = now
        preparing = attempt {
            val known = withContext(Dispatchers.Default) { people() }
            if (known.isNotEmpty()) people = known
            try {
                now.draft = withContext(Dispatchers.Default) { make() }
                now.saved = now.draft
                now.ready = true
            } finally {
                if (!now.ready && writing === now) writing = null
            }
        }
    }

    /** People the user wrote to, then everyone else who wrote. Spam is left out. */
    private fun people(): List<Person> {
        val state = _state.value
        val lessons = settings.lessons()
        val seen = (state.mails + lessons?.inbox.orEmpty()).filter { !state.isSuspect(it) }
        val named = seen.flatMap { listOf(it.from) + it.to }.filter { it.name.isNotBlank() }.associateBy { it.email }
        val known = lessons?.known.orEmpty().map { named[it] ?: Person("", it) }
        return (known + people + seen.map { it.from }).filter { isAddress(it.email) }.distinctBy { it.email }
    }

    fun attach(files: List<Uri>) {
        val now = writing ?: return
        attempt {
            val added = withContext(Dispatchers.IO) { files.map { readFile(app, it) } }
            now.draft = now.draft.copy(files = now.draft.files + added)
        }
    }

    /** Turns what was typed into a recipient. False if that isn't an address. */
    fun finishTyping(): Boolean {
        val now = writing ?: return false
        val (found, rest) = takeAddresses(now.typed + " ")
        if (found.isNotEmpty()) addRecipients(found.map { address -> people.firstOrNull { it.email == address } ?: Person("", address) })
        if (found.isNotEmpty() || now.typed.isBlank()) now.typed = rest.trim()
        return now.typed.isEmpty()
    }

    fun addRecipients(new: List<Person>) {
        val now = writing ?: return
        now.draft = now.draft.copy(recipients = (now.draft.recipients + new.map { Recipient(it) }).distinctBy { it.person.email })
    }

    fun send() {
        val now = writing?.takeIf { it.ready } ?: return
        val problem = if (!finishTyping()) text(R.string.not_an_address, now.typed.trim()) else if (now.draft.recipients.isEmpty()) text(R.string.no_recipients) else null
        if (problem != null) return _state.update { it.copy(message = problem) }
        // Only one can be taken back at a time.
        sendNow()
        val out = Outgoing(now)
        outgoing = out
        writing = null
        out.job = attempt(deliveries) {
            sending += now.id
            var sent = false
            try {
                keep(now)
                withTimeoutOrNull(undoTime()) { out.go.await() }
                if (outgoing === out) outgoing = null
                api.send(me(), now.draft)
                sent = true
                _state.update { it.copy(message = text(R.string.sent)) }
                quietly { drop(now) }
                if (_state.value.folder?.system in setOf(SENT, DRAFTS)) refresh()
            } catch (e: Exception) {
                if (outgoing === out) outgoing = null
                // Back to the text, unless something else is being written. Then it is in the drafts.
                if (!sent && e !is CancellationException && writing == null) writing = now
                throw e
            } finally {
                sending -= now.id
                withContext(NonCancellable) { showDrafts() }
            }
        }
    }

    /** Doesn't wait any longer, for example because the user leaves the app. */
    fun sendNow() {
        outgoing?.go?.complete(Unit)
        outgoing = null
    }

    fun undoSend() {
        val out = outgoing ?: return
        outgoing = null
        out.job?.cancel()
        // Saves what was started since.
        closeWriting()
        writing = out.writing
    }

    /** Longer for people who set in Android that they need more time. */
    private fun undoTime() = app.getSystemService(AccessibilityManager::class.java)
        .getRecommendedTimeoutMillis(UNDO_TIME, AccessibilityManager.FLAG_CONTENT_CONTROLS or AccessibilityManager.FLAG_CONTENT_TEXT).toLong()

    fun closeWriting() {
        val now = writing ?: return
        if (now.ready) finishTyping()
        preparing?.cancel()
        writing = null
        if (now.ready) attempt {
            if (now.draft != now.saved) {
                keep(now)
                if (now.draft != Draft()) _state.update { it.copy(message = text(R.string.saved_to_drafts)) }
            }
            syncDrafts()
        }
    }

    /** In case Android ends the app in the background, or the user goes on writing somewhere else. */
    fun keepDraft() {
        val now = writing?.takeIf { it.ready } ?: return
        if (now.draft != now.saved) attempt {
            keep(now)
            syncDrafts()
        }
    }

    fun discardDraft() {
        val now = writing?.takeIf { it.ready } ?: return
        writing = null
        attempt {
            if (now.draft != Draft()) discarded = Kept(now.id, null, System.currentTimeMillis(), now.draft)
            if (drop(now) && _state.value.folder?.system == DRAFTS) refresh()
        }
    }

    fun undoDiscard() {
        val kept = discarded ?: return
        discarded = null
        attempt {
            withContext(Dispatchers.IO) { settings.saveDraft(kept) }
            showDrafts()
            continueDraft(kept)
        }
    }

    fun discardShown() { discarded = null }

    private suspend fun keep(now: Writing) {
        val draft = now.draft
        val session = settings.session
        keeping += now.id
        try {
            if (draft == Draft()) drop(now) else withContext(Dispatchers.IO) {
                settings.during(session) {
                    val time = System.currentTimeMillis()
                    settings.changeDraft(now.id) { Kept(now.id, it.original, time, draft, it.upload) } ?: settings.saveDraft(Kept(now.id, now.original, time, draft))
                }
            }
        } finally {
            keeping -= now.id
        }
        now.saved = draft
        showDrafts()
    }

    /** Deletes a draft from this phone, and moves what Centrum has of it to the trash. Returns whether there was anything. */
    private suspend fun drop(now: Writing): Boolean {
        val old = withContext(Dispatchers.IO) { settings.changeDraft(now.id) { null } }
        showDrafts()
        val original = if (old == null) now.original else old.original
        original?.let { trash(it) }
        // After an upload that is still running, which takes back its own copy.
        val lost = old?.upload?.takeIf { it.state == Upload.State.STARTED }?.let { last -> syncing.withLock { stored(now.id, last.version) } }
        lost?.let { trash(it.id) }
        return original != null || lost != null
    }

    /** Moves the drafts on this phone to Centrum. Errors stay quiet, because the drafts are still here and the next call tries again. */
    private fun syncDrafts() = deliveries.launch {
        syncing.withLock {
            withContext(Dispatchers.IO) { settings.drafts }.forEach { quietly { sync(it.id) } }
        }
    }

    private suspend fun sync(id: String) {
        val session = settings.session
        suspend fun change(work: (Kept) -> Kept?) = withContext(Dispatchers.IO) { settings.during(session) { settings.changeDraft(id, work) } }
        // Also takes what was uploaded back out, if the draft was sent or discarded meanwhile.
        suspend fun arrived(version: String, mail: Mail) {
            val old = change { it.with(mail.id, Upload(version, Upload.State.STORED)) } ?: return trash(mail.id)
            // Otherwise the old one still counts for it, until that is in the trash.
            if (old.original == null) quietly { countAgain() }
            _state.update { s ->
                if (s.folder?.system != DRAFTS || s.search.isNotEmpty()) s
                else s.copy(mails = listOf(mail) + s.mails.filter { it.id != mail.id && it.id != old.original })
            }
            showDrafts()
            // Only now that the new one is safe. If it was changed elsewhere, that version has another id and stays.
            if (old.original != mail.id) old.original?.let { quietly { trash(it) } }
        }

        if (id in sending) return
        var kept = withContext(Dispatchers.IO) { settings.draft(id) } ?: return
        kept.upload?.takeIf { it.state == Upload.State.STARTED }?.let { last ->
            arrived(last.version, stored(id, last.version) ?: return@let)
            kept = withContext(Dispatchers.IO) { settings.draft(id) } ?: return
        }
        val version = withContext(Dispatchers.Default) { kept.version }
        if (kept.upload?.version != version || kept.upload?.state == Upload.State.STARTED) {
            // Every change uploads all files again.
            if (id in sending || kept.draft.files.sumOf { it.data.size } > MAX_SYNCED) return
            change { it.with(upload = Upload(version, Upload.State.STARTED)) } ?: return
            api.saveDraft(me(), kept.draft, draftId(id, version))
            val mail = stored(id, version)
            // Trying again would add another copy each time.
            if (mail == null) change { it.with(upload = Upload(version, Upload.State.LOST)) } else arrived(version, mail)
        }
        // Centrum has it now, so this phone doesn't need it, unless it is still being written.
        if (writing?.id == id || id in sending || id in keeping) return
        change { if (it.upload == Upload(it.version, Upload.State.STORED)) null else it }
        showDrafts()
    }

    /** Looks for a version of a draft in Centrum's drafts folder. */
    private suspend fun stored(id: String, version: String): Mail? {
        val wanted = draftId(id, version)
        val folder = folder(DRAFTS)
        // The newest first, so this is usually the first one.
        return api.mails(folder.id).firstOrNull { mail -> draftIds.getOrPut(mail.id) { messageId(api.head(mail.id)) } == wanted }
    }

    private suspend fun folder(system: String) =
        _state.value.folders.ifEmpty { api.folders() }.firstOrNull { it.system == system } ?: throw Problem(R.string.no_folder, system)

    private suspend fun showDrafts() { drafts = withContext(Dispatchers.IO) { settings.drafts }.filter { it.id !in sending } }

    /** For drafts. */
    private suspend fun trash(id: String) {
        api.move(listOf(id), folder(TRASH).id)
        quietly { countAgain() }
    }

    /** Loads how much is in each folder, without the mail. */
    private suspend fun countAgain() {
        val folders = api.folders()
        _state.update { s -> s.copy(folders = folders, folder = folders.firstOrNull { it.id == s.folder?.id } ?: s.folder) }
    }

    /** Centrum's API doesn't know the user's name, but their last sent mail does. */
    private suspend fun me(): Person {
        if (name.isEmpty()) quietly {
            val sent = _state.value.folders.firstOrNull { it.system == SENT } ?: return@quietly
            name = api.mails(sent.id).firstOrNull { it.from.email == settings.email && it.from.name.isNotBlank() }?.from?.name.orEmpty()
        }
        return Person(name, settings.email)
    }

    private fun forgetWriting() {
        preparing?.cancel()
        // Also those that can't be taken back any more, or a failed one would come back.
        deliveries.coroutineContext.cancelChildren()
        outgoing = null
        writing = null
        people = emptyList()
        drafts = emptyList()
        draftIds.clear()
        discarded = null
        name = ""
    }

    fun close() {
        reading?.cancel()
        _state.update { it.copy(open = null, viewing = null, doubt = null, body = null, bodyError = null, event = null, thread = emptyList(), newest = null, bodies = emptyMap(), unfolding = emptySet()) }
    }

    fun mark(mails: List<Mail>, read: Boolean) = run {
        api.markRead(mails.map { it.id }, read)
        mails.forEach { change(it.copy(seen = read)) }
        if (!read) close()
    }

    fun setLabel(mails: List<Mail>, label: Label, on: Boolean) = run {
        api.setLabel(mails.map { it.id }, label.id, on)
        mails.forEach { change(it.copy(labels = if (on) it.labels + label.id else it.labels - label.id)) }
        // It no longer belongs in the list that is shown.
        if (!on) _state.update { s -> if (s.label?.id == label.id) s.copy(mails = s.mails.filter { label.id in it.labels }) else s }
    }

    /** Also puts it on [mails]. */
    fun addLabel(name: String, color: Int, mails: List<Mail> = emptyList()) = changeLabels {
        val label = api.addLabel(name, color)
        _state.update { it.copy(labels = it.labels + label) }
        if (mails.isNotEmpty()) setLabel(mails, label, on = true)
    }

    /** Stores another name or colour. */
    fun changeLabel(label: Label) = changeLabels {
        api.changeLabel(label)
        _state.update { s -> s.copy(labels = s.labels.map { if (it.id == label.id) label else it }, label = if (s.label?.id == label.id) label else s.label) }
    }

    /** Shows the new order right away. If it fails, the one that Centrum has comes back. */
    fun moveLabel(from: Int, to: Int) {
        val label = _state.value.labels.getOrNull(from) ?: return
        _state.update { it.copy(labels = it.labels.moved(from, to)) }
        changeLabels { repeat(abs(to - from)) { api.changeLabel(label, up = to < from, down = to > from) } }
    }

    fun deleteLabel(label: Label) = changeLabels {
        api.deleteLabel(label.id)
        val now = _state.updateAndGet { it.without(label) }
        if (now.label?.id == label.id) now.folders.firstOrNull { it.system == INBOX }?.let(::openFolder)
    }

    /** Loads the labels again after [change], also if it failed halfway. */
    private fun changeLabels(change: suspend () -> Unit) = attempt {
        try {
            labelling.withLock {
                // It could still bring the labels from before.
                extras?.cancel()
                change()
            }
        } finally {
            if (currentCoroutineContext().isActive) loadExtras()
        }
    }

    /** Moves to the trash. Only [emptyTrash] deletes for good. */
    fun delete(mails: List<Mail>) = run {
        val trash = _state.value.folders.firstOrNull { it.system == TRASH } ?: throw Problem(R.string.no_folder, TRASH)
        checker.exclusive({ api.move(mails.map { it.id }, trash.id) }) {
            settings.updateCaught { list -> list.filter { c -> mails.none(c.mail::isSame) } }
            settings.dropLessons()
        }
        gone(mails, count(R.plurals.moved_to_trash, mails.size))
        quietly { countAgain() }
    }

    fun emptyTrash() = run {
        _state.update { it.copy(loading = true, updating = false) }
        api.emptyTrash(_state.value.folders)
        _state.update { if (it.folder?.system == TRASH) it.copy(mails = emptyList(), more = false, message = text(R.string.trash_emptied)) else it.copy(message = text(R.string.trash_emptied)) }
        refresh()
    }

    fun spam(mails: List<Mail>) = run {
        checker.exclusive({ api.spam(mails.map { it.id }, _state.value.folders) }) {
            settings.trusted -= mails.map { it.from.email }.toSet()
            settings.pictureSenders -= mails.map { it.from.email }.toSet()
            settings.cleared -= mails.map { it.key }.toSet()
            settings.learn(mails, spam = true)
            settings.updateCaught { list -> list.filter { c -> mails.none(c.mail::isSame) } }
        }
        gone(mails, count(R.plurals.moved_to_spam, mails.size))
        // Finds more of the same kind right away.
        check()
    }

    /** Takes mail back out of the spam folder, or off the list of suspects, and trusts its senders from now on. */
    fun notSpam(mails: List<Mail>, moved: Boolean) = run {
        // Spam often pretends to come from the user, so their own address is never trusted.
        // Nor is a sender that may be forged: only this mail is fine then.
        val trust = mails.filter { it.key !in settings.doubted + settings.unconfirmed }.map { it.from.email }.toSet() - settings.email - ""
        checker.exclusive({ if (moved) api.notSpam(mails.map { it.id }, _state.value.folders) }) {
            settings.trusted += trust
            settings.cleared += mails.map { it.key }
            settings.doubted -= mails.map { it.key }.toSet()
            settings.unconfirmed -= mails.map { it.key }.toSet()
            settings.learn(mails, spam = false)
            settings.updateCaught { list -> list.filter { c -> mails.none(c.mail::isSame) } }
        }
        if (moved) gone(mails, count(R.plurals.moved_to_inbox, mails.size)) else {
            mails.forEach(checker::dismiss)
            showFilter()
            judgeAgain()
            _state.update { it.copy(message = if (trust.isEmpty()) text(R.string.noted) else text(R.string.noted_trusted, mails.first().from.label)) }
        }
        // The filter may think differently about similar mail now.
        check()
    }

    fun setMoveSpam(on: Boolean) {
        settings.moveSpam = on
        showFilter()
    }

    /** Saves what the filter learned to Downloads and offers to share it. */
    fun exportFilter() {
        if (_state.value.exporting) return
        _state.update { it.copy(exporting = true) }
        run {
            try {
                val learned = checker.learned()
                if (learned.domains.isEmpty() && learned.subjects.isEmpty()) throw Problem(R.string.nothing_to_share)
                val saved = withContext(Dispatchers.IO) { saveDownload(app, "ohnisko-spam-filter.txt", learned.toString().byteInputStream()) }
                _state.update { it.copy(export = saved) }
            } finally {
                _state.update { it.copy(exporting = false) }
            }
        }
    }

    fun exportShown() = _state.update { it.copy(export = null) }

    fun setAllPictures(on: Boolean) {
        settings.allPictures = on
        showFilter()
    }

    fun setConversations(on: Boolean) {
        settings.conversations = on
        // They have no conversation, or one that may no longer show.
        opened.evictAll()
        showFilter()
    }

    fun setLogos(on: Boolean) {
        settings.logos = on
        if (!on) logos.clear()
        showFilter()
    }

    /** Shows or hides pictures in all mail from the sender of [mail]. */
    fun setPictures(mail: Mail, on: Boolean) {
        if (on) settings.pictureSenders += mail.from.email else settings.pictureSenders -= mail.from.email
        showFilter()
    }

    /** Loads the file into the cache and opens it. If it could be harmful, the user has to be [sure]. */
    fun openFile(mail: Mail, attachment: Attachment, sure: Boolean = false) {
        val key = fileKey(mail, attachment)
        val now = _state.value
        if (key in now.opening || blocked(mail)) return
        val opening = opening(attachment.name)
        if (opening == Opening.SAVE || opening == Opening.ASK && !sure) return ask(mail, attachment, fileWarning(attachment.name))
        run {
            _state.update { it.copy(opening = it.opening + key) }
            try {
                val file = files.get(mail, attachment)
                val fits = files.fits(attachment.name, file)
                // The user went on to something else.
                if (_state.value.open?.id != now.open?.id) return@run
                if (!fits && !sure) return@run ask(mail, attachment, R.string.file_mismatch)
                val opened = files.opened(mail, attachment, file)
                _state.update { if (opening == Opening.HERE && fits) it.copy(viewing = opened) else it.copy(launch = opened.shared) }
            } finally {
                _state.update { it.copy(opening = it.opening - key) }
            }
        }
    }

    /** Copies the file to Downloads. */
    fun download(mail: Mail, attachment: Attachment, sure: Boolean = false) {
        val key = fileKey(mail, attachment)
        if (key in _state.value.downloading || blocked(mail)) return
        val opening = opening(attachment.name)
        if (opening == Opening.SAVE && !sure) return ask(mail, attachment, fileWarning(attachment.name))
        run {
            _state.update { it.copy(downloading = it.downloading + key) }
            try {
                val file = files.get(mail, attachment)
                val opens = (opening == Opening.HERE || opening == Opening.APP) && files.fits(attachment.name, file)
                val saved = withContext(Dispatchers.IO) { file.inputStream().use { saveDownload(app, attachment.name, it) } }
                _state.update { it.copy(saved = saved.copy(opens = opens)) }
            } finally {
                _state.update { it.copy(downloading = it.downloading - key) }
            }
        }
    }

    /** Copies all [attachments] to Downloads, except apps, because each of those needs a yes. */
    fun downloadAll(mail: Mail, attachments: List<Attachment>) {
        attachments.singleOrNull()?.let { return download(mail, it) }
        if (blocked(mail)) return
        val (apps, safe) = attachments.partition { opening(it.name) == Opening.SAVE }
        val keys = safe.map { fileKey(mail, it) }.toSet()
        if (keys.any { it in _state.value.downloading }) return
        run {
            _state.update { it.copy(downloading = it.downloading + keys) }
            try {
                safe.forEach { attachment ->
                    val file = files.get(mail, attachment)
                    withContext(Dispatchers.IO) { file.inputStream().use { saveDownload(app, attachment.name, it) } }
                    _state.update { it.copy(downloading = it.downloading - fileKey(mail, attachment)) }
                }
                val done = listOfNotNull(if (safe.isEmpty()) null else count(R.plurals.files_saved, safe.size), if (apps.isEmpty()) null else text(R.string.apps_left_out))
                _state.update { it.copy(message = done.joinToString(" ")) }
            } finally {
                _state.update { it.copy(downloading = it.downloading - keys) }
            }
        }
    }

    /** Copies the file that is shown to Downloads. */
    fun download(opened: Opened) = run {
        val saved = withContext(Dispatchers.IO) { opened.file.inputStream().use { saveDownload(app, opened.shared.name, it) } }
        _state.update { it.copy(saved = saved) }
    }

    private fun blocked(mail: Mail) = _state.value.isSuspect(mail).also { if (it) _state.update { s -> s.copy(message = text(R.string.suspect_download)) } }

    private fun ask(mail: Mail, attachment: Attachment, why: Int) = _state.update { it.copy(doubt = Doubt(mail, attachment, why, save = opening(attachment.name) == Opening.SAVE)) }

    fun doubtShown() = _state.update { it.copy(doubt = null) }

    fun launched() = _state.update { it.copy(launch = null) }

    fun closeFile() = _state.update { it.copy(viewing = null) }

    /** A picture inside a mail. Blocks, because the WebView asks for it on a thread of its own. */
    fun picture(mail: String, id: String): ByteArray? = try {
        runBlocking { api.attachment(mail, id) { it.readBytes() } }
    } catch (e: Exception) {
        Log.w("Ohnisko", "Couldn't load a picture", e)
        null
    }

    fun savedShown() = _state.update { it.copy(saved = null) }

    fun messageShown() = _state.update { it.copy(message = null) }

    private fun change(mail: Mail) {
        opened.snapshot().values.forEach { read -> read.thread = read.thread.map { if (it.id == mail.id) mail else it } }
        _state.update { s -> changed(s, mail) }
    }

    private fun changed(s: MailState, mail: Mail) =
        s.edited { list -> list.map { if (it.id == mail.id) mail else it } }.copy(thread = s.thread.map { if (it.id == mail.id) mail else it }, open = if (s.open?.id == mail.id) mail else s.open)

    private fun gone(mails: List<Mail>, message: String) {
        val ids = mails.map { it.id }.toSet()
        ids.forEach(opened::remove)
        opened.snapshot().values.forEach { read -> read.thread = read.thread.filter { it.id !in ids } }
        mails.forEach(checker::dismiss)
        if (_state.value.open?.id in ids) close()
        _state.update { s -> s.edited { list -> list.filter { it.id !in ids } }.copy(message = message) }
        showFilter()
    }

    private fun run(work: suspend () -> Unit): Job = attempt {
        try {
            withContext(Dispatchers.Default) { work() }
        } finally {
            // A stopped one was replaced by one that still loads.
            if (currentCoroutineContext().isActive) _state.update { it.copy(loading = false) }
        }
    }

    /** Stays on the main thread. */
    private fun attempt(scope: CoroutineScope = viewModelScope, work: suspend () -> Unit): Job = scope.launch {
        try {
            work()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed(e)
        }
    }

    private suspend fun quietly(work: suspend () -> Unit) = try {
        work()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w("Ohnisko", "Something in the background failed", e)
        Unit
    }

    private fun failed(e: Exception) = _state.update { it.copy(message = explain(e), signedIn = settings.signedIn) }

    private fun explain(e: Exception) = when (e) {
        is Problem -> text(e.text, *e.args)
        is java.net.UnknownHostException, is java.net.ConnectException -> text(R.string.no_connection)
        is java.net.SocketTimeoutException -> text(R.string.too_slow)
        else -> e.message ?: text(R.string.something_wrong)
    }

    private fun text(id: Int, vararg args: Any) = app.getString(id, *args)

    private fun count(id: Int, number: Int) = app.resources.getQuantityString(id, number, number)

    private companion object {
        /** Drafts with larger files stay on this phone. */
        const val MAX_SYNCED = 5 * 1024 * 1024
        const val UNDO_TIME = 5_000
    }
}
