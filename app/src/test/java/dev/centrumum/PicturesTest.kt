package dev.centrumum

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PicturesTest {
    private fun mail(email: String) = Mail("1", Person("", email), emptyList(), "Hi", "", 0, seen = true, answered = false, attachments = false)
    private val friend = mail("friend@example.com")
    private val state = MailState(signedIn = true, email = "me@centrum.cz")

    @Test fun offUntilAsked() {
        assertFalse(state.showsPictures(friend))
        assertTrue(state.copy(pictureSenders = setOf("friend@example.com")).showsPictures(friend))
        assertFalse(state.copy(pictureSenders = setOf("other@example.com")).showsPictures(friend))
        assertTrue(state.copy(allPictures = true).showsPictures(friend))
    }

    @Test fun neverForSpam() {
        val on = state.copy(allPictures = true, pictureSenders = setOf("friend@example.com"))
        assertFalse(on.copy(folder = Folder("9", "Spam", 0, 0, SPAM, 0), mails = listOf(friend)).showsPictures(friend))
        assertFalse(on.copy(caught = listOf(Caught(friend, "test"))).showsPictures(friend))
    }

    @Test fun logosOnlyWhenOnAndNeverForSpam() {
        assertFalse(state.showsLogo(friend))
        val on = state.copy(logos = true)
        assertTrue(on.showsLogo(friend))
        assertFalse(on.copy(caught = listOf(Caught(friend, "test"))).showsLogo(friend))
    }

    @Test fun cropsOnlyLogosThatStayWhole() {
        fun fills(visible: (Int, Int) -> Boolean) = fillsCircle(IntArray(32 * 32) { if (visible(it % 32, it / 32)) 0xFF shl 24 else 0 }, 32)
        assertTrue(fills { _, _ -> true })
        // A square with cut corners.
        assertTrue(fills { x, y -> minOf(x, 31 - x) + minOf(y, 31 - y) > 5 })
        assertTrue(fills { x, y -> (x - 15.5) * (x - 15.5) + (y - 15.5) * (y - 15.5) <= 256 })
        assertFalse(fills { x, y -> kotlin.math.abs(x - y) < 5 || kotlin.math.abs(x + y - 31) < 5 })
    }

    @Test fun logoDomainsAreSafe() {
        assertEquals("example.com", logoDomain("news@mail.example.com"))
        for (email in listOf("", "friend@gmail.com", "nobody", "a@../../x", "a@b.example/x?y", "a@..")) assertEquals(null, logoDomain(email))
    }

    @Test fun ownAndUnknownAddressesAreNotRemembered() {
        assertTrue(state.canRemember(friend))
        assertFalse(state.canRemember(mail("me@centrum.cz")))
        assertFalse(state.canRemember(mail("")))
    }
}
