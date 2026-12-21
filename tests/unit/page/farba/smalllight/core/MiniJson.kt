package page.farba.smalllight.core

/**
 * Tiny JSON reader for committed fixtures in JVM tests. The app itself only
 * *writes* JSON ([ReportJson]); tests need to read it back, and `org.json` is
 * an unusable stub on the JVM. Supports the subset the fixtures use: objects,
 * arrays, strings (with escapes), integers, decimals, booleans and null.
 */
object MiniJson {

    fun parse(text: String): Any? {
        val reader = Reader(text)
        val value = reader.value()
        reader.skipWhitespace()
        if (!reader.done()) throw IllegalArgumentException("Trailing JSON at ${reader.offset}")
        return value
    }

    @Suppress("UNCHECKED_CAST")
    fun obj(value: Any?): Map<String, Any?> = value as? Map<String, Any?>
        ?: throw IllegalArgumentException("Expected JSON object, got ${value?.javaClass?.simpleName}")

    @Suppress("UNCHECKED_CAST")
    fun arr(value: Any?): List<Any?> = value as? List<Any?>
        ?: throw IllegalArgumentException("Expected JSON array, got ${value?.javaClass?.simpleName}")

    fun str(value: Any?): String = value as? String
        ?: throw IllegalArgumentException("Expected JSON string, got $value")

    fun num(value: Any?): Long = when (value) {
        is Long -> value
        is Int -> value.toLong()
        is Double -> value.toLong()
        else -> throw IllegalArgumentException("Expected JSON number, got $value")
    }

    fun bool(value: Any?): Boolean = value as? Boolean
        ?: throw IllegalArgumentException("Expected JSON boolean, got $value")

    private class Reader(private val text: String) {
        var offset = 0
            private set

        fun done(): Boolean = offset >= text.length

        fun skipWhitespace() {
            while (offset < text.length && text[offset].isWhitespace()) offset++
        }

        fun value(): Any? {
            skipWhitespace()
            if (done()) throw IllegalArgumentException("Unexpected end of JSON")
            return when (val ch = text[offset]) {
                '{' -> objectValue()
                '[' -> arrayValue()
                '"' -> stringValue()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> {
                    if (ch == '-' || ch.isDigit()) numberValue()
                    else throw IllegalArgumentException("Unexpected '$ch' at $offset")
                }
            }
        }

        private fun objectValue(): Map<String, Any?> {
            expect('{')
            val result = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (peek('}')) {
                offset++
                return result
            }
            while (true) {
                skipWhitespace()
                val key = stringValue()
                skipWhitespace()
                expect(':')
                result[key] = value()
                skipWhitespace()
                when {
                    peek(',') -> offset++
                    peek('}') -> {
                        offset++
                        return result
                    }
                    else -> throw IllegalArgumentException("Expected ',' or '}' at $offset")
                }
            }
        }

        private fun arrayValue(): List<Any?> {
            expect('[')
            val result = ArrayList<Any?>()
            skipWhitespace()
            if (peek(']')) {
                offset++
                return result
            }
            while (true) {
                result += value()
                skipWhitespace()
                when {
                    peek(',') -> offset++
                    peek(']') -> {
                        offset++
                        return result
                    }
                    else -> throw IllegalArgumentException("Expected ',' or ']' at $offset")
                }
            }
        }

        private fun stringValue(): String {
            expect('"')
            val out = StringBuilder()
            while (true) {
                if (done()) throw IllegalArgumentException("Unterminated string")
                when (val ch = text[offset++]) {
                    '"' -> return out.toString()
                    '\\' -> {
                        if (done()) throw IllegalArgumentException("Unterminated escape")
                        when (val escaped = text[offset++]) {
                            '"' -> out.append('"')
                            '\\' -> out.append('\\')
                            '/' -> out.append('/')
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000C')
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            't' -> out.append('\t')
                            'u' -> {
                                val hex = text.substring(offset, offset + 4)
                                offset += 4
                                out.append(hex.toInt(16).toChar())
                            }
                            else -> throw IllegalArgumentException("Bad escape \\$escaped")
                        }
                    }
                    else -> out.append(ch)
                }
            }
        }

        private fun numberValue(): Any {
            val start = offset
            if (peek('-')) offset++
            while (!done() && text[offset].isDigit()) offset++
            var decimal = false
            if (!done() && text[offset] == '.') {
                decimal = true
                offset++
                while (!done() && text[offset].isDigit()) offset++
            }
            if (!done() && (text[offset] == 'e' || text[offset] == 'E')) {
                decimal = true
                offset++
                if (!done() && (text[offset] == '+' || text[offset] == '-')) offset++
                while (!done() && text[offset].isDigit()) offset++
            }
            val raw = text.substring(start, offset)
            return if (decimal) raw.toDouble() else raw.toLong()
        }

        private fun <T> literal(word: String, result: T): T {
            if (!text.startsWith(word, offset)) {
                throw IllegalArgumentException("Expected $word at $offset")
            }
            offset += word.length
            return result
        }

        private fun expect(ch: Char) {
            if (done() || text[offset] != ch) {
                throw IllegalArgumentException("Expected '$ch' at $offset")
            }
            offset++
        }

        private fun peek(ch: Char): Boolean = !done() && text[offset] == ch
    }
}
