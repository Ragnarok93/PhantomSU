package com.srm.manager.data

import java.io.File
import java.util.concurrent.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ManagerUpdateContractTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val digest = "sha256:" + "a".repeat(64)
    private val canonical = PRODUCTION_APK_NAME

    private fun asset(
        name: String = canonical,
        size: Long = 1000,
        digestValue: String = digest,
        url: String = "https://github.com/Ragnarok93/PhantomSU/releases/download/v0.2%2B38/$canonical",
    ) = """{"name":"$name","browser_download_url":"$url","size":$size,"digest":"$digestValue"}"""

    private fun releaseJson(
        tag: String = "v0.2+38",
        code: Long? = 38L,
        prerelease: Boolean = false,
        assets: String = asset(),
    ): String = buildString {
        append("{\"tag_name\":\"$tag\",\"body\":\"Notes\",\"html_url\":\"https://github.com/Ragnarok93/PhantomSU/releases/tag/")
        append(tag).append("\",\"prerelease\":").append(prerelease)
        if (code != null) append(",\"version_code\":").append(code)
        append(",\"assets\":[").append(assets).append("]}")
    }

    private fun findRoot(): File {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(6) {
            if (File(dir, "gradle.properties").isFile && File(dir, ".github/workflows/build.yml").isFile) return dir
            dir = dir.parentFile ?: return@repeat
        }
        error("Could not find repository root from ${System.getProperty("user.dir")}")
    }

    @Test
    fun productionContractMatchesWorkflowAndGradleProperties() {
        val root = findRoot()
        val properties = File(root, "gradle.properties").readText()
        assertTrue(properties.contains("phantomsu.releaseApkName=$PRODUCTION_APK_NAME"))
        assertEquals("PhantomSU-arm64-v8a-release.apk", productionApkName(RELEASE_APK_ABI))
        assertEquals(PRODUCTION_APK_NAME, productionApkName(RELEASE_APK_ABI))
        val workflow = File(root, ".github/workflows/build.yml").readText()
        assertTrue(workflow.contains("phantomsu.releaseApkName"))
        assertTrue(workflow.contains(PRODUCTION_APK_NAME))
        assertTrue(workflow.contains("PhantomSU-test-"))
        assertFalse(workflow.contains("name=PhantomSU-release"))
    }

    @Test
    fun matchingReleaseReachesInstallerReviewAfterExactAssetSelection() {
        val release = UpdateChecker.parseRelease(releaseJson())
        assertEquals("0.2", release.version)
        assertEquals(38L, release.versionCode ?: -1L)
        val selected = selectUpdateAsset(release)
        assertNotNull(selected)
        assertEquals(canonical, selected!!.name)
        assertEquals(38L, release.versionCode ?: -1L)
        // Matching package, newer code and signer pass the pure installer gate.
        assertNull(
            ManagerUpdateInstaller.upgradeRejectionReason(
                installedPackage = "com.phantomsu.app",
                candidatePackage = "com.phantomsu.app",
                currentVersionCode = 37,
                candidateVersionCode = 38,
                currentSigners = listOf("ab".repeat(32)),
                candidateSigners = listOf("AB".repeat(32)),
            ),
        )
    }

    @Test
    fun wrongAbiTestAssetWrongPackageWrongSignerAndVersionAreRejected() {
        val wrongAbi = UpdateChecker.parseRelease(releaseJson(assets = asset(name = "PhantomSU-armeabi-v7a-release.apk")))
        assertNull(selectUpdateAsset(wrongAbi))
        val testAsset = UpdateChecker.parseRelease(releaseJson(assets = asset(name = "PhantomSU-test-123-1.apk")))
        assertNull(selectUpdateAsset(testAsset))
        val debugAsset = UpdateChecker.parseRelease(releaseJson(assets = asset(name = "PhantomSU-arm64-v8a-debug.apk")))
        assertNull(selectUpdateAsset(debugAsset))
        val missingDigest = UpdateChecker.parseRelease(releaseJson(assets = asset(digestValue = "")))
        assertNull(selectUpdateAsset(missingDigest))
        val ambiguous = UpdateChecker.parseRelease(releaseJson(assets = asset() + "," + asset()))
        assertNull(selectUpdateAsset(ambiguous))
        val signer = "ab".repeat(32)
        assertTrue(
            ManagerUpdateInstaller.upgradeRejectionReason(
                "com.phantomsu.app", "org.other.app", 37, 38, listOf(signer), listOf(signer),
            )!!.contains("another application"),
        )
        assertTrue(
            ManagerUpdateInstaller.upgradeRejectionReason(
                "com.phantomsu.app", "com.phantomsu.app", 37, 38, listOf(signer), listOf("cd".repeat(32)),
            )!!.contains("signing certificate"),
        )
        assertTrue(
            ManagerUpdateInstaller.upgradeRejectionReason(
                "com.phantomsu.app", "com.phantomsu.app", 38, 38, listOf(signer), listOf(signer),
            )!!.contains("not newer"),
        )
        assertTrue(
            ManagerUpdateInstaller.upgradeRejectionReason(
                "com.phantomsu.app", "com.phantomsu.app", 38, 37, listOf(signer), listOf(signer),
            )!!.contains("not newer"),
        )
        assertTrue(
            ManagerUpdateInstaller.upgradeRejectionReason(
                "com.phantomsu.app", null, 37, 38, listOf(signer), listOf(signer),
            )!!.contains("not a readable"),
        )
    }

    @Test
    fun equalNamesNewerVersionCodesAndMissingMetadataAreDistinguished() = runBlocking {
        val newer = UpdateChecker.check("0.1", 37) { releaseJson(tag = "v0.1", code = 38L) }
        assertEquals(UpdateState.UPDATE_AVAILABLE, newer.state)
        assertEquals(38L, newer.latest?.versionCode ?: -1L)
        assertTrue(newer.message.contains("build 38"))
        val same = UpdateChecker.check("0.1", 38) { releaseJson(tag = "v0.1", code = 38L) }
        assertEquals(UpdateState.CURRENT, same.state)
        val lower = UpdateChecker.check("0.1", 38) { releaseJson(tag = "v0.1", code = 37L) }
        assertEquals(UpdateState.CURRENT, lower.state)
        val missing = UpdateChecker.check("0.1", 37) { releaseJson(tag = "v0.1", code = null) }
        assertEquals(UpdateState.MISSING_METADATA, missing.state)
        assertTrue(missing.message.contains("versionCode"))
        val tagCode = UpdateChecker.check("0.1", 37) { releaseJson(tag = "v0.1+38", code = null) }
        assertEquals(UpdateState.UPDATE_AVAILABLE, tagCode.state)
        assertEquals("0.1", tagCode.latest?.version)
        assertEquals(38L, tagCode.latest?.versionCode ?: -1L)
    }

    @Test
    fun prereleaseChannelIsExplicitAndListSelectionChoosesEligibleRelease() = runBlocking {
        val list = """
            [
              {"tag_name":"v0.2","prerelease":false,"version_code":38,"assets":[]},
              {"tag_name":"v0.3-rc1","prerelease":true,"version_code":39,"assets":[]}
            ]
        """.trimIndent()
        val stable = UpdateChecker.check("0.1", 37) { list }
        assertEquals(UpdateState.UPDATE_AVAILABLE, stable.state)
        assertEquals("0.2", stable.latest?.version)
        val pre = UpdateChecker.check("0.1", 37, includePrereleases = true) { list }
        assertEquals(UpdateState.UPDATE_AVAILABLE, pre.state)
        assertEquals("0.3-rc1", pre.latest?.version)
        assertTrue(pre.latest?.prerelease == true)
        val onlyPre = UpdateChecker.check("0.1", 37) {
            """[{"tag_name":"v0.3-rc1","prerelease":true,"version_code":39,"assets":[]}]"""
        }
        assertEquals(UpdateState.NO_RELEASE, onlyPre.state)
        assertTrue(onlyPre.message.contains("pre-release"))
        val empty = UpdateChecker.check("0.1", 37) { "[]" }
        assertEquals(UpdateState.NO_RELEASE, empty.state)
    }

    @Test
    fun http404IsNotFoundNotProofOfNoReleases() = runBlocking {
        val result = UpdateChecker.check("0.1", 37) { throw UpdateNotFoundException("HTTP 404") }
        assertEquals(UpdateState.NOT_FOUND, result.state)
        assertTrue(result.message.contains("404"))
        val noRelease = UpdateChecker.check("0.1", 37) { throw UpdateNoReleaseException("none") }
        assertEquals(UpdateState.NO_RELEASE, noRelease.state)
    }

    @Test
    fun launchCheckIsOptInAndRateLimited() {
        val now = 1_000_000L
        assertFalse(shouldRunLaunchUpdateCheck(false, 0L, now))
        assertTrue(shouldRunLaunchUpdateCheck(true, 0L, now))
        assertFalse(shouldRunLaunchUpdateCheck(true, now - 60_000L, now))
        assertTrue(shouldRunLaunchUpdateCheck(true, now - UPDATE_LAUNCH_INTERVAL_MS, now))
        assertFalse(shouldRunLaunchUpdateCheck(true, now + 1L, now))
        val cancelled = runCatching {
            runBlocking { UpdateChecker.check("0.1", 37) { throw CancellationException("cancelled") } }
        }
        assertTrue(cancelled.exceptionOrNull() is CancellationException)
    }

    @Test
    fun incompleteDownloadAndCancellationRemovePartialFiles() = runBlocking {
        val bytes = ByteArray(100) { 3 }
        val asset = ReleaseAsset(
            canonical,
            "https://github.com/Ragnarok93/PhantomSU/releases/download/v0.2%2B38/$canonical",
            bytes.size.toLong(),
            "sha256:" + "a".repeat(64),
        )
        val short = UpdateDownloader(
            resolveHost = { listOf(java.net.InetAddress.getByName("93.184.216.34")) },
            openResponse = { _, _ ->
                DownloadResponse(200, contentLength = bytes.size.toLong(), body = ByteArray(50).inputStream())
            },
        )
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { short.download(asset, temp.root) }
        }
        assertTrue(temp.root.listFiles().orEmpty().isEmpty())
        val cancelledAsset = asset.copy(size = 1000)
        val cancelled = UpdateDownloader(
            resolveHost = { listOf(java.net.InetAddress.getByName("93.184.216.34")) },
            openResponse = { _, _ -> throw CancellationException("cancelled") },
        )
        assertThrows(CancellationException::class.java) {
            runBlocking { cancelled.download(cancelledAsset, temp.root) }
        }
        assertTrue(temp.root.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun tagVersionCodeParsingHandlesCommonReleaseTagForms() {
        assertEquals("1.2" to 41L, UpdateChecker.parseReleaseVersion("v1.2+41"))
        assertEquals("1.2" to 42L, UpdateChecker.parseReleaseVersion("v1.2(42)"))
        assertEquals("1.2" to null, UpdateChecker.parseReleaseVersion("v1.2"))
        val release = UpdateChecker.parseRelease(releaseJson(tag = "v2.0(45)", code = null))
        assertEquals("2.0", release.version)
        assertEquals(45L, release.versionCode ?: -1L)
    }
}
