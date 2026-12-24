package dev.centrumum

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

    @Test fun ownAndUnknownAddressesAreNotRemembered() {
        assertTrue(state.canRemember(friend))
        assertFalse(state.canRemember(mail("me@centrum.cz")))
        assertFalse(state.canRemember(mail("")))
    }
}
