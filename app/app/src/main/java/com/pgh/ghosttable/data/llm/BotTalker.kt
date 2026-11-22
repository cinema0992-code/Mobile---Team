package com.pgh.ghosttable.data.llm

import com.pgh.ghosttable.data.game.Channel
import com.pgh.ghosttable.data.game.GameEngine
import com.pgh.ghosttable.data.game.Msg
import com.pgh.ghosttable.data.game.Phase

/**
 * AI 플레이어의 채팅을 정한다 (방장 기기에서만 쓴다). LLM 이 있으면 LLM 에게 부탁하고,
 * 없거나 실패하면 미리 써 둔 문장(Bots)으로 대신한다. 게임은 LLM 이 없어도/실패해도 절대 멈추지 않는다.
 *
 *  - 경찰 AI 의 조사 결과 주장은 사실과 어긋나면 안 되므로 항상 규칙 기반 문장을 쓴다.
 *  - 사망자 채팅은 미리 써 둔 문장만 쓴다 (비용 절약).
 *  - 비용 제한: 한 판 최대 [maxCalls] 번 · 동시에 최대 1~2번만 호출.
 *  - 실패 대응: 키/요청 오류(fatal)면 이번 판은 LLM 을 끈다. 그 밖의 실패는 5초, 3번 연속이면 60초 쉰다.
 *
 * 모든 함수와 콜백은 메인 스레드에서 부른다는 전제다 (동기화 장치 없음).
 * emit: 완성된 AI 대사를 채팅에 올리는 일 (화면이 맡는다: postBot + 서버 반영 + 다시 그리기)
 */
class BotTalker(
    private val client: LlmClient?,
    private val emit: (Channel, Msg) -> Unit,
    private val now: () -> Long = { System.currentTimeMillis() },
    private val maxCalls: Int = DEFAULT_MAX_CALLS,
    private val log: (String) -> Unit = {}
) {
    companion object {
        const val DEFAULT_MAX_CALLS = 80
        private const val SHORT_PAUSE_MS = 5_000L
        private const val LONG_PAUSE_MS = 60_000L
        private const val DUP_WINDOW = 6
    }

    var calls = 0
        private set
    private var inFlight = 0
    private var pausedUntil = 0L
    private var failStreak = 0
    private var disabled = false
    private var cancelled = false

    /** 지금 LLM 을 쓸 수 있는 상태인가 (키가 있고 꺼지지 않았다) */
    val active get() = client != null && !disabled

    /** 화면이 닫히면 부른다. 아직 돌아오지 않은 응답은 버린다 */
    fun cancel() {
        cancelled = true
    }

    private fun canCall(maxInFlight: Int) =
        client != null && !disabled && !cancelled && calls < maxCalls && inFlight < maxInFlight && now() >= pausedUntil

    // ---------------- 낮 토론 · 대표 후보 토론 ----------------
    fun talkDay(g: GameEngine) {
        if (!g.phase.isTalk) return
        // 경찰 주장 대기 중이면 규칙 문장 (사실과 어긋나면 안 된다)
        if (g.bots.hasPendingClaim() || !canCall(1)) return canned(Channel.PUBLIC, g.bots.dayChatter())
        val speaker = g.bots.pickDaySpeaker() ?: return
        val req = ChatPrompts.day(g, speaker, g.bots.suspectOf(speaker))
        ask(g, speaker, Channel.PUBLIC, req) { g.bots.dayChatter() }
    }

    // ---------------- 밤 마피아 채팅 ----------------
    fun talkMafia(g: GameEngine) {
        if (g.phase != Phase.NIGHT) return
        if (!canCall(1)) return canned(Channel.MAFIA, g.bots.mafiaChatter())
        val speaker = g.bots.pickMafiaSpeaker() ?: return
        val req = ChatPrompts.mafia(g, speaker, g.bots.suspectOf(speaker))
        ask(g, speaker, Channel.MAFIA, req) { g.bots.mafiaChatter() }
    }

    // ---------------- 사람의 말에 대한 대답 ----------------
    /** humanSeat 번 사람이 공개 채팅에 text 를 말했다 */
    fun replyTo(g: GameEngine, humanSeat: Int, text: String) {
        if (!g.phase.isTalk) return
        val toNick = g.seats[humanSeat].nick
        if (!canCall(2)) return canned(Channel.PUBLIC, g.bots.reply(toNick))
        val speaker = g.bots.pickReplySpeaker() ?: return
        val req = ChatPrompts.reply(g, speaker, g.bots.suspectOf(speaker), humanSeat, text)
        ask(g, speaker, Channel.PUBLIC, req) { g.bots.reply(toNick) }
    }

    // ---------------- 공통 ----------------

    private fun canned(channel: Channel, m: Msg?) {
        if (!cancelled && m != null) emit(channel, m)
    }

    private fun ask(g: GameEngine, speaker: Int, channel: Channel, req: LlmRequest, fallback: () -> Msg?) {
        val phase = g.phase
        val day = g.day
        // 응답이 돌아왔을 때도 같은 장면인가 (단계가 넘어갔거나 그 AI 가 죽었다면 낡은 말이다)
        fun sameScene() = !cancelled && g.phase == phase && g.day == day && g.alive(speaker)

        calls++
        inFlight++
        client!!.complete(req) { result ->
            inFlight--
            if (cancelled) return@complete
            when (result) {
                is LlmResult.Ok -> {
                    failStreak = 0
                    val text = ChatPrompts.sanitize(result.text, g.seats[speaker].nick, g.chatLimit(speaker))
                    when {
                        !sameScene() -> {}                                     // 낡은 말은 버린다
                        text == null -> canned(channel, fallback())             // 쓸 수 없는 글 → 미리 써 둔 문장
                        isDuplicate(g, channel, text) -> {}                     // 방금 한 말과 같으면 버린다
                        else -> emit(channel, Msg(speaker, text))
                    }
                }
                is LlmResult.Fail -> {
                    failStreak++
                    when {
                        result.fatal -> {
                            disabled = true
                            log("LLM 사용 중지(이번 판): ${result.reason}")
                        }
                        failStreak >= 3 -> {
                            pausedUntil = now() + LONG_PAUSE_MS
                            failStreak = 0
                        }
                        else -> pausedUntil = now() + SHORT_PAUSE_MS
                    }
                    if (sameScene()) canned(channel, fallback())
                }
            }
        }
    }

    private fun isDuplicate(g: GameEngine, channel: Channel, text: String): Boolean {
        val recent = (if (channel == Channel.MAFIA) g.mafiaMsgs else g.publicMsgs).takeLast(DUP_WINDOW)
        val norm = text.replace(" ", "")
        return recent.any { it.text.replace(" ", "") == norm }
    }
}
