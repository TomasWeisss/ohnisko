package tomasweiss.ohnisko

import android.content.Context
import android.text.Html
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async

val LocalPreviews = staticCompositionLocalOf<Previews?> { null }

/** The start of each mail for the list. Of forwarded mail, Centrum only sends the lines that say who wrote it, so the rest has to be loaded. */
// ponytail: only in memory, so each start loads them again. Keep them in a file if mailboxes with many forwards feel slow
class Previews(private val context: Context, private val api: Api) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val loaded = ConcurrentHashMap<String, Deferred<String>>()

    suspend fun get(mail: Mail): String {
        val short = shortPreview(mail)
        if (short.whole) return short.text
        return try {
            loaded.computeIfAbsent(mail.id) { scope.async { load(mail) } }.await().ifEmpty { shown(short) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Tried again the next time it's shown.
            Log.w("Ohnisko", "Couldn't load a preview", e)
            loaded.remove(mail.id)
            shown(short)
        }
    }

    /** What is there without waiting. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun now(mail: Mail): String =
        loaded[mail.id]?.takeIf { it.isCompleted && it.getCompletionExceptionOrNull() == null }?.getCompleted()?.ifEmpty { null } ?: shown(shortPreview(mail))

    private fun shown(short: Short) = if (short.whole || short.text.isEmpty()) short.text else context.getString(R.string.preview_from, short.text)

    fun clear() = loaded.clear()

    private suspend fun load(mail: Mail): String {
        val body = api.body(mail.id)
        val text = forwarded(mail.subject, body)?.text ?: return ""
        val plain = if (body.html) Html.fromHtml(plainPreview(text).take(10_000), Html.FROM_HTML_MODE_COMPACT).toString() else text.take(10_000)
        return firstWords(plain)
    }
}

/** How [text] starts, on one line. Leaves out the ">" of quotes, styles that some senders leave in plain text, and the invisible characters of newsletters. */
internal fun firstWords(text: String) = text.replace(Regex("(?m)^[ \\t]*>[> \\t]*"), "").replace(Regex("(?<![^\\s{}])[^\\s{}]++\\s*\\{[^{}:]*:[^{}]*(\\}|\\z)"), "")
    .replace(Regex("[\\p{Cf}\\u034f\\ufffc]"), "").replace(Regex("[\\s\\p{Z}]+"), " ").let(::withoutLines).take(200)

/** Lines that senders draw out of characters, such as *****. Not when they touch other text, as in ******1234. */
private val DRAWN = Regex("(?<!\\S)([-*=_~#+•–—─━═])(?: ?\\1){4,}+(?!\\S)")

internal fun withoutLines(text: String) = text.replace(DRAWN, "").replace(Regex(" {2,}"), " ").trim()

@Composable
fun preview(mail: Mail): String {
    val previews = LocalPreviews.current ?: return mail.preview
    val text by produceState(previews.now(mail), previews, mail.id, mail.preview) { value = previews.get(mail) }
    return text
}

/** [whole] unless there is more to load. Then [text] is only who wrote that mail. */
internal data class Short(val text: String, val whole: Boolean)

private const val OTHER_LABEL = "(?:Komu|To|An|Datum|Dátum|Date|Sent|Gesendet|Předmět|Predmet|Subject|Betreff)\\s?:"
private val HEADER = Regex(
    "(?:^|(?<=\\s))([-_]{4,}+(?:[^<>_-]{0,40}[-_]{4,}+)?)?[\\s>]*+(?:(?:Od|From|Von)\\s?:(.*?)(?=[\\s>]$OTHER_LABEL|$)|$OTHER_LABEL)",
)

/** The preview without the lines above an earlier mail: what was written before them, or else who wrote that mail. */
internal fun shortPreview(mail: Mail): Short {
    // Without a line around them they could be ordinary text.
    val header = HEADER.findAll(mail.preview).firstOrNull { it.groupValues[1].isNotEmpty() || FORWARDED.containsMatchIn(mail.subject) && it.groupValues[2].isNotBlank() }
        ?: return Short(withoutLines(mail.preview), true)
    val before = mail.preview.take(header.range.first).trim()
    if (before.isNotEmpty()) return Short(withoutLines(before), true)
    val from = header.groupValues[2].trim(' ', '>')
    val name = from.replace(Regex("[<\\[(].*"), "").trim(' ', '"').ifEmpty { from.trim('<', ' ') }
    return Short(name, false)
}
