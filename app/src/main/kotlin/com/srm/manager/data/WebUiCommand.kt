package com.srm.manager.data

/**
 * Helpers for the KernelSU-compatible WebUI JavaScript bridge.
 *
 * The module page calls `ksu.exec(cmd, JSON.stringify({cwd, env}), callback)`.
 * These helpers turn that options object into a shell prefix and quote values
 * so module-controlled strings cannot break out of the command passed to
 * `srm su`.
 */
object WebUiCommand {
    data class Options(val cwd: String? = null, val env: Map<String, String> = emptyMap())

    private val ENV_KEY = Regex("[A-Za-z_][A-Za-z0-9_]*")

    fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    fun build(command: String, rawOptions: String?): String {
        val options = parseOptions(rawOptions)
        val out = StringBuilder()
        options.cwd?.takeIf { it.isNotEmpty() }?.let {
            out.append("cd ").append(shellQuote(it)).append("; ")
        }
        for ((key, value) in options.env) {
            if (ENV_KEY.matches(key)) {
                out.append("export ").append(key).append('=').append(shellQuote(value)).append("; ")
            }
        }
        out.append(command)
        return out.toString()
    }

    fun parseOptions(raw: String?): Options {
        if (raw.isNullOrBlank()) return Options()
        val sc = JsonScanner(raw)
        if (!sc.expect('{')) return Options()
        var cwd: String? = null
        val env = linkedMapOf<String, String>()
        if (sc.peek() == '}') return Options()
        loop@ while (true) {
            if (sc.peek() != '"') break
            val key = sc.parseString()
            if (!sc.expect(':')) break
            when (key) {
                "cwd" -> if (sc.peek() == '"') cwd = sc.parseString() else sc.skipValue()
                "env" -> {
                    if (sc.peek() == '{') {
                        sc.expect('{')
                        if (sc.peek() == '}') {
                            sc.expect('}')
                        } else {
                            while (true) {
                                if (sc.peek() != '"') break
                                val k = sc.parseString()
                                if (!sc.expect(':')) break
                                val v = if (sc.peek() == '"') sc.parseString() else {
                                    sc.skipValue()
                                    ""
                                }
                                env[k] = v
                                if (sc.expect(',')) continue
                                sc.expect('}')
                                break
                            }
                        }
                    } else {
                        sc.skipValue()
                    }
                }
                else -> sc.skipValue()
            }
            if (sc.expect(',')) continue@loop
            sc.expect('}')
            break
        }
        return Options(cwd, env)
    }

    fun parseArgs(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        val sc = JsonScanner(raw)
        if (!sc.expect('[')) return emptyList()
        val out = mutableListOf<String>()
        if (sc.peek() == ']') return out
        while (true) {
            if (sc.peek() == '"') out.add(sc.parseString()) else sc.skipValue()
            if (sc.expect(',')) continue
            sc.expect(']')
            break
        }
        return out
    }

    fun jsonQuote(value: String): String = buildString {
        append('"')
        for (ch in value) {
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                else -> if (ch.code < 0x20 || ch == '\u2028' || ch == '\u2029') {
                    append("\\u")
                    append(ch.code.toString(16).padStart(4, '0'))
                } else {
                    append(ch)
                }
            }
        }
        append('"')
    }

    private class JsonScanner(private val text: String) {
        private var index = 0

        fun peek(): Char? {
            skipSpace()
            return text.getOrNull(index)
        }

        fun expect(ch: Char): Boolean {
            skipSpace()
            if (text.getOrNull(index) == ch) {
                index++
                return true
            }
            return false
        }

        private fun skipSpace() {
            while (index < text.length && text[index].isWhitespace()) index++
        }

        fun parseString(): String {
            skipSpace()
            if (text.getOrNull(index) != '"') return ""
            index++
            val out = StringBuilder()
            while (index < text.length) {
                val ch = text[index++]
                when (ch) {
                    '"' -> return out.toString()
                    '\\' -> {
                        if (index >= text.length) break
                        when (val esc = text[index++]) {
                            '"' -> out.append('"')
                            '\\' -> out.append('\\')
                            '/' -> out.append('/')
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000C')
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            't' -> out.append('\t')
                            'u' -> {
                                if (index + 4 <= text.length) {
                                    val code = text.substring(index, index + 4).toIntOrNull(16)
                                    if (code != null) out.append(code.toChar())
                                    index += 4
                                }
                            }
                            else -> out.append(esc)
                        }
                    }
                    else -> out.append(ch)
                }
            }
            return out.toString()
        }

        fun skipValue() {
            skipSpace()
            val ch = text.getOrNull(index) ?: return
            when (ch) {
                '"' -> parseString()
                '{', '[' -> {
                    var depth = 0
                    while (index < text.length) {
                        val c = text[index]
                        if (c == '"') {
                            parseString()
                            continue
                        }
                        if (c == '{' || c == '[') depth++
                        else if (c == '}' || c == ']') {
                            depth--
                            if (depth == 0) {
                                index++
                                return
                            }
                        }
                        index++
                    }
                }
                else -> {
                    while (index < text.length) {
                        val c = text[index]
                        if (c == ',' || c == '}' || c == ']' || c.isWhitespace()) return
                        index++
                    }
                }
            }
        }
    }
}
