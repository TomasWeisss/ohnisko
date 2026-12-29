package tomasweiss.ohnisko

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class EventTest {
    private val prague = ZoneId.of("Europe/Prague")

    private fun read(vararg lines: String, method: String = "REQUEST") = event(
        (listOf("BEGIN:VCALENDAR", "METHOD:$method", "BEGIN:VTIMEZONE", "TZID:X", "BEGIN:STANDARD", "DTSTART:16010101T030000", "END:STANDARD", "END:VTIMEZONE", "BEGIN:VEVENT") +
            lines + listOf("END:VEVENT", "END:VCALENDAR")).joinToString("\r\n"),
        prague,
    ) { if (it == "Central Europe Standard Time") "Europe/Budapest" else null }

    private fun millis(time: String) = Instant.parse(time).toEpochMilli()

    @Test fun readsAnInvitation() {
        val event = read(
            "BEGIN:VALARM", "DESCRIPTION:Reminder", "END:VALARM",
            "ORGANIZER;CN=\"Nová; Jana: x\":mailto:jana@example.com", "SUMMARY;LANGUAGE=cs:Oběd\\, pak", "  káva", "LOCATION:Praha\\; Karlín", "DESCRIPTION:a\\nb\\\\n",
            "DTSTART;TZID=Europe/Prague:20260701T120000", "DTEND;TZID=Europe/Prague:20260701T133000", "RRULE:FREQ=WEEKLY",
        )!!
        assertEquals(Event("Oběd, pak káva", millis("2026-07-01T10:00:00Z"), millis("2026-07-01T11:30:00Z"), false, "Praha; Karlín", "a\nb\\n", "FREQ=WEEKLY", false, null), event)
    }

    @Test fun readsTimes() {
        fun start(line: String) = read(line)!!.start
        assertEquals(millis("2026-01-05T09:00:00Z"), start("DTSTART:20260105T090000Z"))
        assertEquals(millis("2026-01-05T08:00:00Z"), start("DTSTART:20260105T090000"))
        assertEquals(millis("2026-01-05T08:00:00Z"), start("DTSTART;TZID=\"Central Europe Standard Time\":20260105T090000"))
        assertEquals("Moon", read("DTSTART;TZID=Moon:20260105T090000")!!.strangeZone)
        assertEquals(millis("2026-01-05T10:30:00Z"), read("DTSTART:20260105T090000Z", "DURATION:PT1H30M")!!.end)
        assertEquals(millis("2026-01-05T09:00:00Z"), read("DTSTART:20260105T090000Z")!!.end)
    }

    @Test fun readsWholeDays() {
        val event = read("DTSTART;VALUE=DATE:20260105")!!
        assertTrue(event.allDay)
        assertEquals(millis("2026-01-05T00:00:00Z") to millis("2026-01-06T00:00:00Z"), event.start to event.end)
    }

    @Test fun knowsCancelled() {
        assertTrue(read("DTSTART:20260105T090000Z", method = "CANCEL")!!.cancelled)
        assertTrue(read("DTSTART:20260105T090000Z", "STATUS:CANCELLED")!!.cancelled)
    }

    @Test fun ignoresNonsense() {
        for (text in listOf("", "Hello", "BEGIN:VEVENT", "BEGIN:VEVENT\nDTSTART:soon\nEND:VEVENT")) assertEquals(null, event(text))
        val hostile = listOf("X;A=" + "a".repeat(500_000), "X;A=" + "\"\"".repeat(200_000) + ":1", "X" + ";A=b".repeat(200_000) + ":1")
        assertEquals("Fine", read(*hostile.toTypedArray(), "SUMMARY:Fine", "DTSTART:20260105T090000Z")!!.title)
    }

    @Test fun findsInvitationsWithoutAName() {
        val body = mailBody(JSONObject("""{"body":"","att":[{"id":"1.2","type":"text/calendar; method=REQUEST"},{"id":"1.3","filename":"a.ICS"},{"id":"1.4","filename":"a.pdf"},{"id":"1.5"}]}"""))
        assertEquals(listOf("invite.ics" to true, "a.ICS" to true, "a.pdf" to false), body.attachments.map { it.name to it.calendar })
    }
}
