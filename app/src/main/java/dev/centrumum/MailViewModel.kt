package dev.centrumum

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class MailState(
    val signedIn: Boolean,
    val email: String,
    val folders: List<Folder> = emptyList(),
    /** Null while [label] is shown. */
    val folder: Folder? = null,
    val labels: List<Label> = emptyList(),
    val label: Label? = null,
    val storage: Storage? = null,
    val mails: List<Mail> = emptyList(),
    val more: Boolean = false,
    val loading: Boolean = false,
    val search: String = "",
    /** The mail being read, and its text once it's there. */
    val open: Mail? = null,
    val body: MailBody? = null,
    val bodyError: String? = null,
    val message: String? = null,
    /** The [Attachment.id]s on their way, and the last one that arrived. */
    val downloading: Set<String> = emptySet(),
    val saved: Saved? = null,
    val caught: List<Caught> = emptyList(),
    val moveSpam: Boolean = false,
    val allPictures: Boolean = false,
    val logos: Boolean = false,
    val pictureSenders: Set<String> = emptySet(),
    val lastCheck: Long = 0,
    /** How many mails the check of older mail has loaded, or null when it isn't running. */
    val older: Int? = null,
) {
    /** A label shows mail from all folders. */
    fun folderOf(mail: Mail) = if (label == null) folder else folders.firstOrNull { it.id == mail.folder }

    fun labelsOf(mail: Mail) = labels.filter { it.id in mail.labels }

    /** Whether [mail] is in the spam folder. Suspects and notifications can be opened while it is shown, but are in the inbox. */
    fun isSpam(mail: Mail) = mails.firstOrNull { it.id == mail.id }?.let(::folderOf)?.system == SPAM

    /** In the spam folder, or still in the inbox but caught by the filter. */
    fun isSuspect(mail: Mail) = isSpam(mail) || caught.any { it.mail.isSame(mail) }

    fun showsPictures(mail: Mail) = !isSuspect(mail) && (allPictures || mail.from.email in pictureSenders)

    /** A logo would make spam look real. */
    fun showsLogo(mail: Mail) = logos && !isSuspect(mail)

    /** Spam often pretends to come from the user, so their own address is never remembered. */
    fun canRemember(mail: Mail) = !isSuspect(mail) && mail.from.email !in setOf("", email)
}

class MailViewModel(private val app: Application) : AndroidViewModel(app) {
    private val settings = (app as App).settings
    private val api = (app as App).api
    private val checker = (app as App).checker
    val logos = (app as App).logos
    private val _state = MutableStateFlow(MailState(settings.signedIn, settings.email))
    val state = _state.asStateFlow()
    private var listing: Job? = null
    private var reading: Job? = null
    private var older: Job? = null
    private var extras: Job? = null

    init {
        if (settings.signedIn) start()
    }

    private fun start() {
        // Before any mail opens, because pictures depend on it.
        showFilter()
        CheckService.schedule(app)
        refresh()
        check()
    }

    fun signIn(email: String, password: String) = run {
        _state.update { it.copy(loading = true) }
        val address = email.trim().lowercase()
        api.signIn(address, password)
        if (address != settings.email) {
            val token = settings.token
            settings.forget()
            settings.token = token
        }
        settings.saveAccount(address, password)
        _state.value = MailState(signedIn = true, email = address)
        start()
    }

    fun signOut() {
        CheckService.cancel(app)
        listing?.cancel()
        reading?.cancel()
        older?.cancel()
        extras?.cancel()
        settings.forget()
        logos.clear()
        _state.value = MailState(signedIn = false, email = "")
    }

    fun openFolder(folder: Folder) {
        _state.update { it.copy(folder = folder, label = null, mails = emptyList(), more = false, search = "") }
        refresh()
    }

    fun openLabel(label: Label) {
        _state.update { it.copy(folder = null, label = label, mails = emptyList(), more = false, search = "") }
        refresh()
    }

    fun search(text: String) {
        _state.update { it.copy(search = text, mails = emptyList(), more = false) }
        refresh()
    }

    fun refresh() {
        loadExtras()
        listing?.cancel()
        listing = run {
            _state.update { it.copy(loading = true) }
            val folders = api.folders()
            val (old, label) = _state.value.let { it.folder to it.label }
            val folder = if (label != null) null else folders.firstOrNull { it.id == old?.id } ?: folders.firstOrNull { it.system == INBOX } ?: folders.firstOrNull()
            _state.update { it.copy(folders = folders, folder = folder) }
            if (folder == null && label == null) return@run
            val mails = api.mails(folder?.id, search = _state.value.search, label = label?.id)
            _state.update { it.copy(mails = mails, more = mails.size >= Api.PAGE) }
        }
    }

    /** Labels and storage. Mail works without them, so errors stay quiet. */
    private fun loadExtras() {
        extras?.cancel()
        extras = viewModelScope.launch {
            suspend fun quietly(work: suspend () -> Unit) = try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("Centrumum", "Couldn't load labels or storage", e)
            }
            quietly { api.labels().let { labels -> _state.update { it.copy(labels = labels) } } }
            quietly { api.storage().let { storage -> _state.update { it.copy(storage = storage) } } }
        }
    }

    fun loadMore() {
        val now = _state.value
        if (now.loading || !now.more || (now.folder == null && now.label == null)) return
        listing = run {
            _state.update { it.copy(loading = true) }
            // Rounded down: after deleting some, the last page is loaded again to not skip what moved up.
            val page = api.mails(now.folder?.id, now.mails.size / Api.PAGE, now.search, now.label?.id)
            // New mail shifts the pages, so some can come twice.
            _state.update { s -> s.copy(mails = (s.mails + page).distinctBy { it.id }, more = page.size >= Api.PAGE) }
        }
    }

    /** Filters new mail right away, and shows the results. */
    fun check() = run {
        try {
            checker.check()
        } finally {
            showFilter()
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
                _state.update { it.copy(message = "Checked $all mails, $spam look like spam") }
            } finally {
                _state.update { it.copy(older = null) }
                showFilter()
            }
        }
    }

    private fun showFilter() = _state.update { it.copy(caught = settings.caught, moveSpam = settings.moveSpam, lastCheck = settings.lastCheck, allPictures = settings.allPictures, logos = settings.logos, pictureSenders = settings.pictureSenders) }

    fun open(mail: Mail) {
        checker.dismiss(mail)
        reading?.cancel()
        _state.update { it.copy(open = mail, body = null, bodyError = null) }
        reading = viewModelScope.launch {
            try {
                val body = api.body(mail.id)
                _state.update { it.copy(body = body) }
                if (!mail.seen) {
                    api.markRead(listOf(mail.id), true)
                    change(mail.copy(seen = true))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed(e)
                _state.update { it.copy(bodyError = e.message ?: "Couldn't load this mail") }
            }
        }
    }

    fun close() {
        reading?.cancel()
        _state.update { it.copy(open = null, body = null, bodyError = null) }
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

    /** Moves to the trash. Nothing in the app deletes for good. */
    fun delete(mails: List<Mail>) = run {
        val trash = _state.value.folders.firstOrNull { it.system == TRASH } ?: error("There is no trash folder")
        checker.exclusive {
            api.move(mails.map { it.id }, trash.id)
            settings.updateCaught { list -> list.filter { c -> mails.none(c.mail::isSame) } }
            settings.dropLessons()
        }
        gone(mails, if (mails.size == 1) "Moved to trash" else "Moved ${mails.size} to trash")
    }

    fun spam(mails: List<Mail>) = run {
        checker.exclusive {
            api.spam(mails.map { it.id }, _state.value.folders)
            settings.trusted -= mails.map { it.from.email }.toSet()
            settings.pictureSenders -= mails.map { it.from.email }.toSet()
            settings.cleared -= mails.map { it.key }.toSet()
            settings.learn(mails, spam = true)
            settings.updateCaught { list -> list.filter { c -> mails.none(c.mail::isSame) } }
        }
        gone(mails, if (mails.size == 1) "Marked as spam" else "Marked ${mails.size} as spam")
        // Finds more of the same kind right away.
        check()
    }

    /** Takes mail back out of the spam folder, or off the list of suspects, and trusts its senders from now on. */
    fun notSpam(mails: List<Mail>, moved: Boolean) = run {
        // Spam often pretends to come from the user, so their own address is never trusted.
        val trust = mails.map { it.from.email }.toSet() - settings.email - ""
        checker.exclusive {
            if (moved) api.notSpam(mails.map { it.id }, _state.value.folders)
            settings.trusted += trust
            settings.cleared += mails.map { it.key }
            settings.learn(mails, spam = false)
            settings.updateCaught { list -> list.filter { c -> mails.none(c.mail::isSame) } }
        }
        if (moved) gone(mails, if (mails.size == 1) "Moved to the inbox" else "Moved ${mails.size} to the inbox") else {
            mails.forEach(checker::dismiss)
            showFilter()
            _state.update { it.copy(message = if (trust.isEmpty()) "Noted" else "Noted. ${mails.first().from.label} is trusted now") }
        }
        // The filter may think differently about similar mail now.
        check()
    }

    fun setMoveSpam(on: Boolean) {
        settings.moveSpam = on
        showFilter()
    }

    fun setAllPictures(on: Boolean) {
        settings.allPictures = on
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

    fun download(mail: Mail, attachment: Attachment) {
        if (attachment.id in _state.value.downloading) return
        if (_state.value.isSuspect(mail)) {
            _state.update { it.copy(message = "This may be spam. Mark it as not spam to download its files.") }
            return
        }
        run {
            _state.update { it.copy(downloading = it.downloading + attachment.id) }
            try {
                val saved = api.attachment(mail.id, attachment.id) { saveDownload(app, safeName(attachment.name), it) }
                _state.update { it.copy(saved = saved) }
            } finally {
                _state.update { it.copy(downloading = it.downloading - attachment.id) }
            }
        }
    }

    fun savedShown() = _state.update { it.copy(saved = null) }

    fun messageShown() = _state.update { it.copy(message = null) }

    private fun change(mail: Mail) = _state.update { s ->
        s.copy(mails = s.mails.map { if (it.id == mail.id) mail else it }, open = if (s.open?.id == mail.id) mail else s.open)
    }

    private fun gone(mails: List<Mail>, message: String) {
        val ids = mails.map { it.id }.toSet()
        mails.forEach(checker::dismiss)
        if (_state.value.open?.id in ids) close()
        _state.update { s -> s.copy(mails = s.mails.filter { it.id !in ids }, message = message) }
        showFilter()
    }

    private fun run(work: suspend () -> Unit): Job = viewModelScope.launch {
        try {
            withContext(Dispatchers.Default) { work() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed(e)
        } finally {
            _state.update { it.copy(loading = false) }
        }
    }

    private fun failed(e: Exception) {
        val text = when (e) {
            is java.net.UnknownHostException, is java.net.ConnectException -> "No connection to Centrum"
            is java.net.SocketTimeoutException -> "Centrum took too long to answer"
            else -> e.message ?: "Something went wrong"
        }
        _state.update { it.copy(message = text, signedIn = settings.signedIn) }
    }
}
