package io.nekohasekai.sfa.vendor

import android.os.Build
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.sfa.BuildConfig
import io.nekohasekai.sfa.ktx.unwrap
import io.nekohasekai.sfa.update.UpdateInfo
import io.nekohasekai.sfa.update.UpdateTrack
import io.nekohasekai.sfa.utils.HTTPClient
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.Closeable

class GitHubUpdateChecker : Closeable {
    companion object {
        private const val RELEASES_URL = "https://api.github.com/repos/YJ-Lazy/YJ-Network/releases"
        private const val WEB_REPO = "https://github.com/YJ-Lazy/YJ-Network"
        private const val LEGACY_WEB_REPO = "https://github.com/YJ-Lazy/SingBox_YJ"
        private const val METADATA_FILENAME = "YJ-Network-version-metadata.json"
        private const val LEGACY_METADATA_FILENAME = "SingBox_YJ-version-metadata.json"
        private val APP_RELEASE_TAG = Regex("""v\d+\.\d+\.\d+(?:\.\d+)?""")
    }

    private val client = Libbox.newHTTPClient().apply {
        modernTLS()
        keepAlive()
    }

    private val json = Json { ignoreUnknownKeys = true }

    fun checkUpdate(track: UpdateTrack, githubToken: String): UpdateInfo? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return null

        val request = client.newRequest()
        request.setURL("$RELEASES_URL?per_page=100")
        request.setHeader("Accept", "application/vnd.github+json")
        val token = githubToken.trim()
        if (token.isNotEmpty()) {
            request.setHeader("Authorization", "Bearer $token")
        }
        request.setUserAgent(HTTPClient.userAgent)
        val installed = parseVersion(BuildConfig.VERSION_NAME) ?: return null
        val releases = json.decodeFromString<List<GitHubRelease>>(request.execute().content.unwrap)
        val release = releases.filter {
            if (it.draft || !APP_RELEASE_TAG.matches(it.tagName)) return@filter false
            val candidate = parseVersion(it.version) ?: return@filter false
            val isBeta = candidate[3] > 0
            it.prerelease == isBeta && (track == UpdateTrack.BETA || !isBeta) &&
                compareVersion(candidate, installed) > 0 &&
                (it.asset(METADATA_FILENAME) != null || it.asset(LEGACY_METADATA_FILENAME) != null) && it.apkAsset() != null
        }.reduceOrNull { best, candidate ->
            if (compareVersion(requireNotNull(parseVersion(candidate.version)), requireNotNull(parseVersion(best.version))) > 0) {
                candidate
            } else {
                best
            }
        } ?: return null
        val apk = release.apkAsset() ?: return null
        val metadataAsset = release.asset(METADATA_FILENAME) ?: release.asset(LEGACY_METADATA_FILENAME) ?: return null
        val metadata = downloadMetadata(metadataAsset)
        if (metadata.versionName != release.version || metadata.versionCode <= BuildConfig.VERSION_CODE) {
            return null
        }
        return UpdateInfo(
            versionCode = metadata.versionCode,
            versionName = release.version,
            downloadUrl = apk.browserDownloadUrl,
            releaseUrl = "$WEB_REPO/releases/tag/${release.tagName}",
            releaseNotes = release.body,
            isPrerelease = release.prerelease,
            fileSize = apk.size,
        )
    }

    private fun parseVersion(value: String): List<Int>? {
        val parts = value.split('.')
        if (parts.size !in 3..4) return null
        return (0..3).map { index -> parts.getOrNull(index)?.let { it.toIntOrNull() ?: return null } ?: 0 }
    }

    private fun compareVersion(left: List<Int>, right: List<Int>): Int {
        for (index in 0..3) {
            val cmp = left[index].compareTo(right[index])
            if (cmp != 0) return cmp
        }
        return 0
    }

    private fun GitHubRelease.asset(filename: String): GitHubAsset? = assets.firstOrNull {
        it.name == filename && it.size > 0 &&
            (it.browserDownloadUrl == "$WEB_REPO/releases/download/$tagName/$filename" ||
            it.browserDownloadUrl == "$LEGACY_WEB_REPO/releases/download/$tagName/$filename")
    }

    private fun GitHubRelease.apkAsset(): GitHubAsset? {
        val suffixes = if (Build.SUPPORTED_ABIS.firstOrNull() == "arm64-v8a") {
            listOf("arm64-v8a", "universal")
        } else {
            listOf("universal")
        }
        for (prefix in listOf("YJ-Network-$tagName", "SingBox_YJ-$tagName")) {
            for (suffix in suffixes) {
                asset("$prefix-$suffix.apk")?.let { return it }
            }
        }
        return null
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
