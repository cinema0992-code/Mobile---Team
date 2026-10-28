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

    fun makeAI(seq: Int, usedNames: List<String>): Player {
        var i = seq
        while (usedNames.contains("AI " + GameData.aiNames[i % 9])) i++
        val gender = if (i % 2 == 1) Gender.FEMALE else Gender.MALE
        return Player("AI " + GameData.aiNames[i % 9], gender, Kind.AI, GameData.personas[i % 3])
    }

    /**
     * 역할 배정 — 기획서 「1-3 인원별 직업 구성」 표 그대로.
     *   6/7인: 로봇 2            · 시민 특수 3/4 · 일반 거주민 1
     *   8/9인: 로봇 2 + 광신도 1 · 시민 특수 4/5 · 일반 거주민 1
     *   10인 : 로봇 3 + 광신도 1 · 시민 특수 5   · 일반 거주민 1
     * 로봇 직업은 마피아 해커 · 고스트, 시민 특수 직업은 7종에서 추첨.
     * @param force 테스트용 '내 진영 고정' (null 이면 무작위)
     * @return 좌석 목록과 내 좌석 번호
     */
    fun assign(players: List<Player>, force: Team?): Pair<List<Seat>, Int> {
        val n = players.size
        val robots = if (n >= 10) 3 else 2
        val zealots = if (n >= 8) 1 else 0
        val residents = 1
        val specials = n - robots - zealots - residents

        val robotJobs = (listOf("해커", "고스트") + List(robots - 2) { listOf("해커", "고스트").random() })
        val mafiaJobs = robotJobs + List(zealots) { "광신도" }
        val citizenJobs = listOf("경찰", "의사", "퇴역 군인", "박사", "기자", "드론 오퍼레이터", "해커")
            .shuffled().take(specials) + List(residents) { "일반 거주민" }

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
