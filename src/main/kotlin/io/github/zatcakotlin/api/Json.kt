package io.github.zatcakotlin.api

internal object Json {
    fun parse(text: String): Any? {
        val parser = Parser(text)
        parser.skip()
        val value = parser.value()
        parser.skip()
        require(parser.atEnd()) { "unexpected trailing characters in JSON" }
        return value
    }

    fun write(fields: Map<String, String>): String =
        fields.entries.joinToString(prefix = "{", postfix = "}", separator = ",") { (k, v) -> "${quote(k)}:${quote(v)}" }

    private fun quote(s: String): String {
        val sb = StringBuilder("\"")
        for (c in s) {
            when {
                c == '"' -> sb.append("\\\"")
                c == '\\' -> sb.append("\\\\")
                c == '\n' -> sb.append("\\n")
                c == '\r' -> sb.append("\\r")
                c == '\t' -> sb.append("\\t")
                c < ' ' -> sb.append(String.format("\\u%04x", c.code))
                else -> sb.append(c)
            }
        }
        return sb.append('"').toString()
    }

    private class Parser(val s: String) {
        var i = 0

        fun atEnd() = i >= s.length

        fun skip() {
            while (i < s.length && s[i].isWhitespace()) i++
        }

        fun value(): Any? {
            require(i < s.length) { "unexpected end of JSON" }
            return when (val c = s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> if (c == '-' || c.isDigit()) num() else error("unexpected '$c' at $i")
            }
        }

        fun literal(word: String, v: Any?): Any? {
            require(s.startsWith(word, i)) { "invalid literal at $i" }
            i += word.length
            return v
        }

        fun num(): Any {
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++
            return java.math.BigDecimal(s.substring(start, i))
        }

        fun str(): String {
            i++
            val sb = StringBuilder()
            while (true) {
                require(i < s.length) { "unterminated string" }
                val c = s[i++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        val e = s[i++]
                        when (e) {
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000c')
                            'u' -> {
                                sb.append(s.substring(i, i + 4).toInt(16).toChar())
                                i += 4
                            }
                            else -> sb.append(e)
                        }
                    }
                    else -> sb.append(c)
                }
            }
        }

        fun arr(): List<Any?> {
            i++
            val out = ArrayList<Any?>()
            skip()
            if (s[i] == ']') {
                i++
                return out
            }
            while (true) {
                skip()
                out.add(value())
                skip()
                val c = s[i++]
                if (c == ']') return out
                require(c == ',') { "expected ',' or ']' at ${i - 1}" }
            }
        }

        fun obj(): Map<String, Any?> {
            i++
            val out = LinkedHashMap<String, Any?>()
            skip()
            if (s[i] == '}') {
                i++
                return out
            }
            while (true) {
                skip()
                require(s[i] == '"') { "expected string key at $i" }
                val k = str()
                skip()
                require(s[i++] == ':') { "expected ':' at ${i - 1}" }
                skip()
                out[k] = value()
                skip()
                val c = s[i++]
                if (c == '}') return out
                require(c == ',') { "expected ',' or '}' at ${i - 1}" }
            }
        }
    }
}
