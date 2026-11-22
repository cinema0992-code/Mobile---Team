package com.pgh.ghosttable.data.llm

import com.pgh.ghosttable.data.game.Channel
import com.pgh.ghosttable.data.game.GameEngine
import com.pgh.ghosttable.data.game.Msg
import com.pgh.ghosttable.data.game.Phase
import kotlin.random.Random

/**
 * AI 플레이어의 채팅을 정한다 (방장 기기에서만 쓴다). LLM 에게 부탁해서 말을 만든다.
 * 미리 써 둔 샘플 대사(GameData)는 어떤 경우에도 쓰지 않는다. LLM 을 못 쓰는 상태(키 없음 · 오류로 꺼짐/쉼 · 호출 상한)이거나
 * 응답을 기다리는 중이거나 글이 필터에 걸리면 그 차례는 조용히 건너뛴다. 게임 진행은 LLM 과 무관하게 계속된다.
 *
 *  - 경찰 AI 의 조사 결과 공개만은 사실과 어긋나면 안 되므로 항상 규칙(Bots)이 만든 문장을 쓴다.
 *  - 사망자 채팅은 AI 가 하지 않는다.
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
    private val log: (String) -> Unit = {},
    private val random: Random = Random.Default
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

    // 단계(일차+단계)가 바뀔 때마다 그 시점의 채팅 길이를 기억해서, 지난 단계의 대화를 프롬프트에서 뺀다
    private var sceneKey = ""
    private var publicStart = 0
    private var mafiaStart = 0

    /** 새 단계가 시작될 때 부른다 (그 단계의 첫 사람 발언도 프롬프트에 들어가도록) */
    fun onPhaseStart(g: GameEngine) = syncScene(g)

    private fun syncScene(g: GameEngine) {
        val key = "${g.day}/${g.phase}"
        if (key != sceneKey) {
            sceneKey = key
            publicStart = g.publicMsgs.size
            mafiaStart = g.mafiaMsgs.size
        }
    }

    /** 지금 LLM 을 쓸 수 있는 상태인가 (키가 있고 꺼지지 않았다) */
    val active get() = client != null && !disabled

    /** 화면이 닫히면 부른다. 아직 돌아오지 않은 응답은 버린다 */
    fun cancel() {
        cancelled = true
    }

    /** LLM 을 쓸 수 있는 상태인가 (동시 호출 수는 따지지 않는다) */
    private fun llmReady() = client != null && !disabled && !cancelled && calls < maxCalls && now() >= pausedUntil

    private fun busy(maxInFlight: Int) = inFlight >= maxInFlight

    // ---------------- 낮 토론 · 대표 후보 토론 ----------------
    fun talkDay(g: GameEngine) {
        if (!g.phase.isTalk) return
        syncScene(g)
        // 경찰 주장 대기 중이면 규칙 문장 (사실과 어긋나면 안 된다)
        if (g.bots.hasPendingClaim()) return emitClaim(g)
        if (!llmReady()) return   // LLM 을 못 쓰면 조용히 둔다 (샘플 대사는 쓰지 않는다)
        if (busy(1)) return
        val speaker = pickFresh(g, Channel.PUBLIC) { g.bots.pickDaySpeaker() } ?: return
        val moves = if (g.phase == Phase.REP_TALK) ChatPrompts.REP_MOVES else ChatPrompts.DAY_MOVES
        val req = ChatPrompts.day(g, speaker, g.bots.suspectOf(speaker), moves[random.nextInt(moves.size)], publicStart)
        ask(g, speaker, Channel.PUBLIC, req)
    }

    // ---------------- 밤 마피아 채팅 ----------------
    fun talkMafia(g: GameEngine) {
        if (g.phase != Phase.NIGHT) return
        syncScene(g)
        if (!llmReady()) return
        if (busy(1)) return
        val speaker = pickFresh(g, Channel.MAFIA) { g.bots.pickMafiaSpeaker() } ?: return
        val req = ChatPrompts.mafia(g, speaker, g.bots.suspectOf(speaker), ChatPrompts.MAFIA_MOVES[random.nextInt(ChatPrompts.MAFIA_MOVES.size)], mafiaStart)
        ask(g, speaker, Channel.MAFIA, req)
    }

    // ---------------- 사람의 말에 대한 대답 ----------------
    /** humanSeat 번 사람이 공개 채팅에 text 를 말했다 */
    fun replyTo(g: GameEngine, humanSeat: Int, text: String) {
        if (!g.phase.isTalk) return
        syncScene(g)
        if (!llmReady()) return
        if (busy(2)) return
        val speaker = pickFresh(g, Channel.PUBLIC) { g.bots.pickReplySpeaker() } ?: return
        val req = ChatPrompts.reply(g, speaker, g.bots.suspectOf(speaker), humanSeat, text, minOf(publicStart, g.publicMsgs.size - 1))
        ask(g, speaker, Channel.PUBLIC, req)
    }

    // ---------------- 공통 ----------------

    /** 방금 말한 AI 가 또 걸리지 않게 몇 번 다시 뽑는다 (두 명만 주고받는 현상 방지). 끝내 안 되면 마지막 후보를 쓴다 */
    private fun pickFresh(g: GameEngine, channel: Channel, pick: () -> Int?): Int? {
        val recent = (if (channel == Channel.MAFIA) g.mafiaMsgs else g.publicMsgs).takeLast(2).map { it.who }
        var s = pick() ?: return null
        repeat(4) { if (s in recent) s = pick() ?: return s }
        return s
    }

    /** 경찰 AI 의 조사 결과 공개 (규칙이 만든 사실 문장) */
    private fun emitClaim(g: GameEngine) {
        if (cancelled) return
        g.bots.popClaim()?.let { emit(Channel.PUBLIC, it) }
    }

    private fun ask(g: GameEngine, speaker: Int, channel: Channel, req: LlmRequest) {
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
                    val text = ChatPrompts.sanitize(result.text, g.seats[speaker].nick, g.chatLimit(speaker), hideTeam = channel == Channel.PUBLIC && g.seats[speaker].isMafia,
                        deadNicks = g.seats.indices.filter { !g.alive(it) }.map { g.seats[it].nick },
                        day = g.day)
                    when {
                        !sameScene() -> {}                                     // 낡은 말은 버린다
                        text == null -> {                                       // 쓸 수 없는 글 → 버린다 (고정 문장으로 대신하지 않는다)
                            log("LLM 글 거절: ${result.text.take(60).replace('\n', ' ')}")
                        }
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
