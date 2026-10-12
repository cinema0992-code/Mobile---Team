package com.pgh.ghosttable.data

import androidx.annotation.ColorRes
import com.pgh.ghosttable.R

// [Ch4·5] enum class · data class 로 게임에 쓰는 데이터 모양을 정의한다.

enum class Gender { MALE, FEMALE }

/** 진영: 시민 / 마피아(로봇 + 광신도) */
enum class Team { CITIZEN, MAFIA }

/** 플레이어 종류: 나 / 다른 사람 / AI */
enum class Kind { ME, HUMAN, AI }

data class Player(
    val name: String,
    val gender: Gender,
    val kind: Kind,
    val persona: String = ""
)

/** 게임방 목록의 방 한 줄 */
data class RoomInfo(
    val code: String,
    val name: String,
    val count: Int,
    val capacity: Int,
    val locked: Boolean,
    val playing: Boolean
)

/** 내가 들어가 있는 대기실 */
data class WaitRoom(
    val code: String,
    val name: String,
    val capacity: Int,
    val isHost: Boolean,
    val players: List<Player>
)

data class Job(val en: String, val ability: String, val note: String, val mark: String)

/** 게임 내 좌석: 플레이어 + 배정된 진영·직업·이번 판 무작위 닉네임 */
data class Seat(
    val player: Player,
    val team: Team,
    val job: String,
    val nick: String,
    val alive: Boolean = true
) {
    val isMafia get() = team == Team.MAFIA
    val isZealot get() = isMafia && job == "광신도"
}

/** 뽑기 등급: 일반 / 희귀 / 특별 */
enum class Grade(val label: String, @param:ColorRes val colorRes: Int) {
    COMMON("COMMON", R.color.muted),
    RARE("RARE", R.color.cyan),
    SPECIAL("SPECIAL", R.color.amber)
}

data class GachaItem(val grade: Grade, val name: String, val type: String)

// ---------- 화면 진행 상태 ----------

/** 06 역할 배정 화면의 단계: 판독 → 진영 공개 → 직업 카드 → 전원 확인 대기 */
enum class RolePhase { SHUFFLE, TEAM, JOB, WAIT }

/** 07 인게임 단계: 낮 토론 → 방출 투표 → 결과 */
enum class GamePhase { DAY, VOTE, RESULT }

enum class SysKind { BROADCAST, PHASE }

/** 채팅 한 줄. who = 좌석 번호, 시스템 메시지는 -1 */
data class Msg(val who: Int, val text: String, val sys: SysKind? = null)

data class RoleSession(
    val seats: List<Seat>,
    val meIndex: Int,
    val phase: RolePhase = RolePhase.SHUFFLE,
    val confirmed: Int = 0
) {
    val me get() = seats[meIndex]
}

data class GameSession(
    val day: Int,
    val phase: GamePhase,
    val seats: List<Seat>,
    val meIndex: Int,
    val messages: List<Msg>,
    val mafiaMessages: List<Msg> = emptyList(),
    val vote: Int? = null,
    val tally: List<Int>? = null,
    val abstain: Int = 0,
    val out: Int? = null,
    val winner: Team? = null
) {
    val me get() = seats[meIndex]
}
