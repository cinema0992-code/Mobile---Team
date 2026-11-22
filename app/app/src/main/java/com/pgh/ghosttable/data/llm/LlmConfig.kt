package com.pgh.ghosttable.data.llm

import java.util.Properties

/** assets/llm.properties 의 내용 (키가 비어 있으면 null → LLM 없이 미리 써 둔 문장만 쓴다) */
data class LlmConfig(val apiKey: String, val model: String?, val effort: String?) {
    companion object {
        /** 순수 함수: 설정 글 → 설정. 키가 없거나 비었거나 예시 값 그대로면 null */
        fun parse(content: String): LlmConfig? {
            val p = Properties()
            try {
                p.load(content.reader())
            } catch (e: Exception) {
                return null
            }
            val key = p.getProperty("LLM_API_KEY")?.trim().orEmpty()
            if (key.isEmpty() || key.startsWith("여기에") || key.contains("YOUR_KEY", ignoreCase = true)) return null
            return LlmConfig(
                apiKey = key,
                model = p.getProperty("LLM_MODEL")?.trim()?.ifEmpty { null },
                effort = p.getProperty("LLM_EFFORT")?.trim()?.ifEmpty { null }
            )
        }
    }
}
