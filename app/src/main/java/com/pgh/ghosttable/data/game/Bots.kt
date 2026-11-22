package com.pgh.ghosttable.data.game

import com.pgh.ghosttable.data.GameData
import kotlin.random.Random

/**
 * AI 플레이어(봇)의 결정 — 규칙 기반의 간단한 판단.
 * 기획서 2-5: "서버 측 더미 플레이어 … 이 코드가 AI 봇의 기반이 된다"
 *
 * - 의심도(suspicion): 공개된 정보(경찰 주장, 기자 특종)로 올라가고, 투표 대상 고르기에 쓴다.
 * - 봇 경찰은 낮에 조사 결과를 채팅으로 주장한다.
 */
class Bots(private val g: GameEngine, private val random: Random) {

    private val suspicion = mutableMapOf<Int, Int>()
    private val policeFound = mutableMapOf<Int, MutableList<Pair<Int, PoliceVerdict>>>()
    private val claimedPolice = mutableSetOf<Int>()
    private val pendingClaims = ArrayDeque<Msg>()

    private fun isBot(i: Int) = i !in g.humans   // 사람이 앉은 좌석이 아니면 AI
    private fun bots() = g.aliveList().filter { isBot(it) }
    private fun <T> List<T>.pickOrNull(): T? = if (isEmpty()) null else this[random.nextInt(size)]

    /** 의심도가 가장 높은 사람 (없으면 무작위) */
    private fun mostSuspicious(candidates: List<Int>): Int? {
        if (candidates.isEmpty()) return null
        val best = candidates.maxOf { suspicion[it] ?: 0 }
        return if (best > 0) candidates.filter { (suspicion[it] ?: 0) == best }.pickOrNull() else candidates.pickOrNull()
    }

    // ---------------- 첫날 대표 선출 ----------------
    fun fillRepVotes() {
        bots().forEach { b ->
            if (b !in g.repVotes) g.voteRep(b, g.aliveList().filter { it != b }.pickOrNull())
        }
    }

    // ---------------- 밤 ----------------
    fun fillNight() {
        // 마피아: 팀이 한 사람을 같이 노린다 (경찰을 주장한 사람 → 대표 → 무작위)
        val killers = g.killers().filter { isBot(it) }
        if (killers.isNotEmpty()) {
            val targets = g.killTargets()
            val teamTarget = targets.firstOrNull { it in claimedPolice }
                ?: g.rep?.takeIf { it in targets && random.nextDouble() < 0.5 }
                ?: targets.pickOrNull()
            if (teamTarget != null) killers.forEach { if (it !in g.killVotes) g.setKillVote(it, teamTarget) }
        }

        bots().forEach { b ->
            val type = g.actionTypeOf(b)
            if (type != null && b !in g.nightActions) {
                val options = g.validTargets(b, type)
                val target = when (type) {
                    ActionType.INVESTIGATE -> options.filter { t -> policeFound[b].orEmpty().none { it.first == t } }.ifEmpty { options }.pickOrNull()
                    ActionType.PROTECT -> options.firstOrNull { it in claimedPolice } ?: options.pickOrNull()
                    ActionType.JAM -> if (g.seats[b].isMafia) options.filter { !g.seats[it].isMafia }.pickOrNull() else options.pickOrNull()
                    ActionType.FORGE -> options.pickOrNull()
                    else -> options.pickOrNull()
                }
                if (target != null) g.setNightAction(b, target)
            }
            // 밤 증강: 가지고 있으면 절반 확률로 사용
            g.ownedOf(b).filter { AugmentRepo.get(it).timing == Augment.Timing.NIGHT }.distinct().forEach { id ->
                if (random.nextDouble() >= 0.5 || g.activeTonight[b]?.contains(id) == true) return@forEach
                when (id) {
                    // 흔적 청소: 오늘 밤 팀이 습격하는 집의 기록을 지운다
                    AugmentId.TRACE_WIPE -> g.killVotes.values.firstOrNull()?.let { g.useTraceWipe(b, it) }
                    // 헌금: 가진 증강 하나를 로봇 팀원에게
                    AugmentId.OFFERING -> {
                        val gift = g.giftable(b).pickOrNull()
                        val to = g.giftTargets(b).pickOrNull()
                        if (gift != null && to != null) g.giveAugment(b, to, gift)
                    }
                    else -> g.toggleNightAugment(b, id)
                }
            }
            g.submitNight(b)
        }
    }

    fun learnFromNight(r: NightResolver.Result) {
        r.police.forEach { (p, res) -> policeFound.getOrPut(p) { mutableListOf() } += res }
        // 기자 특종에서 '죽은 사람 집에 다녀간 사람'은 크게 의심
        r.scoop?.let { s -> if (s.visited != null && s.visited == r.killed) suspicion[s.target] = (suspicion[s.target] ?: 0) + 4 }
    }

    // ---------------- 낮: 경찰 주장 ----------------
    fun prepareDayClaims() {
        pendingClaims.clear()
        policeFound.forEach { (p, list) ->
            if (!isBot(p) || !g.alive(p)) return@forEach
            val (target, verdict) = list.lastOrNull() ?: return@forEach
            if (!g.alive(target)) return@forEach
            val nick = g.seats[target].nick
            val line = when (verdict) {
                PoliceVerdict.ROBOT -> { suspicion[target] = (suspicion[target] ?: 0) + 5; "제가 경찰입니다. 어젯밤 $nick 님을 조사했는데 로봇으로 나왔어요. 오늘은 $nick 님 내보냅시다." }
                PoliceVerdict.SUSPICIOUS -> { suspicion[target] = (suspicion[target] ?: 0) + 2; "경찰인데요, $nick 님 조사 결과가 '수상함'이에요. 퇴역 군인일 수도 있지만 지켜봐야 해요." }
                PoliceVerdict.HUMAN -> { suspicion[target] = (suspicion[target] ?: 0) - 2; if (random.nextDouble() < 0.5) null else "경찰입니다. $nick 님은 인간으로 나왔어요." }
            }
            if (line != null) {
                claimedPolice += p
                pendingClaims += Msg(p, line)
            }
        }
    }

    /** 낮에 봇 한 명이 말한다 (화면이 2~4초마다 부름) */
    fun dayChatter(): Msg? {
        pendingClaims.removeFirstOrNull()?.let { if (g.alive(it.who)) return it }
        val speaker = bots().pickOrNull() ?: return null
        val target = g.aliveList().filter { it != speaker }.pickOrNull() ?: return null
        // 첫날 대표 후보 토론에서는 대표 이야기만
        val lines = if (g.phase == Phase.REP_TALK) GameData.repLines else GameData.botLines
        val line = lines.pickOrNull() ?: return null
        return Msg(speaker, line.replace("{t}", g.seats[target].nick))
    }

    // ---------------- LLM 대사용 도우미 (BotTalker 가 쓴다 — 판단은 여전히 이 클래스의 규칙이 한다) ----------------

    /** 아직 말하지 않은 경찰 주장(조사 결과 공개)이 있는가. 있으면 규칙 기반 문장을 그대로 쓴다 (사실과 어긋나면 안 되므로) */
    fun hasPendingClaim() = pendingClaims.any { g.alive(it.who) }

    /** 대기 중인 경찰 주장 한 건을 꺼낸다 (죽은 사람의 주장은 버린다). 없으면 null. 샘플 대사는 섞지 않는다 */
    fun popClaim(): Msg? {
        while (true) {
            val c = pendingClaims.removeFirstOrNull() ?: return null
            if (g.alive(c.who)) return c
        }
    }

    fun pickDaySpeaker(): Int? = bots().pickOrNull()
    fun pickReplySpeaker(): Int? = bots().pickOrNull()
    fun pickMafiaSpeaker(): Int? = g.killers().filter { isBot(it) }.pickOrNull()

    /**
     * 이 봇이 지금 가장 의심하는 사람 (투표 규칙과 같은 기준). 의심할 근거가 없으면 null.
     * LLM 에게 알려 줘서 대사가 실제 투표와 어긋나지 않게 한다.
     */
    fun suspectOf(b: Int): Int? {
        val maf = g.seats[b].isMafia
        val candidates = g.aliveList().filter { it != b && !(maf && g.seats[it].isMafia) }
        val best = candidates.maxOfOrNull { suspicion[it] ?: 0 } ?: return null
        return if (best > 0) candidates.filter { (suspicion[it] ?: 0) == best }.pickOrNull() else null
    }

    /** 사람의 말에 대한 대답 (toNick = 말한 사람의 게임 속 닉네임) */
    fun reply(toNick: String = g.me.nick): Msg? {
        val speaker = bots().pickOrNull() ?: return null
        return Msg(speaker, GameData.replyLines.pickOrNull()!!.replace("{me}", toNick))
    }

    /** 밤 마피아 채팅 */
    fun mafiaChatter(): Msg? {
        val speaker = g.killers().filter { isBot(it) }.pickOrNull() ?: return null
        val target = g.killTargets().pickOrNull() ?: return null
        return Msg(speaker, GameData.mafiaLines.pickOrNull()!!.replace("{t}", g.seats[target].nick))
    }

    /** 사망자 채팅 */
    fun deadChatter(): Msg? {
        val speaker = g.seats.indices.filter { isBot(it) && !g.alive(it) }.pickOrNull() ?: return null
        return Msg(speaker, GameData.deadLines.pickOrNull()!!)
    }

    // ---------------- 투표 ----------------
    fun fillVotes() {
        val myVote = g.humans.sorted().firstNotNullOfOrNull { g.votes[it] }   // 사람이 던진 표 (봇이 따라 던질 수 있다)
        bots().forEach { b ->
            if (b in g.votes) return@forEach
            val maf = g.seats[b].isMafia
            val candidates = g.aliveList().filter { it != b && !(maf && g.seats[it].isMafia) }
            val target = when {
                random.nextDouble() < 0.1 -> null                                     // 기권
                !maf && myVote != null && myVote != b && random.nextDouble() < 0.3 -> myVote
                else -> mostSuspicious(candidates)
            }
            g.vote(b, target)
            // 투표 증강
            if (target != null && AugmentId.DOUBLE_VOTE in g.ownedOf(b) && random.nextDouble() < 0.6) g.useDoubleVote(b)
            if (target != null && AugmentId.BRIBE in g.ownedOf(b) && random.nextDouble() < 0.6) g.useBribe(b, target)
        }
    }

    fun learnFromEject(out: Int?, robot: Boolean) {
        if (out == null) return
        // 로봇으로 판독되면, 그 사람을 '인간'이라 감싼 경찰 주장은 의심
        if (!robot) claimedPolice.forEach { p ->
            if (policeFound[p].orEmpty().any { it.first == out && it.second == PoliceVerdict.ROBOT }) suspicion[p] = (suspicion[p] ?: 0) + 4
        }
    }
}
