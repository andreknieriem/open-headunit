package com.andrerinas.openheadunit.utils

/**
 * Chooses the links "Check for updates" offers. Some head unit browsers cannot run the script that
 * lists a release page's assets, so the APK link itself is the first choice on every version.
 */
object UpdateLinkPolicy {

    enum class Choice { APK, RELEASE_PAGE }

    /** The release APK's download URL from (name, url) asset pairs, skipping the debug build. */
    fun pickApk(assets: List<Pair<String, String>>): String? = apkAsset(assets)?.second

    private fun apkAsset(assets: List<Pair<String, String>>): Pair<String, String>? =
        assets.firstOrNull { (name, url) -> name.endsWith(".apk") && !name.endsWith("_debug.apk") && url.isNotEmpty() }

    /** The version after the last "_" in the APK name, which the build writes from versionName. */
    private fun apkVersionName(rel: Release): String? =
        apkAsset(rel.assets)?.first?.removeSuffix(".apk")?.substringAfterLast('_')?.takeIf { AppVersion.parse(it) != null }

    /** A release's (version, name): from its APK name, since a tag is typed by hand; else from its tag. */
    fun versionOf(rel: Release): Pair<AppVersion, String>? {
        val name = apkVersionName(rel) ?: rel.tag.removePrefix("v.").removePrefix("v")
        return AppVersion.parse(name)?.let { it to name }
    }

    /** True when the tag and the APK name both carry a version and they differ: the tag holds a typo. */
    fun tagDisagrees(rel: Release): Boolean {
        val fromApk = apkVersionName(rel)?.let { AppVersion.parse(it) } ?: return false
        val fromTag = AppVersion.parse(rel.tag) ?: return false
        return fromApk != fromTag
    }

    /** The dialog's (positive, neutral) buttons; with no release APK the page is the only one. */
    fun choices(apkUrl: String?): Pair<Choice, Choice?> =
        if (apkUrl != null) Choice.APK to Choice.RELEASE_PAGE else Choice.RELEASE_PAGE to null

    /**
     * Whether [url] is a GitHub/Play host an update link may be opened on. The URLs arrive over
     * TLS from the GitHub API, but the browser is handed whatever the JSON named; an allowlist
     * keeps a compromised or spoofed response from steering the user to a lookalike download.
     */
    fun isAllowedExternalUrl(url: String): Boolean {
        val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return false
        val host = uri.host?.lowercase() ?: return false
        return uri.scheme == "https" && host in ALLOWED_EXTERNAL_HOSTS
    }

    private val ALLOWED_EXTERNAL_HOSTS = setOf(
        "github.com",
        "objects.githubusercontent.com",
        "api.github.com",
        "play.google.com",
    )

    /** A published release as the API lists it, with (name, url) pairs for its uploaded assets. */
    data class Release(val tag: String, val pageUrl: String, val assets: List<Pair<String, String>>)

    data class Installable(val version: AppVersion, val versionName: String, val pageUrl: String, val apkUrl: String)

    /** The newest release with its APK uploaded; one still uploading is not offered until it is done. */
    fun newestInstallable(releases: List<Release>): Installable? {
        var best: Installable? = null
        for (rel in releases) {
            val apk = pickApk(rel.assets) ?: continue
            val (version, name) = versionOf(rel) ?: continue
            if (best == null || version > best.version) {
                best = Installable(version, name, rel.pageUrl, apk)
            }
        }
        return best
    }
}
