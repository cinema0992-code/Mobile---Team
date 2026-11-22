package com.pgh.ghosttable.data.llm

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log

/** 방장 기기에서 LLM 클라이언트를 만든다. 설정 파일이 없거나 키가 없으면 null (게임은 그대로 동작) */
object LlmFactory {
    private const val TAG = "LlmFactory"
    private const val FILE = "llm.properties"

    fun create(context: Context): LlmClient? {
        val text = try {
            context.applicationContext.assets.open(FILE).bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (e: Exception) {
            Log.i(TAG, "$FILE 없음 → AI 대사는 미리 써 둔 문장으로 진행")
            return null
        }
        val cfg = LlmConfig.parse(text) ?: run {
            Log.i(TAG, "LLM_API_KEY 비어 있음 → AI 대사는 미리 써 둔 문장으로 진행")
            return null
        }
        val main = Handler(Looper.getMainLooper())
        // 키는 로그에 절대 남기지 않는다
        return AnthropicClient(
            apiKey = cfg.apiKey,
            model = cfg.model ?: AnthropicClient.DEFAULT_MODEL,
            effort = cfg.effort ?: AnthropicClient.DEFAULT_EFFORT,
            transport = UrlConnectionTransport(),
            post = { r -> main.post { r() } },
            log = { Log.w(TAG, it) }
        )
    }
}
