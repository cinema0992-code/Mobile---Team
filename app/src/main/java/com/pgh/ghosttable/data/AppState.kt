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
    var coins = AccountStore.START_COINS
    var chips = 0
    var pity = AccountStore.START_PITY  // 특별 등급 확정까지 남은 횟수

    // ---------- 옷장 (뽑기로 얻은 외형 아이템) ----------
    val inventory = mutableListOf<GachaItem>()
    val equipped = mutableMapOf<WardrobeSlot, GachaItem>()

    /** 이미 장착 중이면 해제, 아니면 그 칸에 장착 */
    fun toggleEquip(item: GachaItem) {
        if (equipped[item.slot] == item) equipped.remove(item.slot) else equipped[item.slot] = item
    }

    // ---------- 성장 기록 (레벨 · 경험치 · 전적) — 계정과 함께 기기에 저장 ----------
    var progress = AccountStore.Progress()

    data class GameReward(val exp: Int, val result: LevelRules.Result, val win: Boolean, val survived: Boolean)

    /** 이번 판 보상 (판이 끝날 때 한 번만 지급 — null 이면 아직 안 받음) */
    var lastReward: GameReward? = null

    /**
     * 게임이 끝났을 때 한 번 부른다: 경험치 · 레벨업 코인 · 전적을 반영한다.
     * (저장은 화면에서 AccountStore.saveState 로)
     */
    fun recordGame(win: Boolean, team: Team, survived: Boolean): GameReward {
        val gain = LevelRules.expForGame(win, survived)
        val r = LevelRules.addExp(progress.level, progress.exp, gain)
        progress = progress.copy(
            level = r.level,
            exp = r.exp,
            wins = progress.wins + (if (win) 1 else 0),
            losses = progress.losses + (if (win) 0 else 1),
            citizenWins = progress.citizenWins + (if (win && team == Team.CITIZEN) 1 else 0),
            mafiaWins = progress.mafiaWins + (if (win && team == Team.MAFIA) 1 else 0)
        )
        coins += r.coins
        return GameReward(gain, r, win, survived)
    }

    val shownNick get() = nick.ifBlank { "PGH_유령" }
    fun me() = Player(shownNick, gender, Kind.ME)

    // ---------- 설정 ----------
    var bgm = 70
    var sfx = 80
    var vibrate = true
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
        room = WaitRoom(r.code, r.name, r.capacity, hostIndex = 0, players = players, locked = r.locked)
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

    fun createRoom(name: String, capacity: Int, locked: Boolean) {
        room = WaitRoom(Rules.randomCode(), name.ifBlank { "새 게임방" }, capacity, hostIndex = 0, players = listOf(me()), locked = locked)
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
        if (r.isHost && p.kind != Kind.ME) room = r.without(index)
    }

    /** 방장이 다른 사람에게 방장을 넘긴다 (AI 제외). 나는 일반 참가자가 되어 다시 준비해야 한다 */
    fun transferHost(index: Int) {
        val r = room ?: return
        val p = r.players.getOrNull(index) ?: return
        if (r.isHost && p.kind == Kind.HUMAN) {
            room = r.copy(hostIndex = index)
            ready = false
        }
    }

    fun clearAI() {
        val r = room ?: return
        val list = r.players.filter { it.kind != Kind.AI }
        room = r.copy(players = list, hostIndex = list.indexOf(r.players[r.hostIndex]).coerceAtLeast(0))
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
        lastReward = null
        role = null
    }

    /** 게임이 끝난 뒤 대기실로 돌아갈 때 */
    fun exitGame() {
        game = null
        role = null
        ready = false
    }

    // ===== 뽑기 =====
    /** 칩 1개 = 뽑기 1회. 칩이 충분하면 칩을 먼저 쓰고, 아니면 코인 */
    fun pullsWithChips(ten: Boolean) = chips >= (if (ten) 10 else 1)

    /** @return 뽑은 아이템 목록, 칩 · 코인이 모두 부족하면 null */
    fun pull(ten: Boolean): List<GachaItem>? {
        val useChips = pullsWithChips(ten)
        val cost = if (ten) 900 else 100
        if (!useChips && coins < cost) return null
        val items = mutableListOf<GachaItem>()
        var p = pity
        repeat(if (ten) 10 else 1) { i ->
            var item = Rules.roll(ten && i == 9 && items.none { it.grade != Grade.COMMON })
            p--
            if (p <= 0 && item.grade != Grade.SPECIAL) item = Rules.special()
            if (item.grade == Grade.SPECIAL) p = 80
            items += item
        }
        if (useChips) {
            chips -= if (ten) 10 else 1
        } else {
            coins -= cost
        }
        pity = p
        inventory += items      // 옷장에 넣는다
        return items
    }
}
