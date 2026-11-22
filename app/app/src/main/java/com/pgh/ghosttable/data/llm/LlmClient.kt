package com.pgh.ghosttable.data.llm

import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** LLM 에게 보내는 요청: 규칙(system) + 상황(user) → 한 줄 대답 */
data class LlmRequest(val system: String, val user: String)

/** LLM 응답 결과. 실패해도 게임은 멈추지 않고 미리 써 둔 문장으로 대신한다 */
sealed class LlmResult {
    data class Ok(val text: String) : LlmResult()

    /**
     * 실패. fatal 이면 다시 시도해도 소용없는 오류(키 오류 · 요청 형식 오류 · 잔액/한도)라서
     * 이번 게임 동안 LLM 을 끈다. fatal 이 아니면(과부하 · 시간 초과 · 네트워크) 잠깐 쉬었다가 다시 시도한다.
     */
    data class Fail(val reason: String, val fatal: Boolean) : LlmResult()
}

/**
 * LLM 호출 통로. 어떤 회사의 모델이든 이 인터페이스만 맞추면 바꿔 끼울 수 있다.
 * callback 은 post 로 넘겨 준 곳(안드로이드에서는 메인 스레드)에서 불린다.
 */
interface LlmClient {
    fun complete(request: LlmRequest, callback: (LlmResult) -> Unit)
}

/** HTTP 통신만 맡는 부분 (테스트에서는 가짜로 바꾼다) */
interface HttpTransport {
    class Response(val code: Int, val body: String)

    /** 네트워크 오류 · 시간 초과면 IOException 을 던진다 */
    @Throws(java.io.IOException::class)
    fun post(url: String, headers: Map<String, String>, body: String, connectTimeoutMs: Int, readTimeoutMs: Int): Response
}

/**
 * Anthropic Claude Messages API (POST https://api.anthropic.com/v1/messages) 로 짧은 대사를 받아 온다.
 *
 * 확인한 공식 문서 기준 (2026-11):
 *  - 헤더: x-api-key (Authorization: Bearer 의 예전 방식 대체 — 여전히 지원), anthropic-version, content-type
 *  - Claude Haiku 5.5: 모델 ID `claude-haiku-5-5`, temperature / top_p / top_k 는 보내지 않는다(400), 마지막 턴이 assistant 면 400,
 *    사고(thinking)는 기본 적응형이고 사고 토큰도 max_tokens 에 포함되므로 max_tokens 를 넉넉히 둔다. 사고량은 output_config.effort 로 조절.
 *  - 응답 content 는 블록 배열이라 type == "text" 인 것만 모은다 (맨 앞에 thinking 블록이 올 수 있음).
 *  - stop_reason == "refusal" 이면 거부된 것 (서버 쪽 대체 없음).
 */
class AnthropicClient(
    private val apiKey: String,
    private val model: String = DEFAULT_MODEL,
    private val effort: String = DEFAULT_EFFORT,
    private val transport: HttpTransport,
    private val post: (() -> Unit) -> Unit,
    private val executor: ExecutorService = defaultExecutor,
    private val endpoint: String = ENDPOINT,
    private val log: (String) -> Unit = {}
) : LlmClient {

    companion object {
        const val ENDPOINT = "https://api.anthropic.com/v1/messages"
        const val DEFAULT_MODEL = "claude-haiku-5-5"
        const val DEFAULT_EFFORT = "low"
        const val API_VERSION = "2026-10-21"
        const val MAX_TOKENS = 600          // 사고 토큰도 포함되므로 짧은 대사라도 넉넉하게 (실제 사용한 만큼만 과금)
        const val CONNECT_TIMEOUT_MS = 5_000
        const val READ_TIMEOUT_MS = 12_000

        private val defaultExecutor: ExecutorService = Executors.newFixedThreadPool(2) { r ->
            Thread(r, "llm-client").apply { isDaemon = true }
        }
    }

    internal fun buildBody(req: LlmRequest): String {
        val sb = StringBuilder()
        sb.append("{\"model\":").append(MiniJson.quote(model))
        sb.append(",\"max_tokens\":").append(MAX_TOKENS)
        sb.append(",\"system\":").append(MiniJson.quote(req.system))
        sb.append(",\"messages\":[{\"role\":\"user\",\"content\":").append(MiniJson.quote(req.user)).append("}]")
        if (effort.isNotBlank()) sb.append(",\"output_config\":{\"effort\":").append(MiniJson.quote(effort)).append("}")
        sb.append("}")
        return sb.toString()
    }

    override fun complete(request: LlmRequest, callback: (LlmResult) -> Unit) {
        val body = buildBody(request)
        executor.execute {
            val result = try {
                val headers = mapOf(
                    "x-api-key" to apiKey,
                    "anthropic-version" to API_VERSION,
                    "content-type" to "application/json"
                )
                val res = transport.post(endpoint, headers, body, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS)
                parseResponse(res.code, res.body)
            } catch (e: java.io.IOException) {
                LlmResult.Fail("네트워크 오류: ${e.javaClass.simpleName}", fatal = false)
            } catch (e: RuntimeException) {
                LlmResult.Fail("예상 밖의 오류: ${e.javaClass.simpleName}", fatal = false)
            }
            if (result is LlmResult.Fail) log("LLM 실패 — ${result.reason}")
            post { callback(result) }
        }
    }

    internal fun parseResponse(code: Int, body: String): LlmResult {
        val json = MiniJson.parse(body) as? Map<*, *>
        if (code != 200) {
            val err = (json?.get("error") as? Map<*, *>)
            val type = err?.get("type") as? String ?: "unknown"
            // 키 오류(401/403) · 요청 형식 오류(400/404/413) · 한도/잔액(402) 는 다시 해도 같은 결과.
            // 429(속도 제한) · 500 · 529(과부하) 는 잠시 뒤 다시 시도할 수 있다.
            // 단 429 중 '월 한도 도달' 은 retry-after 가 없고 계속 실패하는데, 연속 실패 차단(BotTalker)이 막아 준다.
            val fatal = code in listOf(400, 401, 402, 403, 404, 413)
            return LlmResult.Fail("HTTP $code $type", fatal)
        }
        if (json == null) return LlmResult.Fail("응답을 읽을 수 없음", fatal = false)
        val stop = json["stop_reason"] as? String
        if (stop == "refusal") return LlmResult.Fail("모델이 거부함", fatal = false)
        val blocks = json["content"] as? List<*> ?: return LlmResult.Fail("content 없음", fatal = false)
        val text = blocks
            .mapNotNull { it as? Map<*, *> }
            .filter { it["type"] == "text" }
            .joinToString("") { it["text"] as? String ?: "" }
            .trim()
        if (text.isEmpty()) {
            return LlmResult.Fail(if (stop == "max_tokens") "토큰 부족(사고에 소진)" else "빈 응답", fatal = false)
        }
        return LlmResult.Ok(text)
    }
}
