package com.pgh.ghosttable.data

import kotlin.random.Random

/**
 * 게임 규칙 (화면과 상관없는 순수 계산).
 * 나중에 서버(Cloud Functions)로 옮길 판정 로직이 여기에 모인다.
 */
object Rules {

    /** 닉네임 규칙: 한글·영문·숫자·밑줄 2~10자 */
    val nickRegex = Regex("^[가-힣a-zA-Z0-9_]{2,10}$")

    /** 방 코드 규칙: 영문 대문자·숫자 6자리 */
    val codeRegex = Regex("^[A-Z0-9]{6}$")

    const val MIN_PLAYERS = 6
    const val DAY_SECONDS = 60
    const val CHAT_MAX = 80

    fun makeAI(seq: Int, usedNames: List<String>): Player {
        var i = seq
        while (usedNames.contains("AI " + GameData.aiNames[i % 9])) i++
        val gender = if (i % 2 == 1) Gender.FEMALE else Gender.MALE
        return Player("AI " + GameData.aiNames[i % 9], gender, Kind.AI, GameData.personas[i % 3])
    }

    /**
     * 역할 배정. 6~7인 마피아 2 · 8인 2~3 · 9~10인 3.
     * 시민 직업은 7종에서 추첨하고, 남는 자리는 일반 거주민.
     * @param force 테스트용 '내 진영 고정' (null 이면 무작위)
     * @return 좌석 목록과 내 좌석 번호
     */
    fun assign(players: List<Player>, force: Team?): Pair<List<Seat>, Int> {
        val n = players.size
        val mafiaCount = when {
            n <= 7 -> 2
            n >= 9 -> 3
            else -> if (Random.nextBoolean()) 2 else 3
        }
        val mafiaJobs = when {
            mafiaCount == 3 -> listOf("해커", "고스트", "광신도")
            Random.nextBoolean() -> listOf(if (Random.nextBoolean()) "해커" else "고스트", "광신도")
            else -> listOf("해커", "고스트")
        }
        val citizenCount = n - mafiaCount
        val residents = if (citizenCount >= 7) 2 else if (citizenCount >= 5) 1 else 0
        val citizenJobs = listOf("경찰", "의사", "퇴역 군인", "박사", "기자", "드론 오퍼레이터", "해커")
            .shuffled().take(citizenCount - residents) + List(residents) { "일반 거주민" }

        val roles = (mafiaJobs.map { Team.MAFIA to it } + citizenJobs.map { Team.CITIZEN to it }).shuffled()
        val nicks = GameData.nicks.shuffled()
        val seats = players.mapIndexed { i, p -> Seat(p, roles[i].first, roles[i].second, nicks[i]) }.toMutableList()

        val me = seats.indexOfFirst { it.player.kind == Kind.ME }.coerceAtLeast(0)
        if (force != null && seats[me].team != force) {
            val j = seats.indexOfFirst { it.team == force }
            val a = seats[me]
            val b = seats[j]
            seats[me] = a.copy(team = b.team, job = b.job)
            seats[j] = b.copy(team = a.team, job = a.job)
        }
        return seats to me
    }

    data class VoteResult(val tally: List<Int>, val abstain: Int, val out: Int?, val seats: List<Seat>, val winner: Team?)

    /** 최다 득표 1명 방출, 동률이거나 0표면 방출기 미가동. AI 는 무작위(일부는 내 선택을 따라감). */
    fun vote(seats: List<Seat>, meIndex: Int, choice: Int?): VoteResult {
        val tally = MutableList(seats.size) { 0 }
        var abstain = 0
        seats.forEachIndexed { i, s ->
            if (!s.alive) return@forEachIndexed
            val target: Int? = when {
                i == meIndex -> choice
                Random.nextDouble() < 0.12 -> null
                choice != null && choice != i && Random.nextDouble() < 0.35 -> choice
                else -> seats.indices.filter { k -> seats[k].alive && k != i && !(s.isMafia && seats[k].isMafia) }.randomOrNull()
            }
            if (target == null) abstain++ else tally[target]++
        }
        val max = tally.maxOrNull() ?: 0
        val tops = tally.indices.filter { tally[it] == max }
        val out = if (max > 0 && tops.size == 1) tops[0] else null
        val newSeats = seats.mapIndexed { i, s -> if (i == out) s.copy(alive = false) else s }
        return VoteResult(tally, abstain, out, newSeats, winnerOf(newSeats))
    }

    /** 승패: 마피아 전멸 → 시민 승 / 마피아 수 ≥ 시민 수 → 마피아 승 */
    fun winnerOf(seats: List<Seat>): Team? {
        val mafia = seats.count { it.alive && it.isMafia }
        val citizen = seats.count { it.alive && !it.isMafia }
        return if (mafia == 0) Team.CITIZEN else if (mafia >= citizen) Team.MAFIA else null
    }

    /** 뽑기 1회: 일반 65 / 희귀 30 / 특별 5 */
    fun roll(guaranteeRare: Boolean): GachaItem {
        val x = Random.nextDouble()
        var grade = if (x < 0.05) Grade.SPECIAL else if (x < 0.35) Grade.RARE else Grade.COMMON
        if (guaranteeRare && grade == Grade.COMMON) grade = Grade.RARE
        val (name, type) = GameData.gachaPool.getValue(grade).random()
        return GachaItem(grade, name, type)
    }

    fun special(): GachaItem {
        val (name, type) = GameData.gachaPool.getValue(Grade.SPECIAL).first()
        return GachaItem(Grade.SPECIAL, name, type)
    }

    fun randomCode(): String {
        val chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        return (1..6).map { chars.random() }.joinToString("")
    }
}
