package io.nekohasekai.sfa.vendor

import android.os.Build
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.sfa.BuildConfig
import io.nekohasekai.sfa.ktx.unwrap
import io.nekohasekai.sfa.update.UpdateInfo
import io.nekohasekai.sfa.utils.HTTPClient
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.Closeable

class GitHubUpdateChecker : Closeable {
    companion object {
        private const val RELEASES_URL = "https://api.github.com/repos/YJ-Lazy/SingBox_YJ/releases"
        private const val WEB_REPO = "https://github.com/YJ-Lazy/SingBox_YJ"
        private const val METADATA_FILENAME = "SingBox_YJ-version-metadata.json"
        private val APP_RELEASE_TAG = Regex("""v\d+\.\d+\.\d+""")
    }

    private val client = Libbox.newHTTPClient().apply {
        modernTLS()
        keepAlive()
    }

    private val json = Json { ignoreUnknownKeys = true }

    fun checkUpdate(githubToken: String): UpdateInfo? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return null

        val request = client.newRequest()
        request.setURL("$RELEASES_URL?per_page=100")
        request.setHeader("Accept", "application/vnd.github+json")
        val token = githubToken.trim()
        if (token.isNotEmpty()) {
            request.setHeader("Authorization", "Bearer $token")
        }
        request.setUserAgent(HTTPClient.userAgent)
        val releases = json.decodeFromString<List<GitHubRelease>>(request.execute().content.unwrap)
        val release = releases.filter {
            !it.draft && !it.prerelease && APP_RELEASE_TAG.matches(it.tagName) &&
                Libbox.compareSemver(it.version, BuildConfig.VERSION_NAME) &&
                it.asset(METADATA_FILENAME) != null && it.apkAsset() != null
        }.reduceOrNull { best, candidate ->
            if (Libbox.compareSemver(candidate.version, best.version)) candidate else best
        } ?: return null
        val apk = release.apkAsset() ?: return null
        val metadata = downloadMetadata(release.asset(METADATA_FILENAME) ?: return null)
        if (metadata.versionName != release.version || metadata.versionCode <= BuildConfig.VERSION_CODE) {
            return null
        }
        return UpdateInfo(
            versionCode = metadata.versionCode,
            versionName = release.version,
            downloadUrl = apk.browserDownloadUrl,
            releaseUrl = "$WEB_REPO/releases/tag/${release.tagName}",
            releaseNotes = release.body,
            isPrerelease = false,
            fileSize = apk.size,
        )
    }

    private fun GitHubRelease.asset(filename: String): GitHubAsset? = assets.firstOrNull {
        it.name == filename && it.size > 0 &&
            it.browserDownloadUrl == "$WEB_REPO/releases/download/$tagName/$filename"
    }

    private fun GitHubRelease.apkAsset(): GitHubAsset? {
        val filename = "SingBox_YJ-$tagName"
        val arm64Only = Build.SUPPORTED_ABIS.firstOrNull() == "arm64-v8a"
        return (if (arm64Only) asset("$filename-arm64-v8a.apk") else null) ?: asset("$filename-universal.apk")
    }

    private fun downloadMetadata(asset: GitHubAsset): VersionMetadata {
        val request = client.newRequest()
        request.setURL(asset.browserDownloadUrl)
        request.setUserAgent(HTTPClient.userAgent)
        return json.decodeFromString<VersionMetadata>(request.execute().content.unwrap)
    }

    override fun close() {
        client.close()
    }

    @Serializable
    data class GitHubRelease(
        @SerialName("tag_name") val tagName: String = "",
        val body: String? = null,
        val draft: Boolean = false,
        val prerelease: Boolean = false,
        val assets: List<GitHubAsset> = emptyList(),
    ) {
        val version: String get() = tagName.removePrefix("v")
    }

    @Serializable
    data class GitHubAsset(
        val name: String = "",
        @SerialName("browser_download_url") val browserDownloadUrl: String = "",
        val size: Long = 0,
    )

    @Serializable
    data class VersionMetadata(
        @SerialName("version_code") val versionCode: Int = 0,
        @SerialName("version_name") val versionName: String = "",
    )
}
