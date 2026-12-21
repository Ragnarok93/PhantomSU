package com.srm.manager.data

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PackageReviewTest {
    private val dir: File = Files.createTempDirectory("package-review-test").toFile()

    @After
    fun cleanup() {
        dir.deleteRecursively()
    }

    private fun zipFile(name: String, entries: Map<String, String>, extraBytes: ByteArray? = null): File {
        val file = File(dir, name)
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            entries.forEach { (entryName, content) ->
                zip.putNextEntry(ZipEntry(entryName))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        file.writeBytes(extraBytes ?: bytes.toByteArray())
        return file
    }

    private fun prop(id: String = "m3probe", version: String = "1.2.3", code: String = "12"): String =
        "id=$id\nname=M3 Probe\nauthor=Tester\ndescription=Inert fixture\nversion=$version\nversionCode=$code\n"

    private val installed = listOf(ModuleInfo("m3probe", "enabled", "1.2.0"))
    private val local = PackageProvenance(PackageProvenanceKind.LOCAL_FILE, "picked-file.zip")
    private val catalog = PackageProvenance(
        PackageProvenanceKind.CATALOG,
        "Example catalog",
        sourceUrl = "https://example.org/module",
        expectedModuleId = "m3probe",
    )

    @Test
    fun validInertZipIsOnlyStructurallyReadyAndNeverTrusted() {
        val file = zipFile("valid.zip", mapOf("module.prop" to prop(), "action.sh" to "#!/system/bin/sh\necho inert\n"))
        val review = reviewModulePackage(file, local, emptyList())
        assertTrue(review.confirmEnabled)
        assertEquals(VersionChange.NEW_INSTALL, review.versionChange)
        assertEquals("m3probe", review.moduleId)
        assertEquals("M3 Probe", review.moduleName)
        assertEquals("1.2.3", review.moduleVersion)
        assertEquals(12, review.moduleVersionCode)
        assertEquals(64, review.computedSha256.length)
        assertFalse(review.digestAvailable)
        assertTrue(review.unknownEvidence.contains(PackageUnknownEvidence.EXPECTED_DIGEST_NOT_PROVIDED))
        assertTrue(review.riskReasons.contains(PackageRisk.STRUCTURAL_ONLY))
        assertTrue(review.riskReasons.contains(PackageRisk.ROOT_SCRIPTS))
        assertTrue(review.riskReasons.contains(PackageRisk.NO_PUBLISHER_SIGNATURE))
        assertTrue(review.riskReasons.contains(PackageRisk.LOCAL_PROVENANCE))
        assertEquals("valid.zip", review.archiveName)
    }

    @Test
    fun versionChangesUseVersionNameOrKnownVersionCode() {
        fun review(version: String, code: String = "12", installedCode: Int? = null) = reviewModulePackage(
            zipFile("v-$version-$code.zip", mapOf("module.prop" to prop(version = version, code = code))),
            local,
            installed,
            installedVersionCode = installedCode,
        )
        assertEquals(VersionChange.SAME_VERSION, review("1.2.0", "12").versionChange)
        assertEquals(VersionChange.UPGRADE, review("1.3.0", "13").versionChange)
        val down = review("1.1.0", "11")
        assertEquals(VersionChange.DOWNGRADE, down.versionChange)
        assertTrue(down.warnings.contains(PackageWarning.Downgrade("1.2.0", "1.1.0")))
        assertTrue(down.unknownEvidence.contains(PackageUnknownEvidence.INSTALLED_VERSION_CODE_UNAVAILABLE))
        assertTrue(down.unknownEvidence.contains(PackageUnknownEvidence.ARCHIVE_VERSION_CODE_AVAILABLE))
        assertEquals(VersionChange.UPGRADE, review("9.9.9", "3", installedCode = 2).versionChange)
        assertEquals(VersionChange.DOWNGRADE, review("9.9.9", "1", installedCode = 2).versionChange)
        assertEquals(VersionChange.SAME_VERSION, review("1.2.3", "2", installedCode = 2).versionChange)
    }

    @Test
    fun corruptAndUnsupportedFilesAreBlocked() {
        val text = File(dir, "not-a.zip").apply { writeText("this is not a zip archive") }
        val corruptReview = reviewModulePackage(text, local, emptyList())
        assertFalse(corruptReview.confirmEnabled)
        assertTrue(corruptReview.blockingReasons.contains(PackageBlockingReason.Archive(ZipValidationProblem.InvalidZip)))
        assertEquals(VersionChange.UNKNOWN, corruptReview.versionChange)

        val truncated = zipFile("truncated.zip", mapOf("module.prop" to prop()), extraBytes = byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 3, 4))
        val truncatedReview = reviewModulePackage(truncated, local, emptyList())
        assertFalse(truncatedReview.confirmEnabled)
        assertTrue(truncatedReview.blockingReasons.isNotEmpty())
    }

    @Test
    fun malformedModuleMetadataAndMissingPropAreBlocked() {
        val missing = reviewModulePackage(zipFile("missing.zip", mapOf("readme.txt" to "inert")), local, emptyList())
        assertFalse(missing.confirmEnabled)
        assertTrue(missing.blockingReasons.contains(PackageBlockingReason.ModuleProp(ModulePropProblem.MissingProp)))

        val noId = reviewModulePackage(zipFile("noid.zip", mapOf("module.prop" to "name=No Id\nversion=1\n")), local, emptyList())
        assertFalse(noId.confirmEnabled)
        assertTrue(noId.blockingReasons.contains(PackageBlockingReason.ModuleProp(ModulePropProblem.NoModuleId)))

        val badId = reviewModulePackage(zipFile("badid.zip", mapOf("module.prop" to prop(id = "../bad"))), local, emptyList())
        assertFalse(badId.confirmEnabled)
        assertTrue(
            badId.blockingReasons.contains(
                PackageBlockingReason.ModuleProp(ModulePropProblem.InvalidModuleId("../bad")),
            ),
        )

        val badCode = reviewModulePackage(zipFile("badcode.zip", mapOf("module.prop" to prop(code = "-4"))), local, emptyList())
        assertFalse(badCode.confirmEnabled)
        assertTrue(badCode.blockingReasons.contains(PackageBlockingReason.ModuleProp(ModulePropProblem.InvalidVersionCode)))
    }

    @Test
    fun catalogProvenanceChecksExpectedIdAndDigest() {
        val file = zipFile("catalog.zip", mapOf("module.prop" to prop()))
        val ok = reviewModulePackage(file, catalog, installed)
        assertTrue(ok.confirmEnabled)
        assertTrue(ok.riskReasons.contains(PackageRisk.CATALOG_PROVENANCE))
        assertEquals(VersionChange.UPGRADE, ok.versionChange)

        val mismatch = reviewModulePackage(file, catalog.copy(expectedModuleId = "other-module"), installed)
        assertFalse(mismatch.confirmEnabled)
        assertTrue(
            mismatch.blockingReasons.contains(
                PackageBlockingReason.ModuleProp(ModulePropProblem.CatalogIdMismatch("m3probe", "other-module")),
            ),
        )

        val digest = ok.computedSha256
        val verified = reviewModulePackage(file, catalog, installed, expectedDigest = digest.uppercase())
        assertTrue(verified.confirmEnabled)
        assertTrue(verified.digestAvailable)
        val badDigest = reviewModulePackage(file, catalog, installed, expectedDigest = "0".repeat(64))
        assertFalse(badDigest.confirmEnabled)
        assertTrue(badDigest.blockingReasons.contains(PackageBlockingReason.DigestMismatch))
    }

    @Test
    fun localCopyIsBoundedReviewedAndTemporaryCopyRemoved() {
        val zipBytes = zipFile("local-source.zip", mapOf("module.prop" to prop())).readBytes()
        val before = dir.listFiles()?.size ?: 0
        val review = prepareLocalPackageReview(zipBytes.inputStream(), dir, "local-source.zip", emptyList())
        assertTrue(review.confirmEnabled)
        assertEquals("local-source.zip", review.archiveName)
        assertEquals(before, dir.listFiles()?.size ?: 0)
        assertTrue(runCatching { prepareLocalPackageReview(ByteArray(0).inputStream(), dir, "empty.zip", emptyList()) }.isFailure)
    }
}
