package tomasweiss.ohnisko

import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** An invitation. [start] and [end] are milliseconds, and for [allDay] midnights in UTC like in Android's calendar. */
data class Event(
    val title: String,
    val start: Long,
    val end: Long,
    val allDay: Boolean,
    val place: String,
    val notes: String,
    /** How it repeats, in the calendar format's own words. */
    val repeats: String,
    val cancelled: Boolean,
    /** The name of a time zone nobody knows. The times are only right there, so they are given as if it were UTC. */
    val strangeZone: String?,
)

private class Line(val name: String, val options: Map<String, String>, val value: String)

// With limits, because endless repeats in a hostile file could use up the stack.
private val LINE = Regex("([A-Za-z0-9-]+)((?:;[^=;:]+=(?:\"[^\"]*\"|[^\";:]++){0,20}){0,20}):(.*)")
private val OPTION = Regex(";([^=;:]+)=((?:\"[^\"]*\"|[^\";:]++){0,20})")

private fun line(text: String) = LINE.matchEntire(text)?.destructured?.let { (name, options, value) ->
    Line(name.uppercase(), OPTION.findAll(options).associate { it.groupValues[1].uppercase() to it.groupValues[2].trim('"') }, value.trim())
}

/**
 * The first event in an .ics file, or null if there is none that makes sense. [here] is for times without a zone.
 * [windows] translates the zone names of Outlook.
 */
internal fun event(ics: String, here: ZoneId = ZoneId.systemDefault(), windows: (String) -> String? = { null }): Event? {
    // Long lines continue after a space.
    val lines = ics.replace(Regex("\\r?\\n[ \\t]"), "").lines().mapNotNull(::line)
    val from = lines.indexOfFirst { it.name == "BEGIN" && it.value.equals("VEVENT", ignoreCase = true) }
    if (from < 0) return null
    // Reminders inside the event have texts and times of their own.
    var depth = 0
    val own = mutableMapOf<String, Line>()
    for (line in lines.drop(from + 1)) when {
        line.name == "BEGIN" -> depth++
        line.name == "END" -> if (depth-- == 0) break
        depth == 0 -> own.putIfAbsent(line.name, line)
    }
    fun text(name: String) = own[name]?.value.orEmpty().replace(Regex("\\\\(.)")) { if (it.groupValues[1].lowercase() == "n") "\n" else it.groupValues[1] }.trim()

    val first = own["DTSTART"] ?: return null
    val allDay = 'T' !in first.value
    var strange: String? = null
    fun time(line: Line): Long? = runCatching {
        if (allDay) return@runCatching LocalDate.parse(line.value.take(8), DateTimeFormatter.BASIC_ISO_DATE).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val name = line.options["TZID"]
        val zone = when {
            line.value.endsWith("Z") -> ZoneOffset.UTC
            name == null -> here
            else -> zone(name) ?: windows(name)?.let(::zone) ?: ZoneOffset.UTC.also { strange = name }
        }
        LocalDateTime.parse(line.value.removeSuffix("Z"), DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")).atZone(zone).toInstant().toEpochMilli()
    }.getOrNull()

    val start = time(first) ?: return null
    val length = if (allDay) Duration.ofDays(1).toMillis() else 0
    val end = own["DTEND"]?.let(::time) ?: own["DURATION"]?.let { duration(it.value) }?.let { start + it } ?: (start + length)
    return Event(
        text("SUMMARY"), start, maxOf(end, start + length), allDay, text("LOCATION"), text("DESCRIPTION"), own["RRULE"]?.value.orEmpty(),
        cancelled = lines.any { it.name == "METHOD" && it.value.equals("CANCEL", ignoreCase = true) } || own["STATUS"]?.value.equals("CANCELLED", ignoreCase = true),
        strangeZone = strange,
    )
}

private fun zone(name: String) = runCatching { ZoneId.of(name) }.getOrNull()

/** Java only lacks the weeks. */
private fun duration(text: String): Long? = runCatching {
    Regex("P(\\d+)W").matchEntire(text)?.let { Duration.ofDays(it.groupValues[1].toLong() * 7) } ?: Duration.parse(text)
}.getOrNull()?.toMillis()
