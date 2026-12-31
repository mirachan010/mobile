package dev.mycroblog.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class MiraUpdaterTest {
    private val digest = "ab".repeat(32)
    private val url = "https://github.com/mirachan010/mobile/releases/download/mira-1001/Mira-Timeline.apk"
    private fun release(download: String = url, hash: String = "sha256:$digest") = """
        {"tag_name":"mira-1001","draft":false,"prerelease":false,
        "assets":[{"name":"Mira-Timeline.apk","browser_download_url":"$download","size":76543210,"digest":"$hash"}]}
    """.trimIndent()

    @Test fun acceptsOnlyANewerMiraRelease() {
        assertEquals(MiraRelease(1001, url, 76543210, digest), parseMiraRelease(release(), 3))
        assertNull(parseMiraRelease(release(), 1001))
        assertNull(parseMiraRelease(release(), 2000))
    }

    @Test fun readsBoundedReleaseNotesForTheUpdateDialog() {
        val body = release().replace("\"assets\":", "\"name\":\"Mira Timeline 1.2.4\",\"body\":\"${"a".repeat(4100)}\",\"assets\":")
        val parsed = requireNotNull(parseMiraRelease(body, 3))
        assertEquals("Mira Timeline 1.2.4", parsed.versionLabel)
        assertEquals(4000, parsed.notes.length)
    }

    @Test fun acceptsRebrandedReleaseWithoutChangingTheUpdateProtocol() {
        val body = release().replace("\"assets\":", "\"name\":\"mycroblog Append for Mira 1.2.25\",\"assets\":")
        val parsed = requireNotNull(parseMiraRelease(body, 3))
        assertEquals("mycroblog Append for Mira 1.2.25", parsed.versionLabel)
        assertEquals(url, parsed.url)
    }

    @Test fun acceptsParentPlusAppendVersionWithUnchangedUpdateCode() {
        val nextUrl = url.replace("mira-1001", "mira-1026")
        val body = release(nextUrl).replace("mira-1001", "mira-1026")
            .replace("\"assets\":", "\"name\":\"mycroblog Append for Mira 1.0.0+2.26\",\"assets\":")
        val parsed = requireNotNull(parseMiraRelease(body, 1025))
        assertEquals("mycroblog Append for Mira 1.0.0+2.26", parsed.versionLabel)
        assertEquals(1026L, parsed.code)
        assertEquals(nextUrl, parsed.url)
        assertNull(parseMiraRelease(body, 1026))
    }

    @Test fun rejectsUnverifiedUrlsAndMissingDigest() {
        assertThrows(java.io.IOException::class.java) {
            parseMiraRelease(release("https://github.com.example/Mira-Timeline.apk"), 3)
        }
        assertThrows(java.io.IOException::class.java) {
            parseMiraRelease(release(hash = ""), 3)
        }
    }

    @Test fun ignoresPrereleaseOrOtherTags() {
        assertNull(parseMiraRelease(release().replace("\"prerelease\":false", "\"prerelease\":true"), 3))
        assertNull(parseMiraRelease(release().replace("mira-1001", "v1001"), 3))
    }
}
