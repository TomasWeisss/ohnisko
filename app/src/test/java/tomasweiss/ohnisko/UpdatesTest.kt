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

    @Test fun onlyNewerVersionsAreUpdates() {
        for (newer in listOf("2026.53.2", "2027.1.1", "2026.53.10")) assertTrue(newer, isNewer(newer, 202653001))
        for (other in listOf("2026.53.1", "2026.52.9", "2025.53.9", "", "x")) assertFalse(other, isNewer(other, 202653001))
        assertFalse("without a version of its own", isNewer("2027.1.1", 1))
    }
}
