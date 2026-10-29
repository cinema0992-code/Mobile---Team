package com.pgh.ghosttable.data.game

import com.pgh.ghosttable.data.Grade
import org.json.JSONArray

/** 증강 1종. 데이터는 assets/augments.json 에서 읽는다 (기획서 1-4: 코드 수정 없이 수치 조정). */
data class Augment(
    val id: String,
    val name: String,
    val grade: Grade,
    val uses: Uses,
    val timing: Timing,
    val stage: Int,          // 밤 판정 몇 단계에서 쓰이는지 (기획서 2-1 ①~⑥, 0 = 판정 밖)
    val announce: Boolean,   // 특별 등급: 발동 시 전체 공지
    val desc: String,
    val job: String? = null  // 직업 전용 증강이면 직업 이름 (범용은 null)
) {
    enum class Uses { ONCE, PERSIST }          // ● 1회 소모 / ◇ 지속
    enum class Timing { NIGHT, VOTE, PASSIVE } // 밤에 켜서 사용 / 투표 때 사용 / 자동 적용
}

/** 증강 id 상수 (판정 코드에서 쓰는 이름) — 1차 구현 20종 */
object AugmentId {
    // 범용 일반
    const val ENERGY_DRINK = "energy_drink"
    const val SILENCER = "silencer_shoes"
    const val CCTV = "door_cctv"
    const val ALARM = "home_alarm"
    const val CURTAIN = "privacy_curtain"
    const val SECRET_BALLOT = "secret_ballot"
    const val LUCKY_CHIP = "lucky_chip"
    // 범용 희귀 · 특별
    const val JAMMER_MINE = "jammer_mine"
    const val FIREWALL = "firewall"
    const val DOUBLE_VOTE = "double_vote"
    const val BRIBE = "bribe"
    // 직업 전용 (일반)
    const val POLICE_BACKUP = "police_backup"
    const val DOCTOR_BAG = "doctor_bag"
    const val DOG_TAG = "dog_tag"
    const val THESIS = "thesis"
    const val DEADLINE = "deadline_ext"
    const val MINI_DRONE = "mini_drone"
    const val PROXY_CHAIN = "proxy_chain"
    const val OFFERING = "offering"
    const val TRACE_WIPE = "trace_wipe"
}

/** 증강 목록 저장소 */
object AugmentRepo {

    var all: List<Augment> = emptyList()
        private set

    fun get(id: String): Augment = all.first { it.id == id }

    fun byGrade(grade: Grade) = all.filter { it.grade == grade }

    /** 목록을 직접 넣는다 (단위 테스트용 — 테스트 환경에서는 JSON 파서를 쓸 수 없음) */
    fun use(list: List<Augment>) {
        all = list
    }

    /** augments.json 문자열을 읽어 목록을 만든다 */
    fun load(json: String) {
        val arr = JSONArray(json)
        all = (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Augment(
                id = o.getString("id"),
                name = o.getString("name"),
                grade = Grade.valueOf(o.getString("grade")),
                uses = Augment.Uses.valueOf(o.getString("uses")),
                timing = Augment.Timing.valueOf(o.getString("timing")),
                stage = o.getInt("stage"),
                announce = o.getBoolean("announce"),
                desc = o.getString("desc"),
                job = if (o.isNull("job")) null else o.getString("job")
            )
        }
    }
}
