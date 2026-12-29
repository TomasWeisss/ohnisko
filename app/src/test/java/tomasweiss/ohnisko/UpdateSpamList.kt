package tomasweiss.ohnisko

import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Not a test: tools/update-spam-list.sh runs it. It's here to use the filter's own code. */
class UpdateSpamList {
    @Test fun update() {
        val folder = System.getenv("SPAM_DATA")
        assumeTrue(folder != null)
        fun mails(file: String, key: String) = JSONObject(File(folder, file).readText()).getJSONArray(key).objects().map(::mail)
        val email = Regex("name=\"email\">([^<]+)<").find(File(folder, "settings.xml").readText())!!.groupValues[1]
        val old = KnownSpam.shipped
        val new = KnownSpam.learned(mails("marked.json", "marked"), mails("lessons.json", "inbox"), email)
        File("src/main/resources/spam.txt").writeText(KnownSpam(old.domains + new.domains, old.subjects + new.subjects).toString())
    }
}
