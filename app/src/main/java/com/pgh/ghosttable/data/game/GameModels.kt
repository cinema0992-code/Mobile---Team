package com.pgh.ghosttable.data.game

import com.pgh.ghosttable.data.Team

/**
 * 게임 진행 단계와 제한 시간 (기획서 1-2 게임 진행 루프)
 * 로비 → 첫날 아침 대표 후보 토론 → 대표 선출 → 밤 → 아침(공지 + 증강 3택1) → 낮 토론 → 투표 → 방출 판독 → 밤 …
 * (대표 후보 토론은 팀 결정으로 추가 — 기획서 반영 필요)
 */
enum class Phase(val seconds: Int) {
    REP_TALK(40),   // 첫날 아침: 누가 대표를 맡을지 짧은 토론
    REP_VOTE(30),   // 첫날 아침: 대표 선출 (투표권 2표)
    NIGHT(40),      // 밤(블랙아웃): 비밀 행동 · 킬 투표
    MORNING(30),    // 아침: 공지 + 증강 3택1
    DAY(120),       // 낮: 채팅 토론
    VOTE(40),       // 방출 투표
    EJECT(8),       // 방출 → 판독 연출
    END(0);         // 게임 종료 (직업 공개)

    /** 공개 채팅을 하는 단계 (대표 후보 토론 · 낮 토론) */
    val isTalk get() = this == REP_TALK || this == DAY
}

/** 밤 능력 종류 */
enum class ActionType {
    INVESTIGATE,    // 경찰: 로봇 여부 조사
    PROTECT,        // 의사: 보호
    REPORT,         // 기자: 취재 (짝수 밤)
    WATCH,          // 드론 오퍼레이터: 감시
    JAM,            // 해커(양 진영): 재밍
    FORGE           // 고스트: 흔적 위조 (자신 또는 팀원)
}

data class NightAction(val type: ActionType, val target: Int)

/** 경찰 조사 결과 */
enum class PoliceVerdict { ROBOT, HUMAN, SUSPICIOUS }

/** 공격을 막은 이유 */
enum class SaveReason { PROTECT, VETERAN, FIREWALL }

/**
 * 시스템 공지·개인 알림. 문장은 화면(strings.xml)에서 만들고, 여기에는 내용만 담는다.
 * (data 계층은 안드로이드 Context 없이 동작해야 서버로 옮기기 쉽다)
 */
sealed class Notice {
    // ----- 전체 공지 -----
    data class Broadcast(val robots: Int) : Notice()
    data class PhaseStart(val phase: Phase, val day: Int) : Notice()
    data class RepElected(val who: Int) : Notice()
    data class Death(val who: Int) : Notice()
    object NoDeath : Notice()
    data class Scoop(val reporter: Int, val target: Int, val visited: Int?) : Notice()
    object BribeUsed : Notice()
    data class Ejected(val who: Int, val robot: Boolean) : Notice()
    object NoEjection : Notice()
    data class Win(val team: Team) : Notice()
    data class DogTag(val who: Int) : Notice()                     // 군번줄: 사망한 퇴역 군인의 직업 공개

    // ----- 개인 알림 (본인만) -----
    data class Visited(val count: Int?) : Notice()                 // count = CCTV 보유 시 방문자 수
    data class Police(val target: Int, val verdict: PoliceVerdict) : Notice()
    data class Drone(val target: Int, val visitors: List<Int>) : Notice()
    object Jammed : Notice()
    data class Survived(val reason: SaveReason) : Notice()
    data class KillFailed(val target: Int) : Notice()              // 마피아 팀에게
    object ReportNotAllowed : Notice()
    data class AugmentGained(val id: String) : Notice()
    data class Alarm(val count: Int) : Notice()                     // 방범 알람
    object MineTriggered : Notice()                                 // 재머 지뢰 작동
    data class Backup(val target: Int) : Notice()                   // 지원 요청: 조사 대상이 공격당함
    data class DoctorSaved(val target: Int) : Notice()              // 왕진 가방: 보호로 공격을 막음
    data class HomeWatch(val visitors: List<Int>) : Notice()        // 소형 드론: 내 집 방문자
    data class GiftReceived(val from: Int, val id: String) : Notice()  // 헌금 받음
    data class GiftSent(val to: Int, val id: String) : Notice()        // 헌금 보냄
}

/** 채팅 한 줄. who = 좌석 번호, 시스템 공지는 -1 + notice */
data class Msg(val who: Int, val text: String = "", val notice: Notice? = null)

/** 채팅 채널 */
enum class Channel { PUBLIC, MAFIA, DEAD }

/** 투표 결과 */
data class EjectResult(
    val out: Int?,
    val tally: List<Int>,
    val abstain: Int,
    val robot: Boolean,
    val bribeUsed: Boolean,
    val ballots: List<Pair<Int, Int?>> = emptyList(),   // 투표 기록 (투표한 사람, 대상) — 무기명 투표용지 사용자는 빠짐
    val secretCount: Int = 0                             // 무기명으로 던져진 표 수
)
