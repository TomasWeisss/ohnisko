package tomasweiss.ohnisko

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONObject

class FilesTest {
    private fun file(id: String, name: String, size: Long = 1000) = Attachment(id, name, size)
    private fun bytes(text: String) = text.toByteArray(Charsets.ISO_8859_1)

    @Test fun onlyHarmlessFilesOpenRightAway() {
        for (name in listOf("a.JPG", "a.pdf", "a.html.pdf")) assertEquals(Opening.HERE, opening(name))
        for (name in listOf("a.docx", "a.txt", "invite.ics")) assertEquals(Opening.APP, opening(name))
        for (name in listOf("invoice.pdf.html", "a.svg", "a.zip", "a.docm", "a.exe", "a", "pdf", "a.")) assertEquals(Opening.ASK, opening(name))
        assertEquals(Opening.SAVE, opening("photo.jpg.apk"))
    }

    @Test fun noticesFilesThatAreSomethingElse() {
        assertTrue(fits("a.pdf", bytes("\n%PDF-1.7")))
        assertFalse(fits("a.pdf", bytes("<html>")))
        assertFalse(fits("a.pdf", bytes("")))
        assertTrue(fits("a.png", bytes("\u00ff\u00d8\u00ff\u00e0")))
        assertTrue(fits("a.webp", bytes("RIFF1234WEBPVP8 ")))
        assertFalse(fits("a.jpg", bytes("PK\u0003\u0004")))
        assertFalse(fits("a.docx", bytes("<html>")))
        assertTrue(fits("a.txt", bytes("anything")))
    }

    @Test fun previewsStayWithinTheLimits() {
        val files = listOf(file("1", "a.jpg", 5), file("2", "b.zip", 1), file("3", "c.pdf", 11), file("4", "d.png", 0), file("5", "e.png", 6), file("6", "f.png", 1))
        assertEquals(setOf("1", "5", "6"), previewed(files, 10, 100))
        assertEquals(setOf("1"), previewed(files, 10, 10))
    }

    @Test fun picturesInTheTextComeApart() {
        val url = "https://mailapi.centrum.cz/download/0a/1.2"
        val body = MailBody(true, "<img src=\"$url\"><a href=\"https://mailapi.centrum.cz/download/0a/1.3\">", emptyList(), listOf(file("1.2", "logo.png"), file("1.3", "virus.pdf"), file("1.4", "photo.jpg")))
        val (files, inline) = body.split()
        assertEquals(listOf("1.3", "1.4"), files.map { it.id })
        assertEquals(listOf("1.2"), inline.map { it.id })
    }

    @Test fun namesCannotHideTheirEnding() {
        val body = mailBody(JSONObject().put("body", "").put("att", org.json.JSONArray().put(JSONObject().put("id", "1").put("filename", "invoice\u202Efdp.html"))))
        assertEquals("invoice_fdp.html", body.attachments.single().name)
    }

    @Test fun nothingOfSpamIsTouched() {
        val mail = Mail("1", Person("", "a@example.com"), emptyList(), "Hi", "", 0, seen = true, answered = false, attachments = true)
        val state = MailState(signedIn = true, email = "me@centrum.cz", verdicts = mapOf("1" to false))
        assertTrue(state.showsPreviews(mail))
        assertFalse(state.copy(verdicts = mapOf("1" to true)).showsPreviews(mail))
        assertFalse(state.copy(verdicts = emptyMap()).showsPreviews(mail))
    }

    @Test fun pagesFitTheirMemory() {
        assertEquals(1000 to 1414, fit(500, 707, 1000, 12_000_000, grow = true))
        assertEquals(50 to 20, fit(50, 20, 1000, 12_000_000, grow = false))
        for ((w, h) in listOf(1 to 100_000, 100_000 to 1, 30_000 to 30_000, 3 to 7)) {
            val (a, b) = fit(w, h, 1000, 1_000_000, grow = true)
            assertTrue("$w x $h: $a x $b", a in 1..1000 && b >= 1 && a.toLong() * b <= 1_000_000)
        }
    }
}
