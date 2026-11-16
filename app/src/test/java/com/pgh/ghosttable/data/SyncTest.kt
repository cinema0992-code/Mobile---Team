package com.pgh.ghosttable.data

import com.pgh.ghosttable.data.game.*
import org.junit.Before
import org.junit.Test
import kotlin.random.Random

/**
 * 여러 기기로 하는 판의 동기화 검증 (서버 없이 JVM 에서).
 *  - 방장 엔진 + 참가자 거울 엔진이 서버를 거쳐도(Firebase 가 돌려주는 모양 흉내) 같은 화면이 되는지
 *  - 게임이 끝나기 전에는 남의 직업이 공개 상태에 실리지 않는지
 *  - 서버에서 온 엉터리 입력이 방장 엔진을 망가뜨리지 못하는지
 */
class SyncTest {

    /** Firebase 가 돌려주는 모양을 흉내: 숫자는 Long, 빈 목록은 사라짐, 목록은 가끔 {"0":..,"1":..} 맵으로 */
    fun fb(x: Any?, rnd: Random): Any? = when (x) {
        null -> null
        is Map<*, *> -> x.entries.mapNotNull { (k, v) -> fb(v, rnd)?.let { k.toString() to it } }.toMap().ifEmpty { null }
        is List<*> -> if (x.isEmpty()) null else {
            val items = x.map { fb(it, rnd) }
            if (rnd.nextBoolean()) items else items.mapIndexed { i, v -> i.toString() to v }.toMap()
        }
        is Int -> x.toLong()
        is Enum<*> -> x.name
        else -> x
    }

    class Dev(val seat: Int, val e: GameEngine, val queue: MutableList<Pair<Int, GameInput>>)

    fun players(n: Int, humans: Int) = (0 until n).map { i ->
        Player("P$i", if (i % 2 == 0) Gender.MALE else Gender.FEMALE, if (i == 0) Kind.ME else if (i < humans) Kind.HUMAN else Kind.AI)
    }

    fun act(e: GameEngine, me: Int, rnd: Random) {
        if (!e.alive(me)) return
        when (e.phase) {
            Phase.REP_TALK, Phase.DAY -> e.send(me, "안녕 $me", Channel.PUBLIC)
            Phase.REP_VOTE -> e.voteRep(me, e.aliveList().first { it != me })
            Phase.NIGHT -> {
                if (me in e.killers()) e.setKillVote(me, e.killTargets().first())
                e.actionTypeOf(me)?.let { t -> e.validTargets(me, t).firstOrNull()?.let { e.setNightAction(me, it) } }
                e.ownedOf(me).distinct().filter { AugmentRepo.get(it).timing == Augment.Timing.NIGHT }.forEach { id ->
                    when (id) {
                        AugmentId.TRACE_WIPE -> e.useTraceWipe(me, e.aliveList().first())
                        AugmentId.OFFERING -> { val g = e.giftable(me).firstOrNull(); val t = e.giftTargets(me).firstOrNull(); if (g != null && t != null) e.giveAugment(me, t, g) }
                        else -> e.toggleNightAugment(me, id)
                    }
                }
                if (e.seats[me].isMafia) e.send(me, "마피아 채팅", Channel.MAFIA)
                e.submitNight(me)
            }
            Phase.MORNING -> e.offers[me]?.firstOrNull()?.let { e.pick(me, it) }
            Phase.VOTE -> {
                if (AugmentId.DOUBLE_VOTE in e.ownedOf(me)) e.useDoubleVote(me)
                e.vote(me, if (rnd.nextInt(8) == 0) null else e.aliveList().first { it != me })
            }
            else -> {}
        }
    }

    @Before
    fun setUp() {
        AugmentRepo.use(listOf(
            Augment("energy_drink", "에너지 드링크", Grade.COMMON, Augment.Uses.ONCE, Augment.Timing.NIGHT, 6, false, "", null),
            Augment("silencer_shoes", "소음기 신발", Grade.COMMON, Augment.Uses.ONCE, Augment.Timing.NIGHT, 5, false, "", null),
            Augment("door_cctv", "현관 CCTV", Grade.COMMON, Augment.Uses.PERSIST, Augment.Timing.PASSIVE, 5, false, "", null),
            Augment("home_alarm", "방범 알람", Grade.COMMON, Augment.Uses.ONCE, Augment.Timing.NIGHT, 5, false, "", null),
            Augment("privacy_curtain", "위장 커튼", Grade.COMMON, Augment.Uses.ONCE, Augment.Timing.NIGHT, 5, false, "", null),
            Augment("lucky_chip", "행운의 칩", Grade.COMMON, Augment.Uses.PERSIST, Augment.Timing.PASSIVE, 0, false, "", null),
            Augment("jammer_mine", "재머 지뢰", Grade.RARE, Augment.Uses.ONCE, Augment.Timing.NIGHT, 1, false, "", null),
            Augment("firewall", "방화벽", Grade.RARE, Augment.Uses.ONCE, Augment.Timing.NIGHT, 3, false, "", null),
            Augment("double_vote", "이중 투표권", Grade.RARE, Augment.Uses.ONCE, Augment.Timing.VOTE, 0, false, "", null),
            Augment("bribe", "매수", Grade.SPECIAL, Augment.Uses.ONCE, Augment.Timing.VOTE, 0, true, "", null),
            Augment("police_backup", "지원 요청", Grade.COMMON, Augment.Uses.ONCE, Augment.Timing.NIGHT, 5, false, "", "경찰"),
            Augment("doctor_bag", "왕진 가방", Grade.COMMON, Augment.Uses.PERSIST, Augment.Timing.PASSIVE, 3, false, "", "의사"),
            Augment("dog_tag", "군번줄", Grade.COMMON, Augment.Uses.PERSIST, Augment.Timing.PASSIVE, 6, false, "", "퇴역 군인"),
            Augment("thesis", "논문 열람", Grade.COMMON, Augment.Uses.ONCE, Augment.Timing.PASSIVE, 0, false, "", "박사"),
            Augment("deadline_ext", "마감 연장", Grade.COMMON, Augment.Uses.ONCE, Augment.Timing.PASSIVE, 6, false, "", "기자"),
            Augment("mini_drone", "소형 드론", Grade.COMMON, Augment.Uses.PERSIST, Augment.Timing.PASSIVE, 5, false, "", "드론 오퍼레이터"),
            Augment("proxy_chain", "프록시 체인", Grade.COMMON, Augment.Uses.ONCE, Augment.Timing.NIGHT, 1, false, "", "해커"),
            Augment("offering", "헌금", Grade.COMMON, Augment.Uses.ONCE, Augment.Timing.NIGHT, 0, false, "", "광신도"),
            Augment("trace_wipe", "흔적 청소", Grade.COMMON, Augment.Uses.ONCE, Augment.Timing.NIGHT, 4, false, "", "고스트"),
        ))
    }

    @Test
    fun multiDeviceGamesStayInSync() {
        // ---- 2) 여러 기기: 방장 + 참가자 거울, 서버 변환을 거쳐 같은 화면이 되는가 ----
        var games = 0; var checks = 0
        for (n in listOf(6, 8, 10)) for (humans in 1..3) repeat(8) { round ->
            val rnd = Random(n * 1000 + humans * 100 + round)
            val (seats, hostSeat) = Rules.assign(players(n, humans), null)
            val humanSeats = seats.indices.filter { seats[it].player.kind != Kind.AI }.toSet()
            val host = GameEngine(seats, hostSeat, seed = rnd.nextLong(), humanSeats = humanSeats)

            val meta = SeatCodec.metaFromList(fb(SeatCodec.metaToList(seats), rnd))!!
            val queue = mutableListOf<Pair<Int, GameInput>>()
            val guests = (humanSeats - hostSeat).map { s ->
                val role = SeatCodec.roleFromMap(fb(SeatCodec.roleToMap(s, seats), rnd) as Map<*, *>, n)!!
                check(role.seat == s && role.team == seats[s].team && role.job == seats[s].job)
                if (seats[s].isMafia) check(role.mates.keys == seats.indices.filter { it != s && seats[it].isMafia }.toSet()) else check(role.mates.isEmpty())
                val m = GameEngine(SeatCodec.mirrorSeats(meta, role), s, humanSeats = setOf(s))
                m.isMirror = true; m.inputSink = { queue += s to it }
                Dev(s, m, queue)
            }
            // 거울이 모르는 정보: 시민/다른 팀의 직업은 "?" 여야 한다
            guests.forEach { gdev -> gdev.e.seats.forEachIndexed { i, st ->
                if (i != gdev.seat && !(gdev.e.me.isMafia && seats[i].isMafia)) check(st.job == "?" && !st.isMafia) { "정보 누출 $i" }
            } }

            var phaseSeq = 0; var lastKey = ""
            fun sync() {
                val key = "${host.phase}${host.day}"
                if (key != lastKey) { phaseSeq++; lastKey = key }
                val pub = StateCodec.publicFromMap(fb(StateCodec.publicToMap(host, phaseSeq, 30), rnd) as Map<*, *>, n)!!
                val pubMsgs = host.publicMsgs.map { NoticeCodec.msgFromMap(fb(NoticeCodec.msgToMap(it), rnd) as Map<*, *>)!! }
                val deadMsgs = host.deadMsgs.map { NoticeCodec.msgFromMap(fb(NoticeCodec.msgToMap(it), rnd) as Map<*, *>)!! }
                for (d in guests) {
                    d.e.mirrorPublic(pub)
                    d.e.publicMsgs.clear(); d.e.publicMsgs.addAll(pubMsgs)
                    d.e.deadMsgs.clear(); d.e.deadMsgs.addAll(deadMsgs)
                    d.e.mirrorPrivate(StateCodec.privateFromMap(fb(StateCodec.privateToMap(host, d.seat), rnd) as Map<*, *>))
                }
            }
            fun compare() {
                for (d in guests) {
                    val e = d.e; val s = d.seat
                    check(e.phase == host.phase && e.day == host.day) { "단계 불일치" }
                    check(e.rep == host.rep && e.winner == host.winner) { "대표/승자 불일치" }
                    check(e.seats.map { it.alive } == host.seats.map { it.alive }) { "생존 불일치" }
                    check(e.ownedOf(s).sorted() == host.ownedOf(s).sorted()) { "증강 불일치" }
                    check(e.offers[s].orEmpty() == host.offers[s].orEmpty() && e.picked[s] == host.picked[s]) { "선택지 불일치" }
                    check(e.morningPublic == host.morningPublic) { "아침 공지 불일치" }
                    check(e.morningPrivate[s].orEmpty() == host.morningPrivate[s].orEmpty()) { "개인 알림 불일치" }
                    check(e.history[s].orEmpty() == host.history[s].orEmpty()) { "기록 불일치" }
                    check(e.publicMsgs == host.publicMsgs && e.deadMsgs == host.deadMsgs) { "채팅 불일치" }
                    if (host.seats[s].isMafia) check(e.mafiaMsgs == host.mafiaMsgs) { "마피아 채팅 불일치" }
                    check(e.lastEject == host.lastEject) { "방출 결과 불일치" }
                    check(e.revealedReporter == host.revealedReporter && e.revealedJob == host.revealedJob) { "공개 정보 불일치" }
                    check(e.ejectedRobot == host.ejectedRobot) { "판독 불일치" }
                    check(e.chatLimit(s) == host.chatLimit(s)) { "발언 제한 불일치" }
                    host.revealedJob.forEach { check(e.seats[it].job == host.seats[it].job) }
                    if (host.phase == Phase.END) e.seats.forEachIndexed { i, st ->
                        check(st.job == host.seats[i].job && st.team == host.seats[i].team && st.player.name == host.seats[i].player.name) { "종료 공개 불일치" }
                    }
                    checks++
                }
            }

            host.start(); sync(); compare()
            var steps = 0
            while (host.phase != Phase.END && steps < 300) {
                steps++
                val phase = host.phase
                // 사람들이 행동 (참가자는 거울 엔진으로, 방장은 자기 엔진으로)
                act(host, hostSeat, rnd)
                guests.forEach { act(it.e, it.seat, rnd) }
                // 참가자 입력이 서버를 거쳐 방장에게 도착
                val inputs = queue.toList(); queue.clear()
                for ((seat, input) in inputs) {
                    val back = InputCodec.fromMap(fb(InputCodec.toMap(input), rnd) as Map<*, *>)
                    check(back == input) { "입력 변환 불일치 $input -> $back" }
                    host.applyInput(seat, back!!)
                }
                if (phase in listOf(Phase.REP_VOTE, Phase.NIGHT, Phase.MORNING, Phase.VOTE)) check(host.humanDone()) { "모두 입력했는데 humanDone 이 false: $phase day ${host.day}" }
                // 거울에도 내 입력이 반영돼 있다 (낙관적 반영) — 방장 결과와 맞는지는 단계가 끝난 뒤 비교
                host.endPhase(); sync(); compare()
            }
            check(host.phase == Phase.END && host.winner != null) { "다기기 판이 안 끝남 n=$n humans=$humans round=$round" }
            guests.forEach { check(it.e.phase == Phase.END && it.e.winner == host.winner) }
            games++
        }
        check(games > 0 && checks > 0)
    }

    @Test
    fun othersJobsAreHiddenUntilEnd() {
        val (seats, hostSeat) = Rules.assign(players(8, 3), null)
        val humans = seats.indices.filter { seats[it].player.kind != Kind.AI }.toSet()
        val host = GameEngine(seats, hostSeat, seed = 7L, humanSeats = humans); host.start()
        var steps = 0
        while (host.phase != Phase.END && steps++ < 300) {
            val pub = StateCodec.publicToMap(host, 1, 30)
            check(!pub.containsKey("reveal")) { "종료 전에 직업이 공개됨" }
            val jobs = (pub["jobs"] as? List<*>).orEmpty().map { it.toString().substringBefore("|").toInt() }.toSet()
            check(jobs == host.revealedJob) { "군번줄 외의 직업이 공개 상태에 있음" }
            // 마피아 채팅은 개인 상태에만, 그것도 마피아에게만
            seats.indices.forEach { s ->
                check(StateCodec.privateToMap(host, s).containsKey("maf") == seats[s].isMafia) { "마피아 채팅 노출 범위 오류" }
            }
            host.endPhase()
        }
        check(StateCodec.publicToMap(host, 1, 30).containsKey("reveal"))
    }

    @Test
    fun badInputsAreIgnored() {
        // ---- 3) 서버에서 온 엉터리 입력이 방장을 죽이지 못하는가 ----
        val (seats, hostSeat) = Rules.assign(players(6, 2), null)
        val host = GameEngine(seats, hostSeat, humanSeats = setOf(0, 1)); host.start()
        val evil = listOf(
            GameInput.VoteRep(99), GameInput.VoteRep(-5), GameInput.Vote(99), GameInput.UseBribe(99), GameInput.UseBribe(-1),
            GameInput.SetKillVote(99), GameInput.SetNightAction(-9), GameInput.TraceWipe(77), GameInput.Gift(88, "x"),
            GameInput.Pick("zzz"), GameInput.ToggleNightAugment("nope"), GameInput.Chat("x".repeat(500), Channel.MAFIA),
            GameInput.Chat("hi", Channel.DEAD), GameInput.SubmitNight, GameInput.UseDoubleVote
        )
        var guard = 0
        while (host.phase != Phase.END && guard++ < 50) {
            for (actor in listOf(1, -1, 6, 99)) for (inp in evil) host.applyInput(actor, inp)
            for (inp in evil) host.applyInput(1, inp)
            host.endPhase()
        }
        check(host.phase == Phase.END)
        check(InputCodec.fromMap(mapOf("t" to "vote", "a" to "x")) == GameInput.Vote(null))
        check(InputCodec.fromMap(mapOf("t" to "bogus")) == null && InputCodec.fromMap(mapOf<String, Any>()) == null)
        check(InputCodec.fromMap(mapOf("t" to "chat", "s" to "a", "c" to "NOPE")) == null)
        check(StateCodec.publicFromMap(mapOf<String, Any>(), 6) == null)
    }
}
