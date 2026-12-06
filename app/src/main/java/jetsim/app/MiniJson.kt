package jetsim.app

/**
 * Just enough JSON reading for the update check: objects become maps, arrays lists, numbers
 * doubles. The app has no libraries on purpose, and Android's own org.json can't run in the
 * PC unit tests, so this small reader is used instead. Throws [IllegalArgumentException] on
 * anything that isn't valid JSON.
 */
object MiniJson {
    fun parse(text: String): Any? {
        val r = Reader(text)
        r.skipSpace()
        val v = r.value()
        r.skipSpace()
        require(r.atEnd()) { "unexpected text after the JSON value at ${r.pos}" }
        return v
    }

    private class Reader(val s: String) {
        var pos = 0

        fun atEnd() = pos >= s.length

        fun skipSpace() {
            while (pos < s.length && s[pos] in " \t\r\n") pos++
        }

        private fun peek(): Char {
            require(pos < s.length) { "JSON ends too soon" }
            return s[pos]
        }

        private fun expect(c: Char) {
            require(peek() == c) { "expected '$c' at $pos, found '${s[pos]}'" }
            pos++
        }

        fun value(): Any? = when (peek()) {
            '{' -> obj()
            '[' -> array()
            '"' -> string()
            't' -> word("true", true)
            'f' -> word("false", false)
            'n' -> word("null", null)
            else -> number()
        }

        private fun word(w: String, v: Any?): Any? {
            require(s.startsWith(w, pos)) { "unexpected text at $pos" }
            pos += w.length
            return v
        }

        private fun obj(): Map<String, Any?> {
            expect('{')
            val m = LinkedHashMap<String, Any?>()
            skipSpace()
            if (peek() == '}') { pos++; return m }
            while (true) {
                skipSpace()
                val k = string()
                skipSpace()
                expect(':')
                skipSpace()
                m[k] = value()
                skipSpace()
                if (peek() == ',') { pos++; continue }
                expect('}')
                return m
            }
        }

        private fun array(): List<Any?> {
            expect('[')
            val l = ArrayList<Any?>()
            skipSpace()
            if (peek() == ']') { pos++; return l }
            while (true) {
                skipSpace()
                l += value()
                skipSpace()
                if (peek() == ',') { pos++; continue }
                expect(']')
                return l
            }
        }

        private fun string(): String {
            expect('"')
            val b = StringBuilder()
            while (true) {
                val c = peek()
                pos++
                when (c) {
                    '"' -> return b.toString()
                    '\\' -> {
                        val e = peek()
                        pos++
                        when (e) {
                            '"', '\\', '/' -> b.append(e)
                            'b' -> b.append('\b')
                            'f' -> b.append('\u000C')
                            'n' -> b.append('\n')
                            'r' -> b.append('\r')
                            't' -> b.append('\t')
                            'u' -> {
                                require(pos + 4 <= s.length) { "short \\u escape at $pos" }
                                b.append(s.substring(pos, pos + 4).toInt(16).toChar())
                                pos += 4
                            }
                            else -> throw IllegalArgumentException("bad escape '\\$e' at $pos")
                        }
                    }
                    else -> {
                        require(c >= ' ') { "control character in a string at $pos" }
                        b.append(c)
                    }
                }
            }
        }

        private fun number(): Double {
            val start = pos
            while (pos < s.length && s[pos] in "+-0123456789.eE") pos++
            return s.substring(start, pos).toDoubleOrNull()
                ?: throw IllegalArgumentException("unexpected text at $start")
        }
    }
}
