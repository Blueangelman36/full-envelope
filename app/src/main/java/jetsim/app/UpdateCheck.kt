package jetsim.app

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** A published build a phone can actually install. */
data class Release(
    /** The number from the release tag ("build-12" is 12), which is also its versionCode. */
    val versionCode: Int,
    /** The release's title, such as "Full Envelope 0.1.12". */
    val name: String,
    /** Direct link to the APK. A release without one is never offered. */
    val apkUrl: String,
)

sealed interface UpdateStatus {
    data object Checking : UpdateStatus
    data object Off : UpdateStatus
    data object UpToDate : UpdateStatus
    data class Available(val release: Release) : UpdateStatus
    data class Unavailable(val reason: String) : UpdateStatus
}

/**
 * A sideloaded app has no update channel: Android never checks anywhere, so without this
 * nothing would ever say a new version exists. Ported from android-release-kit, without
 * its libraries.
 *
 * It reads GitHub's public releases API, which needs no login, so there is no token inside
 * the APK (anyone could pull one back out). The catch: it only works while the repository
 * is public. A private repository answers 404, and the check says so rather than claiming
 * "up to date".
 */
object UpdateCheck {

    /** Blocks on the network: call it off the UI thread. */
    fun check(api: String, installed: Int, apkName: String): UpdateStatus {
        if (api.isEmpty()) return UpdateStatus.Unavailable("Built on a computer, not by GitHub, so there is nowhere to check.")
        return try {
            val connection = (URL(api).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("Accept", "application/vnd.github+json")
            }
            try {
                when (val code = connection.responseCode) {
                    404 -> UpdateStatus.Unavailable("GitHub didn't show the releases. Update checks work only while the repository is public.")
                    in 200..299 -> decide(connection.inputStream.bufferedReader().use { it.readText() }, installed, apkName)
                    else -> UpdateStatus.Unavailable("GitHub answered HTTP $code. Try again later.")
                }
            } finally {
                connection.disconnect()
            }
        } catch (e: IOException) {
            UpdateStatus.Unavailable("Couldn't reach GitHub (${e.javaClass.simpleName}). No connection?")
        }
    }

    /** What to tell the user, given GitHub's answer and the installed versionCode. */
    fun decide(body: String, installed: Int, apkName: String): UpdateStatus {
        // An answer that can't be read says nothing about whether there is an update.
        val releases = installableReleases(body, apkName)
            ?: return UpdateStatus.Unavailable("GitHub's answer couldn't be read. Try again later.")
        val newest = releases.maxByOrNull { it.versionCode }
        return if (newest != null && newest.versionCode > installed) UpdateStatus.Available(newest) else UpdateStatus.UpToDate
    }

    /**
     * Every release with an APK attached, passing over drafts, pre-releases and tags that
     * aren't `build-<number>`; null when the answer isn't a list of releases.
     *
     * The whole list, not /releases/latest: a release has no APK while its build is still
     * running, and offering it then would open a page with nothing to install. Tags are
     * compared as numbers, never as text ("build-10" is newer than "build-9").
     */
    fun installableReleases(body: String, apkName: String): List<Release>? {
        val parsed = try {
            MiniJson.parse(body)
        } catch (e: IllegalArgumentException) {
            null
        }
        val list = parsed as? List<*> ?: return null
        return list.mapNotNull { it as? Map<*, *> }
            .filterNot { it["draft"] == true || it["prerelease"] == true }
            .mapNotNull { installable(it, apkName) }
    }

    private fun installable(o: Map<*, *>, apkName: String): Release? {
        val code = (o["tag_name"] as? String)?.removePrefix("build-")?.toIntOrNull() ?: return null
        val apks = (o["assets"] as? List<*>).orEmpty()
            .mapNotNull { it as? Map<*, *> }
            .filter { (it["name"] as? String)?.endsWith(".apk", ignoreCase = true) == true }
        val apk = (apks.firstOrNull { it["name"] == apkName } ?: apks.firstOrNull())
            ?.get("browser_download_url") as? String
            ?: return null
        val name = (o["name"] as? String)?.takeIf { it.isNotBlank() } ?: "build $code"
        return Release(code, name, apk)
    }
}
