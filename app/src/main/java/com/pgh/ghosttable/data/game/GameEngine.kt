package com.pgh.ghosttable.data.game

import com.pgh.ghosttable.data.Grade
import com.pgh.ghosttable.data.Seat
import com.pgh.ghosttable.data.Team
import kotlin.random.Random

/**
 * 한 판의 게임 진행을 맡는 엔진 (기획서의 '사회(진행)' 역할).
 * 지금은 기기 안에서 돌고, 나중에 Cloud Functions 로 옮길 부분이다.
 *
 * 화면은 엔진에 '내 선택'만 전달하고, 단계가 끝날 때 endPhase() 를 부른다.
 * AI 플레이어의 결정은 Bots 가 단계가 끝날 때 채운다.
 *
 * 여러 사람이 같이 할 때(3단계):
 *  - 방장 기기가 이 엔진을 진짜로 돌린다. humanSeats = 사람이 앉은 좌석 전부 (나머지는 Bots 가 대신한다).
 *    참가자의 입력은 applyInput() 으로 들어온다.
 *  - 참가자 기기는 '거울' 엔진을 가진다. 방장이 보낸 상태를 mirrorPublic / mirrorPrivate 로 덮어쓰고,
 *    내 입력은 화면이 부르는 같은 함수로 먼저 반영하면서 inputSink 로 방장에게 전달한다.
 */
class GameEngine(
    initialSeats: List<Seat>,
    val meIndex: Int,
    seed: Long = System.currentTimeMillis(),
    humanSeats: Set<Int> = setOf(meIndex)
) {

    private val random = Random(seed)
    val bots = Bots(this, random)

    /** 사람이 앉은 좌석. 사람이 나가면 여기서 빠지고 그 자리는 AI 가 이어받는다 */
    val humans = humanSeats.toMutableSet()

    /**
     * 내가 한 행동이 성공할 때마다 불린다.
     *  - 참가자(거울) 기기: 방장에게 입력을 보내는 통로
     *  - 방장 기기: '상태가 바뀌었으니 서버에 올려라' 신호 (AI 의 행동 · 참가자 입력을 반영할 때도 불린다)
     *  - 혼자 하는 판: null
     */
    var inputSink: ((GameInput) -> Unit)? = null

    /** 참가자 기기의 거울 엔진이면 true. 채팅은 방장이 되돌려 준 것만 화면에 나타난다 (내 말이 두 번 보이지 않게) */
    var isMirror = false

    // ================= 상태 =================
    val seats = initialSeats.toMutableList()
    var phase = Phase.REP_TALK
        private set
    var day = 1
        private set
    var rep: Int? = null                      // 구역 대표 (투표권 2표)
        private set
    var winner: Team? = null
        private set
    var lastEject: EjectResult? = null
        private set

    val veteranShield = seats.indices.filter { seats[it].job == "퇴역 군인" && !seats[it].isMafia }.toMutableSet()
    val lastJam = mutableMapOf<Int, Int>()    // 해커: 직전 밤 재밍 대상 (연속 지목 불가)
    val owned = mutableMapOf<Int, MutableList<String>>()   // 보유 증강
    val chatBoost = mutableSetOf<Int>()       // 오늘 낮 발언 +50%
    private val nextDayBoost = mutableSetOf<Int>()
    val revealedReporter = mutableSetOf<Int>()
    val revealedJob = mutableSetOf<Int>()     // 군번줄로 직업이 공개된 사람
    val ejectedRobot = mutableMapOf<Int, Boolean>()   // 방출된 사람의 판독 결과

    // 단계마다 새로 채우는 값
    val repVotes = mutableMapOf<Int, Int?>()
    val nightActions = mutableMapOf<Int, NightAction>()
    val killVotes = mutableMapOf<Int, Int>()
    val activeTonight = mutableMapOf<Int, MutableSet<String>>()
    val augmentTargets = mutableMapOf<Int, Int>()   // 흔적 청소 대상 집
    val nightDone = mutableSetOf<Int>()
    val offers = mutableMapOf<Int, List<String>>()
    val picked = mutableMapOf<Int, String>()
    val votes = mutableMapOf<Int, Int?>()     // 값이 null 이면 기권
    val doubleVoters = mutableSetOf<Int>()
    val bribes = mutableMapOf<Int, Int>()

    // 공지 · 채팅
    val publicMsgs = mutableListOf<Msg>()
    val mafiaMsgs = mutableListOf<Msg>()
    val deadMsgs = mutableListOf<Msg>()
    val morningPublic = mutableListOf<Notice>()
    val morningPrivate = mutableMapOf<Int, MutableList<Notice>>()
    val history = mutableMapOf<Int, MutableList<Notice>>()   // 개인 기록 (게임 내내)

    val me get() = seats[meIndex]

    // ================= 조회 =================
    fun alive(i: Int) = seats[i].alive
    fun aliveList() = seats.indices.filter { alive(it) }
    private fun robotsAlive() = aliveList().filter { seats[it].isMafia && !seats[it].isZealot }
    fun mafiaTeam() = seats.indices.filter { seats[it].isMafia }

    /** 킬 투표를 할 수 있는 사람: 살아 있는 로봇. 로봇이 전멸하면 광신도가 킬 권한을 이어받는다. */
    fun killers(): List<Int> = robotsAlive().ifEmpty { aliveList().filter { seats[it].isZealot } }

    /** 이번 밤 i 가 쓸 수 있는 능력 (없으면 null) */
    fun actionTypeOf(i: Int): ActionType? {
        val s = seats[i]
        return when (s.job) {
            "경찰" -> ActionType.INVESTIGATE
            "의사" -> ActionType.PROTECT
            "기자" -> if (isEvenNight() || AugmentId.DEADLINE in ownedOf(i)) ActionType.REPORT else null
            "드론 오퍼레이터" -> ActionType.WATCH
            "해커" -> ActionType.JAM
            "고스트" -> ActionType.FORGE
            else -> null
        }
    }

    fun isEvenNight() = day % 2 == 0

    /** 능력 대상으로 고를 수 있는 사람 */
    fun validTargets(i: Int, type: ActionType): List<Int> = aliveList().filter { t ->
        when (type) {
            ActionType.FORGE -> t == i || (seats[t].isMafia && t in mafiaTeam())   // 자신 또는 팀원
            ActionType.PROTECT -> t != i                                            // 자기 보호 불가
            ActionType.JAM -> t != i && lastJam[i] != t                             // 같은 대상 연속 불가
            else -> t != i
        }
    }

    /** 킬 대상: 살아 있는 마피아 팀이 아닌 사람 */
    fun killTargets(): List<Int> = aliveList().filter { !seats[it].isMafia }

    fun voteWeight(i: Int) = (if (rep == i) 2 else 1) + (if (i in doubleVoters) 1 else 0)

    fun chatLimit(i: Int) = if (i in chatBoost) 120 else 80

    fun ownedOf(i: Int): List<String> = owned[i].orEmpty()

    /**
     * 살아 있는 사람 플레이어 모두가 이번 단계 입력을 끝냈는지 → 끝났으면 남은 시간을 기다리지 않고 넘어간다.
     * 살아 있는 사람이 없으면(전부 사망) 토론 단계가 아닌 한 바로 넘어간다.
     */
    fun humanDone(): Boolean {
        val alivePeople = humans.filter { alive(it) }
        if (alivePeople.isEmpty()) return !phase.isTalk
        return when (phase) {
            Phase.REP_VOTE -> alivePeople.all { it in repVotes }
            Phase.NIGHT -> alivePeople.all { it in nightDone }
            Phase.MORNING -> alivePeople.all { it in picked || offers[it].isNullOrEmpty() }
            Phase.VOTE -> alivePeople.all { it in votes }
            else -> false
        }
    }

    // ================= 여러 기기: 입력 받기 · 거울 =================

    /**
     * 방장 기기: 참가자(actor 번 좌석)가 보낸 입력을 반영한다.
     * 서버에서 온 값은 믿지 않는다 — 좌석 번호 범위와 사망 여부를 먼저 확인하고, 나머지 검사는 각 함수가 한다.
     */
    fun applyInput(actor: Int, input: GameInput) {
        if (actor !in seats.indices) return
        if (!alive(actor) && input !is GameInput.Chat) return
        fun ok(t: Int?) = t == null || t in seats.indices
        when (input) {
            is GameInput.VoteRep -> if (ok(input.target)) voteRep(actor, input.target)
            GameInput.SubmitNight -> submitNight(actor)
            GameInput.UseDoubleVote -> useDoubleVote(actor)
            is GameInput.UseBribe -> if (ok(input.target)) useBribe(actor, input.target)
            is GameInput.Vote -> if (ok(input.target)) vote(actor, input.target)
            is GameInput.SetKillVote -> if (ok(input.target)) setKillVote(actor, input.target)
            is GameInput.SetNightAction -> if (ok(input.target)) setNightAction(actor, input.target)
            is GameInput.ToggleNightAugment -> toggleNightAugment(actor, input.id)
            is GameInput.TraceWipe -> if (ok(input.house)) useTraceWipe(actor, input.house)
            is GameInput.Gift -> if (ok(input.to)) giveAugment(actor, input.to, input.id)
            is GameInput.Pick -> pick(actor, input.id)
            is GameInput.Chat -> send(actor, input.text, input.channel)
        }
    }

    /** 참가자 기기(거울): 방장이 보낸 공개 상태로 덮어쓴다 */
    fun mirrorPublic(p: PublicState) {
        val changed = p.phase != phase || p.day != day
        phase = p.phase
        day = p.day
        rep = p.rep
        winner = p.winner
        lastEject = p.lastEject
        // 단계가 바뀌면 지난 단계에 내가 고른 것을 지운다 (아침의 증강 목록은 개인 상태가 그대로 채운다)
        if (changed) when (p.phase) {
            Phase.REP_VOTE -> repVotes.clear()
            Phase.NIGHT -> { nightActions.clear(); killVotes.clear(); activeTonight.clear(); augmentTargets.clear(); nightDone.clear() }
            Phase.VOTE -> { votes.clear(); doubleVoters.clear(); bribes.clear() }
            else -> {}
        }
        p.alive.forEachIndexed { i, a -> if (i < seats.size && seats[i].alive != a) seats[i] = seats[i].copy(alive = a) }
        revealedReporter.clear(); revealedReporter.addAll(p.revealedReporter)
        revealedJob.clear(); revealedJob.addAll(p.revealedJobs.keys)
        p.revealedJobs.forEach { (i, tj) -> if (i < seats.size) seats[i] = seats[i].copy(team = tj.first, job = tj.second) }
        ejectedRobot.clear(); ejectedRobot.putAll(p.ejectedRobot)
        morningPublic.clear(); morningPublic.addAll(p.morningPublic)
        p.reveal?.forEachIndexed { i, r ->
            if (i < seats.size) seats[i] = seats[i].copy(player = seats[i].player.copy(name = r.name), team = r.team, job = r.job)
        }
    }

    /** 참가자 기기(거울): 방장이 나에게만 보낸 상태로 덮어쓴다 */
    fun mirrorPrivate(p: PrivateState) {
        owned[meIndex] = p.owned.toMutableList()
        if (p.offers.isEmpty()) offers.remove(meIndex) else offers[meIndex] = p.offers
        val pk = p.picked
        if (pk == null) picked.remove(meIndex) else picked[meIndex] = pk
        morningPrivate[meIndex] = p.morningPrivate.toMutableList()
        history[meIndex] = p.history.toMutableList()
        p.mafiaMsgs?.let { mafiaMsgs.clear(); mafiaMsgs.addAll(it) }
        if (p.chatBoost) chatBoost += meIndex else chatBoost -= meIndex
    }

    // ================= 진행 =================

    fun start() {
        publicMsgs += Msg(-1, notice = Notice.Broadcast(robotsAlive().size))
        startPhase(Phase.REP_TALK)
    }

    private fun startPhase(p: Phase) {
        phase = p
        when (p) {
            Phase.REP_VOTE -> repVotes.clear()
            Phase.NIGHT -> {
                nightActions.clear(); killVotes.clear(); activeTonight.clear(); augmentTargets.clear(); nightDone.clear()
                chatBoost.clear()
                mafiaMsgs += Msg(-1, notice = Notice.PhaseStart(Phase.NIGHT, day))
            }
            Phase.MORNING -> {
                offers.clear(); picked.clear()
                chatBoost.addAll(nextDayBoost); nextDayBoost.clear()
                aliveList().forEach { offers[it] = rollOffers(it) }
            }
            Phase.DAY -> bots.prepareDayClaims()
            Phase.VOTE -> { votes.clear(); doubleVoters.clear(); bribes.clear() }
            else -> {}
        }
        publicMsgs += Msg(-1, notice = Notice.PhaseStart(p, day))
    }

    /** 사망한 플레이어가 나갈 때: 남은 판을 AI 결정으로 끝까지 진행해 승패를 정한다 */
    fun playToEnd() {
        while (phase != Phase.END) endPhase()
    }

    /** 현재 단계를 마무리하고 다음 단계로 넘어간다. @return 새 단계 */
    fun endPhase(): Phase {
        when (phase) {
            Phase.REP_TALK -> startPhase(Phase.REP_VOTE)
            Phase.REP_VOTE -> {
                bots.fillRepVotes()
                electRep()
                startPhase(Phase.NIGHT)
            }
            Phase.NIGHT -> {
                bots.fillNight()
                resolveNight()
                if (winner != null) startPhase(Phase.END) else {
                    day++
                    startPhase(Phase.MORNING)
                }
            }
            Phase.MORNING -> {
                aliveList().forEach { if (it !in picked) offers[it]?.randomOrNull(random)?.let { id -> pick(it, id) } }
                startPhase(Phase.DAY)
            }
            Phase.DAY -> startPhase(Phase.VOTE)
            Phase.VOTE -> {
                bots.fillVotes()
                tallyVotes()
                startPhase(Phase.EJECT)
            }
            Phase.EJECT -> startPhase(if (winner != null) Phase.END else Phase.NIGHT)
            Phase.END -> {}
        }
        return phase
    }

    // ================= 첫날: 대표 선출 =================

    fun voteRep(voter: Int, target: Int?) {
        if (phase == Phase.REP_VOTE && alive(voter)) {
            repVotes[voter] = target
            inputSink?.invoke(GameInput.VoteRep(target))
        }
    }

    private fun electRep() {
        val count = repVotes.values.filterNotNull().filter { alive(it) }.groupingBy { it }.eachCount()
        if (count.isEmpty()) return
        val max = count.values.max()
        val tops = count.filter { it.value == max }.keys.sorted()
        val chosen = tops[random.nextInt(tops.size)]   // 동률이면 무작위
        rep = chosen
        publicMsgs += Msg(-1, notice = Notice.RepElected(chosen))
    }

    // ================= 밤 =================

    fun setNightAction(actor: Int, target: Int) {
        val type = actionTypeOf(actor) ?: return
        if (phase == Phase.NIGHT && target in validTargets(actor, type)) {
            nightActions[actor] = NightAction(type, target)
            inputSink?.invoke(GameInput.SetNightAction(target))
        }
    }

    fun setKillVote(voter: Int, target: Int) {
        if (phase == Phase.NIGHT && voter in killers() && target in killTargets()) {
            killVotes[voter] = target
            inputSink?.invoke(GameInput.SetKillVote(target))
        }
    }

    /** 밤에 쓰는 1회성 증강 켜기/끄기 */
    fun toggleNightAugment(i: Int, id: String) {
        if (phase != Phase.NIGHT || id !in ownedOf(i) || AugmentRepo.get(id).timing != Augment.Timing.NIGHT) return
        val set = activeTonight.getOrPut(i) { mutableSetOf() }
        if (!set.remove(id)) set += id
        if (id !in set) augmentTargets.remove(i)
        inputSink?.invoke(GameInput.ToggleNightAugment(id))
    }

    /** 흔적 청소: 기록을 지울 집을 정하고 켠다 */
    fun useTraceWipe(i: Int, house: Int) {
        if (phase != Phase.NIGHT || AugmentId.TRACE_WIPE !in ownedOf(i) || !alive(house)) return
        activeTonight.getOrPut(i) { mutableSetOf() } += AugmentId.TRACE_WIPE
        augmentTargets[i] = house
        inputSink?.invoke(GameInput.TraceWipe(house))
    }

    /** 헌금으로 넘길 수 있는 내 증강 (헌금 자신은 제외) */
    fun giftable(i: Int): List<String> = ownedOf(i).filter { it != AugmentId.OFFERING }.distinct()

    /** 헌금을 받을 수 있는 팀원 */
    fun giftTargets(i: Int): List<Int> = aliveList().filter { it != i && seats[it].isMafia }

    /** 헌금: 내 증강 1개를 마피아 팀원에게 바로 넘긴다 (헌금은 소모) */
    fun giveAugment(from: Int, to: Int, id: String) {
        if (phase != Phase.NIGHT || AugmentId.OFFERING !in ownedOf(from) || id !in giftable(from) || to !in giftTargets(from)) return
        owned[from]?.remove(AugmentId.OFFERING)
        owned[from]?.remove(id)
        owned.getOrPut(to) { mutableListOf() } += id
        history.getOrPut(from) { mutableListOf() } += Notice.GiftSent(to, id)
        note(to, Notice.GiftReceived(from, id))
        inputSink?.invoke(GameInput.Gift(to, id))
    }

    fun submitNight(i: Int) {
        if (phase == Phase.NIGHT) {
            nightDone += i
            inputSink?.invoke(GameInput.SubmitNight)
        }
    }

    private fun note(i: Int, n: Notice) {
        morningPrivate.getOrPut(i) { mutableListOf() } += n
        history.getOrPut(i) { mutableListOf() } += n
    }

    private fun resolveNight() {
        morningPublic.clear()
        morningPrivate.clear()

        // 사용한 1회성 증강은 소모
        activeTonight.forEach { (i, ids) -> ids.forEach { owned[i]?.remove(it) } }
        val passive = owned.mapValues { (_, ids) -> ids.filter { AugmentRepo.get(it).uses == Augment.Uses.PERSIST }.toSet() }

        val active = activeTonight.mapValues { it.value.toSet() }
        fun usedTonight(i: Int, id: String) = active[i]?.contains(id) == true
        val r = NightResolver.resolve(
            NightResolver.Input(seats, nightActions.toMap(), killVotes.toMap(),
                active, passive, veteranShield.toSet(), augmentTargets.toMap()),
            random
        )

        // 마감 연장: 홀수 밤에 취재했으면 소모
        if (!isEvenNight()) nightActions.forEach { (actor, a) ->
            if (a.type == ActionType.REPORT) owned[actor]?.remove(AugmentId.DEADLINE)
        }

        nightActions.forEach { (actor, a) -> if (a.type == ActionType.JAM) lastJam[actor] = a.target }
        activeTonight.forEach { (i, ids) -> if (AugmentId.ENERGY_DRINK in ids) nextDayBoost += i }
        r.shieldUsed?.let { veteranShield.remove(it) }

        // 사망
        val killed = r.killed
        if (killed != null) {
            seats[killed] = seats[killed].copy(alive = false)
            if (rep == killed) rep = null       // 대표가 죽으면 재선출 없이 공석
            morningPublic += Notice.Death(killed)
            dogTag(killed)?.let { morningPublic += it }
        } else {
            morningPublic += Notice.NoDeath
        }

        // 기자 특종 (기자 정체도 함께 공개)
        r.scoop?.let {
            revealedReporter += it.reporter
            morningPublic += Notice.Scoop(it.reporter, it.target, it.visited)
        }

        // 개인 알림
        // 재밍 통지: 프록시 체인을 쓴 해커의 재밍은 통지하지 않는다 (재머 지뢰는 항상 통지)
        val notifiedJam = nightActions.filter { (actor, a) -> a.type == ActionType.JAM && !usedTonight(actor, AugmentId.PROXY_CHAIN) }
            .map { it.value.target }.toSet() + r.mineVictims.values
        r.jammed.forEach { if (alive(it) && it in notifiedJam) note(it, Notice.Jammed) }
        r.mineVictims.keys.forEach { if (alive(it)) note(it, Notice.MineTriggered) }
        r.homeVisitCount.forEach { (home, n) ->
            if (!alive(home)) return@forEach
            if (usedTonight(home, AugmentId.ALARM)) note(home, Notice.Alarm(n))
            note(home, Notice.Visited(if (AugmentId.CCTV in passive[home].orEmpty()) n else null))
        }
        r.police.forEach { (p, res) -> note(p, Notice.Police(res.first, res.second)) }
        r.drone.forEach { (d, res) -> note(d, Notice.Drone(res.first, res.second)) }
        r.homeWatch.forEach { (h, visitors) -> if (alive(h)) note(h, Notice.HomeWatch(visitors)) }
        r.attackTarget?.let { t ->
            // 지원 요청: 조사 대상이 공격당하면 경찰에게 알림
            nightActions.forEach { (p, a) ->
                if (a.type == ActionType.INVESTIGATE && a.target == t && usedTonight(p, AugmentId.POLICE_BACKUP) && alive(p)) note(p, Notice.Backup(t))
            }
            // 왕진 가방: 보호로 공격을 막은 의사에게 알림
            if (r.savedBy == SaveReason.PROTECT) nightActions.forEach { (d, a) ->
                if (a.type == ActionType.PROTECT && a.target == t && d !in r.jammed && AugmentId.DOCTOR_BAG in ownedOf(d)) note(d, Notice.DoctorSaved(t))
            }
        }
        if (r.attackTarget != null && r.savedBy != null) {
            if (r.savedBy != SaveReason.PROTECT) note(r.attackTarget, Notice.Survived(r.savedBy))
            mafiaTeam().forEach { if (alive(it)) note(it, Notice.KillFailed(r.attackTarget)) }
        }

        bots.learnFromNight(r)
        morningPublic.forEach { publicMsgs += Msg(-1, notice = it) }
        checkWinner()
    }

    /** 군번줄: 죽으면 직업을 공개한다 (시민 증명) */
    private fun dogTag(i: Int): Notice? {
        if (AugmentId.DOG_TAG !in ownedOf(i)) return null
        revealedJob += i
        return Notice.DogTag(i)
    }

    // ================= 아침: 증강 3택1 =================

    /**
     * 기획서 1-4: 기본 [범용 × 3], 30% 확률로 세 번째 슬롯이 자기 직업 전용 증강으로 교체.
     * 장마다 등급을 따로 뽑는다 — 일반 65 · 희귀 30 · 특별 5 / 박사 40 · 48 · 12 / 행운의 칩 55 · 40 · 5.
     * 그 등급 카드가 모자라면 다른 등급에서 채운다. 지속형(◇)은 이미 가졌으면 제외.
     * 논문 열람(박사)이 있으면 4장 중에서 고르고, 논문 열람은 소모된다.
     */
    private fun rollOffers(i: Int): List<String> {
        val scientist = seats[i].job == "박사" && !seats[i].isMafia
        val lucky = AugmentId.LUCKY_CHIP in ownedOf(i)
        val count = if (AugmentId.THESIS in ownedOf(i)) {
            owned[i]?.remove(AugmentId.THESIS)
            4
        } else 3
        fun available(a: Augment) = a.uses == Augment.Uses.ONCE || a.id !in ownedOf(i)
        val pool = AugmentRepo.all.filter { it.job == null && available(it) }.toMutableList()
        val jobPool = AugmentRepo.all.filter { it.job == seats[i].job && available(it) }
        val result = mutableListOf<String>()
        for (slot in 0 until count) {
            // 마지막 슬롯은 30% 확률로 직업 전용
            if (slot == count - 1 && jobPool.isNotEmpty() && random.nextDouble() < 0.30) {
                result += jobPool[random.nextInt(jobPool.size)].id
                continue
            }
            if (pool.isEmpty()) break
            val x = random.nextDouble()
            val grade = when {
                scientist -> if (x < 0.12) Grade.SPECIAL else if (x < 0.60) Grade.RARE else Grade.COMMON
                lucky -> if (x < 0.05) Grade.SPECIAL else if (x < 0.45) Grade.RARE else Grade.COMMON
                else -> if (x < 0.05) Grade.SPECIAL else if (x < 0.35) Grade.RARE else Grade.COMMON
            }
            val candidates = pool.filter { it.grade == grade }.ifEmpty { pool }
            val chosen = candidates[random.nextInt(candidates.size)]
            pool.remove(chosen)
            result += chosen.id
        }
        return result
    }

    fun pick(i: Int, id: String) {
        if (phase != Phase.MORNING || i in picked || offers[i]?.contains(id) != true) return
        picked[i] = id
        owned.getOrPut(i) { mutableListOf() } += id
        history.getOrPut(i) { mutableListOf() } += Notice.AugmentGained(id)
        inputSink?.invoke(GameInput.Pick(id))
    }

    // ================= 낮 채팅 =================

    fun channelFor(i: Int): Channel? = when {
        !alive(i) -> Channel.DEAD
        phase.isTalk -> Channel.PUBLIC
        phase == Phase.NIGHT && seats[i].isMafia -> Channel.MAFIA
        else -> null
    }

    /** @return 전송 성공 여부 */
    fun send(i: Int, text: String, channel: Channel): Boolean {
        val t = text.trim()
        if (t.isEmpty() || channelFor(i) != channel) return false
        val m = Msg(i, t.take(chatLimit(i)))
        if (!isMirror) when (channel) {
            Channel.PUBLIC -> publicMsgs += m
            Channel.MAFIA -> mafiaMsgs += m
            Channel.DEAD -> deadMsgs += m
        }
        inputSink?.invoke(GameInput.Chat(t, channel))
        return true
    }

    fun postBot(channel: Channel, m: Msg) {
        when (channel) {
            Channel.PUBLIC -> publicMsgs += m
            Channel.MAFIA -> mafiaMsgs += m
            Channel.DEAD -> deadMsgs += m
        }
    }

    // ================= 투표 · 방출 =================

    fun vote(voter: Int, target: Int?) {
        if (phase == Phase.VOTE && alive(voter) && (target == null || (alive(target) && target != voter))) {
            votes[voter] = target
            inputSink?.invoke(GameInput.Vote(target))
        }
    }

    fun useDoubleVote(i: Int) {
        if (phase == Phase.VOTE && AugmentId.DOUBLE_VOTE in ownedOf(i) && i !in doubleVoters) {
            owned[i]?.remove(AugmentId.DOUBLE_VOTE)
            doubleVoters += i
            inputSink?.invoke(GameInput.UseDoubleVote)
        }
    }

    fun useBribe(i: Int, target: Int) {
        if (phase == Phase.VOTE && AugmentId.BRIBE in ownedOf(i) && alive(target) && i !in bribes) {
            owned[i]?.remove(AugmentId.BRIBE)
            bribes[i] = target
            inputSink?.invoke(GameInput.UseBribe(target))
        }
    }

    /** 최다 득표 1명 방출. 동률이거나 0표면 방출기를 가동하지 않는다. */
    private fun tallyVotes() {
        val tally = MutableList(seats.size) { 0 }
        var abstain = 0
        votes.forEach { (voter, target) ->
            if (!alive(voter)) return@forEach
            if (target == null) abstain++ else tally[target] += voteWeight(voter)
        }
        bribes.values.forEach { tally[it] += 1 }
        val bribeUsed = bribes.isNotEmpty()
        if (bribeUsed) publicMsgs += Msg(-1, notice = Notice.BribeUsed)

        val max = tally.max()
        val tops = tally.indices.filter { tally[it] == max }
        val out = if (max > 0 && tops.size == 1) tops[0] else null
        val robot = out != null && seats[out].isMafia && !seats[out].isZealot   // 광신도는 판독 '인간'
        if (out != null) {
            seats[out] = seats[out].copy(alive = false)
            if (rep == out) rep = null
            ejectedRobot[out] = robot
            publicMsgs += Msg(-1, notice = Notice.Ejected(out, robot))
            dogTag(out)?.let { publicMsgs += Msg(-1, notice = it) }
        } else {
            publicMsgs += Msg(-1, notice = Notice.NoEjection)
        }
        // 투표는 익명: 누가 누구에게 투표했는지는 남기지 않고 득표수만 공개한다
        lastEject = EjectResult(out, tally, abstain, robot, bribeUsed)
        bots.learnFromEject(out, robot)
        checkWinner()
    }

    /** 승리 조건: 마피아(광신도 포함) 전멸 → 시민 승 / 마피아 수 ≥ 시민 수 → 마피아 승 */
    private fun checkWinner() {
        val mafia = aliveList().count { seats[it].isMafia }
        val citizen = aliveList().count { !seats[it].isMafia }
        winner = when {
            mafia == 0 -> Team.CITIZEN
            mafia >= citizen -> Team.MAFIA
            else -> null
        }
        winner?.let { publicMsgs += Msg(-1, notice = Notice.Win(it)) }
    }
}
