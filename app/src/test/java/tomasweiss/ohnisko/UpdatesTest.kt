package tomasweiss.ohnisko

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatesTest {
    @Test fun findsTheReleaseInTheAddress() {
        assertEquals("2026.53.1", releaseOf("https://github.com/TomasWeisss/ohnisko/releases/tag/v2026.53.1"))
        for (other in listOf(null, "", "https://github.com/TomasWeisss/ohnisko/releases", "https://github.com/login", "https://evil.example/releases/tag/v2027.1.1", "https://github.com/TomasWeisss/ohnisko/releases/tag/v1/x"))
            assertEquals(null, releaseOf(other))
    }

    @Test fun knowsTheFileOfARelease() =
        assertEquals("https://github.com/TomasWeisss/ohnisko/releases/download/v2026.53.1/ohnisko-2026.53.1.apk", apkOf("2026.53.1"))

    @Test fun offeredOnlyAboveTheInbox() {
        val state = MailState(signedIn = true, email = "me@centrum.cz", folder = Folder("1", "Inbox", 0, INBOX, 0), update = "2027.1.1")
        assertEquals("2027.1.1", state.offered)
        for (other in listOf(state.copy(updateDeclined = true), state.copy(search = "x"), state.copy(folder = Folder("2", "Spam", 0, SPAM, 0)), state.copy(update = null))) assertEquals(null, other.offered)
    }

    @Test fun onlyNewerVersionsAreUpdates() {
        for (newer in listOf("2026.53.2", "2027.1.1", "2026.53.10")) assertTrue(newer, isNewer(newer, 202653001))
        for (other in listOf("2026.53.1", "2026.52.9", "2025.53.9", "", "x")) assertFalse(other, isNewer(other, 202653001))
        assertFalse("without a version of its own", isNewer("2027.1.1", 1))
    }
}
