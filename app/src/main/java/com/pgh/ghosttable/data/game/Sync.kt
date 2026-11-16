package com.pgh.ghosttable.data.game

import com.pgh.ghosttable.data.Team

/*
 * 여러 기기가 한 판을 같이 할 때 주고받는 데이터의 모양과 변환 (순수 Kotlin — Firebase · 안드로이드를 쓰지 않는다).
 *
 *  - 방장 기기가 GameEngine 을 돌린다. 참가자 기기는 '내 입력'(GameInput)만 방장에게 보내고,
 *    방장이 올려 주는 공개 상태(PublicState) · 내 개인 상태(PrivateState)로 화면을 그린다.
 *  - 서버(Realtime Database)에는 Map · List · 문자열 · 숫자 · 불리언만 올라간다. 이 파일이 그 변환을 맡는다.
 *  - 서버에서 읽은 값은 믿지 않는다: 모양이 틀리면 null 을 돌려주고, 숫자는 범위를 확인한다.
 */

// ================= 참가자 → 방장: 입력 =================

/** 참가자가 방장에게 보내는 입력 한 가지. 화면이 엔진에 하던 호출과 1:1 로 대응한다 */
sealed class GameInput {
    data class VoteRep(val target: Int?) : GameInput()
    object SubmitNight : GameInput()
    object UseDoubleVote : GameInput()
    data class UseBribe(val target: Int) : GameInput()
    data class Vote(val target: Int?) : GameInput()
    data class SetKillVote(val target: Int) : GameInput()
    data class SetNightAction(val target: Int) : GameInput()
    data class ToggleNightAugment(val id: String) : GameInput()
    data class TraceWipe(val house: Int) : GameInput()
    data class Gift(val to: Int, val id: String) : GameInput()
    data class Pick(val id: String) : GameInput()
    data class Chat(val text: String, val channel: Channel) : GameInput()
}

/** 서버 필드 이름 (database.rules.json 의 games/{코드}/inputs/{키} 와 같아야 한다) */
object InputKey {
    const val TYPE = "t"
    const val NUM = "a"
    const val TEXT = "s"
    const val CHANNEL = "c"
    const val UID = "uid"
}

object InputCodec {

    fun toMap(i: GameInput): Map<String, Any> = when (i) {
        is GameInput.VoteRep -> mapOf(InputKey.TYPE to "voteRep", InputKey.NUM to (i.target ?: -1))
        GameInput.SubmitNight -> mapOf(InputKey.TYPE to "submitNight")
        GameInput.UseDoubleVote -> mapOf(InputKey.TYPE to "doubleVote")
        is GameInput.UseBribe -> mapOf(InputKey.TYPE to "bribe", InputKey.NUM to i.target)
        is GameInput.Vote -> mapOf(InputKey.TYPE to "vote", InputKey.NUM to (i.target ?: -1))
        is GameInput.SetKillVote -> mapOf(InputKey.TYPE to "kill", InputKey.NUM to i.target)
        is GameInput.SetNightAction -> mapOf(InputKey.TYPE to "action", InputKey.NUM to i.target)
        is GameInput.ToggleNightAugment -> mapOf(InputKey.TYPE to "toggle", InputKey.TEXT to i.id)
        is GameInput.TraceWipe -> mapOf(InputKey.TYPE to "wipe", InputKey.NUM to i.house)
        is GameInput.Gift -> mapOf(InputKey.TYPE to "gift", InputKey.NUM to i.to, InputKey.TEXT to i.id)
        is GameInput.Pick -> mapOf(InputKey.TYPE to "pick", InputKey.TEXT to i.id)
        is GameInput.Chat -> mapOf(InputKey.TYPE to "chat", InputKey.TEXT to i.text, InputKey.CHANNEL to i.channel.name)
    }

    /** 서버에서 읽은 값 → 입력. 모양이 틀리면 null */
    fun fromMap(m: Map<*, *>): GameInput? {
        val type = m[InputKey.TYPE] as? String ?: return null
        val num = (m[InputKey.NUM] as? Number)?.toInt()
        val text = m[InputKey.TEXT] as? String
        fun nullable() = num?.takeIf { it >= 0 }
        return when (type) {
            "voteRep" -> GameInput.VoteRep(nullable())
            "submitNight" -> GameInput.SubmitNight
            "doubleVote" -> GameInput.UseDoubleVote
            "bribe" -> GameInput.UseBribe(num ?: return null)
            "vote" -> GameInput.Vote(nullable())
            "kill" -> GameInput.SetKillVote(num ?: return null)
            "action" -> GameInput.SetNightAction(num ?: return null)
            "toggle" -> GameInput.ToggleNightAugment(text ?: return null)
            "wipe" -> GameInput.TraceWipe(num ?: return null)
            "gift" -> GameInput.Gift(num ?: return null, text ?: return null)
            "pick" -> GameInput.Pick(text ?: return null)
            "chat" -> {
                val ch = Channel.values().firstOrNull { it.name == m[InputKey.CHANNEL] } ?: return null
                GameInput.Chat(text ?: return null, ch)
            }
            else -> null
        }
    }
}

// ================= 공지 · 채팅 =================

object NoticeCodec {

    fun toMap(n: Notice): Map<String, Any> = when (n) {
        is Notice.Broadcast -> mapOf("k" to "broadcast", "a" to n.robots)
        is Notice.PhaseStart -> mapOf("k" to "phase", "p" to n.phase.name, "a" to n.day)
        is Notice.RepElected -> mapOf("k" to "rep", "a" to n.who)
        is Notice.Death -> mapOf("k" to "death", "a" to n.who)
        Notice.NoDeath -> mapOf("k" to "noDeath")
        is Notice.Scoop -> buildMap<String, Any> {
            put("k", "scoop"); put("a", n.reporter); put("b", n.target)
            n.visited?.let { put("c", it) }
        }
        Notice.BribeUsed -> mapOf("k" to "bribe")
        is Notice.Ejected -> mapOf("k" to "ejected", "a" to n.who, "f" to n.robot)
        Notice.NoEjection -> mapOf("k" to "noEjection")
        is Notice.Win -> mapOf("k" to "win", "t" to n.team.name)
        is Notice.DogTag -> mapOf("k" to "dogTag", "a" to n.who)
        is Notice.Visited -> buildMap<String, Any> { put("k", "visited"); n.count?.let { put("a", it) } }
        is Notice.Police -> mapOf("k" to "police", "a" to n.target, "v" to n.verdict.name)
        is Notice.Drone -> mapOf("k" to "drone", "a" to n.target, "l" to n.visitors)
        Notice.Jammed -> mapOf("k" to "jammed")
        is Notice.Survived -> mapOf("k" to "survived", "r" to n.reason.name)
        is Notice.KillFailed -> mapOf("k" to "killFailed", "a" to n.target)
        Notice.ReportNotAllowed -> mapOf("k" to "reportNotAllowed")
        is Notice.AugmentGained -> mapOf("k" to "augment", "s" to n.id)
        is Notice.Alarm -> mapOf("k" to "alarm", "a" to n.count)
        Notice.MineTriggered -> mapOf("k" to "mine")
        is Notice.Backup -> mapOf("k" to "backup", "a" to n.target)
        is Notice.DoctorSaved -> mapOf("k" to "doctorSaved", "a" to n.target)
        is Notice.HomeWatch -> mapOf("k" to "homeWatch", "l" to n.visitors)
        is Notice.GiftReceived -> mapOf("k" to "giftReceived", "a" to n.from, "s" to n.id)
        is Notice.GiftSent -> mapOf("k" to "giftSent", "a" to n.to, "s" to n.id)
    }

    fun fromMap(m: Map<*, *>): Notice? {
        val a = (m["a"] as? Number)?.toInt()
        val b = (m["b"] as? Number)?.toInt()
        val c = (m["c"] as? Number)?.toInt()
        val s = m["s"] as? String
        return when (m["k"] as? String) {
            "broadcast" -> Notice.Broadcast(a ?: return null)
            "phase" -> Notice.PhaseStart(Phase.values().firstOrNull { it.name == m["p"] } ?: return null, a ?: return null)
            "rep" -> Notice.RepElected(a ?: return null)
            "death" -> Notice.Death(a ?: return null)
            "noDeath" -> Notice.NoDeath
            "scoop" -> Notice.Scoop(a ?: return null, b ?: return null, c)
            "bribe" -> Notice.BribeUsed
            "ejected" -> Notice.Ejected(a ?: return null, m["f"] as? Boolean ?: false)
            "noEjection" -> Notice.NoEjection
            "win" -> Notice.Win(Team.values().firstOrNull { it.name == m["t"] } ?: return null)
            "dogTag" -> Notice.DogTag(a ?: return null)
            "visited" -> Notice.Visited(a)
            "police" -> Notice.Police(a ?: return null, PoliceVerdict.values().firstOrNull { it.name == m["v"] } ?: return null)
            "drone" -> Notice.Drone(a ?: return null, ints(m["l"]))
            "jammed" -> Notice.Jammed
            "survived" -> Notice.Survived(SaveReason.values().firstOrNull { it.name == m["r"] } ?: return null)
            "killFailed" -> Notice.KillFailed(a ?: return null)
            "reportNotAllowed" -> Notice.ReportNotAllowed
            "augment" -> Notice.AugmentGained(s ?: return null)
            "alarm" -> Notice.Alarm(a ?: return null)
            "mine" -> Notice.MineTriggered
            "backup" -> Notice.Backup(a ?: return null)
            "doctorSaved" -> Notice.DoctorSaved(a ?: return null)
            "homeWatch" -> Notice.HomeWatch(ints(m["l"]))
            "giftReceived" -> Notice.GiftReceived(a ?: return null, s ?: return null)
            "giftSent" -> Notice.GiftSent(a ?: return null, s ?: return null)
            else -> null
        }
    }

    fun msgToMap(m: Msg): Map<String, Any> = buildMap<String, Any> {
        put("w", m.who)
        if (m.text.isNotEmpty()) put("t", m.text)
        m.notice?.let { put("n", toMap(it)) }
    }

    fun msgFromMap(m: Map<*, *>): Msg? {
        val who = (m["w"] as? Number)?.toInt() ?: return null
        val notice = (m["n"] as? Map<*, *>)?.let { fromMap(it) }
        if (m["n"] != null && notice == null) return null
        return Msg(who, m["t"] as? String ?: "", notice)
    }
}

// ================= 서버 값 읽기 도우미 =================

/** Firebase 는 연속된 숫자 키 · 배열을 List 로, 빈 배열은 아예 없는 값으로 돌려준다. 어느 쪽이든 목록으로 읽는다 */
fun listOfAny(x: Any?): List<Any?> = when (x) {
    null -> emptyList()
    is List<*> -> x
    is Map<*, *> -> x.entries.sortedBy { (it.key as? String)?.toIntOrNull() ?: Int.MAX_VALUE }.map { it.value }
    else -> emptyList()
}

fun ints(x: Any?): List<Int> = listOfAny(x).mapNotNull { (it as? Number)?.toInt() }

fun strings(x: Any?): List<String> = listOfAny(x).mapNotNull { it as? String }

// ================= 방장 → 참가자: 상태 =================

/** 게임이 끝났을 때만 공개되는 좌석 정보 */
data class SeatReveal(val name: String, val team: Team, val job: String)

/** 모두가 볼 수 있는 상태 (games/{코드}/state) */
class PublicState(
    val phaseSeq: Int,                       // 단계가 바뀔 때마다 1씩 커진다 (참가자 화면이 타이머를 새로 시작하는 신호)
    val phaseSeconds: Int,                   // 이번 단계 제한 시간 (방장의 진행 속도 설정 반영)
    val phase: Phase,
    val day: Int,
    val rep: Int?,
    val winner: Team?,
    val alive: List<Boolean>,
    val revealedReporter: List<Int>,
    val revealedJobs: Map<Int, Pair<Team, String>>,   // 군번줄로 공개된 직업
    val ejectedRobot: Map<Int, Boolean>,
    val lastEject: EjectResult?,
    val morningPublic: List<Notice>,
    val reveal: List<SeatReveal>?            // phase == END 일 때만
)

/** 나만 볼 수 있는 상태 (games/{코드}/priv/{uid}/dyn) */
class PrivateState(
    val owned: List<String>,
    val offers: List<String>,
    val picked: String?,
    val morningPrivate: List<Notice>,
    val history: List<Notice>,
    val mafiaMsgs: List<Msg>?,               // 마피아에게만
    val chatBoost: Boolean
)

object StateCodec {

    /** 방장: 지금 엔진 상태 → 공개 상태 */
    fun publicToMap(g: GameEngine, phaseSeq: Int, phaseSeconds: Int): Map<String, Any> = buildMap<String, Any> {
        put("started", true)
        put("seq", phaseSeq)
        put("secs", phaseSeconds)
        put("phase", g.phase.name)
        put("day", g.day)
        put("rep", g.rep ?: -1)
        put("winner", g.winner?.name ?: "")
        put("alive", g.seats.map { it.alive })
        put("repPress", g.revealedReporter.toList())
        put("jobs", g.revealedJob.map { i -> "$i|${g.seats[i].team.name}|${g.seats[i].job}" })
        put("ejected", g.ejectedRobot.map { (i, r) -> "$i:${if (r) 1 else 0}" })
        g.lastEject?.let { e ->
            put("eject", buildMap<String, Any> {
                put("out", e.out ?: -1)
                put("tally", e.tally)
                put("abstain", e.abstain)
                put("robot", e.robot)
                put("bribe", e.bribeUsed)
            })
        }
        put("morning", g.morningPublic.map { NoticeCodec.toMap(it) })
        if (g.phase == Phase.END) {
            put("reveal", g.seats.map { s ->
                mapOf("n" to s.player.name, "t" to s.team.name, "j" to s.job)
            })
        }
    }

    /** 참가자: 서버에서 읽은 값 → 공개 상태 (모양이 틀리면 null) */
    fun publicFromMap(m: Map<*, *>, seatCount: Int): PublicState? {
        if (m["started"] != true) return null
        val phase = Phase.values().firstOrNull { it.name == m["phase"] } ?: return null
        val seq = (m["seq"] as? Number)?.toInt() ?: return null
        val day = (m["day"] as? Number)?.toInt() ?: return null
        val alive = listOfAny(m["alive"]).map { it == true }
        if (alive.size != seatCount) return null
        fun inRange(i: Int) = i in 0 until seatCount

        val jobs = mutableMapOf<Int, Pair<Team, String>>()
        for (line in strings(m["jobs"])) {
            val p = line.split("|")
            val i = p.getOrNull(0)?.toIntOrNull() ?: continue
            val team = Team.values().firstOrNull { it.name == p.getOrNull(1) } ?: continue
            val job = p.getOrNull(2) ?: continue
            if (inRange(i)) jobs[i] = team to job
        }
        val ejected = mutableMapOf<Int, Boolean>()
        for (line in strings(m["ejected"])) {
            val p = line.split(":")
            val i = p.getOrNull(0)?.toIntOrNull() ?: continue
            if (inRange(i)) ejected[i] = p.getOrNull(1) == "1"
        }
        val eject = (m["eject"] as? Map<*, *>)?.let { e ->
            val out = (e["out"] as? Number)?.toInt()?.takeIf { it >= 0 && inRange(it) }
            val tally = ints(e["tally"]).let { t -> if (t.size == seatCount) t else List(seatCount) { t.getOrElse(it) { 0 } } }
            EjectResult(out, tally, (e["abstain"] as? Number)?.toInt() ?: 0, e["robot"] == true, e["bribe"] == true)
        }
        val reveal = if (phase == Phase.END) {
            val list = listOfAny(m["reveal"]).mapNotNull { r ->
                val rm = r as? Map<*, *> ?: return@mapNotNull null
                SeatReveal(
                    rm["n"] as? String ?: "?",
                    Team.values().firstOrNull { it.name == rm["t"] } ?: return@mapNotNull null,
                    rm["j"] as? String ?: return@mapNotNull null
                )
            }
            if (list.size == seatCount) list else null
        } else null

        return PublicState(
            phaseSeq = seq,
            phaseSeconds = (m["secs"] as? Number)?.toInt()?.coerceIn(1, 600) ?: 1,
            phase = phase,
            day = day,
            rep = (m["rep"] as? Number)?.toInt()?.takeIf { inRange(it) },
            winner = Team.values().firstOrNull { it.name == m["winner"] },
            alive = alive,
            revealedReporter = ints(m["repPress"]).filter { inRange(it) },
            revealedJobs = jobs,
            ejectedRobot = ejected,
            lastEject = eject,
            morningPublic = listOfAny(m["morning"]).mapNotNull { (it as? Map<*, *>)?.let { n -> NoticeCodec.fromMap(n) } },
            reveal = reveal
        )
    }

    /** 방장: seat 번 플레이어에게만 보일 상태 */
    fun privateToMap(g: GameEngine, seat: Int): Map<String, Any> = buildMap<String, Any> {
        put("owned", g.ownedOf(seat))
        g.offers[seat]?.let { put("offers", it) }
        g.picked[seat]?.let { put("picked", it) }
        put("mp", g.morningPrivate[seat].orEmpty().map { NoticeCodec.toMap(it) })
        put("hist", g.history[seat].orEmpty().map { NoticeCodec.toMap(it) })
        if (g.seats[seat].isMafia) put("maf", g.mafiaMsgs.map { NoticeCodec.msgToMap(it) })
        put("boost", seat in g.chatBoost)
    }

    fun privateFromMap(m: Map<*, *>): PrivateState = PrivateState(
        owned = strings(m["owned"]),
        offers = strings(m["offers"]),
        picked = m["picked"] as? String,
        morningPrivate = listOfAny(m["mp"]).mapNotNull { (it as? Map<*, *>)?.let { n -> NoticeCodec.fromMap(n) } },
        history = listOfAny(m["hist"]).mapNotNull { (it as? Map<*, *>)?.let { n -> NoticeCodec.fromMap(n) } },
        mafiaMsgs = if (m.containsKey("maf")) listOfAny(m["maf"]).mapNotNull { (it as? Map<*, *>)?.let { n -> NoticeCodec.msgFromMap(n) } } else null,
        chatBoost = m["boost"] == true
    )
}

// ================= 시작할 때: 좌석 · 내 역할 =================

/** 게임이 시작될 때 모두에게 공개되는 좌석 정보 (게임 속 무작위 닉네임 · 성별 · 사람인지). 직업은 포함하지 않는다 */
data class SeatMeta(val nick: String, val gender: com.pgh.ghosttable.data.Gender, val human: Boolean)

/** 내 역할 (games/{코드}/priv/{uid}/role). 마피아라면 팀원의 직업도 포함한다 */
data class MyRole(val seat: Int, val team: Team, val job: String, val mates: Map<Int, String>)

object SeatCodec {

    fun metaToList(seats: List<com.pgh.ghosttable.data.Seat>): List<Map<String, Any>> = seats.map {
        mapOf("n" to it.nick, "g" to it.player.gender.name, "h" to (it.player.kind != com.pgh.ghosttable.data.Kind.AI))
    }

    fun metaFromList(x: Any?): List<SeatMeta>? {
        val list = listOfAny(x).map { e ->
            val m = e as? Map<*, *> ?: return null
            val nick = m["n"] as? String ?: return null
            val gender = com.pgh.ghosttable.data.Gender.values().firstOrNull { it.name == m["g"] } ?: return null
            SeatMeta(nick, gender, m["h"] == true)
        }
        return list.takeIf { it.isNotEmpty() }
    }

    /** 방장: seat 번 플레이어의 역할 (마피아면 팀원 목록 포함) */
    fun roleToMap(seat: Int, seats: List<com.pgh.ghosttable.data.Seat>): Map<String, Any> {
        val me = seats[seat]
        return buildMap<String, Any> {
            put("seat", seat)
            put("team", me.team.name)
            put("job", me.job)
            if (me.isMafia) {
                put("mates", seats.indices.filter { it != seat && seats[it].isMafia }.map { "$it|${seats[it].job}" })
            }
        }
    }

    fun roleFromMap(m: Map<*, *>, seatCount: Int): MyRole? {
        val seat = (m["seat"] as? Number)?.toInt()?.takeIf { it in 0 until seatCount } ?: return null
        val team = Team.values().firstOrNull { it.name == m["team"] } ?: return null
        val job = m["job"] as? String ?: return null
        val mates = mutableMapOf<Int, String>()
        for (line in strings(m["mates"])) {
            val p = line.split("|")
            val i = p.getOrNull(0)?.toIntOrNull()?.takeIf { it in 0 until seatCount && it != seat } ?: continue
            mates[i] = p.getOrNull(1) ?: continue
        }
        return MyRole(seat, team, job, mates)
    }

    /**
     * 참가자 기기가 쓰는 좌석표. 내 직업과(마피아라면) 팀원만 진짜이고, 나머지 사람의 진영 · 직업은 모른다.
     * (진짜 직업을 모두에게 올리면 고친 앱으로 훔쳐볼 수 있어서, 게임이 끝나기 전에는 서버에 올리지 않는다)
     */
    fun mirrorSeats(meta: List<SeatMeta>, role: MyRole): List<com.pgh.ghosttable.data.Seat> = meta.mapIndexed { i, s ->
        val kind = when {
            i == role.seat -> com.pgh.ghosttable.data.Kind.ME
            s.human -> com.pgh.ghosttable.data.Kind.HUMAN
            else -> com.pgh.ghosttable.data.Kind.AI
        }
        val player = com.pgh.ghosttable.data.Player(s.nick, s.gender, kind)
        when {
            i == role.seat -> com.pgh.ghosttable.data.Seat(player, role.team, role.job, s.nick)
            i in role.mates -> com.pgh.ghosttable.data.Seat(player, Team.MAFIA, role.mates.getValue(i), s.nick)
            else -> com.pgh.ghosttable.data.Seat(player, Team.CITIZEN, "?", s.nick)
        }
    }
}
