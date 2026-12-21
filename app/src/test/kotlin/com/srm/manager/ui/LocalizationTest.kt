package com.srm.manager.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Automated localization guards for the Manager. These run as JVM tests and
 * inspect source resources directly so a missing Chinese string or a new raw
 * UI literal fails the normal unit suite.
 */
class LocalizationTest {
    private val moduleDir: File = listOf(File("src/main"), File("app/src/main"))
        .firstOrNull { it.isDirectory }
        ?: error("Cannot locate app module from ${File(".").absolutePath}")

    private data class ResourceEntry(
        val kind: String,
        val placeholders: List<String>,
        val quantities: Set<String> = emptySet(),
    )

    private fun parseResources(dir: File): Map<String, ResourceEntry> {
        val entries = mutableMapOf<String, ResourceEntry>()
        val files = dir.listFiles { file -> file.isFile && file.name.startsWith("strings") && file.name.endsWith(".xml") }
            ?.sortedBy { it.name }
            .orEmpty()
        for (file in files) {
            val xml = file.readText(Charsets.UTF_8)
            val stringRegex = Regex("""<string\s+name="([^"]+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
            stringRegex.findAll(xml).forEach { match ->
                val name = match.groupValues[1]
                assertFalse("Duplicate resource $name in ${file.name}", entries.containsKey(name))
                entries[name] = ResourceEntry("string", placeholders(match.groupValues[2]))
            }
            val pluralsRegex = Regex("""<plurals\s+name="([^"]+)"[^>]*>(.*?)</plurals>""", RegexOption.DOT_MATCHES_ALL)
            pluralsRegex.findAll(xml).forEach { match ->
                val name = match.groupValues[1]
                assertFalse("Duplicate resource $name in ${file.name}", entries.containsKey(name))
                val items = Regex("""<item\s+quantity="([^"]+)"[^>]*>(.*?)</item>""", RegexOption.DOT_MATCHES_ALL)
                    .findAll(match.groupValues[2])
                    .associate { it.groupValues[1] to it.groupValues[2] }
                val all = items.values.flatMap { placeholders(it) }.distinct().sorted()
                entries[name] = ResourceEntry("plurals", all, items.keys)
            }
        }
        return entries
    }

    /** Returns a comparable set of format placeholder index and conversion type. */
    private fun placeholders(raw: String): List<String> {
        val regex = Regex("""%(?:(\d+)\$)?([sdif])""")
        return regex.findAll(raw).map { match ->
            val index = match.groupValues[1].ifEmpty { "seq" }
            "$index:${match.groupValues[2]}"
        }.sorted().toList()
    }

    @Test
    fun englishAndSimplifiedChineseResourcesHaveMatchingKeysAndPlaceholders() {
        val en = parseResources(File(moduleDir, "res/values"))
        val zh = parseResources(File(moduleDir, "res/values-zh"))
        assertTrue("Expected Manager resources", en.keys.any { it.startsWith("mgr_") })
        assertEquals("Chinese key set must match English", en.keys.sorted(), zh.keys.sorted())
        val errors = mutableListOf<String>()
        for (name in en.keys.sorted()) {
            val enEntry = en.getValue(name)
            val zhEntry = zh.getValue(name)
            if (enEntry.kind != zhEntry.kind) {
                errors += "$name: kind ${enEntry.kind} != ${zhEntry.kind}"
                continue
            }
            if (enEntry.kind == "plurals") {
                if ("other" !in enEntry.quantities) errors += "$name: English plural has no other item"
                if ("other" !in zhEntry.quantities) errors += "$name: Chinese plural has no other item"
            }
            if (enEntry.placeholders != zhEntry.placeholders) {
                errors += "$name: placeholders ${enEntry.placeholders} != ${zhEntry.placeholders}"
            }
        }
        assertTrue(errors.joinToString("\n"), errors.isEmpty())
    }

    @Test
    fun noUnlocalizedVisibleLiteralsInManagerUi() {
        val uiDir = File(moduleDir, "kotlin/com/srm/manager/ui")
        val files = uiDir.listFiles { file -> file.isFile && file.name.endsWith(".kt") }
            ?.sortedBy { it.name }
            .orEmpty()
            .toMutableList()
        files += listOf(
            File(moduleDir, "kotlin/com/ghostlock/app/ui/PhantomSuApp.kt"),
            File(moduleDir, "kotlin/com/ghostlock/app/ui/ManagerLockGate.kt"),
        )
        val directVisible = listOf(
            Regex("""\bText\(\s*"([^"]*)""""),
            Regex("""contentDescription\s*=\s*"([^"]*)""""),
            Regex("""\b(?:SectionCard|NoticeCard|MessageCard|PhantomGroup)\(\s*"([^"]*)""""),
            Regex("""\bInfoRow\(\s*"([^"]*)""""),
            Regex("""\bPhantomDetail\(\s*"[^"]*"\s*,\s*"([^"]*)""""),
        )
        val violations = mutableListOf<String>()
        for (file in files.filter { it.isFile }) {
            val lines = file.readLines(Charsets.UTF_8)
            lines.forEachIndexed { index, line ->
                if (line.trimStart().startsWith("//") || line.trimStart().startsWith("*")) return@forEachIndexed
                for (pattern in directVisible) {
                    val match = pattern.find(line) ?: continue
                    val literal = match.groupValues[1]
                    if (literal.any { it.isLetter() } && !literal.startsWith("$")) {
                        violations += "${file.name}:${index + 1}: $literal"
                    }
                }
            }
        }
        assertTrue("Visible text must use string resources:\n${violations.joinToString("\n")}", violations.isEmpty())
    }

    @Test
    fun allManagerResourceReferencesExist() {
        val en = parseResources(File(moduleDir, "res/values"))
        val sourceFiles = mutableListOf<File>()
        listOf(
            "kotlin/com/srm/manager",
            "kotlin/com/srm/manager/ui",
            "kotlin/com/ghostlock/app/ui",
        ).forEach { relative ->
            File(moduleDir, relative).listFiles { file -> file.isFile && file.name.endsWith(".kt") }
                ?.forEach { sourceFiles += it }
        }
        val regex = Regex("""R\.(string|plurals)\.([A-Za-z0-9_]+)""")
        val missing = mutableListOf<String>()
        for (file in sourceFiles.distinct().sortedBy { it.path }) {
            val text = file.readText(Charsets.UTF_8)
            regex.findAll(text).forEach { match ->
                val key = match.groupValues[2]
                if (!en.containsKey(key)) missing += "${file.name}: R.${match.groupValues[1]}.$key"
            }
        }
        assertTrue("Missing string resources:\n${missing.distinct().joinToString("\n")}", missing.isEmpty())
    }
}
