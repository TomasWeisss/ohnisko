package dev.centrumum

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
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Looks for new mail, filters it, and only then tells the user about it. */
class Checker(private val context: Context, private val api: Api, private val settings: Settings) {
    private val lock = Mutex()
    private val notifications = context.getSystemService(NotificationManager::class.java)

    /** Moves mail without a running check mixing old and new. */
    suspend fun <T> exclusive(work: suspend () -> T): T = lock.withLock { work() }

    suspend fun check() = lock.withLock {
        if (!settings.signedIn) return@withLock
        val folders = api.folders()
        val inbox = folders.firstOrNull { it.system == INBOX } ?: error("Centrum sent no inbox")
        // ponytail: more than 50 new mails between two checks get no notification, page through if that ever happens
        val page = api.mails(inbox.id)
        val lessons = settings.lessons() ?: fetchLessons(folders)
        val current = inboxNow(page, lessons.inbox)
        val filter = SpamFilter(settings.marked, current, lessons.known + settings.trusted)
        val cleared = settings.cleared
        val suspects = current.filter { it.key !in cleared }.map { it to filter.judge(it) }.filter { it.second.spam }
        val before = settings.checked
        // Older mail moves up when others are removed, and moved mail gets a new id. An hour allows for slow delivery.
        val since = settings.lastCheck - 3_600_000
        val new = page.filter { !it.seen && it.id !in before.orEmpty() && it.time > since && it.key !in cleared }
        val spam = suspects.map { it.first }.filter { it in new }
        // What was there before the app is only noted, never moved or announced.
        val move = settings.moveSpam && before != null
        // If this fails, nothing is saved and the next check tries again.
        if (move && spam.isNotEmpty()) {
            api.spam(spam.map { it.id }, folders)
            // Only sure spam, so that one mistake doesn't lead to the next.
            settings.learn(spam.filter { trick(it) != null }, spam = true)
        }
        val now = System.currentTimeMillis()
        // Suspects are listed anew each time, because the filter may know better by now and mail may be gone.
        settings.updateCaught { old -> relist(old, current, suspects.map { (mail, verdict) -> Caught(mail, verdict.reason, move && mail in spam, now) }) }
        Log.i("Centrumum", "${current.size} in the inbox with ${suspects.size} spam, ${new.size} new with ${spam.size} spam")
        settings.checked = before.orEmpty() + new.map { it.id }
        settings.lastCheck = now
        if (before != null) {
            (new - spam.toSet()).forEach { notify(it, MAIL_CHANNEL) }
            if (!move) spam.forEach { notify(it, SUSPECT_CHANNEL) }
        }
    }

    /** Done at most once a day. */
    private suspend fun fetchLessons(folders: List<Folder>): Lessons {
        suspend fun fetch(folder: Folder?, pages: Int): List<Mail> {
            val all = mutableListOf<Mail>()
            repeat(pages) { number ->
                val page = api.mails(folder?.id ?: return all, number)
                val fresh = page.filter { m -> all.none { it.id == m.id } }
                all += fresh
                if (page.size < Api.PAGE || fresh.isEmpty()) return all
            }
            return all
        }
        val sent = fetch(folders.firstOrNull { it.system == SENT }, 4)
        val inbox = fetch(folders.firstOrNull { it.system == INBOX }, 6)
        // Spam often pretends to come from the user's own address.
        val known = sent.flatMap { it.to }.map { it.email }.toSet() - settings.email.lowercase() - ""
        return Lessons(inbox, known).also(settings::saveLessons)
    }

    private fun notify(mail: Mail, channel: String) {
        val open = Intent(context, MainActivity::class.java).putExtra(OPEN_MAIL, mail.toJson().toString()).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val id = mail.id.hashCode()
        notifications.createNotificationChannels(listOf(
            NotificationChannel(MAIL_CHANNEL, "New mail", NotificationManager.IMPORTANCE_DEFAULT),
            NotificationChannel(SUSPECT_CHANNEL, "Suspected spam", NotificationManager.IMPORTANCE_MIN),
        ))
        notifications.notify(
            id,
            Notification.Builder(context, channel)
                .setSmallIcon(R.drawable.ic_mail)
                .setContentTitle(mail.from.label)
                .setContentText(mail.subject.ifBlank { "(no subject)" })
                .setStyle(Notification.BigTextStyle().bigText(listOf(mail.subject, mail.preview).filter { it.isNotBlank() }.joinToString("\n")))
                .setWhen(mail.time).setShowWhen(true)
                .setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(context, id, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                .build(),
        )
    }

    /** Otherwise new mail would silently stop showing up. */
    fun askToSignIn() {
        notifications.createNotificationChannel(NotificationChannel(MAIL_CHANNEL, "New mail", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        notifications.notify(
            0,
            Notification.Builder(context, MAIL_CHANNEL).setSmallIcon(R.drawable.ic_mail).setContentTitle("Sign in again")
                .setContentText("Centrum didn't accept the saved password. New mail isn't checked until you sign in.")
                .setAutoCancel(true).setContentIntent(open).build(),
        )
    }

    fun dismiss(mail: Mail) = notifications.cancel(mail.id.hashCode())

    companion object {
        const val OPEN_MAIL = "mail"
        private const val MAIL_CHANNEL = "mail"
        private const val SUSPECT_CHANNEL = "suspect"
    }
}

/** The [saved] inbox brought up to date with its first [page]. What should be on that page but isn't was moved or deleted. */
internal fun inboxNow(page: List<Mail>, saved: List<Mail>): List<Mail> =
    if (page.size < Api.PAGE) page else (page + saved.filter { it.time <= page.last().time }).distinctBy { it.id }

/** Keeps what is in the spam folder and replaces the suspects. What is back in the [inbox] is no longer in the spam folder. */
internal fun relist(old: List<Caught>, inbox: List<Mail>, found: List<Caught>): List<Caught> {
    val here = inbox.map { it.key }.toSet()
    return (old.filter { it.moved && it.mail.key !in here } + found).sortedByDescending { it.mail.time }
}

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
                Log.w("Centrumum", "check failed", e)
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
