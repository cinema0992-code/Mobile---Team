package com.pgh.ghosttable.data.game

import com.pgh.ghosttable.data.Seat
import kotlin.random.Random

/**
 * 밤 판정 모듈 — 기획서 「2-1 밤 판정 우선순위」 그대로.
 *   ① 트랩·재밍 → ② 보호 → ③ 킬 집계 → ④ 위조 → ⑤ 조사·기록 → ⑥ 예약·공지
 *
 * 화면·DB와 상관없는 순수 함수다: 같은 입력 + 같은 시드면 항상 같은 결과.
 * 그래서 단위 테스트(test/NightResolverTest.kt)로 검증할 수 있고, 나중에 서버로 그대로 옮길 수 있다.
 */
object NightResolver {

    data class Input(
        val seats: List<Seat>,
        val actions: Map<Int, NightAction>,          // 행동한 사람 → 능력
        val killVotes: Map<Int, Int>,                // 킬 투표한 마피아 → 대상
        val activeAugments: Map<Int, Set<String>>,   // 이번 밤 사용한 1회성 증강
        val passiveAugments: Map<Int, Set<String>>,  // 보유 중인 지속 증강
        val veteranShield: Set<Int>,                 // 방어가 남아 있는 퇴역 군인
        val augmentTargets: Map<Int, Int> = emptyMap()   // 대상을 고르는 증강(흔적 청소)의 대상 집
    )

    data class Result(
        val jammed: Set<Int>,
        val attackTarget: Int?,
        val executor: Int?,
        val killed: Int?,
        val savedBy: SaveReason?,
        val visits: List<Pair<Int, Int>>,                 // 기록된 방문 (방문자, 집주인)
        val homeVisitCount: Map<Int, Int>,                // 집주인 → 방문자 수
        val police: Map<Int, Pair<Int, PoliceVerdict>>,   // 경찰 → (대상, 결과)
        val drone: Map<Int, Pair<Int, List<Int>>>,        // 드론 → (대상, 방문자들)
        val scoop: Scoop?,
        val shieldUsed: Int?,
        val mineVictims: Map<Int, Int> = emptyMap(),        // 재머 지뢰 주인 → 무력화된 사람
        val homeWatch: Map<Int, List<Int>> = emptyMap(),     // 소형 드론: 주인 → 내 집 방문자
        val wipedHomes: Set<Int> = emptySet()                // 방문 기록이 지워진 집 (위장 커튼 · 흔적 청소)
    )

    /** 기자 특종: visited = 대상이 그 밤 다녀간 집 (null = 무행동) */
    data class Scoop(val reporter: Int, val target: Int, val visited: Int?)

    fun resolve(input: Input, random: Random): Result {
        val seats = input.seats
        fun alive(i: Int) = seats.getOrNull(i)?.alive == true
        fun uses(i: Int, id: String) = input.activeAugments[i]?.contains(id) == true

        val actions = input.actions.filter { (actor, a) -> alive(actor) && alive(a.target) }

        // ① 트랩·재밍 — 재머 지뢰와 양 진영 해커의 재밍이 동시에 먼저 발동한다.
        //    재머 지뢰: 내 집에 접근한 사람(능력 대상 · 킬 투표 대상으로 나를 고른 사람) 중 1명을 무력화
        val mineVictims = mutableMapOf<Int, Int>()
        seats.indices.filter { alive(it) && uses(it, AugmentId.JAMMER_MINE) }.forEach { h ->
            val approachers = (actions.filter { (actor, a) -> a.target == h && actor != h }.keys +
                input.killVotes.filter { (voter, t) -> t == h && alive(voter) }.keys).distinct().sorted()
            if (approachers.isNotEmpty()) mineVictims[h] = approachers[random.nextInt(approachers.size)]
        }
        val jammed = actions.filter { it.value.type == ActionType.JAM }.map { it.value.target }.toSet() + mineVictims.values
        // 무력화된 사람의 밤 행동은 전부 무효 (재밍 자체는 동시에 발동했으므로 유지)
        val effective = actions.filter { (actor, a) -> a.type == ActionType.JAM || actor !in jammed }

        // ② 보호 — 의사는 자기 자신을 보호할 수 없다
        val protected = effective
            .filter { (actor, a) -> a.type == ActionType.PROTECT && a.target != actor }
            .map { it.value.target }.toSet()

        // ③ 킬 집계 — 재밍당하지 않은 마피아의 표만 센다. 동률이면 무작위.
        val votes = input.killVotes.filter { (voter, target) -> alive(voter) && alive(target) && voter !in jammed }
        var attackTarget: Int? = null
        var executor: Int? = null
        var killed: Int? = null
        var savedBy: SaveReason? = null
        var shieldUsed: Int? = null
        if (votes.isNotEmpty()) {
            val count = votes.values.groupingBy { it }.eachCount()
            val max = count.values.max()
            val tops = count.filter { it.value == max }.keys.sorted()
            val target = tops[random.nextInt(tops.size)]
            attackTarget = target
            // 집행자: 그 대상에게 투표한 마피아 중 1명 (킬도 하나의 방문 → 흔적이 남는다)
            val voters = votes.filter { it.value == target }.keys.sorted()
            executor = voters[random.nextInt(voters.size)]
            // 차감 순서: (재밍은 이미 표에서 제외) 보호 → 군인 방어 → 방어형 증강
            when {
                target in protected -> savedBy = SaveReason.PROTECT
                target in input.veteranShield -> {
                    savedBy = SaveReason.VETERAN
                    shieldUsed = target
                }
                uses(target, AugmentId.FIREWALL) -> savedBy = SaveReason.FIREWALL
                else -> killed = target
            }
        }

        // ④ 위조 — 고스트가 고른 사람(자신 또는 팀원)은 드론에 안 찍히고, 기자 취재엔 '무행동'
        val forged = effective.filter { it.value.type == ActionType.FORGE }.map { it.value.target }.toSet()

        // ⑤ 조사·기록
        // 방문 = 남을 대상으로 능력을 쓴 것 + 킬 집행. 소음기 신발 사용자는 흔적이 남지 않는다.
        val allVisits = mutableListOf<Pair<Int, Int>>()
        effective.forEach { (actor, a) -> if (a.target != actor) allVisits += actor to a.target }
        if (executor != null && attackTarget != null) allVisits += executor to attackTarget
        // 위장 커튼(내 집) · 흔적 청소(지정한 집)는 그 집의 방문 기록을 지운다
        val wipedHomes = seats.indices.filter { uses(it, AugmentId.CURTAIN) }.toSet() +
            input.augmentTargets.filter { (i, _) -> uses(i, AugmentId.TRACE_WIPE) }.values
        val visits = allVisits.filter { (visitor, home) -> !uses(visitor, AugmentId.SILENCER) && home !in wipedHomes }

        val homeVisitCount = visits.groupingBy { it.second }.eachCount()

        val police = effective
            .filter { it.value.type == ActionType.INVESTIGATE }
            .mapValues { (_, a) ->
                val t = seats[a.target]
                val verdict = when {
                    t.isMafia && !t.isZealot -> PoliceVerdict.ROBOT       // 광신도는 진짜 인간이라 '인간'
                    t.job == "퇴역 군인" -> PoliceVerdict.SUSPICIOUS        // 개조 부작용
                    else -> PoliceVerdict.HUMAN
                }
                a.target to verdict
            }

        val drone = effective
            .filter { it.value.type == ActionType.WATCH }
            .mapValues { (droneIdx, a) ->
                val seen = visits.filter { (v, home) -> home == a.target && v != droneIdx && v !in forged }
                    .map { it.first }.distinct().sorted()
                a.target to seen
            }

        // 소형 드론: 드론 오퍼레이터의 내 집 자동 감시
        val homeWatch = seats.indices
            .filter { alive(it) && input.passiveAugments[it]?.contains(AugmentId.MINI_DRONE) == true }
            .associateWith { h -> visits.filter { (v, home) -> home == h && v !in forged }.map { it.first }.distinct().sorted() }

        // ⑥ 예약·공지 — 기자 특종은 다음날 아침 전체 공개
        val scoop = effective.entries.firstOrNull { it.value.type == ActionType.REPORT }?.let { (reporter, a) ->
            val target = a.target
            val visited = when {
                target in forged -> null
                target == executor -> attackTarget
                else -> effective[target]?.takeIf { it.target != target }?.target
            }
            Scoop(reporter, target, visited)
        }

        return Result(
            jammed = jammed, attackTarget = attackTarget, executor = executor,
            killed = killed, savedBy = savedBy, visits = visits,
            homeVisitCount = homeVisitCount, police = police, drone = drone,
            scoop = scoop, shieldUsed = shieldUsed,
            mineVictims = mineVictims, homeWatch = homeWatch, wipedHomes = wipedHomes
        )
    }
}
