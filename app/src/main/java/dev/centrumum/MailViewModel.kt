package dev.centrumum

import android.app.Application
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
    val folder: Folder? = null,
    val mails: List<Mail> = emptyList(),
    val more: Boolean = false,
    val loading: Boolean = false,
    val search: String = "",
    /** The mail being read, and its text once it's there. */
    val open: Mail? = null,
    val body: MailBody? = null,
    val bodyError: String? = null,
    val message: String? = null,
    val caught: List<Caught> = emptyList(),
    val moveSpam: Boolean = false,
    val lastCheck: Long = 0,
) {
    /** Whether [mail] is in the spam folder. It can also come from the filter list while another folder is shown. */
    fun isSpam(mail: Mail) = if (mails.any { it.id == mail.id }) folder?.system == SPAM else caught.any { it.moved && it.mail.id == mail.id }
}

class MailViewModel(private val app: Application) : AndroidViewModel(app) {
    private val settings = (app as App).settings
    private val api = (app as App).api
    private val checker = (app as App).checker
    private val _state = MutableStateFlow(MailState(settings.signedIn, settings.email))
    val state = _state.asStateFlow()
    private var listing: Job? = null
    private var reading: Job? = null

    init {
        if (settings.signedIn) start()
    }

    private fun start() {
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
        settings.forget()
        _state.value = MailState(signedIn = false, email = "")
    }

    fun openFolder(folder: Folder) {
        _state.update { it.copy(folder = folder, mails = emptyList(), more = false, search = "") }
        refresh()
    }

    fun search(text: String) {
        _state.update { it.copy(search = text, mails = emptyList(), more = false) }
        refresh()
    }

    fun refresh() {
        listing?.cancel()
        listing = run {
            _state.update { it.copy(loading = true) }
            val folders = api.folders()
            val old = _state.value.folder
            val folder = folders.firstOrNull { it.id == old?.id } ?: folders.firstOrNull { it.system == INBOX } ?: folders.firstOrNull()
            _state.update { it.copy(folders = folders, folder = folder) }
            if (folder == null) return@run
            val mails = api.mails(folder.id, search = _state.value.search)
            _state.update { it.copy(mails = mails, more = mails.size >= Api.PAGE) }
        }
    }

    fun loadMore() {
        val now = _state.value
        val folder = now.folder ?: return
        if (now.loading || !now.more) return
        listing = run {
            _state.update { it.copy(loading = true) }
            // Rounded down: after deleting some, the last page is loaded again to not skip what moved up.
            val page = api.mails(folder.id, now.mails.size / Api.PAGE, now.search)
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

    private fun showFilter() = _state.update { it.copy(caught = settings.caught, moveSpam = settings.moveSpam, lastCheck = settings.lastCheck) }

    fun open(mail: Mail) {
        checker.dismiss(mail)
        reading?.cancel()
        _state.update { it.copy(open = mail, body = null, bodyError = null) }
        reading = viewModelScope.launch {
            try {
                val id = currentId(mail)
                val body = api.body(id)
                _state.update { it.copy(body = body) }
                if (!mail.seen) {
                    api.markRead(listOf(id), true)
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

    /** The filter list has the ids from before the mails were moved. */
    private suspend fun currentId(mail: Mail) = if (_state.value.isSpam(mail)) api.findSpam(mail, _state.value.folders).id else mail.id

    fun close() {
        reading?.cancel()
        _state.update { it.copy(open = null, body = null, bodyError = null) }
    }

    fun markUnread(mail: Mail) = run {
        api.markRead(listOf(currentId(mail)), false)
        change(mail.copy(seen = false))
        close()
    }

    /** Moves to the trash. Nothing in the app deletes for good. */
    fun delete(mail: Mail) = run {
        val trash = _state.value.folders.firstOrNull { it.system == TRASH } ?: error("There is no trash folder")
        checker.exclusive {
            api.move(listOf(currentId(mail)), trash.id)
            settings.updateCaught { list -> list.filter { !it.mail.isSame(mail) } }
            settings.dropLessons()
        }
        gone(listOf(mail), "Moved to trash")
    }

    fun spam(mails: List<Mail>) = run {
        checker.exclusive {
            api.spam(mails.map { it.id }, _state.value.folders)
            settings.trusted -= mails.map { it.from.email }.toSet()
            settings.cleared -= mails.map { it.key }.toSet()
            settings.learn(mails, spam = true)
            settings.updateCaught { list ->
                val now = System.currentTimeMillis()
                val (known, others) = list.partition { c -> mails.any(c.mail::isSame) }
                val moved = mails.map { m -> Caught(m, known.firstOrNull { it.mail.isSame(m) }?.reason ?: "You marked it", true, now) }
                (moved + others).sortedByDescending { it.mail.time }
            }
        }
        gone(mails, if (mails.size == 1) "Marked as spam" else "Marked ${mails.size} as spam")
        // Finds more of the same kind right away.
        check()
    }

    /** Takes mail back out of the spam folder, or off the list of suspects, and trusts its sender from now on. */
    fun notSpam(mail: Mail, moved: Boolean) = run {
        // Spam often pretends to come from the user, so their own address is never trusted.
        val trust = mail.from.email.isNotEmpty() && mail.from.email != settings.email
        checker.exclusive {
            if (moved) api.notSpam(mail, _state.value.folders)
            if (trust) settings.trusted += mail.from.email
            settings.cleared += mail.key
            settings.learn(listOf(mail), spam = false)
            settings.updateCaught { list -> list.filter { !it.mail.isSame(mail) } }
        }
        if (moved) gone(listOf(mail), "Moved to the inbox") else {
            checker.dismiss(mail)
            showFilter()
            _state.update { it.copy(message = if (trust) "Noted. ${mail.from.label} is trusted now" else "Noted") }
        }
        // The filter may think differently about similar mail now.
        check()
    }

    fun setMoveSpam(on: Boolean) {
        settings.moveSpam = on
        showFilter()
    }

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
