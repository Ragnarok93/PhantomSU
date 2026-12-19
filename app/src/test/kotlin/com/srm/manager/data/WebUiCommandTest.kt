package com.srm.manager.data

import org.junit.Assert.assertEquals
import org.junit.Test

class WebUiCommandTest {
    @Test
    fun buildAppliesCwdAndEnvWithQuoting() {
        val command = WebUiCommand.build(
            "echo hi",
            """{"cwd":"/data/tmp a","env":{"FOO":"bar'baz","BAD-KEY":"x"}}""",
        )
        assertEquals("cd '/data/tmp a'; export FOO='bar'\\''baz'; echo hi", command)
    }

    @Test
    fun parseOptionsHandlesEscapesAndUnknownFields() {
        val options = WebUiCommand.parseOptions(
            """{"extra":{"nested":"value"},"cwd":"/tmp/a\"b","env":{"A":"line\nnext","U":"\u0041"}}""",
        )
        assertEquals("/tmp/a\"b", options.cwd)
        assertEquals(mapOf("A" to "line\nnext", "U" to "A"), options.env)
    }

    @Test
    fun parseArgsReadsStringArray() {
        assertEquals(
            listOf("one", "two words", "quote\"here", "slash\\"),
            WebUiCommand.parseArgs("""["one", "two words", "quote\"here", "slash\\"]"""),
        )
    }

    @Test
    fun malformedOptionsAndArgsDegradeCleanly() {
        assertEquals("id", WebUiCommand.build("id", "not json"))
        assertEquals(WebUiCommand.Options(), WebUiCommand.parseOptions(null))
        assertEquals(emptyList<String>(), WebUiCommand.parseArgs("not json"))
    }

    @Test
    fun jsonQuoteEscapesForEvaluateJavascript() {
        assertEquals("\"a\\\"b\\\\c\\n\\u0001\\u2028\"", WebUiCommand.jsonQuote("a\"b\\c\n\u0001\u2028"))
    }
}
