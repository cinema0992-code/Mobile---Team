package com.pgh.ghosttable.data

import com.pgh.ghosttable.data.game.GameEngine
import com.pgh.ghosttable.data.remote.GameSession
import com.pgh.ghosttable.data.remote.PlayerExtra
import com.pgh.ghosttable.data.remote.RoomRepository

/**
 * 앱 전체가 함께 쓰는 상태 (내 프로필 · 설정 · 들어간 방 · 진행 중인 게임).
 * [Ch4 object] 싱글톤 객체라서 어느 액티비티에서든 AppState.nick 처럼 바로 쓸 수 있다.
 *
 * 계정 · 성장 기록은 AccountStore(서버 users/{uid}), 게임방은 RoomRepository(서버 rooms/{코드}),
 * 한 판의 진행은 GameSession(서버 games/{코드})이 서버와 주고받고, 이 객체는 그 결과를 화면이 바로 읽을 수 있게 들고 있는다.
 * (게임 규칙 계산은 방장 기기의 GameEngine 하나만 한다. 참가자 기기의 game 은 서버 상태를 비추는 '거울'이다)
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
    var room: WaitRoom? = null          // 서버 방 상태의 복사본 (RoomRepository 가 갱신한다)
    var roomExtras: List<PlayerExtra> = emptyList()   // room.players 와 같은 순서의 서버 정보 (준비 · 레벨 · 전적)
    var roomPlaying = false             // 서버 방이 '게임 중' 인지
    var ready = false
    var role: RoleSession? = null
    var game: GameEngine? = null
    private var aiSeq = 0

    // ===== 게임방 =====
    enum class JoinResult { OK, PLAYING, FULL, NOT_FOUND, ERROR }

    // 서버와 통신하므로 결과는 onResult 로 (메인 스레드에서) 돌려준다
    fun joinRoom(r: RoomInfo, onResult: (JoinResult) -> Unit) {
        if (r.playing) return onResult(JoinResult.PLAYING)
        if (r.count >= r.capacity) return onResult(JoinResult.FULL)
        RoomRepository.join(r.code, onResult)
    }

    /** rooms: 지금 화면에 보이는 방 목록. 공개 · 대기 중 · 자리가 있는 방을 차례로 시도한다 */
    fun quickJoin(rooms: List<RoomInfo>, onResult: (JoinResult) -> Unit) {
        RoomRepository.quickJoin(rooms.filter { !it.playing && !it.locked && it.count < it.capacity }, onResult)
    }

    fun joinByCode(code: String, onResult: (JoinResult) -> Unit) = RoomRepository.join(code, onResult)

    fun createRoom(name: String, capacity: Int, locked: Boolean, onResult: (JoinResult) -> Unit) {
        RoomRepository.create(name.ifBlank { "새 게임방" }, capacity, locked, onResult)
    }

    fun leaveRoom() {
        GameSession.reset()      // 게임 중이었다면 동기화를 끊고 (방장이면) 서버의 이번 판 기록을 지운다
        RoomRepository.leave()   // 서버에서 나가고(방장이면 다음 사람에게 넘김) room · ready 도 비운다
        room = null
        ready = false
        role = null
        game = null
    }

    /** 내 준비 상태 바꾸기 (참가자) */
    fun changeReady(value: Boolean) {
        ready = value
        RoomRepository.setReady(value)
    }

    // ===== 대기실 (방장만 AI 추가·삭제) =====
    fun addAI() {
        val r = room ?: return
        if (!r.isHost || r.players.size >= r.capacity) return
        RoomRepository.addAIs(listOf(Rules.makeAI(aiSeq++, r.players.map { it.name })))
    }

    /** @return 새로 들어올 AI 수 (서버 반영은 잠시 뒤 화면에 나타난다) */
    fun fillAI(): Int {
        val r = room ?: return 0
        if (!r.isHost) return 0
        val names = r.players.map { it.name }.toMutableList()
        val added = mutableListOf<Player>()
        while (names.size < r.capacity) {
            val ai = Rules.makeAI(aiSeq++, names)
            names += ai.name
            added += ai
        }
        RoomRepository.addAIs(added)
        return added.size
    }

    /** 방장이 다른 플레이어를 퇴장시킨다 (AI · 사람 모두) */
    fun kick(index: Int) {
        val r = room ?: return
        val p = r.players.getOrNull(index) ?: return
        if (r.isHost && p.kind != Kind.ME) RoomRepository.kick(index)
    }

    /** 방장이 다른 사람에게 방장을 넘긴다 (AI 제외). 나는 일반 참가자가 되어 다시 준비해야 한다 */
    fun transferHost(index: Int) {
        val r = room ?: return
        val p = r.players.getOrNull(index) ?: return
        if (r.isHost && p.kind == Kind.HUMAN) {
            ready = false
            RoomRepository.transferHost(index)
        }
    }

    fun clearAI() {
        if (room?.isHost != true) return
        RoomRepository.clearAIs()
    }

    // ===== 역할 배정 =====
    /**
     * 방장이 게임을 시작한다. 역할을 나누고 서버(games/{코드})에 올린 뒤에야 방을 '게임 중'으로 바꾼다
     * (참가자가 읽을 데이터가 먼저 있어야 하므로). 서버 통신이 실패하면 onResult(false) 이고 아무것도 시작되지 않는다.
     */
    fun startRole(onResult: (Boolean) -> Unit) {
        val r = room
        if (r == null || !r.isHost) return onResult(false)
        val (seats, meIndex) = Rules.assign(r.players, forceTeam)
        // 사람 좌석 번호 → uid (room.players 와 roomExtras 는 같은 순서)
        val humanUids = r.players.indices
            .filter { r.players[it].kind != Kind.AI }
            .mapNotNull { i -> roomExtras.getOrNull(i)?.let { i to it.id } }
            .toMap()
        if (humanUids[meIndex] == null) return onResult(false)
        game = null
        role = null
        GameSession.hostBegin(r.code, seats, humanUids) { ok ->
            if (ok) {
                role = RoleSession(seats, meIndex)
                RoomRepository.setPlaying(true)   // 목록에 '게임 중'으로 보이고 새로 들어올 수 없다
            }
            onResult(ok)
        }
    }

    // ===== 인게임 =====
    /** 역할 배정 결과로 게임 엔진을 만들고 첫 단계(대표 선출)를 시작한다 */
    fun startGame() {
        val rs = role ?: return
        game = if (GameSession.isGuest) {
            GameSession.guestEngine(rs)   // 참가자: 서버 상태를 비추는 거울 (start() 하지 않는다)
        } else {
            GameEngine(rs.seats, rs.meIndex, humanSeats = GameSession.hostHumanSeats() + rs.meIndex).also {
                it.start()
                GameSession.hostAttach(it)
            }
        }
        lastReward = null
        role = null
    }

    /** 게임이 끝난 뒤 대기실로 돌아갈 때 */
    fun exitGame() {
        GameSession.reset()   // 방장이면 서버의 이번 판 기록을 지운다 (방을 '대기 중'으로 돌리기 전에)
        RoomRepository.endGame()   // 방장: 방을 '대기 중'으로 되돌리고 모두의 준비 해제 / 참가자: 내 준비 해제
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
