package tomasweiss.ohnisko

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** Looks for new mail, filters it, and only then tells the user about it. */
class Checker(private val context: Context, private val api: Api, private val settings: Settings, private val previews: Previews) {
    private val lock = Mutex()
    /** The filter of the last check, and the [Settings.session] it belongs to. */
    @Volatile
    private var latest: Pair<Int, SpamFilter>? = null
    /** The mails whose sender [checkSenders] knows about: the [Settings.session] and [Mail.id] of each. */
    private val asked = ConcurrentHashMap.newKeySet<String>()
    private val notifications = context.getSystemService(NotificationManager::class.java)

    /** Moves mail and then saves what that means, without a running check mixing old and new. */
    suspend fun exclusive(move: suspend () -> Unit, save: () -> Unit) {
        val session = settings.session
        lock.withLock {
            move()
            settings.during(session, save)
        }
    }

    suspend fun check() = lock.withLock {
        val session = settings.session
        if (!settings.signedIn) return@withLock
        val folders = api.folders()
        val inbox = folders.firstOrNull { it.system == INBOX } ?: throw Problem(R.string.no_folder, INBOX)
        val bulk = folders.firstOrNull { it.system == BULK }
        createChannels(bulk)
        // ponytail: more than 50 new mails between two checks get no notification, page through if that ever happens
        val page = api.mails(inbox.id)
        val bulkPage = try {
            bulk?.let { api.mails(it.id) }.orEmpty()
        } catch (e: IOException) {
            // The inbox matters more.
            Log.w("Ohnisko", "Couldn't check bulk mail", e)
            emptyList()
        }
        val lessons = settings.lessons() ?: fetchLessons(folders)
        val current = inboxNow(page, lessons.inbox)
        val filter = SpamFilter(settings.lessonSpam, current, lessons.known + settings.trusted, KnownSpam.shipped)
        latest = session to filter
        val cleared = settings.cleared
        val before = settings.checked
        // Older mail moves up when others are removed, and moved mail gets a new id. An hour allows for slow delivery.
        val since = settings.lastCheck - 3_600_000
        fun List<Mail>.arrived() = filter { !it.seen && it.id !in before.orEmpty() && it.time > since }
        val new = page.arrived().filter { it.key !in cleared }
        val newBulk = bulkPage.arrived()
        checkSenders(new + newBulk)
        val doubted = settings.doubted + settings.unconfirmed
        val suspects = current.filter { it.key !in cleared }.mapNotNull { mail -> filter.judge(mail, mail.key in doubted).reason?.let { Caught(mail, it) } }
        val spam = suspects.map { it.mail }.filter { it in new }
        // What was there before the app is only noted, never moved or announced.
        val move = settings.moveSpam && before != null
        // If this fails, nothing is saved and the next check tries again.
        if (move && spam.isNotEmpty()) {
            api.spam(spam.map { it.id }, folders)
            // Only sure spam, so that one mistake doesn't lead to the next.
            settings.during(session) { settings.learn(spam.filter { trick(it) != null }, spam = true) }
        }
        // Suspects are listed anew each time, because the filter may know better by now and mail may be gone.
        // Those that checkOlder found lie further back than this check looks, so they stay.
        val reach = if (lessons.inbox.size < LESSON_PAGES * Api.PAGE) 0 else current.minOf { it.time }
        settings.during(session) {
            settings.updateCaught { old ->
                suspects.filter { !move || it.mail !in spam } +
                    olderSuspects(old, reach, cleared, settings.trusted, doubted)
            }
            settings.checked = before.orEmpty() + (new + newBulk).map { it.id }
            settings.lastCheck = System.currentTimeMillis()
        }
        Log.i("Ohnisko", "${current.size} in the inbox with ${suspects.size} spam, ${new.size} new with ${spam.size} spam, ${newBulk.size} new bulk")
        if (before != null) {
            (new - spam.toSet()).forEach { notify(it, MAIL_CHANNEL, session) }
            val bulkSpam = suspects(newBulk)
            newBulk.filter { it.id !in bulkSpam }.forEach { notify(it, BULK_CHANNEL, session) }
        }
    }

    /** The filter from what is known without asking Centrum, or if that is nothing, from these [mails]. */
    private fun filter(mails: List<Mail>): SpamFilter {
        val session = settings.session
        return latest?.takeIf { it.first == session }?.second ?: settings.lessons(old = true).let { lessons ->
            SpamFilter(settings.lessonSpam, lessons?.inbox ?: mails, lessons?.known.orEmpty() + settings.trusted, KnownSpam.shipped).also { if (lessons != null) latest = session to it }
        }
    }

    /** The [Mail.id]s of those [mails] that look like spam or may have a forged sender, without asking Centrum. */
    fun suspects(mails: List<Mail>): Set<String> {
        val filter = filter(mails)
        val (trusted, cleared, doubted) = Triple(settings.trusted, settings.cleared, settings.doubted)
        val unconfirmed = settings.unconfirmed
        return mails.filter {
            val open = it.key in unconfirmed
            // The filter may be from before the user cleared or trusted them.
            it.key !in cleared && (it.key in doubted || (open || it.from.email !in trusted) && filter.judge(it, open).spam)
        }.map { it.id }.toSet()
    }

    /**
     * Finds out which of the [mails] only pretend to come from someone the user knows or allowed pictures, and keeps them as
     * [Settings.doubted] or [Settings.unconfirmed]. Asks Centrum once for each. If it doesn't know or answer, the sender stays trusted, unless the mail uses a [trick].
     */
    suspend fun checkSenders(mails: List<Mail>) {
        val session = settings.session
        val filter = filter(mails)
        val (cleared, pictures) = settings.cleared to settings.pictureSenders
        val open = mails.filter { it.key !in cleared && "$session ${it.id}" !in asked && (filter.knows(it) || it.from.email in pictures) }
        for (some in open.chunked(5)) {
            val found = coroutineScope { some.map { async { it to look(it, session) } }.awaitAll() }
            val (doubted, others) = found.partition { (mail, sender) -> sender == Sender.FORGED || sender != Sender.PROVEN && trick(mail) != null }
            val unconfirmed = others.filter { it.second == Sender.UNCONFIRMED }
            settings.during(session) {
                if (doubted.isNotEmpty()) settings.doubted += doubted.map { it.first.key }
                if (unconfirmed.isNotEmpty()) settings.unconfirmed += unconfirmed.map { it.first.key }
            }
        }
    }

    private suspend fun look(mail: Mail, session: Int): Sender = try {
        sender(api.head(mail.id), mail.from.email).also { asked += "$session ${mail.id}" }
    } catch (e: IOException) {
        Log.w("Ohnisko", "Couldn't check a sender", e)
        Sender.UNKNOWN
    }

    /** Looks through the whole inbox once and lists the suspects. Moves nothing. Returns how many mails there were and how many are suspects. */
    suspend fun checkOlder(progress: (Int) -> Unit): Pair<Int, Int> {
        val session = settings.session
        // Not locked while loading, which can take minutes, so that mail can still be marked and moved.
        val folders = api.folders()
        val inbox = fetch(folders.firstOrNull { it.system == INBOX } ?: throw Problem(R.string.no_folder, INBOX), Int.MAX_VALUE, progress)
        return lock.withLock {
            val lessons = settings.lessons() ?: fetchLessons(folders)
            val marked = settings.marked
            val doubted = settings.doubted + settings.unconfirmed
            val skip = settings.cleared + marked.map { it.key }
            val filter = SpamFilter(settings.lessonSpam, inbox, lessons.known + settings.trusted, KnownSpam.shipped)
            val suspects = inbox.filter { it.key !in skip }.mapNotNull { mail -> filter.judge(mail, mail.key in doubted).reason?.let { Caught(mail, it) } }
            settings.during(session) { settings.updateCaught { suspects } }
            inbox.size to suspects.size
        }
    }

    /** What the filter learned here, without private mail in it. */
    suspend fun learned(): KnownSpam = lock.withLock {
        val lessons = settings.lessons() ?: fetchLessons(api.folders())
        KnownSpam.learned(settings.lessonSpam, lessons.inbox, settings.email)
    }

    private suspend fun fetch(folder: Folder?, pages: Int, progress: (Int) -> Unit = {}): List<Mail> {
        val all = linkedMapOf<String, Mail>()
        for (number in 0 until pages) {
            val page = api.mails(folder?.id ?: break, number)
            val before = all.size
            page.forEach { all.putIfAbsent(it.id, it) }
            progress(all.size)
            if (page.size < Api.PAGE || all.size == before) break
        }
        return all.values.toList()
    }

    /** Done at most once a day. */
    private suspend fun fetchLessons(folders: List<Folder>): Lessons {
        val session = settings.session
        val sent = fetch(folders.firstOrNull { it.system == SENT }, 4)
        val inbox = fetch(folders.firstOrNull { it.system == INBOX }, LESSON_PAGES)
        // Spam often pretends to come from the user's own address.
        val known = sent.flatMap { it.to }.map { it.email }.toSet() - settings.email.lowercase() - ""
        return Lessons(inbox, known).also { settings.during(session) { settings.saveLessons(it) } }
    }

    /** The one for [bulk] mail is called like its folder. */
    private fun createChannels(bulk: Folder?) {
        notifications.createNotificationChannel(NotificationChannel(MAIL_CHANNEL, context.getString(R.string.new_mail), NotificationManager.IMPORTANCE_DEFAULT))
        if (bulk != null) notifications.createNotificationChannel(NotificationChannel(BULK_CHANNEL, bulk.name, NotificationManager.IMPORTANCE_LOW))
        // Suspected spam had its own in earlier versions.
        notifications.deleteNotificationChannel("suspect")
    }

    private suspend fun notify(mail: Mail, channel: String, session: Int) {
        val preview = previews.get(mail)
        val open = Intent().setClassName(context, OPEN_ALIAS).putExtra(OPEN_MAIL, mail.toJson().toString()).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val id = mail.id.hashCode()
        val notification = Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_logo)
            .setContentTitle(if (mail.key in settings.doubted) context.getString(R.string.doubted_from, mail.from.label) else mail.from.label.ifEmpty { context.getString(R.string.unknown_sender) })
            .setContentText(mail.subject.ifBlank { context.getString(R.string.no_subject) })
            .setStyle(Notification.BigTextStyle().bigText(listOf(mail.subject, preview).filter { it.isNotBlank() }.joinToString("\n")))
            .setWhen(mail.time).setShowWhen(true)
            .setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(context, id, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .build()
        settings.during(session) { notifications.notify(id, notification) }
    }

    /** Otherwise new mail would silently stop showing up. */
    fun askToSignIn() = settings.during(settings.session) {
        // The user signed out on purpose.
        if (settings.email.isEmpty()) return@during
        createChannels(null)
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        notifications.notify(
            0,
            Notification.Builder(context, MAIL_CHANNEL).setSmallIcon(R.drawable.ic_logo).setContentTitle(context.getString(R.string.sign_in_again))
                .setContentText(context.getString(R.string.sign_in_again_about))
                .setAutoCancel(true).setContentIntent(open).build(),
        )
    }

    fun dismiss(mail: Mail) = notifications.cancel(mail.id.hashCode())

    fun dismissAll() = notifications.cancelAll()

    companion object {
        const val OPEN_MAIL = "mail"
        /** Only this app can start it, see the manifest. */
        const val OPEN_ALIAS = "tomasweiss.ohnisko.OpenMail"
        private const val LESSON_PAGES = 6
        private const val MAIL_CHANNEL = "mail"
        private const val BULK_CHANNEL = "bulk"
    }
}

/** The [saved] inbox, or another list, brought up to date with its first [page]. What should be on that page but isn't was moved or deleted. */
internal fun inboxNow(page: List<Mail>, saved: List<Mail>): List<Mail> =
    if (page.size < Api.PAGE) page else (page + saved.filter { it.time <= page.last().time }).distinctBy { it.id }

/** The [old] suspects from before [reach] that the user hasn't cleared since. */
internal fun olderSuspects(old: List<Caught>, reach: Long, cleared: Set<String>, trusted: Set<String>, doubted: Set<String> = emptySet()) =
    old.filter { it.mail.time < reach && it.mail.key !in cleared && (it.mail.from.email !in trusted || it.mail.key in doubted) }

/** Android runs this about every 15 minutes, which is the most it allows, and less often while the phone sleeps. */
class CheckService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        job = scope.launch {
            try {
                (application as App).checker.check()
            } catch (e: CancellationException) {
                throw e
            } catch (e: SignInFailed) {
                (application as App).checker.askToSignIn()
            } catch (e: Exception) {
                Log.w("Ohnisko", "check failed", e)
            }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        job?.cancel()
        return false
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        fun schedule(context: Context) {
            val jobs = context.getSystemService(JobScheduler::class.java)
            // Scheduling again would restart the 15 minutes.
            if (jobs.getPendingJob(1) != null) return
            jobs.schedule(
                JobInfo.Builder(1, ComponentName(context, CheckService::class.java))
                    .setPeriodic(15 * 60_000L).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build(),
            )
        }

        fun cancel(context: Context) = context.getSystemService(JobScheduler::class.java).cancel(1)
    }
}
