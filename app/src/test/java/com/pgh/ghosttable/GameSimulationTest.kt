package com.pgh.ghosttable

import com.pgh.ghosttable.data.Gender
import com.pgh.ghosttable.data.Grade
import com.pgh.ghosttable.data.Kind
import com.pgh.ghosttable.data.Player
import com.pgh.ghosttable.data.Rules
import com.pgh.ghosttable.data.Team
import com.pgh.ghosttable.data.game.Augment
import com.pgh.ghosttable.data.game.AugmentRepo
import com.pgh.ghosttable.data.game.GameEngine
import com.pgh.ghosttable.data.game.Phase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 한 판 완주 시뮬레이션 — 6인판을 여러 번 끝까지 돌려서
 * 진행 루프(대표 선출 → 밤 → 아침 → 낮 → 투표 → 방출)가 멈추지 않고 승패가 나는지 확인한다.
 * 사람 플레이어(0번)는 아무것도 하지 않고, 나머지 5명은 봇이 결정한다.
 */
class GameSimulationTest {

    @Before
    fun setUp() {
        // augments.json 과 같은 6종 (테스트 환경에서는 JSON 파서 대신 직접 넣음)
        AugmentRepo.use(
            listOf(
                Augment("energy_drink", "에너지 드링크", Grade.COMMON, Augment.Uses.ONCE, Augment.Timing.NIGHT, 6, false, ""),
                Augment("silencer_shoes", "소음기 신발", Grade.COMMON, Augment.Uses.ONCE, Augment.Timing.NIGHT, 5, false, ""),
                Augment("door_cctv", "현관 CCTV", Grade.COMMON, Augment.Uses.PERSIST, Augment.Timing.PASSIVE, 5, false, ""),
                Augment("firewall", "방화벽", Grade.RARE, Augment.Uses.ONCE, Augment.Timing.NIGHT, 3, false, ""),
                Augment("double_vote", "이중 투표권", Grade.RARE, Augment.Uses.ONCE, Augment.Timing.VOTE, 0, false, ""),
                Augment("bribe", "매수", Grade.SPECIAL, Augment.Uses.ONCE, Augment.Timing.VOTE, 0, true, ""),
            )
        )
    }

    private fun players(n: Int) = (0 until n).map { i ->
        Player("P$i", if (i % 2 == 0) Gender.MALE else Gender.FEMALE, if (i == 0) Kind.ME else Kind.AI)
    }

    @Test
    fun `6인판 역할 구성은 기획서 표대로 - 로봇 2 · 특수 3 · 일반 1`() {
        repeat(50) {
            val (seats, _) = Rules.assign(players(6), null)
            assertEquals(2, seats.count { it.isMafia })
            assertEquals(0, seats.count { it.isZealot })
            assertEquals(1, seats.count { it.job == "일반 거주민" })
            assertEquals(setOf("해커", "고스트"), seats.filter { it.isMafia }.map { it.job }.toSet())
        }
    }

    @Test
    fun `6인판 한 판이 끝까지 진행되고 승패가 난다`() {
        var citizenWins = 0
        var mafiaWins = 0
        repeat(300) { round ->
            val (seats, me) = Rules.assign(players(6), null)
            val g = GameEngine(seats, me, seed = round.toLong())
            g.start()
            var steps = 0
            while (g.phase != Phase.END && steps < 200) {
                g.endPhase()
                steps++
            }
            assertEquals("${round}번째 판이 끝나지 않음", Phase.END, g.phase)
            assertNotNull(g.winner)
            // 승리 조건 검증
            val mafia = g.aliveList().count { g.seats[it].isMafia }
            val citizen = g.aliveList().count { !g.seats[it].isMafia }
            if (g.winner == Team.CITIZEN) { assertEquals(0, mafia); citizenWins++ }
            else { assertTrue(mafia >= citizen); mafiaWins++ }
        }
        println("300판 결과 — 시민 승 $citizenWins · 마피아 승 $mafiaWins")
        assertTrue(citizenWins > 0 && mafiaWins > 0)   // 한쪽만 이기는 버그가 없는지
    }
}
