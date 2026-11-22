package com.pgh.ghosttable.data.llm

/**
 * 아주 작은 JSON 도구 (순수 Kotlin).
 * 안드로이드의 org.json 은 JVM 단위 테스트에서 동작하지 않아서, LLM 요청/응답에 필요한 만큼만 직접 만들었다.
 *  - quote: 문자열을 JSON 문자열로 (따옴표 · 줄바꿈 · 제어문자 이스케이프)
 *  - parse: JSON → Map / List / String / Double / Boolean / null. 모양이 틀리면 null
 */
object MiniJson {

    fun quote(s: String): String {
        val sb = StringBuilder(s.length + 2)
        sb.append('"')
        for (c in s) {
            when {
                c == '"' -> sb.append("\\\"")
                c == '\\' -> sb.append("\\\\")
                c == '\n' -> sb.append("\\n")
                c == '\r' -> sb.append("\\r")
                c == '\t' -> sb.append("\\t")
                c < ' ' -> sb.append("\\u%04x".format(c.code))
                else -> sb.append(c)
            }
        }
        sb.append('"')
        return sb.toString()
    }

    /** 파싱에 실패하면 null (null 값 자체와 구분하려면 parseOrFail 대신 이걸 쓰고 모양을 검사한다) */
    fun parse(text: String): Any? = try {
        val p = Parser(text)
        val v = p.value()
        p.skipWs()
        if (p.pos != text.length) null else v
    } catch (e: IllegalStateException) {
        null
    } catch (e: IndexOutOfBoundsException) {
        null
    } catch (e: NumberFormatException) {
        null
    }

    private class Parser(val s: String) {
        var pos = 0

        fun skipWs() {
            while (pos < s.length && s[pos].isWhitespace()) pos++
        }

        fun value(): Any? {
            skipWs()
            return when (val c = s[pos]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> lit("true", true)
                'f' -> lit("false", false)
                'n' -> lit("null", null)
                else -> if (c == '-' || c.isDigit()) num() else error("예상 밖의 문자 $c")
            }
        }

        private fun lit(word: String, v: Any?): Any? {
            if (!s.startsWith(word, pos)) error("잘못된 값")
            pos += word.length
            return v
        }

        private fun num(): Double {
            val start = pos
            while (pos < s.length && (s[pos].isDigit() || s[pos] in "+-.eE")) pos++
            return s.substring(start, pos).toDouble()
        }

        private fun str(): String {
            pos++ // 여는 따옴표
            val sb = StringBuilder()
            while (true) {
                val c = s[pos++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        when (val e = s[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000c')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                sb.append(s.substring(pos, pos + 4).toInt(16).toChar())
                                pos += 4
                            }
                            else -> error("잘못된 이스케이프 $e")
                        }
                    }
                    else -> sb.append(c)
                }
            }
        }

        private fun arr(): List<Any?> {
            pos++
            val out = mutableListOf<Any?>()
            skipWs()
            if (s[pos] == ']') { pos++; return out }
            while (true) {
                out += value()
                skipWs()
                when (s[pos++]) {
                    ',' -> {}
                    ']' -> return out
                    else -> error("배열 형식 오류")
                }
            }
        }

        private fun obj(): Map<String, Any?> {
            pos++
            val out = linkedMapOf<String, Any?>()
            skipWs()
            if (s[pos] == '}') { pos++; return out }
            while (true) {
                skipWs()
                if (s[pos] != '"') error("키는 문자열이어야 함")
                val k = str()
                skipWs()
                if (s[pos++] != ':') error("':' 없음")
                out[k] = value()
                skipWs()
                when (s[pos++]) {
                    ',' -> {}
                    '}' -> return out
                    else -> error("객체 형식 오류")
                }
            }
        }
    }
}
