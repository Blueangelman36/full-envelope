package jetsim.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckTest {
    private fun release(tag: String, vararg apks: String, draft: Boolean = false, prerelease: Boolean = false) =
        """{"tag_name":"$tag","name":"Full Envelope 0.1.${tag.removePrefix("build-")}","draft":$draft,"prerelease":$prerelease,
           "assets":[${apks.joinToString(",") { """{"name":"$it","browser_download_url":"https://example.test/$tag/$it"}""" }}]}"""

    private fun decide(installed: Int, vararg releases: String) =
        UpdateCheck.decide("[${releases.joinToString(",")}]", installed, apkName = "full-envelope.apk")

    @Test
    fun offersTheHighestBuildNotTheFirstListed() {
        val s = decide(3, release("build-4", "full-envelope.apk"), release("build-9", "full-envelope.apk"), release("build-6", "full-envelope.apk"))
        val r = (s as UpdateStatus.Available).release
        assertEquals(9, r.versionCode)
        assertEquals("Full Envelope 0.1.9", r.name)
    }

    @Test
    fun comparesBuildNumbersAsNumbers() {
        // As text, "build-9" sorts after "build-10".
        val s = decide(9, release("build-9", "full-envelope.apk"), release("build-10", "full-envelope.apk"))
        assertEquals(10, (s as UpdateStatus.Available).release.versionCode)
    }

    @Test
    fun prefersTheAppsOwnApk() {
        val s = decide(1, release("build-2", "other.apk", "full-envelope.apk"))
        assertTrue((s as UpdateStatus.Available).release.apkUrl.endsWith("/full-envelope.apk"))
    }

    @Test
    fun theInstalledBuildIsUpToDate() {
        assertEquals(UpdateStatus.UpToDate, decide(9, release("build-9", "full-envelope.apk")))
        assertEquals(UpdateStatus.UpToDate, decide(12, release("build-9", "full-envelope.apk")))
    }

    @Test
    fun passesOverReleasesItCannotInstall() {
        // Still building (no APK yet), a draft, a pre-release, a hand-made tag.
        val s = decide(1, release("build-5"), release("build-6", "full-envelope.apk", draft = true),
            release("build-7", "full-envelope.apk", prerelease = true), release("v2.0", "full-envelope.apk"))
        assertEquals(UpdateStatus.UpToDate, s)
    }

    @Test
    fun anUnreadableAnswerIsNeverUpToDate() {
        for (body in listOf("not json", """{"message":"Not Found"}""", "", "[1,", "[{\"tag_name\": }]")) {
            assertTrue(body, UpdateCheck.decide(body, 1, "full-envelope.apk") is UpdateStatus.Unavailable)
        }
    }

    @Test
    fun noReleasesYetIsUpToDate() {
        assertEquals(UpdateStatus.UpToDate, UpdateCheck.decide("[]", 1, "full-envelope.apk"))
    }

    @Test
    fun readsGitHubsRealAnswerShape() {
        // Trimmed from a real /releases answer for this repository (build-11).
        val body = """
            [
              {
                "url": "https://api.github.com/repos/Blueangelman36/full-envelope/releases/1",
                "tag_name": "build-11",
                "name": "Full Envelope 0.1.11",
                "draft": false,
                "prerelease": false,
                "author": {"login": "github-actions[bot]", "id": 41898282, "site_admin": false},
                "body": "Open this page on your Android phone and tap the .apk below.\n\n`SHA-256: abc  full-envelope.apk`\r\nUnicode: é \"quoted\"",
                "assets": [
                  {
                    "name": "full-envelope.apk",
                    "size": 96498,
                    "download_count": 1.5e1,
                    "uploader": null,
                    "browser_download_url": "https://github.com/Blueangelman36/full-envelope/releases/download/build-11/full-envelope.apk"
                  }
                ]
              }
            ]
        """.trimIndent()
        val s = UpdateCheck.decide(body, 10, "full-envelope.apk") as UpdateStatus.Available
        assertEquals(11, s.release.versionCode)
        assertEquals("https://github.com/Blueangelman36/full-envelope/releases/download/build-11/full-envelope.apk", s.release.apkUrl)
    }

    @Test
    fun jsonReaderHandlesEscapesAndNesting() {
        val v = MiniJson.parse("""{"a":[1,-2.5e2,true,false,null],"b":"x\"y\\zA\n","c":{}}""") as Map<*, *>
        assertEquals(listOf(1.0, -250.0, true, false, null), v["a"])
        assertEquals("x\"y\\zA\n", v["b"])
        assertEquals(emptyMap<String, Any>(), v["c"])
    }
}
