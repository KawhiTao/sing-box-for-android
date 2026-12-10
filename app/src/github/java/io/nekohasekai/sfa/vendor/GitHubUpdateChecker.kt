package io.nekohasekai.sfa.vendor

import android.os.Build
import io.nekohasekai.libbox.compareSemver
import io.nekohasekai.libbox.newHTTPClient
import io.nekohasekai.sfa.BuildConfig
import io.nekohasekai.sfa.update.UpdateInfo
import io.nekohasekai.sfa.update.UpdateTrack
import io.nekohasekai.sfa.utils.HTTPClient
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.Closeable

class GitHubUpdateChecker : Closeable {
    companion object {
        // fork: check this fork's releases (UPDATE_REPOSITORY is set in app/build.gradle.kts)
        private const val RELEASES_URL = "https://api.github.com/repos/${BuildConfig.UPDATE_REPOSITORY}/releases"
        private const val METADATA_FILENAME = "SFA-version-metadata.json"

        // fork: release tags look like v1.15.0-alpha.16 or v1.15.0-alpha.16-r2 (fork rebuild #2)
        private val FORK_REVISION = Regex("-r(\\d+)$")

        private fun forkRevision(release: GitHubRelease): Int = FORK_REVISION.find(release.version)?.groupValues?.get(1)?.toIntOrNull() ?: 0
    }

    private val client = checkNotNull(newHTTPClient()).apply {
        modernTLS()
        keepAlive()
    }

    private val json = Json { ignoreUnknownKeys = true }

    fun checkUpdate(track: UpdateTrack, githubToken: String): UpdateInfo? {
        val content = checkNotNull(client.newRequest()).use { request ->
            request.setURL(
                when (track) {
                    UpdateTrack.STABLE -> "$RELEASES_URL/latest"
                    // fork: stable and beta builds are published side by side, so look further back
                    UpdateTrack.BETA -> "$RELEASES_URL?per_page=10"
                },
            )
            request.setHeader("Accept", "application/vnd.github+json")
            val token = githubToken.trim()
            if (token.isNotEmpty()) {
                request.setHeader("Authorization", "Bearer $token")
            }
            request.setUserAgent(HTTPClient.userAgent)
            checkNotNull(request.execute()).use { it.getContent() }
        }
        val releases = when (track) {
            UpdateTrack.STABLE -> listOf(json.decodeFromString<GitHubRelease>(content))
            UpdateTrack.BETA -> json.decodeFromString<List<GitHubRelease>>(content)
        }
        val release = releases.filter { !it.draft }.reduceOrNull { best, candidate ->
            val newer = compareSemver(candidate.version, best.version) ||
                (!compareSemver(best.version, candidate.version) && forkRevision(candidate) > forkRevision(best))
            if (newer) candidate else best
        } ?: return null
        val metadata = downloadMetadata(release) ?: return null
        // fork: compare version codes, so a fork rebuild of the same upstream version is offered too
        if (metadata.versionCode <= BuildConfig.VERSION_CODE) {
            return null
        }

        val isLegacy = Build.VERSION.SDK_INT < Build.VERSION_CODES.M
        val apkAssets = release.assets.filter { asset ->
            asset.name.endsWith(".apk") &&
                asset.name.startsWith("SFA-") &&
                !asset.name.contains("play") &&
                asset.name.contains("legacy-android-5") == isLegacy
        }
        // fork: prefer the APK for this device's ABI, then the universal one
        val primaryAbi = Build.SUPPORTED_ABIS.firstOrNull()
        val apkAsset = apkAssets.find { primaryAbi != null && it.name.endsWith("-$primaryAbi.apk") }
            ?: apkAssets.find { it.name.endsWith("-universal.apk") }
            ?: apkAssets.firstOrNull()

        return UpdateInfo(
            versionCode = metadata.versionCode,
            versionName = release.version,
            downloadUrl = apkAsset?.browserDownloadUrl ?: release.htmlUrl,
            releaseUrl = release.htmlUrl,
            releaseNotes = release.body,
            isPrerelease = release.prerelease,
            fileSize = apkAsset?.size ?: 0,
        )
    }

    private fun downloadMetadata(release: GitHubRelease): VersionMetadata? {
        val metadataAsset = release.assets.find { it.name == METADATA_FILENAME }
            ?: return null

        val content = checkNotNull(client.newRequest()).use { request ->
            request.setURL(metadataAsset.browserDownloadUrl)
            request.setUserAgent(HTTPClient.userAgent)
            checkNotNull(request.execute()).use { it.getContent() }
        }

        return json.decodeFromString<VersionMetadata>(content)
    }

    override fun close() {
        client.use { it.goClose() }
    }

    @Serializable
    data class GitHubRelease(
        @SerialName("tag_name") val tagName: String = "",
        val name: String = "",
        val body: String? = null,
        val draft: Boolean = false,
        val prerelease: Boolean = false,
        @SerialName("html_url") val htmlUrl: String = "",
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
    )
}
