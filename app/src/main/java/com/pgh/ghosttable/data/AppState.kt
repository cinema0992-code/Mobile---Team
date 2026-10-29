package com.pgh.ghosttable.data

import com.pgh.ghosttable.data.game.GameEngine

/**
 * 앱 전체가 함께 쓰는 상태 (내 프로필 · 설정 · 들어간 방 · 진행 중인 게임).
 * [Ch4 object] 싱글톤 객체라서 어느 액티비티에서든 AppState.nick 처럼 바로 쓸 수 있다.
 *
 * 지금은 서버 없이 기기 안에서만 돌아가는 시뮬레이션이다.
 * Firebase 를 붙이면 이 내용이 Repository(데이터 담당) + ViewModel 로 나뉜다.
 */
object AppState {

    // ---------- 내 프로필 ----------
    var nick = ""
    var gender = Gender.MALE
    var coins = 2400
    var chips = 12
    var pity = 46  // 특별 등급 확정까지 남은 횟수

    // ---------- 옷장 (뽑기로 얻은 외형 아이템) ----------
    val inventory = mutableListOf<GachaItem>()
    val equipped = mutableMapOf<WardrobeSlot, GachaItem>()

    /** 이미 장착 중이면 해제, 아니면 그 칸에 장착 */
    fun toggleEquip(item: GachaItem) {
        if (equipped[item.slot] == item) equipped.remove(item.slot) else equipped[item.slot] = item
    }

    val shownNick get() = nick.ifBlank { "PGH_유령" }
    fun me() = Player(shownNick, gender, Kind.ME)

    // ---------- 설정 ----------
    var bgm = 70
    var sfx = 80
    var vibrate = true
    var pushToTalk = false
    var forceTeam: Team? = null  // 테스트용 '내 진영 고정'
    var testSpeed = 1            // 테스트용 진행 속도 (1 = 기획서 시간 그대로, 4 = 4배 빠르게)

    // ---------- 대기실 · 게임 ----------
    var room: WaitRoom? = null
    var ready = false
    var role: RoleSession? = null
    var game: GameEngine? = null
    private var aiSeq = 0

    // ===== 게임방 =====
    enum class JoinResult { OK, PLAYING, FULL, NOT_FOUND }

    fun joinRoom(r: RoomInfo): JoinResult {
        if (r.playing) return JoinResult.PLAYING
        if (r.count >= r.capacity) return JoinResult.FULL
        val players = GameData.others.take(r.count).map { Player(it.first, it.second, Kind.HUMAN) } + me()
        room = WaitRoom(r.code, r.name, r.capacity, isHost = false, players = players)
        ready = false
        return JoinResult.OK
    }

    fun quickJoin(): JoinResult {
        val r = GameData.rooms.firstOrNull { !it.playing && !it.locked && it.count < it.capacity }
            ?: return JoinResult.NOT_FOUND
        return joinRoom(r)
    }

    fun joinByCode(code: String): JoinResult {
        val r = GameData.rooms.find { it.code == code } ?: return JoinResult.NOT_FOUND
        return joinRoom(r)
    }

    fun createRoom(name: String, capacity: Int) {
        room = WaitRoom(Rules.randomCode(), name.ifBlank { "새 게임방" }, capacity, isHost = true, players = listOf(me()))
        ready = false
    }

    fun leaveRoom() {
        room = null
        ready = false
        role = null
        game = null
    }

    // ===== 대기실 (방장만 AI 추가·삭제) =====
    fun addAI() {
        val r = room ?: return
        if (!r.isHost || r.players.size >= r.capacity) return
        room = r.copy(players = r.players + Rules.makeAI(aiSeq++, r.players.map { it.name }))
    }

    /** @return 새로 들어온 AI 수 */
    fun fillAI(): Int {
        val r = room ?: return 0
        if (!r.isHost) return 0
        val list = r.players.toMutableList()
        while (list.size < r.capacity) list += Rules.makeAI(aiSeq++, list.map { it.name })
        room = r.copy(players = list)
        return list.size - r.players.size
    }

    /** 방장이 다른 플레이어를 퇴장시킨다 (AI · 사람 모두) */
    fun kick(index: Int) {
        val r = room ?: return
        val p = r.players.getOrNull(index) ?: return
        if (r.isHost && p.kind != Kind.ME) {
            room = r.copy(players = r.players.filterIndexed { k, _ -> k != index })
        }
    }

    fun clearAI() {
        val r = room ?: return
        room = r.copy(players = r.players.filter { it.kind != Kind.AI })
    }

    // ===== 역할 배정 =====
    fun startRole() {
        val r = room ?: return
        val (seats, meIndex) = Rules.assign(r.players, forceTeam)
        game = null
        role = RoleSession(seats, meIndex)
    }

    // ===== 인게임 =====
    /** 역할 배정 결과로 게임 엔진을 만들고 첫 단계(대표 선출)를 시작한다 */
    fun startGame() {
        val rs = role ?: return
        game = GameEngine(rs.seats, rs.meIndex).also { it.start() }
        role = null
    }

    /** 게임이 끝난 뒤 대기실로 돌아갈 때 */
    fun exitGame() {
        game = null
        role = null
        ready = false
    }

    // ===== 뽑기 =====
    /** @return 뽑은 아이템 목록, 코인이 부족하면 null */
    fun pull(ten: Boolean): List<GachaItem>? {
        val cost = if (ten) 900 else 100
        if (coins < cost) return null
        val items = mutableListOf<GachaItem>()
        var p = pity
        repeat(if (ten) 10 else 1) { i ->
            var item = Rules.roll(ten && i == 9 && items.none { it.grade != Grade.COMMON })
            p--
            if (p <= 0 && item.grade != Grade.SPECIAL) item = Rules.special()
            if (item.grade == Grade.SPECIAL) p = 80
            items += item
        }
        coins -= cost
        pity = p
        inventory += items      // 옷장에 넣는다
        return items
    }
}
