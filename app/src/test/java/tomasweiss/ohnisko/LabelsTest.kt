package tomasweiss.ohnisko

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LabelsTest {
    private val work = Label("1", "Work", 0)
    private val long = Label("2", "Made on the website", 1)
    private val labels = listOf(work, long)

    @Test fun checksNames() {
        assertNull(nameProblem("Family", null, labels))
        assertNull(nameProblem("123456789012", null, labels))
        assertEquals(R.string.label_too_long, nameProblem("1234567890123", null, labels))
        assertEquals(R.string.label_exists, nameProblem("work", null, labels))
        assertEquals(R.string.label_exists, nameProblem("work", long, labels))
        // Its own name in other letters, and a long one that only gets another colour.
        assertNull(nameProblem("WORK", work, labels))
        assertNull(nameProblem(long.name, long, labels))
    }

    @Test fun movesBothWays() {
        assertEquals(listOf(2, 3, 1, 4), listOf(1, 2, 3, 4).moved(0, 2))
        assertEquals(listOf(4, 1, 2, 3), listOf(1, 2, 3, 4).moved(3, 0))
    }

    @Test fun deletingLeavesNothingBehind() {
        val mail = Mail("7", Person("", "a@b.example"), emptyList(), "", "", 0, seen = true, answered = false, attachments = false, labels = setOf("1", "2"))
        val inbox = View("5", null, "")
        val state = MailState(true, "me@b.example", labels = labels, mails = listOf(mail), kept = mapOf(View(null, "1", "") to Listed(listOf(mail), false), inbox to Listed(listOf(mail), false)), open = mail, thread = listOf(mail)).without(work)
        assertEquals(listOf(long), state.labels)
        assertEquals(setOf(inbox), state.kept.keys)
        for (left in state.mails + state.thread + state.open!! + state.kept.values.flatMap { it.mails }) assertEquals(setOf("2"), left.labels)
    }
}
