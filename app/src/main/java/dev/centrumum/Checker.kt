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

    suspend fun check() = lock.withLock {
        if (!settings.signedIn) return@withLock
        val folders = api.folders()
        val inbox = folders.firstOrNull { it.system == INBOX } ?: error("Centrum sent no inbox")
        val filter = filter(folders)
        val before = settings.checked
        // ponytail: more than 50 new mails between two checks get no notification, page through if that ever happens
        val new = api.mails(inbox.id).filter { !it.seen && it.id !in before.orEmpty() }
        val (spam, fine) = new.map { it to filter.judge(it) }.partition { it.second.spam }
        // What was there before the app is only noted, never moved or announced.
        val move = settings.moveSpam && before != null
        // If this fails, nothing is saved and the next check tries again.
        if (move && spam.isNotEmpty()) api.markSpam(spam.map { it.first.id })
        val now = System.currentTimeMillis()
        if (spam.isNotEmpty()) settings.updateCaught { old -> spam.map { (mail, verdict) -> Caught(mail, verdict.reason, move, now) } + old }
        settings.checked = before.orEmpty() + new.map { it.id }
        settings.lastCheck = now
        if (before != null) {
            fine.forEach { (mail, _) -> notify(mail, MAIL_CHANNEL) }
            if (!move) spam.forEach { (mail, _) -> notify(mail, SUSPECT_CHANNEL) }
        }
    }

    /** The filter with fresh lessons, which are fetched at most once a day. */
    private suspend fun filter(folders: List<Folder>): SpamFilter {
        val lessons = settings.lessons() ?: run {
            suspend fun fetch(folder: Folder?, pages: Int): List<Mail> {
                val all = mutableListOf<Mail>()
                repeat(pages) {
                    val page = api.mails(folder?.id ?: return all, from = all.size)
                    val fresh = page.filter { m -> all.none { it.id == m.id } }
                    all += fresh
                    if (page.size < 50 || fresh.isEmpty()) return all
                }
                return all
            }
            val spam = fetch(folders.firstOrNull { it.system in SPAM }, 6)
            val sent = fetch(folders.firstOrNull { it.system == SENT }, 4)
            val inbox = fetch(folders.firstOrNull { it.system == INBOX }, 6)
            // Spam often pretends to come from the user's own address.
            val known = sent.flatMap { it.to }.map { it.email }.toSet() - settings.email.lowercase() - ""
            Lessons(spam, inbox, known).also(settings::saveLessons)
        }
        return SpamFilter(lessons.spam, lessons.other, lessons.known + settings.trusted)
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
