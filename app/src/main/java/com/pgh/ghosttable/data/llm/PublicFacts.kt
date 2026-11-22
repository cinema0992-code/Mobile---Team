package com.pgh.ghosttable.data.llm

import com.pgh.ghosttable.data.game.GameEngine
import com.pgh.ghosttable.data.game.Notice
import com.pgh.ghosttable.data.game.Phase

/**
 * 지금까지 '모두에게 공개된' 게임 사건을 짧은 문장 목록으로 만든다 (순수 Kotlin).
 * 공개 공지(Notice)만 쓰므로 비밀 정보(직업·진영·밤 행동)는 들어가지 않는다.
 * AI 가 "어젯밤 누가 죽었다", "누가 방출됐다" 같은 말을 지어내지 않고 실제 사건을 근거로 말하게 하려는 것.
 */
object PublicFacts {

    const val MAX_LINES = 14

    private fun ord(n: Int) = when (n) { 1 -> "첫"; 2 -> "두"; 3 -> "세"; 4 -> "네"; else -> "$n" }

    fun lines(g: GameEngine): List<String> {
        val out = mutableListOf<String>()
        var day = 1
        var phase: Phase? = null
        var nights = 0   // 밤 결과(사망/무사망 공지) 번호. 밤 결과 공지는 아침 단계가 시작되기 전에 쌓여서 '일차'로 적으면 어긋난다
        fun nick(i: Int) = g.seats.getOrNull(i)?.nick ?: "?"

        for (m in g.publicMsgs) {
            val n = m.notice ?: continue
            when (n) {
                is Notice.PhaseStart -> { day = n.day; phase = n.phase }
                is Notice.Broadcast -> out += "게임 시작: 로봇 ${n.robots}명이 주민 사이에 숨어 있다"
                is Notice.RepElected -> out += "${nick(n.who)} 이(가) 구역 대표로 뽑혔다 (투표 2표)"
                is Notice.Death -> { nights++; out += "${ord(nights)} 번째 밤의 결과: ${nick(n.who)} 이(가) 사망했다" }
                is Notice.NoDeath -> { nights++; out += "${ord(nights)} 번째 밤의 결과: 아무도 죽지 않았다" }
                is Notice.Ejected -> out += "${day}일차 낮 투표: ${nick(n.who)} 이(가) 방출됐다 — 판독 결과 ${if (n.robot) "로봇" else "인간"}"
                is Notice.NoEjection -> out += "${day}일차 낮 투표: 동률이거나 표가 없어 아무도 방출되지 않았다"
                is Notice.DogTag -> out += "${nick(n.who)} 의 직업은 퇴역 군인이었다 (사망 후 공개)"
                is Notice.Scoop -> out += "${ord(nights)} 번째 밤 뒤 특종 보도: ${nick(n.target)} 관련 소식이 공개됐다"
                else -> {}
            }
        }
        // 가장 최근 투표의 득표수 (투표는 익명이라 누가 누구에게 던졌는지는 아무도 모른다)
        g.lastEject?.let { e ->
            val parts = e.tally.indices.filter { e.tally[it] > 0 }.sortedByDescending { e.tally[it] }.joinToString(", ") { "${nick(it)} ${e.tally[it]}표" }
            if (parts.isNotEmpty()) out += "가장 최근 투표 득표: $parts (기권 ${e.abstain})"
        }
        return out.takeLast(MAX_LINES)
    }
}
