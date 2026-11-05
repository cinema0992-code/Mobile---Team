package com.pgh.ghosttable.data

import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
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
    val hostIndex: Int,          // players 는 들어온 순서, 그중 방장의 위치
    val players: List<Player>,
    val locked: Boolean = false  // 비밀방: 목록에 코드가 안 보이고 코드로만 입장
) {
    val isHost get() = players.getOrNull(hostIndex)?.kind == Kind.ME

    /**
     * index 번째 사람이 나간 뒤의 방. AI 만 남거나 아무도 없으면 방이 사라진다(null).
     * 방장이 나가면 가장 먼저 들어온 사람에게 넘어간다. AI 는 방장이 될 수 없다.
     */
    fun without(index: Int): WaitRoom? {
        val left = players.filterIndexed { i, _ -> i != index }
        if (left.all { it.kind == Kind.AI }) return null
        val host = when {
            index == hostIndex -> left.indexOfFirst { it.kind != Kind.AI }
            index < hostIndex -> hostIndex - 1
            else -> hostIndex
        }
        return copy(players = left, hostIndex = host)
    }
}

data class Job(val en: String, val ability: String, val note: String, @param:DrawableRes val icon: Int)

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

    /** 화면에 보일 직업 이름 (마피아 쪽 해커는 '마피아 해커') */
    val jobName get() = if (isMafia && job == "해커") "마피아 해커" else job
}

/** 뽑기 등급: 일반 / 희귀 / 특별 */
enum class Grade(val label: String, @param:ColorRes val colorRes: Int) {
    COMMON("COMMON", R.color.muted),
    RARE("RARE", R.color.cyan),
    SPECIAL("SPECIAL", R.color.amber)
}

data class GachaItem(val grade: Grade, val name: String, val type: String) {
    /** 이 아이템을 끼우는 옷장 칸 */
    val slot: WardrobeSlot
        get() = when (type) {
            "칭호", "한정 칭호" -> WardrobeSlot.TITLE
            "의상", "한정 의상", "의상 소품" -> WardrobeSlot.OUTFIT
            "신분증 스킨" -> WardrobeSlot.ID_CARD
            else -> WardrobeSlot.MOTION      // 이모트 · SD 모션 · SD 이펙트
        }
}

/** 옷장 칸: 칸마다 아이템 1개씩 장착 */
enum class WardrobeSlot { TITLE, OUTFIT, MOTION, ID_CARD }

// ---------- 화면 진행 상태 ----------

/** 06 역할 배정 화면의 단계: 판독 → 진영 공개 → 직업 카드 → 전원 확인 대기 */
enum class RolePhase { SHUFFLE, TEAM, JOB, WAIT }

data class RoleSession(
    val seats: List<Seat>,
    val meIndex: Int,
    val phase: RolePhase = RolePhase.SHUFFLE,
    val confirmed: Int = 0
) {
    val me get() = seats[meIndex]
}
