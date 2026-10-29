package com.pgh.ghosttable

import com.pgh.ghosttable.data.Gender
import com.pgh.ghosttable.data.Kind
import com.pgh.ghosttable.data.Player
import com.pgh.ghosttable.data.Seat
import com.pgh.ghosttable.data.Team
import com.pgh.ghosttable.data.game.ActionType
import com.pgh.ghosttable.data.game.AugmentId
import com.pgh.ghosttable.data.game.NightAction
import com.pgh.ghosttable.data.game.NightResolver
import com.pgh.ghosttable.data.game.PoliceVerdict
import com.pgh.ghosttable.data.game.SaveReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * 밤 판정 단위 테스트 — 기획서 2-1 판정 순서가 지켜지는지 확인한다.
 * 6인판 기본 좌석: 0 경찰 · 1 의사 · 2 퇴역 군인 · 3 드론 · 4 마피아 해커 · 5 고스트
 */
class NightResolverTest {

    private fun seat(job: String, team: Team = Team.CITIZEN, alive: Boolean = true) =
        Seat(Player(job, Gender.MALE, Kind.AI), team, job, "닉-$job", alive)

    private val seats = listOf(
        seat("경찰"), seat("의사"), seat("퇴역 군인"), seat("드론 오퍼레이터"),
        seat("해커", Team.MAFIA), seat("고스트", Team.MAFIA)
    )

    private fun resolve(
        actions: Map<Int, NightAction> = emptyMap(),
        kills: Map<Int, Int> = emptyMap(),
        active: Map<Int, Set<String>> = emptyMap(),
        shield: Set<Int> = setOf(2)
    ) = NightResolver.resolve(NightResolver.Input(seats, actions, kills, active, emptyMap(), shield), Random(1))

    @Test
    fun `킬 투표 대상이 죽는다`() {
        val r = resolve(kills = mapOf(4 to 0, 5 to 0))
        assertEquals(0, r.killed)
    }

    @Test
    fun `의사가 보호한 대상은 킬이 무효`() {
        val r = resolve(actions = mapOf(1 to NightAction(ActionType.PROTECT, 0)), kills = mapOf(4 to 0, 5 to 0))
        assertNull(r.killed)
        assertEquals(SaveReason.PROTECT, r.savedBy)
    }

    @Test
    fun `재밍당한 의사의 보호는 무효 - 1단계가 2단계보다 먼저`() {
        val r = resolve(
            actions = mapOf(4 to NightAction(ActionType.JAM, 1), 1 to NightAction(ActionType.PROTECT, 0)),
            kills = mapOf(4 to 0, 5 to 0)
        )
        assertEquals(0, r.killed)
        assertTrue(1 in r.jammed)
    }

    @Test
    fun `의사는 자기 자신을 보호할 수 없다`() {
        val r = resolve(actions = mapOf(1 to NightAction(ActionType.PROTECT, 1)), kills = mapOf(4 to 1, 5 to 1))
        assertEquals(1, r.killed)
    }

    @Test
    fun `퇴역 군인은 공격 1회를 버틴다`() {
        val r = resolve(kills = mapOf(4 to 2, 5 to 2))
        assertNull(r.killed)
        assertEquals(SaveReason.VETERAN, r.savedBy)
        assertEquals(2, r.shieldUsed)
        // 방어가 소모된 뒤에는 죽는다
        val r2 = resolve(kills = mapOf(4 to 2, 5 to 2), shield = emptySet())
        assertEquals(2, r2.killed)
    }

    @Test
    fun `방화벽 증강은 공격 1회 무효`() {
        val r = resolve(kills = mapOf(4 to 3, 5 to 3), active = mapOf(3 to setOf(AugmentId.FIREWALL)))
        assertNull(r.killed)
        assertEquals(SaveReason.FIREWALL, r.savedBy)
    }

    @Test
    fun `경찰 조사 - 로봇은 로봇, 퇴역 군인은 수상함`() {
        val r = resolve(actions = mapOf(0 to NightAction(ActionType.INVESTIGATE, 4)))
        assertEquals(4 to PoliceVerdict.ROBOT, r.police[0])
        val r2 = resolve(actions = mapOf(0 to NightAction(ActionType.INVESTIGATE, 2)))
        assertEquals(2 to PoliceVerdict.SUSPICIOUS, r2.police[0])
    }

    @Test
    fun `광신도는 경찰 조사에 인간으로 나온다`() {
        val withZealot = seats.toMutableList().also { it[3] = seat("광신도", Team.MAFIA) }
        val r = NightResolver.resolve(
            NightResolver.Input(withZealot, mapOf(0 to NightAction(ActionType.INVESTIGATE, 3)), emptyMap(), emptyMap(), emptyMap(), emptySet()),
            Random(1)
        )
        assertEquals(3 to PoliceVerdict.HUMAN, r.police[0])
    }

    @Test
    fun `드론은 감시한 집의 방문자를 본다`() {
        val r = resolve(actions = mapOf(3 to NightAction(ActionType.WATCH, 0)), kills = mapOf(4 to 0, 5 to 0))
        val (target, visitors) = r.drone.getValue(3)
        assertEquals(0, target)
        assertEquals(listOf(r.executor), visitors)
    }

    @Test
    fun `고스트가 위조한 사람은 드론에 안 찍힌다`() {
        // 고스트(5)가 해커(4)를 위조, 해커만 킬 투표 → 집행자 = 해커
        val r = resolve(
            actions = mapOf(5 to NightAction(ActionType.FORGE, 4), 3 to NightAction(ActionType.WATCH, 0)),
            kills = mapOf(4 to 0)
        )
        assertEquals(4, r.executor)
        assertTrue(r.drone.getValue(3).second.isEmpty())
    }

    @Test
    fun `소음기 신발을 쓰면 방문 흔적이 남지 않는다`() {
        val r = resolve(kills = mapOf(4 to 0), active = mapOf(4 to setOf(AugmentId.SILENCER)))
        assertEquals(0, r.killed)
        assertNull(r.homeVisitCount[0])
    }

    @Test
    fun `재밍당한 마피아의 킬 투표는 무효`() {
        // 시민 해커 대신 마피아 해커(4)가 고스트(5)를 재밍하는 경우는 없으므로, 좌석 3을 시민 해커로 바꿔 테스트
        val withHacker = seats.toMutableList().also { it[3] = seat("해커") }
        val r = NightResolver.resolve(
            NightResolver.Input(withHacker, mapOf(3 to NightAction(ActionType.JAM, 5)), mapOf(5 to 0), emptyMap(), emptyMap(), emptySet()),
            Random(1)
        )
        assertNull(r.attackTarget)
        assertNull(r.killed)
    }

    @Test
    fun `같은 시드면 같은 결과 - 동률 킬 투표 재현`() {
        val a = resolve(kills = mapOf(4 to 0, 5 to 1))
        val b = resolve(kills = mapOf(4 to 0, 5 to 1))
        assertEquals(a.killed, b.killed)
        assertEquals(a.executor, b.executor)
    }

    // ---------------- 증강 (1차 20종 중 판정에 들어가는 것) ----------------

    @Test
    fun `재머 지뢰 - 내 집에 온 마피아를 무력화하면 킬이 무효`() {
        // 해커(4)만 의사(1) 킬 투표, 의사는 재머 지뢰 사용
        val r = resolve(kills = mapOf(4 to 1), active = mapOf(1 to setOf(AugmentId.JAMMER_MINE)))
        assertEquals(4, r.mineVictims[1])
        assertTrue(4 in r.jammed)
        assertNull(r.killed)
    }

    @Test
    fun `위장 커튼 - 내 집 방문 기록이 지워져 드론에도 안 찍힌다`() {
        val r = resolve(
            actions = mapOf(0 to NightAction(ActionType.INVESTIGATE, 1), 3 to NightAction(ActionType.WATCH, 1)),
            active = mapOf(1 to setOf(AugmentId.CURTAIN))
        )
        assertNull(r.homeVisitCount[1])
        assertTrue(r.drone.getValue(3).second.isEmpty())
    }

    @Test
    fun `흔적 청소 - 고스트가 지정한 집의 기록 삭제`() {
        val r = NightResolver.resolve(
            NightResolver.Input(
                seats, mapOf(3 to NightAction(ActionType.WATCH, 0)), mapOf(4 to 0, 5 to 0),
                mapOf(5 to setOf(AugmentId.TRACE_WIPE)), emptyMap(), emptySet(), augmentTargets = mapOf(5 to 0)
            ),
            Random(1)
        )
        assertEquals(0, r.killed)                    // 킬은 그대로
        assertNull(r.homeVisitCount[0])              // 하지만 흔적은 없다
        assertTrue(r.drone.getValue(3).second.isEmpty())
    }

    @Test
    fun `소형 드론 - 드론 오퍼레이터는 내 집 방문자를 본다`() {
        val r = NightResolver.resolve(
            NightResolver.Input(
                seats, mapOf(0 to NightAction(ActionType.INVESTIGATE, 3)), emptyMap(),
                emptyMap(), mapOf(3 to setOf(AugmentId.MINI_DRONE)), emptySet()
            ),
            Random(1)
        )
        assertEquals(listOf(0), r.homeWatch[3])
    }
}
