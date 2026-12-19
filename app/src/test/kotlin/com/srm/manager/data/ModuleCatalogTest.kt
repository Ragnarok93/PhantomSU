package com.srm.manager.data

import java.io.IOException
import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ModuleCatalogTest {
    private val custom = CatalogSource("https://example.org/modules.json")
    private val sample = """[
        {"name":"Yarrow","author":"Linden","description":"green","repoUrl":"https://example.org/y","license":"MIT"},
        {"name":"Aster","repoUrl":"https://example.org/a","visibility":1},
        {"name":"Hidden","repoUrl":"https://example.org/h","visibility":0},
        {"name":"Yarrow","repoUrl":"https://example.org/y"},
        {"name":"Bad","repoUrl":"file:///bad"}, null
    ]"""

    @Test fun deviceScopeIsExact() {
        assertTrue(supportsCatalog("SM-G986U1", "4.19.113-27095354"))
        assertFalse(supportsCatalog("SM-G986U1", "4.19.114-27095354"))
        assertFalse(supportsCatalog("SM-G986U", "4.19.113-27095354"))
    }

    @Test fun normalizeAndRejectUnsafeInput() {
        assertEquals(custom.url, indexUrl(" HTTPS://EXAMPLE.org:443/a/../modules.json "))
        for (url in listOf("http://example.org/x", "https://user@example.org/x", "file:///tmp",
            "https://localhost", "https://127.0.0.1", "https://[::1]", "https://example.org/x#y",
            "https://example.org/a\nb", "https://example.org:8080/x", "bad")) {
            assertNull(url, indexUrl(url))
        }
    }

    @Test fun defaultsAndSavedChoicesRoundTrip() {
        assertEquals(defaultSources, decodeSources(null))
        assertFalse(defaultSources.last().enabled)
        val saved = listOf(defaultSources.first().copy(enabled = false), defaultSources.last().copy(enabled = true), custom)
        assertEquals(saved, decodeSources(encodeSources(saved + custom) + "\n+bad"))
        assertEquals(defaultSources, decodeSources(encodeSources(defaultSources)))
    }

    @Test fun acceptsUpstreamFieldsAndHonorsVisibility() {
        val modules = parseIndex("\uFEFF$sample")
        assertEquals(listOf("Yarrow", "Aster"), modules.map { it.name })
        assertEquals("MIT", modules.first().license)
        assertTrue(parseIndex("[]").isEmpty())
        assertTrue(parseIndex("""[{"name":"Test","repoUrl":"https://example.org","visibility":0}]""").isEmpty())
    }

    @Test fun errorIsDifferentFromEmpty() {
        for (raw in listOf("{}", "[", "[garbage]", "[{}]", "[".repeat(20) + "]".repeat(20))) {
            assertThrows(IllegalArgumentException::class.java) { parseIndex(raw) }
        }
    }

    @Test fun streamLimitAlsoAppliesWithoutContentLength() {
        assertEquals("[]", readIndex("[]".byteInputStream()))
        assertThrows(IllegalArgumentException::class.java) { readIndex(ByteArray(MAX_BYTES + 1).inputStream()) }
    }

    @Test fun offlineAndInvalidResponsesPreserveLastGoodIndex() {
        var cache = ""
        fun refresh(fetch: () -> String) = loadCatalog(custom, fetch, { cache }, { cache = it })
        val initial = refresh { throw IOException() }
        assertFalse(initial.cached)
        assertTrue(initial.error != null)
        assertFalse(refresh { sample }.cached)
        assertEquals(sample, cache)
        val invalid = refresh { "<html>Not JSON</html>" }
        assertTrue(invalid.cached)
        assertEquals(2, invalid.modules.size)
        assertEquals(sample, cache)
        assertEquals(2, refresh { throw IOException() }.modules.size)
        assertTrue(refresh { "[]" }.modules.isEmpty())
        assertEquals("[]", cache)
    }

    @Test fun cancellationDoesNotPublishFallbackData() {
        assertThrows(CancellationException::class.java) {
            loadCatalog(custom, { throw CancellationException() }, { sample }, {})
        }
    }

    @Test fun cacheWriteFailureKeepsLiveData() {
        val result = loadCatalog(custom, { sample }, { "" }, { throw IOException() })
        assertFalse(result.cached)
        assertNull(result.error)
        assertEquals(2, result.modules.size)
    }

    @Test fun filteringHappensBeforeDeduplicationAcrossSources() {
        val modules = parseIndex(sample)
        val results = listOf(CatalogResult(defaultSources.first(), modules), CatalogResult(custom, modules))
        val all = catalogRows(results, null, "", false)
        assertEquals(listOf("Aster", "Yarrow"), all.map { it.module.name })
        assertTrue(all.all { it.source == defaultSources.first() })
        assertEquals("Yarrow", catalogRows(results, null, "", true).first().module.name)
        for (term in listOf(" mit ", "GREEN", "linden", "yarrow")) {
            assertEquals(custom, catalogRows(results, custom.url, term, false).single().source)
        }
    }
}
