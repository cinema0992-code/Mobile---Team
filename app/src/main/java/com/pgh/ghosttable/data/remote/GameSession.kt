package com.pgh.ghosttable.data.remote

import android.os.Handler
import android.os.Looper
import android.util.Log
import com.google.firebase.database.ChildEventListener
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.ValueEventListener
import com.pgh.ghosttable.data.AppState
import com.pgh.ghosttable.data.RoleSession
import com.pgh.ghosttable.data.Seat
import com.pgh.ghosttable.data.game.GameEngine
import com.pgh.ghosttable.data.game.GameInput
import com.pgh.ghosttable.data.game.InputCodec
import com.pgh.ghosttable.data.game.InputKey
import com.pgh.ghosttable.data.game.Msg
import com.pgh.ghosttable.data.game.NoticeCodec
import com.pgh.ghosttable.data.game.Phase
import com.pgh.ghosttable.data.game.PrivateState
import com.pgh.ghosttable.data.game.PublicState
import com.pgh.ghosttable.data.game.SeatCodec
import com.pgh.ghosttable.data.game.StateCodec

/**
 * 한 판의 진행을 기기끼리 맞춘다 (서버 games/{방 코드}).
 *
 * 규칙 계산은 방장 기기의 GameEngine 하나만 한다.
 *  - 방장: 엔진을 돌리고, 바뀐 상태를 서버에 올린다 (공개 상태 · 사람마다 따로 보이는 개인 상태 · 채팅). 참가자의 입력을 받아 엔진에 반영한다.
 *  - 참가자: '거울 엔진'을 만들어 서버 상태를 그대로 비춘다. 내 행동은 화면에 바로 반영하고 입력으로 방장에게 보낸다.
 *
 * 모든 콜백은 메인(UI) 스레드에서 불린다.
 */
object GameSession {

    /** 화면이 등록해서 받는 알림. 필요한 것만 구현하면 된다 */
    interface Listener {
        /** 참가자: 서버 상태가 거울에 반영됐다. phaseChanged 면 새 단계가 시작된 것 */
        fun onChanged(phaseChanged: Boolean) {}

        /** 방장: 참가자의 입력이 엔진에 반영됐다 */
        fun onRemoteInput(seat: Int, input: GameInput) {}

        /** 방장: 사람이 나가서 그 자리를 AI 가 이어받았다 */
        fun onHumansChanged() {}

        /** 역할 확인 인원이 바뀌었다 (역할 배정 화면) */
        fun onProgress() {}

        /** 방장이 나가거나 방이 사라져서 이 판이 중단됐다. 보상도 벌칙도 없다 */
        fun onAborted() {}
    }

    private const val TAG = "GameSession"
    private const val PUBLISH_DELAY_MS = 250L
    private const val BEGIN_TIMEOUT_MS = 10_000L
    private const val ABORT_GRACE_MS = 1_500L
    private const val LOAD_RETRY_MS = 700L
    private const val LOAD_TRIES = 6

    private val main by lazy { Handler(Looper.getMainLooper()) }

    // ---------- 화면 연결 ----------
    private var listener: Listener? = null

    /** 대기실이 등록한다: 방장이 게임을 시작해서 내 역할을 받아 왔을 때 불린다 */
    var onGameStart: (() -> Unit)? = null

    private var pendingAbort = false

    fun attach(l: Listener) {
        listener = l
        if (pendingAbort) {
            pendingAbort = false
            l.onAborted()
        }
    }

    fun detach(l: Listener) {
        if (listener === l) listener = null
    }

    // ---------- 공통 상태 ----------
    private var code: String? = null
    private var hosting = false
    private var guestActive = false
    private var loading = false
    private var engine: GameEngine? = null

    /** 이 기기가 방장으로서 게임을 진행하는 중인지 */
    val hostingGame get() = hosting

    /** 이 기기가 참가자로서 방장의 게임을 비추는 중인지 (역할 배정부터) */
    val isGuest get() = guestActive

    var phaseSeq = 0
        private set

    /** 이번 단계 제한 시간(초). 방장의 진행 속도 설정이 반영된 값 */
    var phaseSeconds = 1
        private set

    private var seatCount = 0
    private var humanSeatCount = 0
    private var humanSeats: Set<Int> = emptySet()
    private var uidBySeat: Map<Int, String> = emptyMap()   // 방장만 안다 (사람 좌석 → uid)
    private var readyUids: Set<String> = emptySet()
    private var selfConfirmed = false
    private var presentUids: Set<String> = emptySet()
    private var latestHostUid = ""
    private var latestPlaying = false
    private var prevPlaying = false
    private var gameHostUid = ""
    private var lastStartedAt = 0L

    private val detachers = mutableListOf<() -> Unit>()

    private fun uid() = AuthRepository.currentUid
    private fun games(): DatabaseReference = AuthRepository.root().child(DbPaths.GAMES)
    private fun gameRef(c: String) = games().child(c)

    private fun addValueListener(ref: DatabaseReference, l: ValueEventListener) {
        ref.addValueEventListener(l)
        detachers += { ref.removeEventListener(l) }
    }

    /** 모든 구독 · 예약을 끊고 상태를 비운다. removeGames: 방장이면 서버의 이번 판 기록도 지운다 */
    fun reset(removeGames: Boolean = true) {
        main.removeCallbacks(publishRunnable)
        publishScheduled = false
        abortRunnable?.let { main.removeCallbacks(it) }
        abortRunnable = null
        detachers.forEach { runCatching { it() } }
        detachers.clear()
        val c = code
        if (removeGames && hosting && c != null) {
            gameRef(c).removeValue().addOnFailureListener { Log.w(TAG, "게임 기록 지우기 실패: ${it.message}") }
        }
        engine?.inputSink = null
        engine = null
        hosting = false
        guestActive = false
        loading = false
        code = null
        uidBySeat = emptyMap()
        humanSeats = emptySet()
        readyUids = emptySet()
        selfConfirmed = false
        latestPublic = null
        latestPrivate = null
        latestPublicMsgs = emptyList()
        latestDeadMsgs = emptyList()
        phaseSeq = 0
        sentPublic = 0
        sentDead = 0
    }

    /** 방을 나갔거나 다른 방으로 옮겼다: '이전 방 상태' 기억을 지운다 */
    fun forgetRoom() {
        prevPlaying = false
        latestPlaying = false
        latestHostUid = ""
        presentUids = emptySet()
    }

    // ================= 역할 확인 인원 (역할 배정 화면) =================

    /** 확인을 마친 사람 수. AI · 이미 나간 사람은 확인한 것으로 센다 */
    fun confirmedCount(total: Int): Int {
        val present = presentUids.size
        val gone = (humanSeatCount - present).coerceAtLeast(0)
        val me = uid()
        val readyHere = (readyUids + listOfNotNull(me.takeIf { selfConfirmed })).count { it in presentUids }
        return (total - humanSeatCount + minOf(humanSeatCount, readyHere + gone)).coerceIn(0, total)
    }

    /** 내가 역할 카드를 확인했다고 서버에 알린다 */
    fun confirmRole() {
        val c = code ?: return
        val me = uid() ?: return
        selfConfirmed = true   // 서버 응답을 기다리지 않고 내 확인은 바로 센다
        gameRef(c).child(GameKey.READY).child(me).setValue(true)
            .addOnFailureListener { Log.w(TAG, "역할 확인 알림 실패: ${it.message}") }
    }

    /** 참가자: 방장이 게임을 시작했는지 (첫 공개 상태가 도착했는지) */
    val guestStarted get() = latestPublic != null

    private fun attachReady(c: String) {
        addValueListener(gameRef(c).child(GameKey.READY), object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                readyUids = snapshot.children.filter { it.value == true }.mapNotNull { it.key }.toSet()
                listener?.onProgress()
            }

            override fun onCancelled(error: DatabaseError) {
                Log.w(TAG, "역할 확인 읽기 취소: ${error.message}")
            }
        })
    }

    // ================= 방장 =================

    private var publishScheduled = false
    private val publishRunnable = Runnable { publishNow() }
    private var sentPublic = 0
    private var sentDead = 0

    /**
     * 방장: 역할 배정이 끝난 좌석 정보를 서버에 올린다. 성공하면 onResult(true).
     * 방 상태를 '게임 중'으로 바꾸기 전에 불러야 한다 (참가자가 읽을 데이터가 먼저 있어야 한다).
     * humanUids: 사람 좌석 번호 → uid (나 자신 포함)
     */
    fun hostBegin(roomCode: String, seats: List<Seat>, humanUids: Map<Int, String>, onResult: (Boolean) -> Unit) {
        val me = uid()
        if (me == null) {
            onResult(false)
            return
        }
        reset(removeGames = false)
        code = roomCode
        hosting = true
        uidBySeat = humanUids
        seatCount = seats.size
        humanSeats = humanUids.keys
        humanSeatCount = humanUids.size
        presentUids = humanUids.values.toSet()
        lastStartedAt = System.currentTimeMillis()

        val priv = HashMap<String, Any>()
        for ((seat, id) in humanUids) {
            if (id != me) priv[id] = mapOf(GameKey.ROLE to SeatCodec.roleToMap(seat, seats))
        }
        val data = HashMap<String, Any>()
        data[GameKey.META] = mapOf(GameKey.SEATS to SeatCodec.metaToList(seats), GameKey.STARTED_AT to lastStartedAt)
        if (priv.isNotEmpty()) data[GameKey.PRIV] = priv

        val ref = gameRef(roomCode)
        var done = false
        val timeout = Runnable {
            if (done) return@Runnable
            done = true
            ref.removeValue()   // 통신이 늦게 살아나도 찌꺼기가 남지 않게
            reset(removeGames = false)
            onResult(false)
        }
        main.postDelayed(timeout, BEGIN_TIMEOUT_MS)
        ref.setValue(data)
            .addOnSuccessListener {
                if (done) return@addOnSuccessListener
                done = true
                main.removeCallbacks(timeout)
                attachReady(roomCode)
                onResult(true)
            }
            .addOnFailureListener { e ->
                if (done) return@addOnFailureListener
                done = true
                main.removeCallbacks(timeout)
                Log.w(TAG, "게임 시작 데이터 올리기 실패: ${e.message}")
                reset(removeGames = false)
                onResult(false)
            }
    }

    /** 방장: 아직 방에 있는 사람 좌석들 (엔진의 humans 로 쓴다) */
    fun hostHumanSeats(): Set<Int> = uidBySeat.filterValues { it in presentUids }.keys

    /** 방장: 엔진을 만든 직후 부른다 — 참가자 입력을 받기 시작하고, 상태가 바뀔 때마다 서버에 올린다 */
    fun hostAttach(g: GameEngine) {
        val c = code ?: return
        if (!hosting) return
        engine = g
        sentPublic = 0
        sentDead = 0
        g.inputSink = { markDirty() }

        val ref = gameRef(c).child(GameKey.INPUTS)
        val l = object : ChildEventListener {
            override fun onChildAdded(snapshot: DataSnapshot, previousChildName: String?) = handleInput(snapshot)
            override fun onChildChanged(snapshot: DataSnapshot, previousChildName: String?) {}
            override fun onChildRemoved(snapshot: DataSnapshot) {}
            override fun onChildMoved(snapshot: DataSnapshot, previousChildName: String?) {}
            override fun onCancelled(error: DatabaseError) {
                Log.w(TAG, "입력 읽기 취소: ${error.message}")
            }
        }
        ref.addChildEventListener(l)
        detachers += { ref.removeEventListener(l) }
    }

    private fun handleInput(snapshot: DataSnapshot) {
        val e = engine ?: return
        val m = snapshot.value as? Map<*, *>
        snapshot.ref.removeValue()   // 읽었으면 지운다
        if (m == null) return
        val sender = m[InputKey.UID] as? String ?: return
        val seat = uidBySeat.entries.firstOrNull { it.value == sender }?.key ?: return
        if (seat !in e.humans) return   // 이미 나간 사람의 입력은 무시
        val input = InputCodec.fromMap(m) ?: return
        e.applyInput(seat, input)
        listener?.onRemoteInput(seat, input)
    }

    /** 방장: 새 단계에 들어갈 때마다 부른다 (엔진을 이미 바꾼 뒤). 참가자 화면이 타이머를 새로 시작하는 신호가 된다 */
    fun hostPhaseStarted(seconds: Int) {
        if (!hosting || engine == null) return
        phaseSeq++
        phaseSeconds = seconds
        publishNow()
    }

    /** 방장: 상태가 바뀌었다 (채팅 · 입력 · AI 행동 …). 잠깐 모아서 한 번에 올린다 */
    fun markDirty() {
        if (!hosting || engine == null || publishScheduled) return
        publishScheduled = true
        main.postDelayed(publishRunnable, PUBLISH_DELAY_MS)
    }

    private fun publishNow() {
        main.removeCallbacks(publishRunnable)
        publishScheduled = false
        val e = engine ?: return
        val c = code ?: return
        val me = uid()
        val u = HashMap<String, Any?>()
        u[GameKey.STATE] = StateCodec.publicToMap(e, phaseSeq, phaseSeconds)
        for ((seat, id) in uidBySeat) {
            if (id != me && seat in e.humans) u["${GameKey.PRIV}/$id/${GameKey.DYN}"] = StateCodec.privateToMap(e, seat)
        }
        for (i in sentPublic until e.publicMsgs.size) {
            u["${GameKey.CHAT}/${GameKey.PUBLIC}/${chatKey(i)}"] = NoticeCodec.msgToMap(e.publicMsgs[i])
        }
        sentPublic = e.publicMsgs.size
        for (i in sentDead until e.deadMsgs.size) {
            u["${GameKey.CHAT}/${GameKey.DEAD}/${chatKey(i)}"] = NoticeCodec.msgToMap(e.deadMsgs[i])
        }
        sentDead = e.deadMsgs.size
        gameRef(c).updateChildren(u).addOnFailureListener { Log.w(TAG, "게임 상태 올리기 실패: ${it.message}") }
    }

    private fun chatKey(i: Int) = i.toString().padStart(5, '0')   // 키 순서 = 말한 순서

    // ================= 참가자 =================

    private var latestPublic: PublicState? = null
    private var latestPrivate: PrivateState? = null
    private var latestPublicMsgs: List<Msg> = emptyList()
    private var latestDeadMsgs: List<Msg> = emptyList()

    /**
     * 참가자: 방장이 게임을 시작했으면(서버에 내 역할이 있으면) 읽어 와서 AppState.role 에 넣는다.
     * 같은 판을 두 번 읽지 않는다. 성공하면 onGameStart 가 불린다.
     */
    private fun guestLoad(c: String, hostUid: String, attempt: Int = 0) {
        val me = uid() ?: return
        loading = true
        val ref = gameRef(c)

        fun retry() {
            if (attempt + 1 >= LOAD_TRIES) {
                loading = false
                return
            }
            main.postDelayed({
                // 그 사이 방이 바뀌었거나 이미 처리됐으면 그만둔다
                if (loading && AppState.room?.code == c) guestLoad(c, hostUid, attempt + 1) else loading = false
            }, LOAD_RETRY_MS)
        }

        ref.child(GameKey.META).get().addOnSuccessListener { metaShot ->
            ref.child(GameKey.PRIV).child(me).child(GameKey.ROLE).get().addOnSuccessListener { roleShot ->
                val meta = SeatCodec.metaFromList(metaShot.child(GameKey.SEATS).value)
                val startedAt = (metaShot.child(GameKey.STARTED_AT).value as? Number)?.toLong() ?: 0L
                val roleMap = roleShot.value as? Map<*, *>
                val role = if (meta != null && roleMap != null) SeatCodec.roleFromMap(roleMap, meta.size) else null
                when {
                    role == null || meta == null -> retry()
                    startedAt == lastStartedAt -> loading = false   // 이미 끝난 판 (대기실로 돌아온 뒤)
                    AppState.room?.code != c || AppState.role != null || AppState.game != null -> loading = false
                    else -> {
                        code = c
                        guestActive = true
                        loading = false
                        gameHostUid = hostUid
                        lastStartedAt = startedAt
                        seatCount = meta.size
                        humanSeats = meta.indices.filter { meta[it].human }.toSet()
                        humanSeatCount = humanSeats.size
                        phaseSeq = 0
                        latestPublic = null
                        latestPrivate = null
                        val seats = SeatCodec.mirrorSeats(meta, role)
                        AppState.lastReward = null
                        AppState.role = RoleSession(seats, role.seat)
                        AppState.game = null
                        attachGuestListeners(c, me)
                        onGameStart?.invoke()
                    }
                }
            }.addOnFailureListener { retry() }
        }.addOnFailureListener { retry() }
    }

    private fun attachGuestListeners(c: String, me: String) {
        val ref = gameRef(c)
        attachReady(c)

        addValueListener(ref.child(GameKey.STATE), object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val m = snapshot.value as? Map<*, *> ?: return   // 방장이 기록을 지운 경우(게임 끝) 는 무시
                val p = StateCodec.publicFromMap(m, seatCount) ?: return
                val changed = p.phaseSeq != phaseSeq
                phaseSeq = p.phaseSeq
                phaseSeconds = p.phaseSeconds.coerceAtLeast(1)
                latestPublic = p
                val e = engine
                if (e == null) {
                    listener?.onProgress()
                } else {
                    e.mirrorPublic(p)
                    listener?.onChanged(changed)
                }
            }

            override fun onCancelled(error: DatabaseError) {
                Log.w(TAG, "게임 상태 읽기 취소: ${error.message}")
            }
        })

        addValueListener(ref.child(GameKey.PRIV).child(me).child(GameKey.DYN), object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val m = snapshot.value as? Map<*, *> ?: return
                val p = StateCodec.privateFromMap(m)
                latestPrivate = p
                engine?.let {
                    it.mirrorPrivate(p)
                    listener?.onChanged(false)
                }
            }

            override fun onCancelled(error: DatabaseError) {
                Log.w(TAG, "내 상태 읽기 취소: ${error.message}")
            }
        })

        addValueListener(ref.child(GameKey.CHAT).child(GameKey.PUBLIC), chatListener(true))
        addValueListener(ref.child(GameKey.CHAT).child(GameKey.DEAD), chatListener(false))
    }

    private fun chatListener(publicChannel: Boolean) = object : ValueEventListener {
        override fun onDataChange(snapshot: DataSnapshot) {
            if (!snapshot.exists()) return
            val list = snapshot.children
                .sortedBy { it.key ?: "" }
                .mapNotNull { child -> (child.value as? Map<*, *>)?.let { NoticeCodec.msgFromMap(it) } }
                .filter { it.who in -1 until seatCount }
            if (publicChannel) latestPublicMsgs = list else latestDeadMsgs = list
            engine?.let {
                applyChat(it)
                listener?.onChanged(false)
            }
        }

        override fun onCancelled(error: DatabaseError) {
            Log.w(TAG, "채팅 읽기 취소: ${error.message}")
        }
    }

    private fun applyChat(e: GameEngine) {
        e.publicMsgs.clear(); e.publicMsgs.addAll(latestPublicMsgs)
        e.deadMsgs.clear(); e.deadMsgs.addAll(latestDeadMsgs)
    }

    /** 참가자: 역할 배정이 끝나고 게임 화면으로 들어갈 때 거울 엔진을 만든다 */
    fun guestEngine(rs: RoleSession): GameEngine {
        val e = GameEngine(rs.seats, rs.meIndex, humanSeats = humanSeats + rs.meIndex)
        e.isMirror = true
        e.inputSink = { sendInput(it) }
        engine = e
        latestPublic?.let { e.mirrorPublic(it) }
        latestPrivate?.let { e.mirrorPrivate(it) }
        applyChat(e)
        // 거울 엔진은 start() 를 부르지 않는다 (첫 공지 · 단계 시작도 서버에서 받아 온다)
        return e
    }

    /** 참가자: 내 행동을 방장에게 보낸다 */
    private fun sendInput(input: GameInput) {
        val c = code ?: return
        val me = uid() ?: return
        val ref = gameRef(c).child(GameKey.INPUTS).push()
        val data = HashMap<String, Any>(InputCodec.toMap(input))
        data[InputKey.UID] = me
        ref.setValue(data).addOnFailureListener { Log.w(TAG, "입력 보내기 실패: ${it.message}") }
    }

    // ================= 방 상태 반영 · 중단 =================

    private var abortRunnable: Runnable? = null

    /** RoomRepository 가 방 상태를 받을 때마다 부른다 */
    fun onRoomChanged(roomCode: String, hostUid: String, playing: Boolean, humanUids: Set<String>) {
        presentUids = humanUids
        latestHostUid = hostUid
        latestPlaying = playing
        when {
            hosting -> hostSyncPresence()
            guestActive -> checkAbort()
            playing && !prevPlaying && !loading && AppState.role == null && AppState.game == null -> guestLoad(roomCode, hostUid)
        }
        prevPlaying = playing
        listener?.onProgress()
    }

    /** 방장: 방을 나간 사람의 자리는 AI 가 이어받는다 */
    private fun hostSyncPresence() {
        val e = engine ?: return
        val gone = e.humans.filter { seat -> seat != e.meIndex && uidBySeat[seat]?.let { it !in presentUids } == true }
        if (gone.isEmpty()) return
        e.humans.removeAll(gone.toSet())
        markDirty()
        listener?.onHumansChanged()
    }

    /**
     * 참가자: 방장이 바뀌었거나 방이 '대기 중'으로 돌아갔는데 판이 끝나지 않았다면 중단된 것이다.
     * 연결이 흔들려 순서가 뒤바뀌는 경우를 위해 잠깐 기다렸다가 다시 확인한다.
     */
    private fun checkAbort() {
        if (!isBroken()) {
            abortRunnable?.let { main.removeCallbacks(it) }
            abortRunnable = null
            return
        }
        if (abortRunnable != null) return
        val r = Runnable {
            abortRunnable = null
            if (guestActive && isBroken()) fireAbort()
        }
        abortRunnable = r
        main.postDelayed(r, ABORT_GRACE_MS)
    }

    private fun isBroken(): Boolean {
        val e = engine
        if (e != null && e.phase == Phase.END) return false
        return !latestPlaying || latestHostUid != gameHostUid
    }

    /** 방이 사라졌거나 내가 쫓겨났다 */
    fun onRoomLost() {
        val active = hosting || guestActive
        val ended = engine?.phase == Phase.END
        if (active && !ended) fireAbort() else reset(removeGames = false)
        forgetRoom()
    }

    private fun fireAbort() {
        reset(removeGames = false)
        pendingAbort = true
        listener?.let {
            pendingAbort = false
            it.onAborted()
        }
    }

    /** 서버의 이번 판 기록을 지운다 (새 방장이 이전 방장이 남긴 '게임 중' 표시를 정리할 때) */
    fun removeGameRecord(c: String) {
        gameRef(c).removeValue().addOnFailureListener { Log.w(TAG, "게임 기록 지우기 실패: ${it.message}") }
    }
}
