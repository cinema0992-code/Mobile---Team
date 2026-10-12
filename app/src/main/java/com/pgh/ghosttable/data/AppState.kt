package com.pgh.ghosttable.data

import kotlin.random.Random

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

    val shownNick get() = nick.ifBlank { "PGH_유령" }
    fun me() = Player(shownNick, gender, Kind.ME)

    // ---------- 설정 ----------
    var bgm = 70
    var sfx = 80
    var vibrate = true
    var pushToTalk = false
    var forceTeam: Team? = null  // 테스트용 '내 진영 고정'

    // ---------- 대기실 · 게임 ----------
    var room: WaitRoom? = null
    var ready = false
    var role: RoleSession? = null
    var game: GameSession? = null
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

    fun removeAI(index: Int) {
        val r = room ?: return
        if (r.isHost && r.players.getOrNull(index)?.kind == Kind.AI) {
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
    fun startGame(broadcast: String, dayStart: String) {
        val rs = role ?: return
        game = GameSession(
            day = 1, phase = GamePhase.DAY, seats = rs.seats, meIndex = rs.meIndex,
            messages = listOf(Msg(-1, broadcast, SysKind.BROADCAST), Msg(-1, dayStart, SysKind.PHASE))
        )
        role = null
    }

    fun exitGame() {
        game = null
        role = null
        ready = false
    }

    /** AI 한 명이 말한다. @return 마피아 채팅에 올라갔으면 true */
    fun botSay(reply: Boolean): Boolean {
        val g = game ?: return false
        if (g.phase != GamePhase.DAY) return false
        val toMafia = !reply && g.me.isMafia && Random.nextDouble() < 0.25
        val who = g.seats.indices
            .filter { g.seats[it].alive && it != g.meIndex && (!toMafia || g.seats[it].isMafia) }
            .randomOrNull() ?: return false
        val target = g.seats.indices.filter { g.seats[it].alive && it != who }.randomOrNull()?.let { g.seats[it] } ?: g.me
        val lines = if (reply) GameData.replyLines else if (toMafia) GameData.mafiaLines else GameData.botLines
        val m = Msg(who, lines.random().replace("{t}", target.nick).replace("{me}", g.me.nick))
        game = if (toMafia) g.copy(mafiaMessages = g.mafiaMessages + m) else g.copy(messages = g.messages + m)
        return toMafia
    }

    /** @return 전송 성공 여부 */
    fun send(text: String, toMafia: Boolean): Boolean {
        val g = game ?: return false
        val t = text.trim()
        if (g.phase != GamePhase.DAY || t.isEmpty() || !g.me.alive) return false
        val m = Msg(g.meIndex, t.take(Rules.CHAT_MAX))
        game = if (toMafia) g.copy(mafiaMessages = g.mafiaMessages + m) else g.copy(messages = g.messages + m)
        return true
    }

    fun startVote() {
        game = game?.copy(phase = GamePhase.VOTE, vote = null)
    }

    fun castVote(choice: Int?) {
        val g = game ?: return
        val r = Rules.vote(g.seats, g.meIndex, choice)
        game = g.copy(
            phase = GamePhase.RESULT, tally = r.tally, abstain = r.abstain,
            out = r.out, seats = r.seats, winner = r.winner
        )
    }

    fun nextDay(nightPassed: String, dayStart: String) {
        val g = game ?: return
        game = g.copy(
            day = g.day + 1, phase = GamePhase.DAY, vote = null, tally = null, out = null,
            messages = g.messages + Msg(-1, nightPassed, SysKind.PHASE) + Msg(-1, dayStart, SysKind.PHASE)
        )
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
        return items
    }
}
