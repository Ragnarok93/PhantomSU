package com.srm.manager.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogMetadataTest {
    private val raw = """
        [
          {"id":"alpha","name":"Alpha","author":"A","version":"1.2.0","versionCode":12,"changelog":"Fixes","stars":42,
           "repoUrl":"https://example.org/alpha","homepage":"https://example.org/home",
           "donate":"https://example.org/donate","downloadUrl":"https://example.org/alpha.zip"},
          {"id":"beta","name":"Beta","version":"2.0","versionCode":20,"stars":7,
           "repoUrl":"https://example.org/beta","homepage":"http://unsafe.example.org/home"},
          {"id":"alpha","name":"Alpha duplicate","repoUrl":"https://example.org/other"}
        ]
    """

    @Test
    fun parsesReleaseMetadataAndValidatedLinks() {
        val modules = parseIndex(raw)
        assertEquals(listOf("Alpha", "Beta"), modules.map { it.name })
        val alpha = modules.first()
        assertEquals("alpha", alpha.moduleId)
        assertEquals("1.2.0", alpha.version)
        assertEquals(12L, alpha.versionCode)
        assertEquals("Fixes", alpha.changelog)
        assertEquals(42, alpha.stars)
        assertEquals("https://example.org/home", alpha.homepage)
        assertEquals("https://example.org/donate", alpha.donation)
        assertEquals("https://example.org/alpha.zip", alpha.downloadUrl)
        val beta = modules.last()
        assertNull(beta.homepage)
        assertNull(beta.donation)
        assertNull(beta.downloadUrl)
        assertTrue(beta.hasReleaseMetadata)
    }

    @Test
    fun sortsByStarsAndVersion() {
        val modules = parseIndex(raw)
        val results = listOf(CatalogResult(defaultSources.first(), modules))
        assertEquals("Alpha", catalogRows(results, null, "", CatalogSort.STARS).first().module.name)
        assertEquals("Beta", catalogRows(results, null, "", CatalogSort.VERSION).first().module.name)
        assertEquals("Beta", catalogRows(results, null, "", CatalogSort.NAME_DESC).first().module.name)
        assertEquals("Alpha", catalogRows(results, null, "42", CatalogSort.NAME_ASC).single().module.name)
    }

    @Test
    fun versionComparisonHandlesNumericSegments() {
        assertTrue(compareVersionNames("1.10.0", "1.9.9") > 0)
        assertTrue(compareVersionNames("2.0", "2.0.1") < 0)
        assertEquals(0, compareVersionNames("1.0", "1.0.0"))
    }

    @Test
    fun missingMetadataStaysAbsentInsteadOfGuessed() {
        val module = parseIndex("""[{"name":"Plain","repoUrl":"https://example.org/plain"}]""").single()
        assertTrue(!module.hasReleaseMetadata)
        assertNull(module.stars)
        assertNull(module.homepage)
        assertNull(module.downloadUrl)
    }
}
