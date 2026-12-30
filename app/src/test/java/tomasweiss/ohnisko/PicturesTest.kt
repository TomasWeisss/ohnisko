package tomasweiss.ohnisko

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PicturesTest {
    private fun mail(email: String) = Mail("1", Person("", email), emptyList(), "Hi", "", 0, seen = true, answered = false, attachments = false)
    private val friend = mail("friend@example.com")
    private val state = MailState(signedIn = true, email = "me@centrum.cz", verdicts = mapOf("1" to false))

    @Test fun offUntilAsked() {
        assertFalse(state.showsPictures(friend))
        assertTrue(state.copy(pictureSenders = setOf("friend@example.com")).showsPictures(friend))
        assertFalse(state.copy(pictureSenders = setOf("other@example.com")).showsPictures(friend))
        assertTrue(state.copy(allPictures = true).showsPictures(friend))
    }

    @Test fun neverForSpam() {
        val on = state.copy(allPictures = true, pictureSenders = setOf("friend@example.com"))
        assertFalse(on.copy(folder = Folder("9", "Spam", 0, SPAM, 0), mails = listOf(friend)).showsPictures(friend))
        assertFalse(on.copy(caught = listOf(Caught(friend, Reason(Why.SENDER)))).showsPictures(friend))
        assertFalse(on.copy(verdicts = mapOf("1" to true)).showsPictures(friend))
    }

    @Test fun nothingFromTheInternetBeforeTheFilterJudged() {
        val on = state.copy(allPictures = true, logos = true, pictureSenders = setOf("friend@example.com"))
        assertTrue(on.showsPictures(friend) && on.showsLogo(friend))
        val early = on.copy(verdicts = emptyMap())
        assertFalse(early.showsPictures(friend) || early.showsLogo(friend))
    }

    @Test fun waitForTheCheckOfTheSender() {
        val on = state.copy(allPictures = true, pictureSenders = setOf("friend@example.com"))
        assertFalse(on.copy(checking = setOf("1")).showsPictures(friend))
        assertTrue(on.copy(checking = setOf("2")).showsPictures(friend))
    }

    @Test fun knowsPicturesThatCameWithTheMail() {
        val url = "https://mailapi.centrum.cz/download/0000ab12/1.1.2"
        assertEquals("0000ab12" to "1.1.2", enclosedPicture(url))
        for (other in listOf("$url?x", "https://mailapi.centrum.cz/download/../emails", "https://x.example/download/12/1")) assertEquals(null, enclosedPicture(other))
        assertFalse(hasWebPictures("<img alt=a src=\"$url\"><img src='data:image/png;base64,x'>"))
        assertTrue(hasWebPictures("<img src=\"$url\"><img src=\"https://x.example/t.gif\">"))
    }

    @Test fun logosOnlyWhenOnAndNeverForSpam() {
        assertFalse(state.showsLogo(friend))
        val on = state.copy(logos = true)
        assertTrue(on.showsLogo(friend))
        assertFalse(on.copy(caught = listOf(Caught(friend, Reason(Why.SENDER)))).showsLogo(friend))
    }

    @Test fun fitsLogosWhole() {
        val (clear, black, red, white) = listOf(0, 0xFF000000.toInt(), 0xFFFF0000.toInt(), -1)
        fun fit(color: (Int, Int) -> Int) = fit(IntArray(32 * 32) { color(it % 32, it / 32) }, 32)
        fun cross(x: Int, y: Int) = kotlin.math.abs(x - y) < 3 || kotlin.math.abs(x + y - 31) < 3
        // A circle fills, and so does a small logo on its own background.
        assertEquals(Fit(1f, white), fit { x, y -> if ((x - 15.5) * (x - 15.5) + (y - 15.5) * (y - 15.5) <= 256) red else clear })
        assertEquals(Fit(1f, black), fit { x, y -> if (x in 12..19 && y in 12..19) red else black })
        // One that reaches the corners shrinks, on its own background or on white.
        val onBlack = fit { x, y -> if (cross(x, y)) red else black }
        assertEquals(black, onBlack.background)
        assertTrue(onBlack.scale in 0.5f..0.7f)
        val loose = fit { x, y -> if (cross(x, y)) red else clear }
        assertEquals(white, loose.background)
        assertTrue(loose.scale in 0.5f..0.7f)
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
